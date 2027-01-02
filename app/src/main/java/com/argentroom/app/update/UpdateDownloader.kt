/*
 * Argentroom for Android — in-app update download. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Fetches the one APK asset AppUpdater accepted, into no-backup app storage, under a fixed
 * request policy:
 *   - only canonical release paths pass through the fixed mirror set;
 *   - mirrors never redirect; canonical GitHub is last and permits one strictly
 *     validated redirect to the actual official release-asset CDN;
 *   - the body must be exactly the size the release API declared, never more;
 *   - bytes must match the SHA-256 declared by the release metadata;
 *   - an interrupted transfer may reuse its own candidate prefix, never as a verified APK.
 * The size/digest checks catch truncation and accidents; they are not the integrity gate
 * (the digest arrives in the same response as the URL). The gate is UpdateVerifier's
 * signing-certificate continuity check, which Android's installer then enforces again.
 */
package com.argentroom.app.update

import com.argentroom.app.diagnostics.*
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal sealed interface DownloadResult {
    data class Ok(val file: File) : DownloadResult
    data object Failed : DownloadResult
}

internal object UpdateDownloadPolicy {
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 20_000
    /** Only accept the fixed canonical identifier for this release. */
    fun isAllowedStart(asset: ApkAsset, tag: String): Boolean =
        AppUpdater.validTag(tag) && asset.sizeBytes in 1..AppUpdater.MAX_APK_BYTES &&
            asset.sha256?.matches(Regex("[0-9a-f]{64}")) == true &&
            asset.name == AppUpdater.apkName(tag) && asset.downloadUrl == AppUpdater.apkDownloadUrl(tag)

    /** Only GitHub's canonical package request can reach this helper. A
     * third-party mirror is never allowed to direct network destinations. */
    fun officialAssetRedirect(status: Int, location: String?): URI? {
        if (status !in setOf(301,302,303,307,308) || location.isNullOrBlank() || location.length > 16_384) return null
        val uri = runCatching { URI(location) }.getOrNull() ?: return null
        val path = uri.rawPath.orEmpty()
        return uri.takeIf {
            it.scheme.equals("https",true) && it.host.equals("release-assets.githubusercontent.com",true) &&
                it.port == -1 && it.rawUserInfo == null && it.rawFragment == null &&
                !it.rawQuery.isNullOrBlank() &&
                path.matches(Regex("/github-production-release-asset(?:-[a-zA-Z0-9]+)?/[0-9]+/[a-fA-F0-9-]{36}"))
        }
    }

    fun configure(connection: HttpURLConnection) {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.doOutput = false
        connection.requestMethod = "GET"
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Accept", "application/octet-stream")
        // Range offsets describe the APK bytes, not a transparently decompressed HTTP body.
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("User-Agent", "Argentroom-Android")
    }

    /**
     * A single suffix is accepted only for the requested byte offset and the exact
     * immutable release size. A missing total, multipart or a shorter server-selected
     * range is not used; the route can still be retried as a full GET.
     */
    fun matchesSuffix(header: String?, offset: Long, size: Long): Boolean {
        if (offset !in 1L..<size || header == null || header.length > 128) return false
        val fields = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
            .matchEntire(header)?.groupValues ?: return false
        return fields[1].toLongOrNull() == offset &&
            fields[2].toLongOrNull() == size - 1 && fields[3].toLongOrNull() == size
    }

    /**
     * Copy exactly [expectedSize] bytes and return their lower-case hex SHA-256, or null if
     * the stream is longer or shorter, stops making progress, or [keepGoing] turns false.
     */
    fun copyExact(
        input: InputStream,
        output: OutputStream,
        expectedSize: Long,
        keepGoing: () -> Boolean = { true },
        onProgress: (Long) -> Unit = {},
    ): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            if (!keepGoing()) return null
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) return null
            if (total + read > expectedSize) return null
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            total += read
            onProgress(total)
        }
        if (total != expectedSize) return null
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

private enum class TransferOutcome { COMPLETE, NEXT_ROUTE, RETRY_FULL }

/** The part belongs to one active download invocation. It is not a resumable authorization
 * receipt and is never reused after cancellation/restart. The digest covers exactly the bytes
 * written, including any candidate prefix retained after a network interruption. */
private class CandidateTransfer(
    private val part: File,
    private val asset: ApkAsset,
    private val active: () -> Boolean,
    private val progress: (Long) -> Unit,
) {
    var received = 0L
        private set
    private val digest = MessageDigest.getInstance("SHA-256")

    fun discard(): Boolean {
        val hadBytes = received != 0L
        received = 0
        digest.reset()
        if (hadBytes && active()) progress(0L)
        return !part.exists() || part.delete()
    }

    fun append(body: InputStream, offset: Long, target: File): TransferOutcome {
        val retry = if (offset > 0) TransferOutcome.RETRY_FULL else TransferOutcome.NEXT_ROUTE
        if (!active()) return TransferOutcome.NEXT_ROUTE
        if (offset != received || part.length() != offset) {
            discard()
            return retry
        }
        val buffer = ByteArray(64 * 1024)
        var complete = false
        var oversized = false
        try {
            FileOutputStream(part, offset > 0).use { output ->
                while (active()) {
                    // Only an interruption during a network read can preserve the
                    // already written prefix; local I/O and oversize are rejected.
                    val n = try { body.read(buffer) } catch (_: IOException) { break }
                    if (!active()) break
                    if (n < 0) { complete = received == asset.sizeBytes; break }
                    if (n == 0) break
                    if (n.toLong() > asset.sizeBytes - received) {
                        oversized = true
                        break
                    }
                    output.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    received += n
                    progress(received)
                }
            }
        } catch (_: IOException) {
            discard()
            return retry
        }
        if (oversized || received == asset.sizeBytes && !complete) {
            discard()
            return retry
        }
        if (!complete) return TransferOutcome.NEXT_ROUTE
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (sha != asset.sha256 || part.length() != asset.sizeBytes) {
            Diag.w("update transport returned a mismatched APK")
            discard()
            return retry
        }
        return if (active() && part.renameTo(target)) TransferOutcome.COMPLETE else {
            discard()
            TransferOutcome.NEXT_ROUTE
        }
    }
}

internal class UpdateDownloader(
    private val directory: File,
    private val io: CoroutineDispatcher,
    private val open: (URI) -> HttpURLConnection = { uri ->
        uri.toURL().openConnection() as HttpURLConnection
    },
) {
    private val attemptCounter = java.util.concurrent.atomic.AtomicLong(System.nanoTime())

    // Each reader owns its .part file. Old jobs must not remove a newer job's published APK.
    private fun readyFile(tag: String, asset: ApkAsset) = File(directory, "$tag-${asset.sha256}.apk")

    fun clear() { directory.listFiles()?.forEach { it.delete() } }

    suspend fun cached(tag: String, asset: ApkAsset): File? = withContext(io) {
        if (!UpdateDownloadPolicy.isAllowedStart(asset, tag)) return@withContext null
        val target = readyFile(tag, asset)
        if (!target.isFile || target.length() != asset.sizeBytes) return@withContext null
        val ctx = coroutineContext
        val digest = runCatching {
            target.inputStream().use { input ->
                val sink = object : OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun write(b: ByteArray, off: Int, len: Int) = Unit
                }
                UpdateDownloadPolicy.copyExact(input, sink, asset.sizeBytes, keepGoing = { ctx.isActive })
            }
        }.getOrNull()
        target.takeIf { digest != null && digest == asset.sha256 }
    }

    suspend fun download(
        tag: String, asset: ApkAsset,
        connectionFor: (URI) -> HttpURLConnection = open,
        allowed: () -> Boolean = { true },
        onProgress: (Long) -> Unit,
    ): DownloadResult = withContext(io) {
        if (!UpdateDownloadPolicy.isAllowedStart(asset, tag) || !allowed()) return@withContext DownloadResult.Failed
        cached(tag, asset)?.let { return@withContext if (allowed()) DownloadResult.Ok(it) else DownloadResult.Failed }
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return@withContext DownloadResult.Failed
        val target = readyFile(tag, asset)
        // Retain one reusable package; never touch another live writer's partial. Old crash
        // debris is collected after a day, including when Android cleared the process.
        val cutoff = System.currentTimeMillis() - 24L * 3600 * 1000
        directory.listFiles()?.filter { it != target && (!it.name.endsWith(".part") || it.lastModified() < cutoff) }
            ?.forEach { it.delete() }
        val attempt = attemptCounter.incrementAndGet()
        val partial = File(directory, "$attempt-${asset.name}.part")
        val context = coroutineContext
        fun active() = context.isActive && allowed() && attemptCounter.get() == attempt
        val candidate = CandidateTransfer(partial, asset, ::active, onProgress)
        val official = URI(asset.downloadUrl)
        fun transfer(uri: URI, officialRedirectAllowed: Boolean): TransferOutcome {
            if (!active()) return TransferOutcome.NEXT_ROUTE
            val offset = candidate.received
            val retry = if (offset > 0) TransferOutcome.RETRY_FULL else TransferOutcome.NEXT_ROUTE
            var redirect: URI? = null
            val connection = connectionFor(uri)
            try {
                UpdateDownloadPolicy.configure(connection)
                if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                val status = connection.responseCode
                if (status == HttpURLConnection.HTTP_OK || status == HttpURLConnection.HTTP_PARTIAL) {
                    val encoding = connection.getHeaderField("Content-Encoding")
                    if (!encoding.isNullOrBlank() && !encoding.equals("identity", true)) return retry
                    val range = connection.getHeaderField("Content-Range")
                    val appendAt = if (status == HttpURLConnection.HTTP_PARTIAL) {
                        if (!UpdateDownloadPolicy.matchesSuffix(range, offset, asset.sizeBytes)) return retry
                        offset
                    } else {
                        if (range != null) return retry
                        0L
                    }
                    val length = connection.contentLengthLong
                    if (length != -1L && length != asset.sizeBytes - appendAt) return retry
                    // A server may ignore Range and send a complete response. Lie
                    // neither about progress nor concatenate two full APKs.
                    if (appendAt == 0L && offset > 0 && !candidate.discard()) return TransferOutcome.NEXT_ROUTE
                    val body = connection.inputStream
                    return try { candidate.append(body, appendAt, target) }
                    finally { runCatching { body.close() } }
                } else if (status == 416 && offset > 0) {
                    return retry
                } else if (officialRedirectAllowed && uri == official) {
                    // Never follow a Location from any mirror or a second CDN redirect.
                    redirect = UpdateDownloadPolicy.officialAssetRedirect(status, connection.getHeaderField("Location"))
                }
            } finally { runCatching { connection.disconnect() } }
            return redirect?.let { transfer(it, false) } ?: TransferOutcome.NEXT_ROUTE
        }
        // A malicious/stale candidate prefix cannot poison succeeding mirrors:
        // an incompatible suffix or wrong complete digest gets one clean GET on
        // that same route. All body bytes remain untrusted until full SHA and the
        // separate signing-certificate gate. No ETag is shared across mirrors.
        try {
            for (uri in UpdateMirrors.packages(tag) + official) {
                if (!active()) break
                val outcome = runCatching { transfer(uri, uri == official) }.getOrDefault(TransferOutcome.NEXT_ROUTE)
                if (outcome == TransferOutcome.COMPLETE) return@withContext DownloadResult.Ok(target)
                if (outcome == TransferOutcome.RETRY_FULL && active() && candidate.discard()) {
                    val clean = runCatching { transfer(uri, uri == official) }.getOrDefault(TransferOutcome.NEXT_ROUTE)
                    if (clean == TransferOutcome.COMPLETE) return@withContext DownloadResult.Ok(target)
                }
            }
            DownloadResult.Failed
        } finally {
            partial.delete()
        }
    }
}

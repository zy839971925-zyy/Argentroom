/*
 * Argentroom for Android — in-app update download. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Fetches the one APK asset AppUpdater accepted, into no-backup app storage, under a fixed
 * request policy (docs/UPDATER_SECURITY.md):
 *   - only canonical release paths pass through the fixed mirror set;
 *   - mirrors never redirect; canonical GitHub is last and permits one strictly
 *     validated redirect to the actual official release-asset CDN;
 *   - the body must be exactly the size the release API declared, never more;
 *   - when the API reported a SHA-256 the bytes must match it.
 * The size/digest checks catch truncation and accidents; they are not the integrity gate
 * (the digest arrives in the same response as the URL). The gate is UpdateVerifier's
 * signing-certificate continuity check, which Android's installer then enforces again.
 */
package com.argentroom.app.update

import com.argentroom.app.diagnostics.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import java.io.File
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
        connection.setRequestProperty("User-Agent", "Argentroom-Android")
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
        cached(tag, asset)?.let { return@withContext DownloadResult.Ok(it) }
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
        val official = URI(asset.downloadUrl)
        fun transfer(uri: URI, officialRedirectAllowed: Boolean): Boolean {
            if (!active()) return false
            var redirect: URI? = null
            val connection = connectionFor(uri)
            try {
                UpdateDownloadPolicy.configure(connection)
                val status = connection.responseCode
                if (status != HttpURLConnection.HTTP_OK) {
                    // Never follow a Location from any mirror or a second CDN redirect.
                    if (officialRedirectAllowed && uri == official)
                        redirect = UpdateDownloadPolicy.officialAssetRedirect(status, connection.getHeaderField("Location"))
                } else {
                    val length = connection.contentLengthLong
                    if (length != -1L && length != asset.sizeBytes) return false
                    val sha = connection.inputStream.use { body ->
                        partial.outputStream().use { out ->
                            UpdateDownloadPolicy.copyExact(body, out, asset.sizeBytes,
                                keepGoing = ::active, onProgress = onProgress)
                        }
                    }
                    if (sha != asset.sha256) {
                        Diag.w("update transport returned an incomplete or mismatched APK")
                        return false
                    }
                    return active() && partial.renameTo(target)
                }
            } finally { connection.disconnect() }
            return redirect?.let { transfer(it, false) } ?: false
        }
        val ok = (UpdateMirrors.packages(tag) + official).any { uri ->
            if (!active()) return@any false
            if (partial.exists()) {
                if (!partial.delete()) return@any false
                onProgress(0L)
            }
            runCatching { transfer(uri, uri == official) }.getOrDefault(false)
        }
        if (ok) DownloadResult.Ok(target) else {
            partial.delete()
            DownloadResult.Failed
        }
    }
}

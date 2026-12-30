/*
 * Argentroom for Android — advisory update check. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The check reads bounded metadata from the repository via fixed HTTPS mirrors.
 * From it, this file accepts only: a canonical stable tag, the canonical release page,
 * the release notes (bounded text, shown in the "What's new" dialog), and, when present,
 * the one APK asset the release workflow publishes for that tag at its canonical download
 * URL. Downloading and installing that APK is UpdateDownloader / UpdateInstaller's job;
 * the integrity gate there is signing-certificate continuity with the installed app (see
 * docs/DIRECT_UPDATES.md), not anything in this response.
 */
package com.argentroom.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The release workflow's signed APK for one tag, as listed in the release's assets. */
data class ApkAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    /** Lower-case hex SHA-256 GitHub computed at upload, when the API reports one. */
    val sha256: String?,
)

/** Publication channel (independent of APK identity). Missing preference is Stable. */
enum class ReleaseChannel { STABLE, BETA;
    companion object { fun fromStored(value: String?) = entries.firstOrNull { it.name == value } ?: STABLE }
}

data class UpdateInfo(
    val latestTag: String,
    val currentVersion: String,
    val releaseUrl: String,
    val isNewer: Boolean,
    /** Release body (Markdown), HTML comments stripped and bounded; may be empty. */
    val notes: String = "",
    /** Null when the release has no canonical APK asset: the dialog then offers the page. */
    val apk: ApkAsset? = null,
    /** A redirect alone identifies the tag but cannot establish a missing body or APK. */
    val notesAvailable: Boolean = true,
    val completeMetadata: Boolean = true,
    val notesCached: Boolean = false,
    val cachedAssetOnly: Boolean = false,
    val prerelease: Boolean = false,
    /** Beta discovery failed; only the canonical Stable source was available. */
    val stableFallback: Boolean = false,
    /** Different valid-looking manifests for the same version disagree. */
    val metadataConflict: Boolean = false,
    /** Reachable mirror reported no newer tag; fixed official source did not confirm it. */
    val mirrorNegativeUnconfirmed: Boolean = false,
)

object AppUpdater {
    /** A real release (v0.10.0: 14 assets + a long body) is ~33 KiB; leave headroom. */
    internal const val MAX_RESPONSE_BYTES = 256 * 1024
    // Bound both the response and number of JSON release entries from the fixed API list.
    internal const val BETA_PAGE_SIZE = 20
    internal const val MAX_BETA_RESPONSE_BYTES = 1024 * 1024
    /** The shipped APK is ~21 MB; anything far beyond that is not ours. */
    internal const val MAX_APK_BYTES = 256L * 1024 * 1024
    internal const val MAX_NOTES_CHARS = 20_000

    private const val MAX_TAG_CHARS = 32
    private const val CONNECT_TIMEOUT_MS = 3_500
    private const val READ_TIMEOUT_MS = 5_000
    private const val BROWSER_HOST = "github.com"
    private const val REPOSITORY_PATH = "/" + com.argentroom.app.settings.Links.REPOSITORY
    private val SHA256_DIGEST = Regex("""sha256:([0-9a-f]{64})""")
    private val HTML_COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private const val RELEASE_TAG_PREFIX = "$REPOSITORY_PATH/releases/tag/"
    private val STABLE_TAG = Regex(
        """v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)""",
    )

    /**
     * Query advisory release metadata. Any transport, policy, or parse failure returns
     * null; no response may choose a different endpoint or browser destination.
     */
    suspend fun checkForUpdate(context: Context, io: CoroutineDispatcher, channel: ReleaseChannel = ReleaseChannel.STABLE, manualCheck: () -> Boolean = { false }): UpdateInfo? = withContext(io) {
        val current = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: return@withContext null

        val release = fetchApi(current, channel, manualCheck)
            ?: if (channel == ReleaseChannel.BETA) fetchApi(current, ReleaseChannel.STABLE, manualCheck)?.copy(stableFallback = true)
                else null
        release?.let { info ->
            if (info.notes.isNotBlank()) info else {
                val text = bundledNotes(context, info.latestTag)
                    ?: UpdateMirrors.notes(info.latestTag).firstNotNullOfOrNull { uri ->
                        request(uri, "text/markdown, text/plain") { connection ->
                            val type = connection.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
                            if (type !in setOf("text/plain","text/markdown","application/octet-stream")) null
                            else connection.inputStream.use { readBoundedUtf8(it) }?.let(::cleanNotes)
                                ?.takeIf { it.isNotBlank() && !it.startsWith("<") }
                        }
                    }
                info.copy(notes = text.orEmpty(), notesAvailable = text != null)
            }
        }
    }

    internal fun bundledNotes(context: Context, tag: String): String? {
        if (!validTag(tag)) return null
        return runCatching {
            context.assets.open("$tag.md").use { readBoundedUtf8(it) }
                ?.let(::cleanNotes)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun <T> request(uri: URI, accept: String, brief: Boolean = false, read: (HttpURLConnection) -> T?): T? = try {
        val connection = uri.toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = if (brief) 1_200 else CONNECT_TIMEOUT_MS
            connection.readTimeout = if (brief) 1_200 else READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("User-Agent", "Argentroom-Android")
            if (connection.responseCode == HttpURLConnection.HTTP_OK) read(connection) else null
        } finally { connection.disconnect() }
    } catch (_: Exception) { null }

    /** Proxies may independently cache a successful but stale response.
     * Check both fixed transports concurrently; no additional serial timeout
     * when one is unhealthy. A missing or incomplete reply must not override
     * a newer release, nor splice together competing APK digests. */
    internal suspend fun checkMirrors(
        channel: ReleaseChannel, fetch: suspend (URI) -> UpdateInfo?,
    ): UpdateInfo? = coroutineScope {
        chooseMirroredRelease(UpdateMirrors.metadata(channel).map { uri -> async { fetch(uri) } }.awaitAll().filterNotNull())
    }

    internal fun chooseMirroredRelease(infos: List<UpdateInfo>): UpdateInfo? {
        val newest = infos.maxWithOrNull { a, b -> compareVersions(a.latestTag, b.latestTag) ?: 0 } ?: return null
        val same = infos.filter { it.latestTag == newest.latestTag && it.prerelease == newest.prerelease }
        val packages = same.mapNotNull { it.apk }.distinct()
        // An untrusted proxy can provide false metadata. Conflicting full
        // manifests never authorize installation; browser/notes remain advisory.
        if (packages.size > 1) return newest.copy(apk = null, completeMetadata = false, metadataConflict = true)
        val eligible = same.filter { it.apk == packages.singleOrNull() }
        return eligible.firstOrNull { it.notes.isNotBlank() } ?: eligible.firstOrNull() ?: newest
    }

    // A cached 200 can mean the mirror is reachable, not that its release is fresh.
    // Background launches stay mirror-first. An explicit check can corroborate a negative
    // result with the fixed origin using shorter socket timeouts. Never override a conflict.
    internal suspend fun checkReleaseTransports(
        channel: ReleaseChannel,
        confirmNegative: (suspend () -> UpdateInfo?)? = null,
        fetch: suspend (URI) -> UpdateInfo?,
    ): UpdateInfo? {
        val mirror = checkMirrors(channel, fetch) ?: return fetch(UpdateMirrors.officialMetadata(channel))
        if (mirror.metadataConflict || mirror.isNewer) return mirror
        val origin = confirmNegative?.invoke() ?: return mirror.copy(mirrorNegativeUnconfirmed = true)
        return if (origin.latestTag == mirror.latestTag) chooseMirroredRelease(listOf(origin, mirror)) else origin
    }

    private suspend fun fetchApi(currentVersion: String, channel: ReleaseChannel, manualCheck: () -> Boolean): UpdateInfo? {
        fun read(uri: URI, brief: Boolean): UpdateInfo? =
            request(uri, "application/json", brief) { connection ->
                connection.inputStream.use { body ->
                    if (channel == ReleaseChannel.BETA) evaluateBetaResponse(
                        currentVersion, connection.responseCode, connection.contentType, connection.contentLengthLong, body,
                    ) else evaluateResponse(
                        currentVersion, connection.responseCode, connection.contentType, connection.contentLengthLong, body,
                    )
                }
            }
        return checkReleaseTransports(channel, confirmNegative = {
            if (manualCheck()) read(UpdateMirrors.officialMetadata(channel), brief = true) else null
        }) { read(it, brief = false) }
    }

    /** Policy seam for the canonical web `/releases/latest` redirect fallback. */
    internal fun evaluateLatestRedirect(
        currentVersion: String,
        statusCode: Int,
        location: String?,
    ): UpdateInfo? {
        if (statusCode !in setOf(301, 302, 303, 307, 308) || location.isNullOrBlank()) return null
        val raw = if (location.startsWith(RELEASE_TAG_PREFIX)) "https://$BROWSER_HOST$location" else location
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(BROWSER_HOST, ignoreCase = true) ||
            uri.port != -1 ||
            uri.rawUserInfo != null ||
            uri.rawQuery != null ||
            uri.rawFragment != null ||
            !uri.rawPath.startsWith(RELEASE_TAG_PREFIX)
        ) return null
        val tag = uri.rawPath.removePrefix(RELEASE_TAG_PREFIX)
        if (!validTag(tag) || validatedReleaseUrl(raw, tag) == null) return null
        return UpdateInfo(
            latestTag = tag,
            currentVersion = currentVersion,
            releaseUrl = raw,
            isNewer = isNewer(currentVersion, tag),
            notes = "",
            apk = null,
            notesAvailable = false,
            completeMetadata = false,
        )
    }

    /** HTTP response policy seam, exercised with hostile response streams in JVM tests. */
    internal fun evaluateResponse(
        currentVersion: String,
        statusCode: Int,
        contentType: String?,
        declaredLength: Long,
        body: InputStream,
    ): UpdateInfo? {
        if (statusCode != HttpURLConnection.HTTP_OK) return null
        val mediaType = contentType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
        if (mediaType != "application/json" && mediaType != "application/vnd.github+json") {
            return null
        }
        if (declaredLength < -1L || declaredLength > MAX_RESPONSE_BYTES) return null
        val json = readBoundedUtf8(body) ?: return null
        return runCatching { releaseInfo(JSONObject(json), currentVersion, allowBeta = false) }.getOrNull()
    }

    /** Only canonical, complete signed-APK metadata from the public fixed-repository
     * list is an eligible Beta candidate. Publishing policy requires strictly increasing
     * numeric versions AND versionCodes, so numeric version ordering is deterministic.
     * A draft, suffix tag, invalid asset, duplicate tag, or unrelated project is skipped.
     */
    internal fun evaluateBetaResponse(
        currentVersion: String, statusCode: Int, contentType: String?,
        declaredLength: Long, body: InputStream,
    ): UpdateInfo? {
        if (statusCode != HttpURLConnection.HTTP_OK) return null
        val type = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (type !in setOf("application/json", "application/vnd.github+json")) return null
        if (declaredLength !in -1L..MAX_BETA_RESPONSE_BYTES.toLong()) return null
        return runCatching {
            val list = JSONArray(readBoundedUtf8(body, MAX_BETA_RESPONSE_BYTES) ?: return null)
            if (list.length() > BETA_PAGE_SIZE) return null
            val entries = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            val duplicates = entries.mapNotNull { it.opt("tag_name") as? String }
                .groupingBy { it }.eachCount().filterValues { it != 1 }.keys
            entries.mapNotNull { releaseInfo(it, currentVersion, allowBeta = true) }
                .filter { it.latestTag !in duplicates && it.apk != null }
                .maxWithOrNull { a, b -> compareVersions(a.latestTag, b.latestTag) ?: 0 }
        }.getOrNull()
    }

    private fun releaseInfo(metadata: JSONObject, currentVersion: String, allowBeta: Boolean): UpdateInfo? {
        if (metadata.opt("draft") != false) return null
        val prerelease = metadata.opt("prerelease") as? Boolean ?: return null
        if (prerelease && !allowBeta) return null
        val tag = metadata.opt("tag_name") as? String ?: return null
        val releaseUrl = metadata.opt("html_url") as? String ?: return null
        if (!validTag(tag) || validatedReleaseUrl(releaseUrl, tag) == null) return null
        return UpdateInfo(
            latestTag = tag, currentVersion = currentVersion, releaseUrl = releaseUrl,
            isNewer = isNewer(currentVersion, tag),
            notes = cleanNotes(metadata.opt("body") as? String ?: ""),
            apk = apkAsset(metadata.optJSONArray("assets"), tag),
            prerelease = prerelease,
        )
    }

    /** The canonical APK name the release workflow uploads for [tag]. */
    internal fun validTag(tag: String) = tag.length <= MAX_TAG_CHARS && STABLE_TAG.matches(tag) && parseSemver(tag) != null

    internal fun apkName(tag: String): String = "Argentroom-$tag.apk"

    /** The only URL an APK download may start from (redirects are UpdateDownloader's). */
    internal fun apkDownloadUrl(tag: String): String =
        "https://$BROWSER_HOST$REPOSITORY_PATH/releases/download/$tag/${apkName(tag)}"

    internal fun releasePageUrl(tag: String) = "https://$BROWSER_HOST$RELEASE_TAG_PREFIX$tag"

    internal fun cleanNotes(body: String): String {
        val cleaned = body.replace(HTML_COMMENT, "").replace("\r\n", "\n")
            .filter { it == '\n' || it == '\t' || (it >= ' ' && it !in '\u007f'..'\u009f' &&
                it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069') }.trim()
        return if (cleaned.length <= MAX_NOTES_CHARS) cleaned
        else cleaned.take(MAX_NOTES_CHARS).trimEnd() + "\n…"
    }

    /**
     * Exactly one asset named [apkName] at exactly [apkDownloadUrl], fully uploaded and of
     * a plausible size; anything else (including a second asset of that name) is null, and
     * the dialog falls back to the release page.
     */
    private fun apkAsset(assets: org.json.JSONArray?, tag: String): ApkAsset? {
        if (assets == null) return null
        val name = apkName(tag)
        val matches = (0 until assets.length())
            .mapNotNull { assets.optJSONObject(it) }
            .filter { it.opt("name") == name }
        val asset = matches.singleOrNull() ?: return null
        if (asset.opt("state") != "uploaded") return null
        val url = asset.opt("browser_download_url") as? String ?: return null
        if (url != apkDownloadUrl(tag)) return null
        val rawSize = asset.opt("size")
        if (rawSize !is Int && rawSize !is Long) return null
        val size = (rawSize as Number).toLong()
        if (size <= 0L || size > MAX_APK_BYTES) return null
        val sha256 = (asset.opt("digest") as? String)
            ?.let { SHA256_DIGEST.matchEntire(it)?.groupValues?.get(1) } ?: return null
        return ApkAsset(name = name, downloadUrl = url, sizeBytes = size, sha256 = sha256)
    }

    private fun readBoundedUtf8(input: InputStream, limit: Int = MAX_RESPONSE_BYTES): String? {
        val output = ByteArrayOutputStream(minOf(limit, 8 * 1024))
        val buffer = ByteArray(4 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            // InputStream promises progress for a non-empty buffer. Treat a broken or
            // adversarial implementation as a failed response instead of spinning.
            if (read == 0) return null
            if (total > limit - read) return null
            output.write(buffer, 0, read)
            total += read
        }
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(output.toByteArray()))
                .toString()
        }.getOrNull()
    }

    private fun validatedReleaseUrl(raw: String, tag: String): String? {
        if (!validTag(tag)) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val valid = uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(BROWSER_HOST, ignoreCase = true) &&
            uri.port == -1 &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.rawPath == "$REPOSITORY_PATH/releases/tag/$tag"
        return raw.takeIf { valid }
    }

    /** Revalidate at the Intent boundary even if an UpdateInfo was caller-constructed. */
    internal fun browserTarget(info: UpdateInfo): String? =
        validatedReleaseUrl(info.releaseUrl, info.latestTag)

    /** Open the validated release notes mirror in the user's browser. */
    fun openRelease(context: Context, info: UpdateInfo) {
        browserTarget(info) ?: return
        val target = UpdateMirrors.notes(info.latestTag).first().toASCIIString()
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** True if [tag] is a strictly newer semver than installed [current]. */
    internal fun isNewer(current: String, tag: String): Boolean =
        (compareVersions(tag, current) ?: 0) > 0

    internal fun compareVersions(left: String, right: String): Int? {
        val a = parseSemver(left) ?: return null
        val b = parseSemver(right) ?: return null
        for (i in 0 until 3) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
    }

    /** Parse `v1.2.3` / `1.2.3`; missing minor or patch components are zero. */
    private fun parseSemver(value: String): IntArray? {
        val core = value.trim().removePrefix("v").substringBefore('-').substringBefore('+')
        val parts = core.split('.')
        if (parts.size !in 1..3 || parts.any { it.isEmpty() || it.any { c -> !c.isDigit() } }) {
            return null
        }
        val parsed = parts.map { it.toIntOrNull() ?: return null }
        return IntArray(3) { parsed.getOrElse(it) { 0 } }
    }
}

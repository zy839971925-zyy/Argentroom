/*
 * Argentroom for Android — advisory update check. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The check reads one bounded response from the repository's fixed GitHub API endpoint.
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
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The release workflow's signed APK for one tag, as listed in the release's assets. */
data class ApkAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    /** Lower-case hex SHA-256 GitHub computed at upload, when the API reports one. */
    val sha256: String?,
)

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
)

object AppUpdater {
    /** A real release (v0.10.0: 14 assets + a long body) is ~33 KiB; leave headroom. */
    internal const val MAX_RESPONSE_BYTES = 256 * 1024
    /** The shipped APK is ~21 MB; anything far beyond that is not ours. */
    internal const val MAX_APK_BYTES = 256L * 1024 * 1024
    internal const val MAX_NOTES_CHARS = 20_000

    private const val MAX_TAG_CHARS = 32
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 7_000
    private const val API_HOST = "api.github.com"
    private const val BROWSER_HOST = "github.com"
    private const val REPOSITORY_PATH = "/" + com.argentroom.app.settings.Links.REPOSITORY
    private val SHA256_DIGEST = Regex("""sha256:([0-9a-f]{64})""")
    private val HTML_COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private const val LATEST_API =
        "https://api.github.com/repos/" + com.argentroom.app.settings.Links.REPOSITORY + "/releases/latest"
    private const val LATEST_WEB =
        "https://github.com/" + com.argentroom.app.settings.Links.REPOSITORY + "/releases/latest"
    private const val RELEASE_TAG_PREFIX = "$REPOSITORY_PATH/releases/tag/"
    private val STABLE_TAG = Regex(
        """v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)""",
    )

    /**
     * Query advisory release metadata. Any transport, policy, or parse failure returns
     * null; no response may choose a different endpoint or browser destination.
     */
    suspend fun checkForUpdate(context: Context, io: CoroutineDispatcher): UpdateInfo? = withContext(io) {
        val current = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: return@withContext null

        fetchLatest(current)
    }

    private fun fetchLatest(currentVersion: String): UpdateInfo? {
        val (api, retryable) = fetchLatestApi(currentVersion)
        if (api != null) return api
        // The API may be rate-limited or filtered independently of github.com. Use only
        // GitHub's own stable-release route, feed and asset fragment; never a proxy.
        val web = fetchLatestWebRedirect(currentVersion)
        if (web != null) return enrichWebRelease(web)
        return if (retryable) fetchLatestApi(currentVersion).first else null
    }

    private fun fetchLatestApi(currentVersion: String): Pair<UpdateInfo?, Boolean> {
        val endpoint = runCatching { URI(LATEST_API) }.getOrNull()
            ?.takeIf(::isAllowedApiEndpoint)
            ?: return null to false
        return try {
            val connection = URL(endpoint.toASCIIString()).openConnection() as? HttpURLConnection
                ?: return null to false
            try {
                connection.apply {
                    instanceFollowRedirects = false
                    useCaches = false
                    doOutput = false
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("User-Agent", "Argentroom-Android")
                }
                val statusCode = connection.responseCode
                if (statusCode != HttpURLConnection.HTTP_OK) {
                    val retryable = statusCode >= 500 || statusCode == 408
                    return null to retryable
                }
                val parsed = connection.inputStream.use { body ->
                    evaluateResponse(
                        currentVersion = currentVersion,
                        statusCode = statusCode,
                        contentType = connection.contentType,
                        declaredLength = connection.contentLengthLong,
                        body = body,
                    )
                }
                parsed to false
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            null to true
        }
    }

    private fun fetchLatestWebRedirect(currentVersion: String): UpdateInfo? {
        val endpoint = runCatching { URI(LATEST_WEB) }.getOrNull()
            ?.takeIf(::isAllowedWebLatestEndpoint)
            ?: return null
        return try {
            val connection = URL(endpoint.toASCIIString()).openConnection() as? HttpURLConnection
                ?: return null
            try {
                connection.apply {
                    instanceFollowRedirects = false
                    useCaches = false
                    doOutput = false
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("User-Agent", "Argentroom-Android")
                }
                evaluateLatestRedirect(
                    currentVersion = currentVersion,
                    statusCode = connection.responseCode,
                    location = connection.getHeaderField("Location"),
                )
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            null
        }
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

    private fun enrichWebRelease(info: UpdateInfo): UpdateInfo {
        val notes = fetchWebText("$REPOSITORY_PATH/releases.atom", setOf("application/atom+xml", "application/xml", "text/xml"))
            ?.let { ReleaseWebFallback.atomNotes(it, info.latestTag) }
        val asset = if (info.isNewer) {
            val fragment = fetchWebText("$REPOSITORY_PATH/releases/expanded_assets/${info.latestTag}", setOf("text/html"))
            val digest = fragment?.let { ReleaseWebFallback.assetDigest(it, info.latestTag) }
            val size = digest?.let { probeAssetSize(info.latestTag) }
            if (digest != null && size != null) ApkAsset(
                apkName(info.latestTag), apkDownloadUrl(info.latestTag), size, digest,
            ) else null
        } else null
        return info.copy(notes = notes.orEmpty(), notesAvailable = notes != null, apk = asset)
    }

    /** All paths are internally constructed; only bounded HTTPS text is read, never redirects. */
    private fun fetchWebText(path: String, allowedTypes: Set<String>): String? = runCatching {
        val uri = URI("https://$BROWSER_HOST$path")
        if (uri.host != BROWSER_HOST || uri.rawPath != path || uri.rawQuery != null ||
            uri.rawFragment != null || uri.rawUserInfo != null || uri.port != -1) return null
        val connection = uri.toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "Argentroom-Android")
            connection.setRequestProperty("Accept", allowedTypes.joinToString(", "))
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            if (connection.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) !in allowedTypes) return null
            if (connection.contentLengthLong !in -1L..MAX_RESPONSE_BYTES.toLong()) return null
            connection.inputStream.use(::readBoundedUtf8)
        } finally { connection.disconnect() }
    }.getOrNull()

    /** The web fragment only shows a rounded size. Require the exact Content-Length from
     * the canonical asset's HTTPS HEAD route before enabling any download. */
    private fun probeAssetSize(tag: String): Long? = runCatching {
        var uri = URI(apkDownloadUrl(tag))
        repeat(UpdateDownloadPolicy.MAX_REDIRECTS + 1) {
            val connection = uri.toURL().openConnection() as HttpURLConnection
            try {
                UpdateDownloadPolicy.configure(connection)
                connection.requestMethod = "HEAD"
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        val type = connection.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
                        if (type !in setOf("application/octet-stream", "application/vnd.android.package-archive", "binary/octet-stream")) return null
                        return connection.contentLengthLong.takeIf { it in 1L..MAX_APK_BYTES }
                    }
                    301, 302, 303, 307, 308 -> uri = UpdateDownloadPolicy.allowedRedirect(
                        connection.getHeaderField("Location"),
                    ) ?: return null
                    else -> return null
                }
            } finally { connection.disconnect() }
        }
        null
    }.getOrNull()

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
        return runCatching {
            val metadata = JSONObject(json)
            if (metadata.opt("draft") != false || metadata.opt("prerelease") != false) return null
            val tag = metadata.opt("tag_name") as? String ?: return null
            val releaseUrl = metadata.opt("html_url") as? String ?: return null
            if (tag.length > MAX_TAG_CHARS ||
                !STABLE_TAG.matches(tag) ||
                validatedReleaseUrl(releaseUrl, tag) == null
            ) return null
            UpdateInfo(
                latestTag = tag,
                currentVersion = currentVersion,
                releaseUrl = releaseUrl,
                isNewer = isNewer(currentVersion, tag),
                notes = cleanNotes(metadata.opt("body") as? String ?: ""),
                apk = apkAsset(metadata.optJSONArray("assets"), tag),
            )
        }.getOrNull()
    }

    /** The canonical APK name the release workflow uploads for [tag]. */
    internal fun validTag(tag: String) = tag.length <= MAX_TAG_CHARS && STABLE_TAG.matches(tag)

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

    private fun readBoundedUtf8(input: InputStream): String? {
        val output = ByteArrayOutputStream(minOf(MAX_RESPONSE_BYTES, 8 * 1024))
        val buffer = ByteArray(4 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            // InputStream promises progress for a non-empty buffer. Treat a broken or
            // adversarial implementation as a failed response instead of spinning.
            if (read == 0) return null
            if (total > MAX_RESPONSE_BYTES - read) return null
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

    private fun isAllowedApiEndpoint(uri: URI): Boolean =
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(API_HOST, ignoreCase = true) &&
            uri.port == -1 &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.rawPath == "/repos$REPOSITORY_PATH/releases/latest"

    private fun isAllowedWebLatestEndpoint(uri: URI): Boolean =
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(BROWSER_HOST, ignoreCase = true) &&
            uri.port == -1 &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.rawPath == "$REPOSITORY_PATH/releases/latest"

    private fun validatedReleaseUrl(raw: String, tag: String): String? {
        if (tag.length > MAX_TAG_CHARS || !STABLE_TAG.matches(tag)) return null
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

    /** Open a validated release page in the user's browser. */
    fun openRelease(context: Context, info: UpdateInfo) {
        val target = browserTarget(info) ?: return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** True if [tag] is a strictly newer semver than installed [current]. */
    internal fun isNewer(current: String, tag: String): Boolean {
        val installed = parseSemver(current) ?: return false
        val available = parseSemver(tag) ?: return false
        for (i in 0 until 3) {
            if (available[i] != installed[i]) return available[i] > installed[i]
        }
        return false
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

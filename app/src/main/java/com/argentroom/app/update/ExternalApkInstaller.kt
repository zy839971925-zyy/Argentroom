/* Argentroom — explicitly chosen APK viewer/installer, direct distribution only. GPL-3.0-only. */
package com.argentroom.app.update

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/** Only installed, exported MIME handlers are eligible. Android resolves them at use time;
 * no package inventory, QUERY_ALL_PACKAGES or vendor names. Remember policy, not a stale package. */
internal enum class InstallerRoute { SYSTEM_SESSION, ANDROID_DEFAULT, ALWAYS_ASK }

internal object ExternalApkInstaller {
    const val MIME = "application/vnd.android.package-archive"
    private const val DIR = "official-installer"
    private const val ROOT = "verified"
    private const val DAY = 24 * 60 * 60 * 1000L
    private val id = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun validUri(app: Context, uri: Uri): Boolean {
        val parts = uri.pathSegments
        return uri.scheme == "content" && uri.authority == app.packageName + ".officialapk" &&
            uri.query == null && uri.fragment == null && parts.size == 3 && parts[0] == ROOT &&
            id.matches(parts[1]) && parts[2] == "Argentroom.apk"
    }

    /** Called on I/O only, after digest/package/version/signer/ABI validation. A unique link
     * per hand-off means an old grant can never read a later release. Do not copy photographs,
     * downloader partials or user paths. When a filesystem cannot link, verify a bounded copy. */
    fun prepare(app: Context, source: File, tag: String, asset: ApkAsset): String? = runCatching {
        require(UpdateDownloadPolicy.isAllowedStart(asset, tag))
        val expected = File(File(app.noBackupFilesDir, "updater"), "$tag-${asset.sha256}.apk")
        require(source.canonicalFile == expected.canonicalFile && source.isFile && source.length() == asset.sizeBytes)
        val dir = File(app.cacheDir, DIR)
        check(dir.isDirectory || dir.mkdirs())
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { id.matches(it.name) && now - it.lastModified() > DAY }
            ?.forEach { File(it, "Argentroom.apk").delete(); it.delete() }
        val lease = File(dir, UUID.randomUUID().toString())
        check(lease.mkdir())
        val copy = File(lease, "Argentroom.apk")
        try {
            if (runCatching { Os.link(source.path, copy.path) }.isFailure) {
                source.inputStream().use { input -> copy.outputStream().use { out ->
                    check(UpdateDownloadPolicy.copyExact(input, out, asset.sizeBytes, { true }) == asset.sha256)
                } }
            }
            FileProvider.getUriForFile(app, app.packageName + ".officialapk", copy).also {
                check(validUri(app, it))
            }.toString()
        } catch (e: Exception) {
            copy.delete(); lease.delete(); throw e
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    fun canHandle(app: Context, uri: Uri): Boolean = runCatching {
        validUri(app, uri) && app.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
        ).any { it.activityInfo?.let { a -> a.exported && a.enabled && a.packageName != app.packageName } == true }
    }.getOrDefault(false)

    fun intent(app: Context, uri: Uri, route: InstallerRoute, chooserTitle: String): Intent {
        require(validUri(app, uri) && route != InstallerRoute.SYSTEM_SESSION)
        val target = Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply {
                clipData = ClipData.newRawUri("Argentroom APK", uri)
            }
        return if (route == InstallerRoute.ALWAYS_ASK) Intent.createChooser(target, chooserTitle) else target
    }
}

/** Private direct-release FileProvider. No write/delete RPC, persisted grants or prefix grants. */
class OfficialApkProvider : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = context ?: throw FileNotFoundException()
        if (mode != "r" || !ExternalApkInstaller.validUri(app, uri)) throw FileNotFoundException()
        return super.openFile(uri, mode) ?: throw FileNotFoundException()
    }
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("Read only")
}

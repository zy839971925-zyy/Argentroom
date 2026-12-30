/*
 * Argentroom for Android — update ViewModel and its Android seams. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * [UpdateViewModel] owns one [UpdateController] (UpdateController.kt) for the activity;
 * this file holds the SharedPreferences and network/package-manager implementations of
 * its two seams.
 */
package com.argentroom.app.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** SharedPreferences-backed [UpdatePrefs]; its own file, never in the backup allowlist. */
internal class SharedUpdatePrefs(private val prefs: SharedPreferences) : UpdatePrefs {
    override var installerRoute: InstallerRoute
        get() = InstallerRoute.entries.firstOrNull { it.name == prefs.getString("installer_route", null) }
            ?: InstallerRoute.ALWAYS_ASK
        set(v) { prefs.edit().putString("installer_route", v.name).apply() }
    override var channel: ReleaseChannel
        get() = ReleaseChannel.fromStored(prefs.getString(KEY_CHANNEL, null))
        set(v) {
            if (v == channel) return
            // Publish the channel and discard old-channel records atomically; on
            // process death no Beta offer can be restored under Stable.
            prefs.edit().putString(KEY_CHANNEL, v.name).remove(KEY_SKIPPED)
                .remove("github_verified_asset_v2").remove("github_notes_tag_v1")
                .remove("github_notes_text_v1").remove("github_notes_beta_v1").apply()
        }
    override var autoCheck: Boolean
        get() = prefs.getBoolean(KEY_AUTO, true)
        set(v) { prefs.edit().putBoolean(KEY_AUTO, v).apply() }
    override var lastAutoCheckMillis: Long
        get() = prefs.getLong(KEY_LAST, 0L)
        set(v) { prefs.edit().putLong(KEY_LAST, v).apply() }
    override var skippedTag: String?
        get() = prefs.getString(KEY_SKIPPED, null)
        set(v) { prefs.edit().putString(KEY_SKIPPED, v).apply() }

    override var autoDownload: Boolean
        get() = prefs.getBoolean("github_unmetered_opt_in_v2", false)
        set(v) { prefs.edit().putBoolean("github_unmetered_opt_in_v2", v).apply() }
    override var lastAttemptMillis: Long
        get() = prefs.getLong("github_last_attempt_v2", 0)
        set(v) { prefs.edit().putLong("github_last_attempt_v2", v).apply() }
    override var prepared: PreparedRelease?
        get() {
            val raw = prefs.getString("github_verified_asset_v2", null) ?: return null
            val parts = raw.takeIf { it.length <= 140 }?.split('|') ?: return null
            if (parts.size !in 3..4 || (parts.size == 4 && parts[3] !in setOf("true", "false"))) return null
            return PreparedRelease(parts[0], parts[1].toLongOrNull() ?: return null, parts[2], parts.getOrNull(3) == "true")
        }
        set(v) { prefs.edit().putString("github_verified_asset_v2",
            v?.let { "${it.tag}|${it.size}|${it.sha}|${it.prerelease}" }).apply() }

    override var savedNotes: SavedReleaseNotes?
        get() {
            val tag = prefs.getString("github_notes_tag_v1", null)?.takeIf(AppUpdater::validTag) ?: return null
            val text = prefs.getString("github_notes_text_v1", null)
                ?.takeIf { it.length <= AppUpdater.MAX_NOTES_CHARS + 2 } ?: return null
            return SavedReleaseNotes(tag, text, prefs.getBoolean("github_notes_beta_v1", false))
        }
        set(value) {
            if (value != null && (!AppUpdater.validTag(value.tag) || value.notes.length > AppUpdater.MAX_NOTES_CHARS + 2)) return
            prefs.edit().putString("github_notes_tag_v1", value?.tag)
                .putString("github_notes_text_v1", value?.notes)
                .putBoolean("github_notes_beta_v1", value?.prerelease == true).apply()
        }

    companion object {
        const val FILE = "updater_state_v1"

        /** The app's update state, in its own private file. */
        fun create(context: Context): SharedUpdatePrefs =
            SharedUpdatePrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE))

        private const val KEY_CHANNEL = "github_release_channel_v1"
        private const val KEY_AUTO = "github_auto_check_opt_in_v2"
        private const val KEY_LAST = "last_auto_check_ms"
        private const val KEY_SKIPPED = "skipped_tag"
    }
}

/** The real network / package-manager side of [UpdateBackend]. */
internal class AndroidUpdateBackend(
    context: Context,
    private val io: CoroutineDispatcher,
) : UpdateBackend {
    private val app = context.applicationContext
    private val downloader = UpdateDownloader(File(app.noBackupFilesDir, "updater"), io)

    override fun currentVersion(): String? = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull()

    private val channelEnabled by lazy { UpdateDistribution.enabled(app) }
    override fun canSelfUpdate(): Boolean = channelEnabled

    override fun canRequestInstall(): Boolean = channelEnabled && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        runCatching { app.packageManager.canRequestPackageInstalls() }.getOrDefault(false))

    override fun openInstallSettings(): Boolean {
        if (!channelEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", app.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    override suspend fun cached(tag: String, asset: ApkAsset) = downloader.cached(tag, asset)

    override suspend fun fetchLatest(currentVersion: String, channel: ReleaseChannel, manualCheck: () -> Boolean): UpdateInfo? =
        if (channelEnabled) AppUpdater.checkForUpdate(app, io, channel, manualCheck) else null

    override suspend fun download(tag: String, asset: ApkAsset, unmetered: Boolean,
        onProgress: (Long) -> Unit): DownloadResult = withContext(io) {
        if (!channelEnabled) return@withContext DownloadResult.Failed
        if (!unmetered) return@withContext downloader.download(tag, asset, onProgress = onProgress)
        val route = UnmeteredUpdateRoute.acquire(app) ?: return@withContext DownloadResult.Failed
        route.use { downloader.download(tag, asset, it::open, it::available, onProgress) }
    }

    override suspend fun verify(apk: File, tag: String) = UpdateInstaller.verify(app, apk, tag, io)

    override suspend fun prepareExternal(apk: File, tag: String, asset: ApkAsset): String? = withContext(io) {
        if (channelEnabled && canRequestInstall()) ExternalApkInstaller.prepare(app, apk, tag, asset) else null
    }
    override suspend fun install(apk: File) = UpdateInstaller.install(app, apk, io)

    override fun openRelease(info: UpdateInfo) = AppUpdater.openRelease(app, info)

    override suspend fun clearDownloads() = withContext(io) { downloader.clear() }

    override val installEvents: StateFlow<InstallEvent?> = UpdateInstaller.events

    override fun consumeInstallEvent() = UpdateInstaller.consumeEvent()
}

internal class UpdateViewModel(backend: UpdateBackend, prefs: UpdatePrefs) : ViewModel() {
    private val controller = UpdateController(viewModelScope, backend, prefs)
    val uiState: StateFlow<UpdateUiState> = controller.state

    fun onAction(action: UpdateAction) = controller.onAction(action)
}

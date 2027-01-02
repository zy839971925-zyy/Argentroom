/*
 * Argentroom — optional, direct-GitHub release updates. GPL-3.0-only.
 * State transitions run on the activity's main scope; network, APK verification and cache
 * I/O stay off it. No automatic transition can reach the installer or source-permission UI.
 */
package com.argentroom.app.update

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class UpdateStatus { IDLE, CHECKING, UP_TO_DATE, WAITING_FOR_STABLE, AVAILABLE, FAILED }
internal enum class UpdateProblem { METADATA_CONFLICT, DOWNLOAD_FAILED, SIGNER_MISMATCH, VERIFY_FAILED, INSTALL_FAILED, NO_INSTALLER }
internal sealed interface UpdateStage {
    data object Offer : UpdateStage
    data object Preparing : UpdateStage // checking the immutable local cache, not verifying bytes yet
    data class Downloading(val fraction: Float, val received: Long = 0, val total: Long = 0,
        val bytesPerSecond: Long? = null,
        /** Same active transfer, ordered at the measurement boundary. */
        val sampleOrdinal: Long = 0L) : UpdateStage
    data object Verifying : UpdateStage
    data object Ready : UpdateStage
    data class ExternalReady(val uri: String, val route: InstallerRoute) : UpdateStage
    data object NeedsPermission : UpdateStage
    data object Installing : UpdateStage
    data class Failed(val problem: UpdateProblem) : UpdateStage
}

internal data class UpdateOffer(
    val info: UpdateInfo, val stage: UpdateStage = UpdateStage.Offer, val canInstallInApp: Boolean,
    val showNotes: Boolean = true, val installerRoute: InstallerRoute = InstallerRoute.SYSTEM_SESSION,
)

internal data class UpdateUiState(
    val enabled: Boolean = false, val autoCheck: Boolean = false, val autoDownload: Boolean = false,
    val status: UpdateStatus = UpdateStatus.IDLE, val currentVersion: String? = null,
    val latestTag: String? = null, val offer: UpdateOffer? = null,
    val notice: String? = null, val ready: Boolean = false,
    val channel: ReleaseChannel = ReleaseChannel.STABLE,
    val installerRoute: InstallerRoute = InstallerRoute.SYSTEM_SESSION,
    val channelSwitchEnabled: Boolean = true,
    val stableFallback: Boolean = false,
    val canDownload: Boolean = false,
)

internal sealed interface UpdateAction {
    data object AutoCheck : UpdateAction
    data object CheckNow : UpdateAction
    data class SetChannel(val channel: ReleaseChannel) : UpdateAction
    data class SetAutoCheck(val enabled: Boolean) : UpdateAction
    data class SetAutoDownload(val enabled: Boolean) : UpdateAction
    data object ShowOffer : UpdateAction
    data class SetInstallerRoute(val route: InstallerRoute) : UpdateAction
    data object ExternalOpened : UpdateAction
    data object ExternalUnavailable : UpdateAction
    data object DownloadNow : UpdateAction
    data object NoticeShown : UpdateAction
    data object Install : UpdateAction
    data object OpenInstallSettings : UpdateAction
    data object OpenReleasePage : UpdateAction
    data object Later : UpdateAction
    data object SkipVersion : UpdateAction
}

/** Small non-sensitive resume record, never a path, URL or executable instruction. */
internal data class PreparedRelease(val tag: String, val size: Long, val sha: String, val prerelease: Boolean = false) {
    fun info(current: String): UpdateInfo? {
        if (!AppUpdater.validTag(tag) || !AppUpdater.isNewer(current, tag)) return null
        val asset = ApkAsset(AppUpdater.apkName(tag), AppUpdater.apkDownloadUrl(tag), size, sha)
        if (!UpdateDownloadPolicy.isAllowedStart(asset, tag)) return null
        return UpdateInfo(tag, current, com.argentroom.app.settings.Links.RELEASES + "/tag/" + tag,
            true, apk = asset, prerelease = prerelease)
    }
}

internal interface UpdatePrefs {
    var installerRoute: InstallerRoute
    var channel: ReleaseChannel
    var autoCheck: Boolean
    var autoDownload: Boolean
    var lastAutoCheckMillis: Long
    var lastAttemptMillis: Long
    var skippedTag: String?
    var prepared: PreparedRelease?
    // Only material from a validated official release; no URL, credentials, or photo data.
    var savedNotes: SavedReleaseNotes?
}

internal data class SavedReleaseNotes(val tag: String, val notes: String, val prerelease: Boolean = false)

internal interface UpdateBackend {
    fun currentVersion(): String?
    fun canSelfUpdate(): Boolean
    suspend fun fetchLatest(currentVersion: String, channel: ReleaseChannel, manualCheck: () -> Boolean): UpdateInfo?
    suspend fun cached(tag: String, asset: ApkAsset): File?
    suspend fun download(tag: String, asset: ApkAsset, unmetered: Boolean, onProgress: (Long) -> Unit): DownloadResult
    suspend fun verify(apk: File, tag: String): VerifyFailure?
    fun canRequestInstall(): Boolean
    fun openInstallSettings(): Boolean
    suspend fun prepareExternal(apk: File, tag: String, asset: ApkAsset): String? = null
    suspend fun install(apk: File): Boolean
    fun openRelease(info: UpdateInfo)
    suspend fun clearDownloads()
    val installEvents: StateFlow<InstallEvent?>
    fun consumeInstallEvent()
}

internal object UpdateCheckPolicy {
    const val RETRY_MS = 30L * 60 * 1000
    fun due(now: Long, last: Long, interval: Long) =
        last <= 0L || now < last || now - last >= interval
}

internal class UpdateController(
    private val scope: CoroutineScope, private val backend: UpdateBackend, private val prefs: UpdatePrefs,
    private val transferNanos: () -> Long = System::nanoTime,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(UpdateUiState(enabled = backend.canSelfUpdate(),
        currentVersion = backend.currentVersion(), autoCheck = backend.canSelfUpdate() && prefs.autoCheck,
        autoDownload = backend.canSelfUpdate() && prefs.autoDownload, channel = prefs.channel, installerRoute = prefs.installerRoute))
    val state = _state.asStateFlow()
    private var latest: UpdateInfo? = null
    private var stage: UpdateStage = UpdateStage.Offer
    @Volatile private var activeProgress:ActiveTransferProgress?=null
    private var checkJob: Job? = null
    private var transfer: Job? = null
    private var automaticTransfer = false
    private var automaticCheck = false
    @Volatile private var manualRequested = false
    private var restoreAttempted = false
    // Controller lives in its activity ViewModel: resuming after permission, a picker,
    // rotation or camera navigation cannot trigger redundant cold-start queries.
    private var launchCheckAttempted = false
    @Volatile private var epoch = 0L
    private var checkEpoch = 0L
    private var cleanup: Job? = null
    private var lastPrepareAttempt = 0L

    init {
        scope.launch {
            backend.installEvents.filterNotNull().collect {
                backend.consumeInstallEvent()
                if (stage == UpdateStage.Installing) setStage(if (it == InstallEvent.Cancelled) UpdateStage.Ready
                    else UpdateStage.Failed(UpdateProblem.INSTALL_FAILED))
            }
        }
    }

    fun onAction(action: UpdateAction) {
        if (!_state.value.enabled) return
        when (action) {
            UpdateAction.AutoCheck -> {
                if (stage == UpdateStage.NeedsPermission && backend.canRequestInstall()) setStage(UpdateStage.Ready)
                check(manual = false)
            }
            UpdateAction.CheckNow -> check(manual = true)
            is UpdateAction.SetChannel -> changeChannel(action.channel)
            is UpdateAction.SetAutoCheck -> {
                prefs.autoCheck = action.enabled
                if (!action.enabled) {
                    prefs.autoDownload = false
                    if (automaticCheck) { checkEpoch++; checkJob?.cancel(); checkJob = null; manualRequested = false }
                    if (automaticTransfer) stopTransfer()
                    _state.update { it.copy(notice = null, status = if (it.status == UpdateStatus.CHECKING)
                        (if (latest == null) UpdateStatus.IDLE else UpdateStatus.AVAILABLE) else it.status) }
                }
                syncPrefs()
                if (action.enabled) {
                    launchCheckAttempted = false
                    check(manual = false)
                }
            }
            is UpdateAction.SetAutoDownload -> {
                prefs.autoDownload = action.enabled && prefs.autoCheck
                if (automaticTransfer && !prefs.autoDownload) stopTransfer()
                syncPrefs()
                if (prefs.autoDownload) maybePrepare(force = true)
            }
            is UpdateAction.SetInstallerRoute -> if (stage != UpdateStage.Installing && transfer?.isActive != true) {
                prefs.installerRoute = action.route
                _state.update { it.copy(installerRoute = action.route, offer = it.offer?.copy(installerRoute = action.route)) }
                if (stage is UpdateStage.ExternalReady ||
                    (stage as? UpdateStage.Failed)?.problem == UpdateProblem.NO_INSTALLER && prefs.prepared != null)
                    setStage(UpdateStage.Ready)
            }
            UpdateAction.ExternalOpened -> if (stage is UpdateStage.ExternalReady) setStage(UpdateStage.Ready)
            UpdateAction.ExternalUnavailable -> if (stage is UpdateStage.ExternalReady)
                setStage(UpdateStage.Failed(UpdateProblem.NO_INSTALLER))
            UpdateAction.ShowOffer -> latest?.let { info ->
                if (_state.value.offer == null) showOffer(info, notes = true)
                else _state.update { it.copy(offer = it.offer?.copy(showNotes = true)) }
            }
            UpdateAction.DownloadNow -> latest?.takeIf { it.isNewer && _state.value.status != UpdateStatus.CHECKING }?.let { info ->
                if (_state.value.offer != null && (transfer?.isActive==true || stage==UpdateStage.Installing)) return@let
                // One deliberate user action opens the same update surface
                // and begins the authenticated APK transfer. Notes are optional.
                showOffer(info,notes=false)
                if (canDownload(info)) transfer(user = true)
            }
            UpdateAction.NoticeShown -> _state.update { it.copy(notice = null) }
            UpdateAction.Install -> if (_state.value.offer != null && stage != UpdateStage.Installing &&
                _state.value.status != UpdateStatus.CHECKING) transfer(user = true)
            UpdateAction.OpenInstallSettings -> if (_state.value.offer != null && stage == UpdateStage.NeedsPermission) {
                if (backend.canRequestInstall()) setStage(UpdateStage.Ready)
                else if (!backend.openInstallSettings()) setStage(UpdateStage.Failed(UpdateProblem.INSTALL_FAILED))
            }
            UpdateAction.OpenReleasePage -> { _state.value.offer?.info?.let(backend::openRelease); dismiss(false) }
            UpdateAction.Later -> dismiss(false)
            UpdateAction.SkipVersion -> dismiss(true)
        }
    }

    private fun changeChannel(channel: ReleaseChannel) {
        // Once Android installation is committed, allow its existing confirmation
        // or cancellation to finish before changing release selection.
        if (channel == prefs.channel || stage == UpdateStage.Installing) return
        checkEpoch++
        epoch++
        val oldCheck = checkJob
        val oldTransfer = transfer
        oldCheck?.cancel(); checkJob = null
        oldTransfer?.cancel(); transfer = null
        automaticCheck = false; automaticTransfer = false
        manualRequested = false; restoreAttempted = false
        launchCheckAttempted = false; lastPrepareAttempt = 0L
        prefs.channel = channel
        prefs.prepared = null; prefs.savedNotes = null; prefs.skippedTag = null
        latest = null; stage = UpdateStage.Offer; activeProgress=null
        _state.update { it.copy(channel = channel, status = UpdateStatus.IDLE,
            latestTag = null, offer = null, notice = null, ready = false, stableFallback = false,canDownload=false) }
        // A cancelled file write may still be unwinding on I/O. Do not allow any
        // operation on the new channel until the old writers and cleanup have ended.
        val previous = cleanup
        cleanup = scope.launch {
            previous?.join()
            oldCheck?.join()
            oldTransfer?.join()
            backend.clearDownloads()
        }
        if (prefs.autoCheck) check(manual = false)
    }

    private fun syncPrefs() {
        _state.update { it.copy(autoCheck = prefs.autoCheck, autoDownload = prefs.autoDownload) }
    }
    private fun clearFiles(after:Job?=null) {
        prefs.prepared = null
        val previous = cleanup
        cleanup = scope.launch { previous?.join(); after?.join(); backend.clearDownloads() }
    }

    /** A negative answer is not permission to install an earlier candidate.
     * If it is only a possibly stale mirror, keep the private bytes but
     * remove their persistent resume receipt. A subsequent positive offer
     * must supply the exact asset identity and verify the package again.
     * No previous Ready/ExternalReady stage survives, even across restart. */
    private fun revokeNegativeTransfer(clearCached:Boolean) {
        val oldTransfer=transfer
        epoch++; oldTransfer?.cancel(); transfer=null; automaticTransfer=false
        prefs.prepared=null
        if(clearCached) clearFiles(oldTransfer)
        else {
            val previous=cleanup
            cleanup=scope.launch { previous?.join();oldTransfer?.join() }
        }
    }

    private fun check(manual: Boolean) {
        if (transfer?.isActive == true || stage == UpdateStage.Installing) return
        if (checkJob?.isActive == true) {
            // Do not drop an explicit manual check while a background auto-check is in flight.
            if (manual) manualRequested = true
            return
        }
        val current = _state.value.currentVersion ?: return
        val now = clock()
        val shouldFetch = manual || (_state.value.offer == null && prefs.autoCheck && !launchCheckAttempted)
        if (!shouldFetch && restoreAttempted) { maybePrepare(); return }
        if (shouldFetch) launchCheckAttempted = true
        automaticCheck = !manual
        manualRequested = manual
        val ticket = ++checkEpoch
        val channel = prefs.channel
        checkJob = scope.launch {
            cleanup?.join()
            if (ticket != checkEpoch) return@launch
            if (!restoreAttempted) {
                restoreAttempted = true
                val saved = prefs.prepared
                val info = saved?.takeIf { channel == ReleaseChannel.BETA || !it.prerelease }?.info(current)
                // Restore from app-private storage only. Never fetch bytes merely to rebuild UI.
                if (info != null && info.latestTag != prefs.skippedTag && info.apk != null &&
                    backend.cached(info.latestTag, info.apk) != null) {
                    if (ticket != checkEpoch) return@launch
                    remember(withCachedNotes(info.copy(notesAvailable = false, completeMetadata = false, cachedAssetOnly = true)))
                    setStage(UpdateStage.Ready)
                    if (prefs.autoCheck) _state.update { it.copy(notice = info.latestTag) }
                } else {
                    if (ticket != checkEpoch) return@launch
                    if (saved != null) { clearFiles(); cleanup?.join() }
                    if (ticket != checkEpoch) return@launch
                    val notes = prefs.savedNotes
                    if (notes != null && (channel == ReleaseChannel.BETA || !notes.prerelease) && AppUpdater.validTag(notes.tag) &&
                        (notes.tag.removePrefix("v") == current.removePrefix("v") || AppUpdater.isNewer(current, notes.tag))) {
                        remember(UpdateInfo(notes.tag, current, AppUpdater.releasePageUrl(notes.tag),
                            AppUpdater.isNewer(current, notes.tag), notes.notes,
                            notesCached = true, completeMetadata = false, prerelease = notes.prerelease))
                    }
                }
            }
            if (!shouldFetch) { maybePrepare(); return@launch }
            if (!manual) prefs.lastAttemptMillis = now
            _state.update { it.copy(status = UpdateStatus.CHECKING) }
            val fetched = backend.fetchLatest(current, channel) { manual || manualRequested }
                ?.takeIf { channel == ReleaseChannel.BETA || !it.prerelease }
            if (ticket != checkEpoch) return@launch
            val showManual = manual || manualRequested
            manualRequested = false
            if (fetched == null) {
                _state.update { it.copy(status = if (latest?.isNewer == true) UpdateStatus.AVAILABLE
                    else if (showManual) UpdateStatus.FAILED else UpdateStatus.IDLE) }
                if(showManual)latest?.takeIf{it.isNewer}?.let{showOffer(it,notes=!canDownload(it))}
                return@launch
            }
            prefs.lastAutoCheckMillis = now
            if (fetched.notesAvailable && fetched.notes.isNotBlank()) prefs.savedNotes = SavedReleaseNotes(fetched.latestTag, fetched.notes, fetched.prerelease)
            var info = withCachedNotes(fetched)
            // Conflicting manifests are not equivalent to an incomplete web
            // response. Do not resurrect a previously prepared same-tag APK,
            // nor allow a transfer started during this check to publish it.
            if (info.metadataConflict) {
                // Publish the failed authorization before suspending for disk
                // cleanup. Even a tap during slow cache deletion is denied.
                // Publish no executable offer, then cancel old writers and clear bytes.
                remember(info.copy(apk = null, cachedAssetOnly = false))
                setStage(UpdateStage.Failed(UpdateProblem.METADATA_CONFLICT))
                if (showManual || _state.value.offer != null) showOffer(requireNotNull(latest), notes = true)
                else if(info.latestTag != prefs.skippedTag) _state.update { it.copy(notice = info.latestTag) }
                revokeNegativeTransfer(clearCached=true)
                cleanup?.join()
                return@launch
            }
            // A partial web fallback must not discard an already downloaded, verified
            // package of the SAME release. It can only keep that private cached package,
            // never authorize a fresh transfer without fresh size+digest metadata.
            if (!info.completeMetadata && info.apk == null && info.isNewer &&
                stage == UpdateStage.Ready && latest?.latestTag == info.latestTag &&
                prefs.prepared?.tag == info.latestTag) {
                val previous = latest?.apk
                if (previous != null && backend.cached(info.latestTag, previous) != null)
                    info = info.copy(apk = previous, cachedAssetOnly = true)
            }
            if (ticket != checkEpoch) return@launch
            if (!info.isNewer) {
                // Revoke the old executable offer, even if a user previously
                // prepared its signed APK. An unconfirmed older mirror must
                // neither throw away reusable bytes nor authorize their use.
                setStage(UpdateStage.Offer)
                remember(info)
                _state.update { it.copy(status = statusFor(info), offer = it.offer?.takeIf { old -> old.showNotes && old.info.latestTag == info.latestTag }?.copy(info = info), notice = null) }
                if (prefs.savedNotes?.let { AppUpdater.isNewer(current,it.tag) }==true) prefs.savedNotes=null
                revokeNegativeTransfer(clearCached=!info.mirrorNegativeUnconfirmed)
                return@launch
            }
            if (latest?.latestTag != info.latestTag || latest?.apk != info.apk) {
                setStage(UpdateStage.Offer)
                if (prefs.prepared != null) { clearFiles(); cleanup?.join() }
            }
            if (ticket != checkEpoch) return@launch
            remember(info)
            if (showManual) showOffer(info,notes=!canDownload(info))
            else if (info.latestTag != prefs.skippedTag) {
                _state.update { it.copy(notice = info.latestTag) }; maybePrepare()
            }
        }
    }
    private fun withCachedNotes(info: UpdateInfo): UpdateInfo {
        val stored = prefs.savedNotes
        return if ((!info.notesAvailable || info.notes.isBlank()) && stored?.tag == info.latestTag && stored.prerelease == info.prerelease && stored.notes.isNotBlank())
            info.copy(notes = stored.notes, notesAvailable = true, notesCached = true)
        else info
    }
    private fun statusFor(info: UpdateInfo): UpdateStatus = when {
        info.isNewer -> UpdateStatus.AVAILABLE
        // UP_TO_DATE's localized text deliberately says "available sources".
        // Do not assert this channel is behind the installed build on one stale mirror.
        info.mirrorNegativeUnconfirmed -> UpdateStatus.UP_TO_DATE
        AppUpdater.isNewer(info.latestTag, info.currentVersion) -> UpdateStatus.WAITING_FOR_STABLE
        else -> UpdateStatus.UP_TO_DATE
    }

    /** Main-thread phase, plus the latest progress if a transfer is active.
     * Opening/refreshing the dialog uses the same short lock as publishing. */
    private fun withDisplayStage(publish:(UpdateStage)->Unit) {
        val progress=activeProgress
        if(stage is UpdateStage.Downloading&&progress!=null)progress.reveal(publish)
        else publish(stage)
    }

    private fun showOffer(info:UpdateInfo,notes:Boolean) = withDisplayStage { visible ->
        _state.update { it.copy(notice=null,offer=UpdateOffer(info,visible,canDownload(info),showNotes=notes,installerRoute=prefs.installerRoute)) }
    }

    private fun canDownload(info:UpdateInfo):Boolean = !info.metadataConflict && info.isNewer && info.apk?.let {
        UpdateDownloadPolicy.isAllowedStart(it,info.latestTag)
    } == true

    private fun remember(info: UpdateInfo) {
        latest = info
        withDisplayStage { visible ->
            _state.update { it.copy(
                status = statusFor(info),
                latestTag = info.latestTag, stableFallback = info.stableFallback,canDownload=canDownload(info),
                offer = it.offer?.copy(info=info,stage=visible,canInstallInApp=canDownload(info))) }
        }
    }
    private fun maybePrepare(force: Boolean = false) {
        if (_state.value.status == UpdateStatus.CHECKING || !prefs.autoCheck || !prefs.autoDownload || latest?.isNewer != true || latest?.latestTag == prefs.skippedTag ||
            stage != UpdateStage.Offer || _state.value.offer != null) return
        val now = clock()
        if (!force && !UpdateCheckPolicy.due(now, lastPrepareAttempt, UpdateCheckPolicy.RETRY_MS)) return
        if (latest?.apk == null) return
        lastPrepareAttempt = now
        transfer(user = false)
    }
    private fun transfer(user: Boolean) {
        val info = latest?.takeIf { it.isNewer } ?: return
        val asset = info.apk ?: return
        if (!UpdateDownloadPolicy.isAllowedStart(asset, info.latestTag)) return
        if (transfer?.isActive == true || stage == UpdateStage.Installing) return
        automaticTransfer = !user
        val ticket = ++epoch
        setStage(UpdateStage.Preparing)
        transfer = scope.launch {
            cleanup?.join()
            if (ticket != epoch) return@launch
            var file = backend.cached(info.latestTag, asset)
            if (ticket != epoch) return@launch
            if (file == null) {
                // The only retained asset without fresh verification metadata was restored
                // from a prepared private file. If that file disappeared, check again.
                if (info.cachedAssetOnly) {
                    setStage(UpdateStage.Failed(UpdateProblem.DOWNLOAD_FAILED))
                    return@launch
                }
                val initial=UpdateStage.Downloading(0f,total=asset.sizeBytes)
                val progress=ActiveTransferProgress(initial)
                activeProgress=progress
                setStage(initial)
                val speed=TransferMeter(asset.sizeBytes,transferNanos)
                fun publish(sample:TransferMeter.Sample) {
                    // I/O and idle-timer callbacks can arrive out of order.
                    // Keep the latest real bytes even when the offer is hidden,
                    // but never resurrect a cancelled/verified/new transfer.
                    if(ticket!=epoch||activeProgress!==progress)return
                    progress.record(sample) { next ->
                        _state.update { ui ->
                            if(ticket!=epoch||activeProgress!==progress)return@update ui
                            val offer=ui.offer?:return@update ui
                            if(offer.stage !is UpdateStage.Downloading)ui
                            else ui.copy(offer=offer.copy(stage=next))
                        }
                    }
                }
                val idleTicker = launch {
                    while (true) {
                        delay(500)
                        speed.pollIdle()?.let(::publish)
                    }
                }
                val result = try {
                    backend.download(info.latestTag, asset, unmetered = !user) { bytes ->
                        if (bytes == 0L) publish(speed.restart()) else speed.record(bytes)?.let(::publish)
                    }
                } finally {
                    idleTicker.cancel()
                }
                file = (result as? DownloadResult.Ok)?.file
            }
            if (ticket != epoch) return@launch
            if (file == null) {
                setStage(if (user) UpdateStage.Failed(UpdateProblem.DOWNLOAD_FAILED) else UpdateStage.Offer)
                return@launch
            }
            setStage(UpdateStage.Verifying)
            val failure = backend.verify(file, info.latestTag)
            if (ticket != epoch) return@launch
            if (failure != null) {
                clearFiles()
                setStage(UpdateStage.Failed(if (failure == VerifyFailure.WRONG_SIGNER) UpdateProblem.SIGNER_MISMATCH
                    else UpdateProblem.VERIFY_FAILED)); return@launch
            }
            prefs.prepared = PreparedRelease(info.latestTag, asset.sizeBytes, requireNotNull(asset.sha256), info.prerelease)
            if (!user) { setStage(UpdateStage.Ready); return@launch }
            if (!backend.canRequestInstall()) { setStage(UpdateStage.NeedsPermission); return@launch }
            val route = prefs.installerRoute
            if (route != InstallerRoute.SYSTEM_SESSION) {
                val handle = backend.prepareExternal(file, info.latestTag, asset)
                if (ticket != epoch) return@launch
                setStage(if (handle != null) UpdateStage.ExternalReady(handle, route)
                    else UpdateStage.Failed(UpdateProblem.INSTALL_FAILED))
                return@launch
            }
            setStage(UpdateStage.Installing)
            if (!backend.install(file)) setStage(if (!backend.canRequestInstall()) UpdateStage.NeedsPermission
                else UpdateStage.Failed(UpdateProblem.INSTALL_FAILED))
        }
    }
    private fun setStage(value: UpdateStage) {
        if(value !is UpdateStage.Downloading)activeProgress=null
        stage = value
        _state.update { it.copy(ready = value == UpdateStage.Ready,
            channelSwitchEnabled = value != UpdateStage.Installing,
            offer = it.offer?.copy(stage = value)) }
    }
    private fun stopTransfer() {
        val incomplete = transfer?.isActive == true && prefs.prepared == null
        epoch++; transfer?.cancel(); transfer = null; automaticTransfer = false
        if (incomplete) clearFiles()
        setStage(if (prefs.prepared == null) UpdateStage.Offer else UpdateStage.Ready)
    }
    private fun dismiss(skip: Boolean) {
        if (skip) { prefs.skippedTag = latest?.latestTag; stopTransfer(); clearFiles(); setStage(UpdateStage.Offer) }
        else if (stage != UpdateStage.Installing && transfer?.isActive == true) stopTransfer()
        _state.update { it.copy(notice = null, offer = null) }
    }
}

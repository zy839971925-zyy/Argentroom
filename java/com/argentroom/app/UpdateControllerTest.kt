/* Argentroom — direct-update state machine tests, GPL-3.0-only. */
package com.argentroom.app

import com.argentroom.app.update.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class UpdateControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @After fun tearDown() = scope.cancel()
    private val tag = "v1.3.11"
    private val asset = ApkAsset(AppUpdater.apkName(tag), AppUpdater.apkDownloadUrl(tag), 100, "a".repeat(64))
    private val info = UpdateInfo(tag, "1.3.10", "https://github.com/zy839971925-zyy/Argentroom/releases/tag/$tag", true, "Notes", asset)
    private val file = File("private-verified.apk")
    private var now = 1_000_000_000L
    private val prefs = object : UpdatePrefs {
        override var installerRoute = InstallerRoute.SYSTEM_SESSION
        override var channel = ReleaseChannel.STABLE
        override var autoCheck = false; override var autoDownload = false
        override var lastAutoCheckMillis = 0L; override var lastAttemptMillis = 0L
        override var skippedTag: String? = null; override var prepared: PreparedRelease? = null
        override var savedNotes: SavedReleaseNotes? = null
    }
    private inner class Fake : UpdateBackend {
        var enabled = true; var latest: UpdateInfo? = info; var permission = true
        var verifyFail: VerifyFailure? = null; var hasCache = false; var online = true
        var unmeteredOK = true; var installOK = true; var settingsOK = true
        var downloads = 0; var fetches = 0; var installs = 0; var clears = 0; var verifies = 0
        var preparedForExternal = 0
        override suspend fun prepareExternal(apk: File, tag: String, asset: ApkAsset): String { preparedForExternal++; return "verified-handoff" }
        var opened = 0; var settings = 0; val policies = mutableListOf<Boolean>()
        var wait: CompletableDeferred<Unit>? = null; var waitCheck: CompletableDeferred<Unit>? = null
        var waitClear: CompletableDeferred<Unit>? = null
        var oldProgress: ((Long)->Unit)? = null
        var installed = "1.3.10"
        var waitNonCancellableCheck: CompletableDeferred<Unit>? = null
        val channels = mutableListOf<ReleaseChannel>()
        override fun currentVersion() = installed
        override fun canSelfUpdate() = enabled
        override suspend fun fetchLatest(currentVersion: String, channel: ReleaseChannel, manualCheck: () -> Boolean): UpdateInfo? {
            fetches++; channels.add(channel)
            val captured = latest
            waitCheck?.await()
            waitNonCancellableCheck?.let { withContext(NonCancellable) { it.await() } }
            return captured.takeIf { online }
        }
        override suspend fun cached(tag: String, asset: ApkAsset) = file.takeIf { hasCache }
        override suspend fun download(tag: String, asset: ApkAsset, unmetered: Boolean,
            onProgress: (Long)->Unit): DownloadResult {
            policies += unmetered; downloads++; oldProgress = onProgress
            if (!online || (unmetered && !unmeteredOK)) return DownloadResult.Failed
            wait?.await(); onProgress(50); hasCache = true
            return DownloadResult.Ok(file)
        }
        override suspend fun verify(apk: File, tag: String): VerifyFailure? { verifies++; return verifyFail }
        override fun canRequestInstall() = permission
        override fun openInstallSettings(): Boolean { settings++; return settingsOK }
        override suspend fun install(apk: File): Boolean { installs++; return installOK }
        override fun openRelease(info: UpdateInfo) { opened++ }
        override suspend fun clearDownloads() { clears++; waitClear?.await(); hasCache = false }
        override val installEvents = MutableStateFlow<InstallEvent?>(null)
        override fun consumeInstallEvent() { installEvents.value = null }
    }
    private fun create(b: Fake) = UpdateController(scope, b, prefs) { now }
    @Test fun verifiedExternalRouteNeedsExplicitOpenAndCancelDoesNotRestart() {
        val b = Fake(); val c = create(b)
        c.onAction(UpdateAction.SetInstallerRoute(InstallerRoute.ALWAYS_ASK))
        c.onAction(UpdateAction.CheckNow); c.onAction(UpdateAction.DownloadNow)
        assertEquals(UpdateStage.ExternalReady("verified-handoff", InstallerRoute.ALWAYS_ASK), c.state.value.offer!!.stage)
        assertEquals(1, b.verifies); assertEquals(1, b.preparedForExternal); assertEquals(0, b.installs)
        c.onAction(UpdateAction.ExternalOpened); c.onAction(UpdateAction.AutoCheck)
        assertEquals(UpdateStage.Ready, c.state.value.offer!!.stage)
        assertEquals(1, b.preparedForExternal); assertEquals(0, b.installs)
    }
    @Test fun noExternalHandlerAllowsExplicitFallbackWithVerifiedCachedBytes() {
        val b = Fake(); val c = create(b)
        c.onAction(UpdateAction.SetInstallerRoute(InstallerRoute.ANDROID_DEFAULT))
        c.onAction(UpdateAction.CheckNow); c.onAction(UpdateAction.DownloadNow)
        c.onAction(UpdateAction.ExternalUnavailable)
        assertEquals(UpdateStage.Failed(UpdateProblem.NO_INSTALLER), c.state.value.offer!!.stage)
        c.onAction(UpdateAction.SetInstallerRoute(InstallerRoute.SYSTEM_SESSION))
        c.onAction(UpdateAction.Install)
        assertEquals(1,b.downloads); assertEquals(2,b.verifies); assertEquals(1,b.installs)
    }
    @Test fun failedVerificationAndMissingPermissionNeverProduceExternalUri() {
        val b = Fake(); val c = create(b)
        c.onAction(UpdateAction.SetInstallerRoute(InstallerRoute.ALWAYS_ASK))
        c.onAction(UpdateAction.CheckNow); b.permission=false; c.onAction(UpdateAction.DownloadNow)
        assertEquals(UpdateStage.NeedsPermission,c.state.value.offer!!.stage)
        b.verifyFail=VerifyFailure.WRONG_SIGNER; b.permission=true; c.onAction(UpdateAction.Install)
        assertEquals(UpdateStage.Failed(UpdateProblem.SIGNER_MISMATCH), c.state.value.offer!!.stage)
        assertEquals(0,b.preparedForExternal); assertEquals(0,b.installs)
    }
    @Test fun directDownloadIsExplicitWithoutNotesAndRepeatedTapsDoNotRestart() {
        val b=Fake().apply { wait=CompletableDeferred() }
        prefs.autoCheck=true
        val c=create(b)
        c.onAction(UpdateAction.AutoCheck)
        assertTrue(c.state.value.canDownload)
        c.onAction(UpdateAction.DownloadNow)
        assertFalse(c.state.value.offer!!.showNotes)
        assertEquals(1,b.downloads)
        c.onAction(UpdateAction.DownloadNow)
        assertEquals(1,b.downloads)
        b.wait!!.complete(Unit)
        assertEquals(1,b.installs)
        c.onAction(UpdateAction.DownloadNow)
        assertEquals(1,b.downloads)
        assertEquals(1,b.installs)
    }
    @Test fun explicitOptOutNeverContactsGitHubAndManualCheckDoesNotChangeConsent() {
        val b=Fake(); val c=create(b); c.onAction(UpdateAction.AutoCheck)
        assertEquals(0,b.fetches); c.onAction(UpdateAction.CheckNow)
        assertEquals(1,b.fetches); assertEquals(tag,c.state.value.offer!!.info.latestTag)
        assertFalse(c.state.value.offer!!.showNotes)
        c.onAction(UpdateAction.ShowOffer)
        assertTrue(c.state.value.offer!!.showNotes)
        assertFalse(c.state.value.autoCheck); assertFalse(c.state.value.autoDownload)
        assertEquals(0,b.downloads)
    }
    @Test fun checksOncePerColdControllerAndNeverPutsAModalOverTheEditor() {
        val b=Fake(); prefs.autoCheck=true
        val c=create(b); c.onAction(UpdateAction.AutoCheck)
        assertNull(c.state.value.offer); assertEquals(tag,c.state.value.notice)
        c.onAction(UpdateAction.NoticeShown); assertNull(c.state.value.notice)
        repeat(4) { now += 24L*60*60*1000; c.onAction(UpdateAction.AutoCheck) }
        assertEquals(1,b.fetches)
        val next=create(b); next.onAction(UpdateAction.AutoCheck)
        assertEquals(2,b.fetches); assertNull(next.state.value.offer)
    }
    @Test fun skippedTagStaysQuietButManualCheckCanReopenTheRelease() {
        val b=Fake(); val c=create(b); c.onAction(UpdateAction.SetAutoCheck(true))
        c.onAction(UpdateAction.ShowOffer); c.onAction(UpdateAction.SkipVersion)
        val next=create(b); next.onAction(UpdateAction.AutoCheck)
        assertNull(next.state.value.notice); assertNull(next.state.value.offer)
        c.onAction(UpdateAction.SetAutoDownload(true)); assertEquals(0,b.downloads)
        c.onAction(UpdateAction.CheckNow); assertNotNull(c.state.value.offer)
    }
    @Test fun offlineAndPlayChannelsRejectEvenForgedUiActions() {
        val b=Fake().apply { enabled=false }; val c=create(b)
        listOf(UpdateAction.CheckNow,UpdateAction.SetAutoCheck(true),UpdateAction.SetAutoDownload(true),
            UpdateAction.ShowOffer,UpdateAction.DownloadNow,UpdateAction.Install,UpdateAction.OpenInstallSettings).forEach(c::onAction)
        assertEquals(0,b.fetches+b.downloads+b.installs+b.settings); assertFalse(prefs.autoCheck)
    }
    @Test fun networkFailureIsQuietInAutoModeAndCanBeManuallyRetriedWithoutWaiting() {
        val b=Fake().apply{online=false}; val c=create(b); c.onAction(UpdateAction.SetAutoCheck(true))
        assertEquals(UpdateStatus.IDLE,c.state.value.status); assertNull(c.state.value.notice)
        c.onAction(UpdateAction.AutoCheck); assertEquals(1,b.fetches)
        now+=UpdateCheckPolicy.RETRY_MS; c.onAction(UpdateAction.AutoCheck); assertEquals(1,b.fetches)
        c.onAction(UpdateAction.CheckNow); assertEquals(2,b.fetches)
        assertEquals(UpdateStatus.FAILED,c.state.value.status)
        b.online=true; c.onAction(UpdateAction.CheckNow); assertNotNull(c.state.value.offer)
    }
    @Test fun optInDownloadsOnceOnUnmeteredButNeverStartsInstallationOrPermissionUi() {
        val b=Fake(); val c=create(b); c.onAction(UpdateAction.SetAutoCheck(true))
        c.onAction(UpdateAction.SetAutoDownload(true))
        assertEquals(listOf(true),b.policies); assertTrue(c.state.value.ready)
        assertEquals(0,b.installs+b.settings); assertNull(c.state.value.offer)
        c.onAction(UpdateAction.AutoCheck); assertEquals(1,b.downloads)
        c.onAction(UpdateAction.ShowOffer); assertEquals(UpdateStage.Ready,c.state.value.offer!!.stage)
        c.onAction(UpdateAction.Install); assertEquals(1,b.installs); assertEquals(2,b.verifies)
        c.onAction(UpdateAction.Install); assertEquals(1,b.installs)
    }
    @Test fun missingInstallPermissionNoRepeatedPromptAndNoImplicitInstallOnReturn() {
        val b=Fake().apply { permission=false }; val c=create(b)
        c.onAction(UpdateAction.CheckNow); c.onAction(UpdateAction.Install)
        assertEquals(UpdateStage.NeedsPermission,c.state.value.offer!!.stage); assertEquals(0,b.settings+b.installs)
        c.onAction(UpdateAction.OpenInstallSettings); assertEquals(1,b.settings)
        c.onAction(UpdateAction.AutoCheck); assertEquals(UpdateStage.NeedsPermission,c.state.value.offer!!.stage)
        assertEquals(1,b.settings); b.permission=true
        c.onAction(UpdateAction.AutoCheck); assertEquals(UpdateStage.Ready,c.state.value.offer!!.stage)
        assertEquals(0,b.installs); c.onAction(UpdateAction.Install)
        assertEquals(1,b.installs); assertEquals(1,b.downloads)
        b.installEvents.value=InstallEvent.Cancelled; assertEquals(UpdateStage.Ready,c.state.value.offer!!.stage)
    }
    @Test fun rejectsInvalidArchiveBeforeAnyPermissionOrInstallerAndDeletesPrivateCache() {
        for (reason in VerifyFailure.entries) {
            val b=Fake().apply { verifyFail=reason }; val c=create(b); c.onAction(UpdateAction.CheckNow)
            c.onAction(UpdateAction.Install); assertEquals(0,b.installs+b.settings)
            assertNull(prefs.prepared); assertFalse(b.hasCache)
            val f=c.state.value.offer!!.stage as UpdateStage.Failed
            assertEquals(if(reason==VerifyFailure.WRONG_SIGNER) UpdateProblem.SIGNER_MISMATCH else UpdateProblem.VERIFY_FAILED,f.problem)
        }
    }
    @Test fun cacheAfterRestartIsReusableOfflineAndSignatureRecheckedAtInstallBoundary() {
        val b=Fake(); val c=create(b); c.onAction(UpdateAction.SetAutoCheck(true)); c.onAction(UpdateAction.SetAutoDownload(true))
        b.online=false; val anew=create(b); anew.onAction(UpdateAction.AutoCheck)
        assertTrue(anew.state.value.ready); anew.onAction(UpdateAction.ShowOffer); anew.onAction(UpdateAction.Install)
        assertEquals(1,b.installs); assertEquals(1,b.downloads); assertEquals(2,b.verifies)
    }
    @Test fun changedNetworkDoesNotFallBackToMeteredUnlessUserExplicitlyChoosesToDownload() {
        val b=Fake().apply { unmeteredOK=false }; val c=create(b); c.onAction(UpdateAction.SetAutoCheck(true))
        c.onAction(UpdateAction.SetAutoDownload(true)); assertEquals(listOf(true),b.policies)
        assertFalse(c.state.value.ready); assertEquals(0,b.installs)
        c.onAction(UpdateAction.ShowOffer); c.onAction(UpdateAction.Install)
        assertEquals(listOf(true,false),b.policies); assertEquals(1,b.installs)
    }
    @Test fun optOutCancelsAutoTransferAndIgnoresLateProgressNoDuplicateJobs() {
        val b=Fake().apply { wait=CompletableDeferred() }; val c=create(b)
        c.onAction(UpdateAction.SetAutoCheck(true)); c.onAction(UpdateAction.SetAutoDownload(true))
        c.onAction(UpdateAction.AutoCheck); val late=b.oldProgress!!; assertEquals(1,b.downloads)
        c.onAction(UpdateAction.SetAutoCheck(false)); assertFalse(c.state.value.autoDownload)
        b.wait!!.complete(Unit); late(99); assertNull(prefs.prepared); assertEquals(0,b.verifies+b.installs)
    }
    @Test fun openingHiddenAutoDownloadUsesItsLatestBytesWithoutGlobalProgressEmissions() {
        val b=Fake().apply{wait=CompletableDeferred()}
        var nanos=0L
        prefs.autoCheck=true;prefs.autoDownload=true
        val c=UpdateController(scope,b,prefs,transferNanos={nanos}){now}
        c.onAction(UpdateAction.AutoCheck)
        assertEquals(1,b.downloads)
        assertNull(c.state.value.offer)
        val hidden=c.state.value
        nanos=600_000_000L;b.oldProgress!!(60)
        assertSame("background progress does not recompose the entire app",hidden,c.state.value)
        // The transfer is stalled and has no new progress callback. Opening
        // the dialog must nevertheless show what was really written.
        c.onAction(UpdateAction.DownloadNow)
        assertEquals(60L,(c.state.value.offer!!.stage as UpdateStage.Downloading).received)
        assertEquals(1,b.downloads)
        nanos=610_000_000L;b.oldProgress!!(0)
        assertEquals(0L,(c.state.value.offer!!.stage as UpdateStage.Downloading).received)
        nanos=1_110_000_000L;b.oldProgress!!(20)
        assertEquals(20L,(c.state.value.offer!!.stage as UpdateStage.Downloading).received)
        b.wait!!.complete(Unit)
        assertEquals(UpdateStage.Ready,c.state.value.offer!!.stage)
        assertEquals(0,b.installs)
        assertEquals(1,b.verifies)
    }
    @Test fun currentReleaseNotesAreReadableWithoutMakingItInstallable() {
        prefs.autoCheck=true
        val b=Fake().apply { latest = info.copy(latestTag="v1.3.10",isNewer=false,
            releaseUrl=AppUpdater.releasePageUrl("v1.3.10"),apk=null) }
        val c=create(b); c.onAction(UpdateAction.AutoCheck)
        assertEquals(UpdateStatus.UP_TO_DATE,c.state.value.status)
        c.onAction(UpdateAction.ShowOffer); assertEquals("Notes",c.state.value.offer!!.info.notes)
        assertFalse(c.state.value.offer!!.canInstallInApp)
        c.onAction(UpdateAction.Install); assertEquals(0,b.downloads+b.installs)
    }

    @Test fun mirrorConflictRevokesAnAlreadyPreparedSameVersionAndRequiresFreshMetadata() {
        val b=Fake()
        val c=create(b)
        c.onAction(UpdateAction.SetAutoCheck(true)); c.onAction(UpdateAction.SetAutoDownload(true))
        assertTrue(c.state.value.ready); assertNotNull(prefs.prepared)
        b.latest=info.copy(apk=null,completeMetadata=false,metadataConflict=true)
        b.waitClear=CompletableDeferred()
        c.onAction(UpdateAction.CheckNow)
        val offer=c.state.value.offer!!
        assertEquals(UpdateStage.Failed(UpdateProblem.METADATA_CONFLICT),offer.stage)
        assertFalse(offer.canInstallInApp); assertNull(prefs.prepared); assertTrue(b.hasCache)
        // Disk cleanup is genuinely suspended. That cannot keep an old
        // install button or an earlier cached APK authorized.
        c.onAction(UpdateAction.Install); assertEquals(0,b.installs);assertEquals(1,b.downloads)
        b.waitClear!!.complete(Unit); assertFalse(b.hasCache); b.waitClear=null
        b.latest=info
        c.onAction(UpdateAction.CheckNow)
        assertTrue(c.state.value.offer!!.canInstallInApp)
    }

    private fun unconfirmedOlderMirror()=info.copy(latestTag="v1.3.9",isNewer=false,
        releaseUrl=AppUpdater.releasePageUrl("v1.3.9"),apk=null,mirrorNegativeUnconfirmed=true)

    @Test fun unconfirmedMirrorNegativeQuarantinesOldReceiptAndFreshMetadataReverifiesSameCache() {
        val b=Fake();val c=create(b)
        c.onAction(UpdateAction.SetAutoCheck(true));c.onAction(UpdateAction.SetAutoDownload(true))
        assertTrue(c.state.value.ready);assertNotNull(prefs.prepared)
        b.latest=unconfirmedOlderMirror()
        c.onAction(UpdateAction.CheckNow)
        val ui=c.state.value
        assertEquals(UpdateStatus.UP_TO_DATE,ui.status) // text promises only available sources
        assertFalse(ui.ready);assertFalse(ui.canDownload);assertNull(prefs.prepared)
        assertTrue(b.hasCache);assertEquals(0,b.clears)
        c.onAction(UpdateAction.ShowOffer);c.onAction(UpdateAction.Install);c.onAction(UpdateAction.DownloadNow)
        assertEquals(0,b.installs);assertEquals(1,b.verifies)
        // A cold launch with no official source must not restore an executable receipt.
        b.online=false;val restarted=create(b);restarted.onAction(UpdateAction.AutoCheck)
        restarted.onAction(UpdateAction.ShowOffer);restarted.onAction(UpdateAction.Install)
        assertFalse(restarted.state.value.ready);assertEquals(0,b.installs)
        // A later valid positive manifest can re-admit the exact cached asset,
        // after the existing digest and signer verification, without downloading again.
        b.online=true;b.latest=info;restarted.onAction(UpdateAction.CheckNow)
        assertTrue(restarted.state.value.offer!!.canInstallInApp)
        restarted.onAction(UpdateAction.DownloadNow)
        assertEquals(1,b.downloads);assertEquals(2,b.verifies);assertEquals(1,b.installs)
    }
    @Test fun automaticStaleMirrorQuarantinesThenAuthoritativeWithdrawalClearsTheBytes() {
        val b=Fake();val c=create(b)
        c.onAction(UpdateAction.SetAutoCheck(true));c.onAction(UpdateAction.SetAutoDownload(true))
        assertTrue(c.state.value.ready)
        b.latest=unconfirmedOlderMirror()
        val restarted=create(b);restarted.onAction(UpdateAction.AutoCheck)
        assertFalse(restarted.state.value.ready);assertNull(prefs.prepared);assertTrue(b.hasCache)
        b.latest=info.copy(latestTag="v1.3.10",isNewer=false,
            releaseUrl=AppUpdater.releasePageUrl("v1.3.10"),apk=null)
        restarted.onAction(UpdateAction.CheckNow)
        assertFalse(b.hasCache);assertNull(prefs.prepared);assertEquals(1,b.clears)
        b.latest=unconfirmedOlderMirror()
        restarted.onAction(UpdateAction.CheckNow);restarted.onAction(UpdateAction.ShowOffer);restarted.onAction(UpdateAction.Install)
        assertEquals(0,b.installs);assertFalse(restarted.state.value.ready)
    }

    @Test fun partialWebResponseKeepsSameTagCachedNotesAndPreparedVerifiedFile() {
        val b=Fake(); val c=create(b); c.onAction(UpdateAction.SetAutoCheck(true)); c.onAction(UpdateAction.SetAutoDownload(true))
        assertTrue(c.state.value.ready)
        b.latest=info.copy(notes="",apk=null,notesAvailable=false,completeMetadata=false)
        val next=create(b); next.onAction(UpdateAction.AutoCheck); next.onAction(UpdateAction.ShowOffer)
        val offer=next.state.value.offer!!
        assertEquals("Notes",offer.info.notes); assertTrue(offer.info.notesCached)
        assertEquals(UpdateStage.Ready,offer.stage); assertTrue(offer.info.cachedAssetOnly)
        b.hasCache=false; next.onAction(UpdateAction.Install)
        assertEquals(1,b.downloads); assertEquals(0,b.installs)
    }

    @Test fun missingDigestFallsBackToReleasePageWithoutInstalling() {
        val b=Fake().apply { latest=info.copy(apk=null) }; val c=create(b)
        c.onAction(UpdateAction.CheckNow); assertFalse(c.state.value.offer!!.canInstallInApp)
        c.onAction(UpdateAction.Install); assertEquals(0,b.downloads)
        c.onAction(UpdateAction.OpenReleasePage); assertEquals(1,b.opened); assertNull(c.state.value.offer)
    }
    @Test fun disablingACheckBeforeItCompletesSuppressesAStaleOffer() {
        val b=Fake().apply { waitCheck=CompletableDeferred() }; val c=create(b)
        c.onAction(UpdateAction.SetAutoCheck(true)); c.onAction(UpdateAction.CheckNow); assertEquals(1,b.fetches)
        c.onAction(UpdateAction.SetAutoCheck(false)); b.waitCheck!!.complete(Unit)
        assertEquals(UpdateStatus.IDLE,c.state.value.status); assertNull(c.state.value.offer); assertNull(c.state.value.notice)
    }
    @Test fun switchingChannelDoesNotChangeNetworkConsentAndRechecksOnlyWhenAllowed() {
        val b = Fake(); val c = create(b)
        c.onAction(UpdateAction.SetChannel(ReleaseChannel.BETA))
        assertEquals(0,b.fetches); assertFalse(prefs.autoCheck); assertFalse(prefs.autoDownload)
        assertEquals(ReleaseChannel.BETA,c.state.value.channel)
        b.latest=info.copy(prerelease=true)
        c.onAction(UpdateAction.CheckNow)
        assertEquals(listOf(ReleaseChannel.BETA),b.channels)
        assertTrue(c.state.value.offer!!.info.prerelease)
        // Reopening the same channel is idempotent.
        c.onAction(UpdateAction.SetChannel(ReleaseChannel.BETA)); assertEquals(1,b.fetches)
        c.onAction(UpdateAction.SetChannel(ReleaseChannel.STABLE))
        assertNull(c.state.value.offer); assertNull(c.state.value.latestTag)
        assertNull(prefs.savedNotes); assertEquals(1,b.fetches)
        c.onAction(UpdateAction.CheckNow)
        assertEquals(listOf(ReleaseChannel.BETA,ReleaseChannel.STABLE),b.channels)
        assertNull(c.state.value.offer) // even a bad backend must not offer beta to Stable
    }

    @Test fun switchingBackFromNewerBetaNeverOffersDowngradeOrUninstall() {
        prefs.channel=ReleaseChannel.BETA
        val b=Fake().apply {
            installed="1.4.10"
            latest=info.copy(latestTag="v1.4.9",currentVersion=installed,isNewer=false,apk=null)
        }
        val c=create(b)
        c.onAction(UpdateAction.SetChannel(ReleaseChannel.STABLE))
        c.onAction(UpdateAction.CheckNow)
        assertEquals(UpdateStatus.WAITING_FOR_STABLE,c.state.value.status)
        c.onAction(UpdateAction.ShowOffer)
        assertFalse(c.state.value.offer!!.canInstallInApp)
        c.onAction(UpdateAction.Install)
        assertEquals(0,b.installs+b.downloads)
        b.latest=info.copy(latestTag="v1.4.10",currentVersion=b.installed,isNewer=false,apk=null)
        c.onAction(UpdateAction.CheckNow)
        assertEquals(UpdateStatus.UP_TO_DATE,c.state.value.status)
    }

    @Test fun lateBetaMetadataCannotRestoreOfferAfterSwitchingToStable() {
        prefs.channel=ReleaseChannel.BETA; prefs.autoCheck=true
        val wait=CompletableDeferred<Unit>()
        val b=Fake().apply { latest=info.copy(prerelease=true); waitNonCancellableCheck=wait }
        val c=create(b)
        c.onAction(UpdateAction.AutoCheck)
        assertEquals(listOf(ReleaseChannel.BETA),b.channels)
        b.latest=info.copy(prerelease=false)
        b.waitNonCancellableCheck=null
        c.onAction(UpdateAction.SetChannel(ReleaseChannel.STABLE))
        assertNull(c.state.value.offer); assertNull(c.state.value.notice)
        wait.complete(Unit)
        assertEquals(listOf(ReleaseChannel.BETA,ReleaseChannel.STABLE),b.channels)
        c.onAction(UpdateAction.ShowOffer)
        assertFalse(c.state.value.offer!!.info.prerelease)
        assertFalse(prefs.savedNotes!!.prerelease)
    }

    @Test fun switchingWhileBetaDownloadCancelsAndInvalidatesPreparedCache() {
        prefs.channel=ReleaseChannel.BETA; prefs.autoCheck=true; prefs.autoDownload=true
        val b=Fake().apply { latest=info.copy(prerelease=true); wait=CompletableDeferred() }
        val c=create(b)
        c.onAction(UpdateAction.AutoCheck)
        assertEquals(1,b.downloads); val late=b.oldProgress!!
        b.latest=null
        c.onAction(UpdateAction.SetChannel(ReleaseChannel.STABLE))
        b.wait!!.complete(Unit); late(100)
        assertNull(prefs.prepared); assertNull(c.state.value.offer)
        assertFalse(c.state.value.ready); assertFalse(b.hasCache)
        assertTrue(prefs.autoCheck); assertTrue(prefs.autoDownload)
        assertEquals(0,b.installs+b.verifies)
    }

    @Test fun stableRejectsPreparedBetaAfterRestart() {
        prefs.channel=ReleaseChannel.STABLE
        prefs.prepared=PreparedRelease(tag,100,"a".repeat(64),prerelease=true)
        prefs.savedNotes=SavedReleaseNotes(tag,"Beta only",prerelease=true)
        val b=Fake().apply { hasCache=true; online=false }
        val c=create(b); c.onAction(UpdateAction.AutoCheck); c.onAction(UpdateAction.ShowOffer)
        assertNull(prefs.prepared); assertFalse(b.hasCache); assertNull(c.state.value.offer)
        assertEquals(0,b.downloads+b.installs+b.fetches)
    }

    @Test fun betaListFailureCanShowExplicitStableFallback() {
        prefs.channel=ReleaseChannel.BETA
        val b=Fake().apply { latest=info.copy(stableFallback=true) }
        val c=create(b); c.onAction(UpdateAction.CheckNow)
        assertTrue(c.state.value.stableFallback)
        assertFalse(c.state.value.offer!!.info.prerelease)
        assertTrue(c.state.value.offer!!.canInstallInApp)
    }

    @Test fun emptyReleaseBodyKeepsSameTagNotesAndReadingDoesNotRestartTransfer() {
        prefs.savedNotes=SavedReleaseNotes(tag,"Read me offline")
        val b=Fake().apply { latest=info.copy(notes="  "); wait=CompletableDeferred() }
        val c=create(b)
        c.onAction(UpdateAction.CheckNow)
        assertEquals("Read me offline",prefs.savedNotes!!.notes)
        c.onAction(UpdateAction.DownloadNow)
        c.onAction(UpdateAction.ShowOffer)
        val offer=c.state.value.offer!!
        assertTrue(offer.showNotes && offer.info.notesCached)
        assertEquals("Read me offline",offer.info.notes)
        assertTrue(offer.stage is UpdateStage.Downloading)
        assertEquals(1,b.downloads)
        b.wait!!.complete(Unit)
    }
}

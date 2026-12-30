// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.engine.ColorSpace
import androidx.compose.material3.Surface
import org.robolectric.shadows.ShadowSystemClock
import com.argentroom.app.update.*
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** No GitHub release or network/install access. Real response policy, controller
 * and Compose controls, against a virtual successor of the current build. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h680dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CurrentBuildUpdaterUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private var allowSource=false
    private val installed="2.0.1"
    private val next="v2.0.2"
    private val notes="虚拟测试版本的独立详细说明"
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
    private val prefs=object:UpdatePrefs{
        override var installerRoute = InstallerRoute.SYSTEM_SESSION
        override var channel=ReleaseChannel.STABLE
        override var autoCheck=true
        override var autoDownload=false
        override var lastAutoCheckMillis=0L
        override var lastAttemptMillis=0L
        override var skippedTag:String?=null
        override var prepared:PreparedRelease?=null
        override var savedNotes:SavedReleaseNotes?=null
    }
    private inner class Backend:UpdateBackend{
        var downloads=0;var verifies=0;var installs=0
        var simulatedMetadata:UpdateInfo?=null
        val done=CompletableDeferred<Unit>()
        val verification=CompletableDeferred<Unit>()
        var progress:((Long)->Unit)?=null
        private val file=File(RuntimeEnvironment.getApplication().cacheDir,"virtual-update-test.apk")
        override fun currentVersion()=installed
        override fun canSelfUpdate()=true
        override suspend fun fetchLatest(currentVersion:String,channel:ReleaseChannel, manualCheck: () -> Boolean):UpdateInfo?{
            assertEquals(installed,currentVersion)
            assertEquals(ReleaseChannel.STABLE,channel)
            simulatedMetadata?.let{return it}
            val json=JSONObject().put("tag_name",next)
                .put("html_url",com.argentroom.app.settings.Links.RELEASES+"/tag/"+next)
                .put("draft",false).put("prerelease",false).put("body",notes)
                .put("assets",JSONArray().put(JSONObject()
                    .put("name",AppUpdater.apkName(next)).put("browser_download_url",AppUpdater.apkDownloadUrl(next))
                    .put("size",8192).put("state","uploaded").put("digest","sha256:"+"c".repeat(64))))
            val bytes=json.toString().toByteArray(Charsets.UTF_8)
            return AppUpdater.evaluateResponse(currentVersion,200,"application/json",bytes.size.toLong(),
                ByteArrayInputStream(bytes))
        }
        override suspend fun cached(tag:String,asset:ApkAsset)=null
        override suspend fun download(tag:String,asset:ApkAsset,unmetered:Boolean,onProgress:(Long)->Unit):DownloadResult{
            assertEquals(next,tag);assertEquals(8192L,asset.sizeBytes)
            assertEquals(AppUpdater.apkDownloadUrl(next),asset.downloadUrl)
            assertFalse(unmetered);downloads++;progress=onProgress
            done.await();return DownloadResult.Ok(file)
        }
        override suspend fun verify(apk:File,tag:String):VerifyFailure?{
            assertEquals(file,apk);assertEquals(next,tag);verifies++;verification.await();return null
        }
        override fun canRequestInstall()=allowSource
        override suspend fun prepareExternal(apk: File, tag: String, asset: ApkAsset): String =
            "content://com.argentroom.app.officialapk/verified/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/Argentroom.apk"
        override fun openInstallSettings():Boolean=error("not authorized in this fixture")
        override suspend fun install(apk:File):Boolean{installs++;return false}
        override fun openRelease(info:UpdateInfo):Unit=error("no external link in this fixture")
        override suspend fun clearDownloads(){}
        override val installEvents=MutableStateFlow<InstallEvent?>(null)
        override fun consumeInstallEvent(){installEvents.value=null}
    }
    @After fun cleanup(){scope.cancel()}
    private fun start(manual:Boolean,settings:Boolean=false):Pair<Backend,UpdateController>{
        val b=Backend();val c=UpdateController(scope,b,prefs){1_000_000L}
        c.onAction(if(manual)UpdateAction.CheckNow else UpdateAction.AutoCheck)
        compose.setContent{
            val ui by c.state.collectAsState()
            SpektraTheme(dark=true,dynamicColor=false){
                if(settings)Surface {
                    SettingsScreen(state=SettingsUiState(theme=ThemeMode.SYSTEM,dynamicColor=false,
                        fullScreenEditing=true,outputColorSpace=ColorSpace.SRGB,previewMaxSize=640,
                        previewAuto=true,draftMaxPx=256,draftAuto=true,
                        autoEdges=AutoPreviewEdges(PreviewTier.BASELINE,previewEdge=640,draftEdge=256),
                        defaultFilm="",defaultPrint="",exportFormat=ExportFormat.JPEG,exportQuality=90,
                        keepGps=false,exportBorder=FilmBorder.NONE),onAction={},filmGroups=emptyList(),printGroups=emptyList(),
                        onShowOnboarding={},onReviewAccess={},onOpenDiagnostics={},onOpenAbout={},onOpenHowTo={},
                        updateUi=ui,onUpdateAction=c::onAction,hasCamera=true)
                } else ui.notice?.let{UpdateLibraryNotice(it,c::onAction,Modifier)}
                ui.offer?.let{UpdateDialog(it,c::onAction)}
            }
        }
        return b to c
    }
    private fun control(id:Int)=compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(id))
    private fun onePanel(){
        compose.onAllNodes(isDialog()).assertCountEquals(1)
        compose.onAllNodesWithTag("update-stage-panel",useUnmergedTree=true).assertCountEquals(1)
    }
    @Test fun staleOlderMirrorShowsOnlyAvailableSourceResultAndNoInstallAction() {
        val (b,c)=start(false,settings=true)
        val res=RuntimeEnvironment.getApplication().resources
        compose.onNodeWithTag("ar_settings_direct_update").assertExists()
        compose.runOnIdle {
            b.simulatedMetadata=UpdateInfo("v2.0.0",installed,AppUpdater.releasePageUrl("v2.0.0"),false,
                notes="较早版本的缓存日志",mirrorNegativeUnconfirmed=true)
        }
        control(R.string.screen_settings_check_updates).performScrollTo().performClick()
        val noNew=res.getString(R.string.screen_settings_up_to_date,installed)
        compose.onNodeWithText(noNew).assertIsDisplayed()
        compose.onNodeWithTag("ar_settings_direct_update").assertDoesNotExist()
        control(R.string.github_update_wait_for_newer).assertDoesNotExist()
        control(R.string.screen_settings_update_view).performScrollTo().performClick()
        compose.onNode(hasText(noNew) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        control(R.string.github_update_install).assertDoesNotExist()
        control(R.string.update_now).assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(c.state.value.offer!!.canInstallInApp)
            assertEquals(0,b.downloads+b.installs+b.verifies)
        }
    }
    @Test fun settingsSelectInstallerThenDirectUpdateEndsInExplicitChooserButton() {
        allowSource=true
        val (b,c)=start(false,settings=true)
        control(R.string.updater_installer).performScrollTo().performClick()
        control(R.string.updater_always_ask).performScrollTo().performClick()
        compose.onNodeWithTag("ar_settings_direct_update").performScrollTo().performClick()
        compose.runOnIdle { b.done.complete(Unit); b.verification.complete(Unit) }
        control(R.string.updater_pick).assertIsDisplayed()
        onePanel()
        compose.runOnIdle {
            assertTrue(c.state.value.offer!!.stage is UpdateStage.ExternalReady)
            assertEquals(1,b.downloads); assertEquals(1,b.verifies); assertEquals(0,b.installs)
        }
        // The fake device has no APK handler. No automatic fallback / second download.
        control(R.string.updater_pick).performClick()
        compose.runOnIdle {
            assertEquals(UpdateStage.Failed(UpdateProblem.NO_INSTALLER),c.state.value.offer!!.stage)
            assertEquals(0,b.installs)
        }
    }
    @Test fun noticeOfVirtualSuccessorDownloadsImmediatelyWithoutReadingNotes(){
        val (b,c)=start(false)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.onNodeWithText(notes).assertDoesNotExist()
        control(R.string.update_now).assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals(1,b.downloads);assertTrue(c.state.value.offer!!.stage is UpdateStage.Downloading)
            assertFalse(c.state.value.offer!!.showNotes);assertEquals(next,c.state.value.offer!!.info.latestTag)
        }
        onePanel();compose.onNodeWithText(notes).assertDoesNotExist()
    }
    @Test fun settingsCardOfVirtualSuccessorStartsActualTransferDirectly(){
        val (b,c)=start(false,settings=true)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.onNodeWithTag("ar_settings_release_notes").assertExists()
        compose.onNodeWithTag("ar_settings_direct_update").performScrollTo().assertIsDisplayed().performClick()
        onePanel();compose.onNodeWithText(notes).assertDoesNotExist()
        compose.runOnIdle{
            assertEquals(1,b.downloads)
            assertFalse(c.state.value.offer!!.showNotes)
            assertEquals(next,c.state.value.offer!!.info.latestTag)
        }
    }
    @Test fun optionalDetailsAndRealDownloadShareOneDialogThroughProgressAndVerification(){
        val (b,c)=start(true)
        onePanel();compose.onNodeWithText(notes).assertDoesNotExist()
        control(R.string.screen_settings_update_view).performScrollTo().performClick()
        compose.onNodeWithText(notes).assertExists();onePanel()
        compose.onNodeWithTag("update-installer-options").performScrollTo().performClick()
        control(R.string.updater_installer_info).performScrollTo().assertIsDisplayed()
        control(R.string.update_now).assertIsDisplayed().performClick()
        // The picker was left open deliberately. The transfer now takes its place at
        // the top without having to scroll past notes or disabled installation options.
        compose.onNodeWithTag("update-installer-options").assertDoesNotExist()
        compose.onNodeWithTag("update-stage-panel",useUnmergedTree=true).assertIsDisplayed()
        compose.runOnIdle{assertEquals(1,b.downloads);assertTrue(c.state.value.offer!!.showNotes)}
        val progressBounds=compose.onNodeWithTag("update-stage-panel",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        for(value in listOf(2048L,4096L,6144L)){
            // The transfer meter uses the JVM monotonic clock when the
            // platform has not instrumented System.nanoTime (host runtime).
            // Keep this real interval outside the UI thread.
            Thread.sleep(560L)
            compose.runOnIdle{
                // The real TransferMeter intentionally publishes at most every 500ms.
                // Move the test platform's monotonic clock, not the product's policy.
                ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(600))
                b.progress!!(value)
            }
            onePanel();compose.onNodeWithText(notes).assertExists()
            assertEquals(progressBounds,compose.onNodeWithTag("update-stage-panel",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot)
            compose.runOnIdle{assertEquals(value,(c.state.value.offer!!.stage as UpdateStage.Downloading).received)}
        }
        compose.runOnIdle{b.done.complete(Unit)}
        onePanel();compose.runOnIdle{assertEquals(UpdateStage.Verifying,c.state.value.offer!!.stage);assertEquals(1,b.verifies)}
        compose.runOnIdle{b.verification.complete(Unit)}
        onePanel();control(R.string.github_update_allow_source_note).assertExists()
        compose.runOnIdle{assertEquals(0,b.installs);assertEquals(1,b.downloads)}
    }
    @Test fun duplicateDirectAndDialogTapsDoNotRestartOrOpenAnotherPanel(){
        val (b,c)=start(true)
        control(R.string.update_now).performClick()
        control(R.string.update_now).assertIsNotEnabled()
        compose.runOnIdle{
            repeat(3){c.onAction(UpdateAction.DownloadNow);c.onAction(UpdateAction.Install)}
            assertEquals(1,b.downloads);assertEquals(0,b.verifies+b.installs)
        }
        onePanel();compose.onNodeWithText(notes).assertDoesNotExist()
        compose.runOnIdle{
            b.done.complete(Unit);b.verification.complete(Unit)
            assertEquals(1,b.downloads);assertEquals(1,b.verifies);assertEquals(0,b.installs)
        }
        onePanel()
    }

    @Test fun bundledHistoryIncludesCurrentAndOlderReleaseWithoutANetworkRequest() {
        val app=RuntimeEnvironment.getApplication()
        for (tag in listOf("v2.0.3","v2.0.1","v1.4.7")) {
            val content=AppUpdater.bundledNotes(app,tag)
            assertTrue(content?.contains("Argentroom")==true)
        }
        assertNull(AppUpdater.bundledNotes(app,"../v2.0.1"))
    }
}

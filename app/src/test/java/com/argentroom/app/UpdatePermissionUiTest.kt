/* The real Compose offer plus state controller; only GitHub/Android installation are fakes. GPLv3. */
package com.argentroom.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.CompositionLocalProvider
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.app.update.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w360dp-h680dp-port-mdpi")
class UpdatePermissionUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun directTransferKeepsOneStagePanelAcrossActualComposeUpdates() {
        val app=RuntimeEnvironment.getApplication()
        val tag="v2.0.1"
        val asset=ApkAsset(AppUpdater.apkName(tag),AppUpdater.apkDownloadUrl(tag),1024,"c".repeat(64))
        val info=UpdateInfo(tag,"2.0.0",com.argentroom.app.settings.Links.RELEASES+"/tag/"+tag,true,"唯一详细更新说明",asset)
        val current=mutableStateOf(UpdateOffer(info,UpdateStage.Offer,true,showNotes=false))
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                UpdateDialog(current.value,{ action->
                    if(action==UpdateAction.ShowOffer)current.value=current.value.copy(showNotes=true)
                })
            }
        }
        compose.onNodeWithText("唯一详细更新说明").assertDoesNotExist()
        val details=compose.onNodeWithText(app.getString(R.string.screen_settings_update_view))
        details.assertIsDisplayed().assertHasClickAction()
        updateProof("update-compact-offer")
        for ((index,stage) in listOf(UpdateStage.Offer,UpdateStage.Preparing,UpdateStage.Downloading(.21f,210,1024),
            UpdateStage.Downloading(.8f,819,1024),UpdateStage.Verifying,UpdateStage.Ready).withIndex()) {
            compose.runOnIdle { current.value=current.value.copy(stage=stage) }
            compose.onAllNodesWithTag("update-stage-panel",useUnmergedTree=true).assertCountEquals(1)
            compose.onNodeWithText("唯一详细更新说明").assertDoesNotExist()
            if (stage is UpdateStage.Downloading) {
                compose.onNodeWithTag("update-stage-panel",useUnmergedTree=true).assertIsDisplayed()
                compose.onNodeWithTag("update-installer-options").assertDoesNotExist()
            }
            if(index==2||index==3||index==4)updateProof("update-transfer-stage-$index")
        }
        compose.onNodeWithText(app.getString(R.string.github_update_install)).assertExists()
        details.performScrollTo().performClick()
        compose.onNodeWithText("唯一详细更新说明").assertExists()
        compose.onAllNodesWithTag("update-stage-panel",useUnmergedTree=true).assertCountEquals(1)
        updateProof("update-optional-notes")
    }
    private fun updateProof(name:String){
        if(System.getenv("ARGENTROOM_STUDIO_PROOFS")!="1")return
        val dir=File("build/reports/studio").apply{mkdirs()}
        dir.resolve("$name.png").outputStream().use{
            check(compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                .compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
        }
    }

    @Test
    @Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeTypeCompactTransferKeepsInstallReachableAndOneStagePanel(){
        // A separate Android Dialog window uses the host Configuration.
        // Changing a Compose LocalDensity in the parent alone is not a device-size proof.
        RuntimeEnvironment.setFontScale(2f)
        val app=RuntimeEnvironment.getApplication()
        assertEquals(2f, app.resources.configuration.fontScale, 0f)
        val tag="v2.0.1"
        val asset=ApkAsset(AppUpdater.apkName(tag),AppUpdater.apkDownloadUrl(tag),1024,"c".repeat(64))
        val info=UpdateInfo(tag,"2.0.0",com.argentroom.app.settings.Links.RELEASES+"/tag/"+tag,true,"版本说明",asset)
        val stage=mutableStateOf<UpdateStage>(UpdateStage.Downloading(.58f,594,1024,512))
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(com.argentroom.app.silverphase.LocalSpReduceMotion provides true){
                    UpdateDialog(UpdateOffer(info,stage.value,true,showNotes=false),{})
                }
            }
        }
        compose.onAllNodesWithTag("update-stage-panel",useUnmergedTree=true).assertCountEquals(1)
        compose.onNodeWithText(app.getString(R.string.update_downloading,58)).assertIsDisplayed()
        updateProof("update-transfer-large")
        // The last byte of a 64 MiB file rounds to 1f. Never show 100% before it arrives.
        compose.runOnIdle{stage.value=UpdateStage.Downloading(1f,67_108_863L,67_108_864L,512)}
        compose.onNodeWithText(app.getString(R.string.update_downloading,99)).assertIsDisplayed()
        compose.runOnIdle{stage.value=UpdateStage.Ready}
        compose.onAllNodesWithTag("update-stage-panel",useUnmergedTree=true).assertCountEquals(1)
        compose.onNodeWithText(app.getString(R.string.github_update_install)).assertIsDisplayed().assertHasClickAction()
        updateProof("update-ready-large")
    }

    @Test fun realOfferKeepsDeniedInstallOptionalThenReusesVerifiedFileOnAnExplicitTap() {
        val app=RuntimeEnvironment.getApplication()
        val prefFile=app.getSharedPreferences(SharedUpdatePrefs.FILE,0)
        prefFile.edit().clear().putBoolean("auto_check",true).commit() // unrelated legacy bit must not opt in
        val prefs=SharedUpdatePrefs.create(app)
        prefs.installerRoute = InstallerRoute.SYSTEM_SESSION // This regression exercises the built-in session specifically.
        assertTrue(prefs.autoCheck); assertFalse(prefs.autoDownload)
        assertEquals(ReleaseChannel.STABLE,prefs.channel) // backward-compatible default
        prefs.autoCheck=false // explicit choice survives restart rather than being overwritten by the new default
        assertFalse(SharedUpdatePrefs.create(app).autoCheck)
        val tag="v1.3.11"
        val asset=ApkAsset(AppUpdater.apkName(tag),AppUpdater.apkDownloadUrl(tag),1024,"c".repeat(64))
        val info=UpdateInfo(tag,"1.3.10",com.argentroom.app.settings.Links.RELEASES+"/tag/"+tag,true,"## 测试说明",asset)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val backend=object:UpdateBackend {
            var permission=false; var downloads=0; var grants=0; var installs=0; var pages=0
            val file=File(app.cacheDir,"test.apk")
            override fun currentVersion()="1.3.10"
            override fun canSelfUpdate()=true
            override suspend fun fetchLatest(currentVersion:String, channel:ReleaseChannel, manualCheck: () -> Boolean)=info
            override suspend fun cached(tag:String,asset:ApkAsset)=file.takeIf { downloads>0 }
            override suspend fun download(tag:String,asset:ApkAsset,unmetered:Boolean,onProgress:(Long)->Unit):DownloadResult {
                downloads++; return DownloadResult.Ok(file)
            }
            override suspend fun verify(apk:File,tag:String):VerifyFailure?=null
            override fun canRequestInstall()=permission
            override fun openInstallSettings():Boolean { grants++;return true }
            override suspend fun install(apk:File):Boolean { installs++;return true }
            override fun openRelease(info:UpdateInfo){pages++}
            override suspend fun clearDownloads(){}
            override val installEvents=MutableStateFlow<InstallEvent?>(null)
            override fun consumeInstallEvent(){installEvents.value=null}
        }
        try {
            val c=UpdateController(scope,backend,prefs)
            c.onAction(UpdateAction.CheckNow)
            compose.setContent {
                val ui by c.state.collectAsState()
                SpektraTheme(dark=false,dynamicColor=false) { ui.offer?.let { UpdateDialog(it,c::onAction) } }
            }
            fun click(id:Int)=compose.onNodeWithText(app.getString(id)).performClick()
            click(R.string.update_now)
            compose.onNodeWithText(app.getString(R.string.github_update_allow_source_note)).assertExists()
            compose.onNodeWithText(app.getString(R.string.update_open_release_page)).assertExists()
            assertEquals(0,backend.installs+backend.grants)
            click(R.string.github_update_source_settings); assertEquals(1,backend.grants)
            compose.runOnIdle { c.onAction(UpdateAction.AutoCheck) } // declined; no repeated OS settings/open
            click(R.string.update_later)
            compose.runOnIdle { c.onAction(UpdateAction.ShowOffer); backend.permission=true; c.onAction(UpdateAction.AutoCheck) }
            click(R.string.github_update_install)
            compose.onNodeWithText(app.getString(R.string.update_installing)).assertExists()
            assertEquals(1,backend.installs);assertEquals(1,backend.downloads)
            val restored=SharedUpdatePrefs.create(app)
            assertEquals(PreparedRelease(tag,1024,"c".repeat(64)),restored.prepared)
            assertFalse(restored.autoCheck)
        } finally { scope.cancel(); prefFile.edit().clear().commit() }
    }
    @Test fun channelMigrationClearsOldRecordsAndKeepsNetworkConsent() {
        val app=RuntimeEnvironment.getApplication()
        val raw=app.getSharedPreferences(SharedUpdatePrefs.FILE,0)
        raw.edit().clear().putString("github_verified_asset_v2","v1.4.6|100|${"a".repeat(64)}").commit()
        try {
            val prefs=SharedUpdatePrefs.create(app)
            assertEquals(ReleaseChannel.STABLE,prefs.channel)
            assertEquals(PreparedRelease("v1.4.6",100,"a".repeat(64)),prefs.prepared)
            prefs.autoCheck=false
            prefs.channel=ReleaseChannel.BETA
            assertNull(prefs.prepared)
            prefs.prepared=PreparedRelease("v1.4.7",100,"a".repeat(64),true)
            prefs.savedNotes=SavedReleaseNotes("v1.4.7","beta",true)
            val restored=SharedUpdatePrefs.create(app)
            assertEquals(ReleaseChannel.BETA,restored.channel)
            assertFalse(restored.autoCheck);assertFalse(restored.autoDownload)
            assertTrue(restored.prepared!!.prerelease);assertTrue(restored.savedNotes!!.prerelease)
            restored.channel=ReleaseChannel.STABLE
            assertNull(restored.prepared);assertNull(restored.savedNotes)
            assertFalse(restored.autoCheck)
        } finally { raw.edit().clear().commit() }
    }
}

/* The real Compose offer plus state controller; only GitHub/Android installation are fakes. GPLv3. */
package com.argentroom.app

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

    @Test fun realOfferKeepsDeniedInstallOptionalThenReusesVerifiedFileOnAnExplicitTap() {
        val app=RuntimeEnvironment.getApplication()
        val prefFile=app.getSharedPreferences(SharedUpdatePrefs.FILE,0)
        prefFile.edit().clear().putBoolean("auto_check",true).commit() // unrelated legacy bit must not opt in
        val prefs=SharedUpdatePrefs.create(app)
        assertTrue(prefs.autoCheck); assertFalse(prefs.autoDownload)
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
            override suspend fun fetchLatest(currentVersion:String)=info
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
}

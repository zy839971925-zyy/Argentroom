// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h640dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraPrintDeskUiTest {
    @get:Rule(order=0) val activity=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private lateinit var gallery:DeskFixtureGallery
    private lateinit var original:CameraOriginalEntry
    private lateinit var rowA:Uri
    private lateinit var rowB:Uri
    private fun fixture(){
        bindCameraTestProviders(app);gallery=DeskFixtureGallery(app).also{it.install()}
        original=deskOriginal(app)
        rowB=deskRegister(app,gallery,original,deskFixtureImage(app,"warm",false,false,true),"fujifilm_velvia_100",.5f,cameraCapture=true)
        rowA=deskRegister(app,gallery,original,deskFixtureImage(app,"cool",true,true,false),"kodak_portra_400",-.5f)
    }
    private fun shot(name:String){
        if(System.getenv("ARGENTROOM_PRINT_DESK_PROOFS")!="1")return
        val bitmap=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File("build/reports/print-desk").also{it.mkdirs()}.resolve(name).outputStream().use{
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
    private fun waitVerified(){
        val tagA=compose.onNodeWithTag("camera.print.desk.status.A",useUnmergedTree=true)
        val tagB=compose.onNodeWithTag("camera.print.desk.status.B",useUnmergedTree=true)
        val verified=app.getString(R.string.camera_print_desk_verified)
        compose.waitUntil(15_000){runCatching{tagA.assertTextEquals(verified);tagB.assertTextEquals(verified);true}.getOrDefault(false)}
    }
    @Test fun actualArchiveEntryTwoVerifiedPrintsSwapAndContinueCurrentOriginalAtDoubleText(){
        fixture()
        RuntimeEnvironment.setFontScale(2f)
        var opened:Uri?=null
        var position:CameraArchiveBrowsePosition?=null
        compose.setContent{
            var archive by remember{mutableStateOf(true)}
            SpektraTheme(dark=true,dynamicColor=false){CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                Box(Modifier.fillMaxSize()){
                    if(archive)CameraOriginalArchiveDialog(onClose={archive=false},onOpenInEditor={error("expected source roll")},
                        onOpenRollWithPosition={uri,visible,p->assertTrue(visible.any{it.uri==uri});opened=uri;position=p;archive=false})
                }
            }}
        }
        val list=compose.onNodeWithTag("camera.archive.list")
        val row=hasTestTag("camera.archive.print.desk."+original.name)
        compose.waitUntil(10_000){runCatching{list.performScrollToNode(row);true}.getOrDefault(false)}
        compose.onNodeWithTag("camera.archive.print.desk."+original.name).assertHasClickAction().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_print_desk_title)).assertIsDisplayed()
        val deskList=compose.onNodeWithTag("camera.print.desk.scroll")
        deskList.performScrollToNode(hasTestTag("camera.print.desk.pane.A"))
        waitVerified()
        compose.onNodeWithTag("camera.print.desk.pane.A",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithTag("camera.print.desk.pane.B",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithTag("camera.print.desk.bitmap.A",useUnmergedTree=true).assertExists()
        compose.onNodeWithTag("camera.print.desk.bitmap.B",useUnmergedTree=true).assertExists()
        shot("real-paired-2x.png")
        deskList.performScrollToNode(hasTestTag("camera.print.desk.pick.a.1"))
        compose.onNodeWithTag("camera.print.desk.pick.a.1").performClick().assertIsSelected()
        compose.onNodeWithTag("camera.print.desk.pick.b.0").assertIsSelected()
        deskList.performScrollToNode(hasTestTag("camera.print.desk.pane.A"))
        waitVerified()
        compose.onNodeWithTag("camera.print.desk.continue").assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitUntil(10_000){opened!=null}
        assertEquals(original.uri,opened);assertEquals(original.uri.toString(),position?.openedUri)
    }
    @Test
    @Config(qualifiers="zh-rCN-w620dp-h320dp-land-mdpi")
    fun shortLandscapeBackAndRefreshNeverExposeDeletedPrintOrLoseNavigation(){
        fixture()
        RuntimeEnvironment.setFontScale(2f)
        var visible by mutableStateOf(true)
        var continued=false
        val key=checkNotNull(com.argentroom.app.look.Recipes.keyFor(original.uri))
        val working=com.argentroom.app.look.Presets.toJsonString(com.argentroom.app.look.ParamsState().apply{exposureCompensationEv=1.25f})
        assertTrue(com.argentroom.app.look.Recipes.saveJson(app,key,working,original.name))
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                if(visible)CameraPrintVersionDeskDialog(original,onClose={visible=false},onContinue={continued=true;visible=false})
            }}
        }
        val deskList=compose.onNodeWithTag("camera.print.desk.scroll")
        compose.onNodeWithTag("camera.print.desk.back").assertIsDisplayed()
        compose.waitUntil(10_000){runCatching{deskList.performScrollToNode(hasTestTag("camera.print.desk.pane.A"));true}.getOrDefault(false)}
        waitVerified()
        shot("real-landscape-2x.png")
        gallery.rows.remove(rowA)
        deskList.performScrollToNode(hasTestTag("camera.print.desk.refresh"))
        compose.onNodeWithTag("camera.print.desk.refresh").performClick()
        compose.waitUntil(10_000){runCatching{deskList.performScrollToNode(hasTestTag("camera.print.desk.pane.A"));true}.getOrDefault(false)}
        val expected=app.getString(R.string.camera_print_desk_unavailable)
        compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("camera.print.desk.status.A",useUnmergedTree=true).assertTextEquals(expected);true}.getOrDefault(false)}
        compose.onNodeWithTag("camera.print.desk.bitmap.A",useUnmergedTree=true).assertDoesNotExist()
        compose.onNodeWithTag("camera.print.desk.status.B",useUnmergedTree=true).assertTextEquals(app.getString(R.string.camera_print_desk_verified))
        compose.onNodeWithTag("camera.print.desk.bitmap.B",useUnmergedTree=true).assertExists()
        compose.onNodeWithTag("camera.print.desk.back").assertIsDisplayed().performClick()
        compose.runOnIdle{assertFalse(visible);visible=true}
        compose.waitUntil(10_000){runCatching{deskList.performScrollToNode(hasTestTag("camera.print.desk.pane.A"));true}.getOrDefault(false)}
        compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("camera.print.desk.status.A",useUnmergedTree=true).assertTextEquals(app.getString(R.string.camera_print_desk_verified));true}.getOrDefault(false)}
        // Only the surviving row auto-selects. The missing registration is
        // explicitly unavailable and cannot replace another preview.
        compose.onNodeWithTag("camera.print.desk.bitmap.B",useUnmergedTree=true).assertDoesNotExist()
        deskList.performScrollToNode(hasTestTag("camera.print.desk.pick.a.0"))
        compose.onNodeWithTag("camera.print.desk.pick.a.0").assertIsNotEnabled()
        compose.onNodeWithTag("camera.print.desk.pick.b.0").assertIsNotEnabled()
        compose.onNodeWithTag("camera.print.desk.continue").assertIsDisplayed().performClick()
        compose.waitUntil(10_000){continued}
        assertEquals(working,com.argentroom.app.look.Recipes.peek(app,key)!!.params.toString(2))
    }
}

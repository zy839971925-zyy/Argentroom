// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real Compose lens selection with illustrative public records, not OEM HAL proof. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-port-mdpi")
class CameraPublicLensMenuUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private fun lens(id:String,mm:Int,focal:Float,raw:Boolean?)=CameraHardwareLens(
        "camera:0/physical:$id","0",id,false,mm,focal,
        if(raw==true)listOf(Size(4080,3072))else emptyList(),listOf(Size(4080,3072)),null,
        reportsRawCapability=raw,rawStreamMapReadable=raw!=null,focalChoicesMm=listOf(focal))
    private fun label(id:Int,vararg args:Any)=RuntimeEnvironment.getApplication().getString(id,*args)
    @Test fun telephotoAndNonRawChildrenReachableAtLargeText(){
        val wide=lens("2",14,2f,false)
        val main=lens("3",23,6f,true)
        val tele=lens("8",75,11f,true)
        val lenses=publicCameraLensChoices(listOf(wide,main,tele))
        var chosen by mutableStateOf<CameraHardwareLens?>(null)
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,2f)){
                SpektraTheme(dark=true,dynamicColor=false){
                    CameraLensDial(lenses,chosen,true){chosen=it}
                }
            }
        }
        val description=label(R.string.camera_lenses)+" · "
        compose.onNodeWithContentDescription(description+label(R.string.studio_auto)).performClick()
        val teleItem=compose.onNodeWithText(label(R.string.camera_lens_mm,75,"8"))
        teleItem.assertExists()
        if(!teleItem.isDisplayed())teleItem.performScrollTo()
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val image=compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
            val dir=java.io.File("build/reports/desk-proofs").also{it.mkdirs()}
            java.io.File(dir,"public-physical-lenses-large-text.png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
        }
        teleItem.performClick()
        compose.runOnIdle{assertEquals(tele,chosen)}
        compose.onNodeWithContentDescription(description+"75 mm").performClick()
        val wideItem=compose.onNodeWithText(label(R.string.camera_lens_mm,14,"2"))
        wideItem.assertExists()
        if(!wideItem.isDisplayed())wideItem.performScrollTo()
        compose.onNodeWithText(label(R.string.camera_lens_no_raw)).assertExists()
        wideItem.performClick()
        compose.runOnIdle{assertEquals(wide,chosen)}
        // Selection never pretends this module is RAW-capable.
        compose.onNodeWithContentDescription(description+"14 mm").assertExists()
    }

    @Test fun requestedAndObservedAreSeparateAndActualResultUpdatesWithoutReselecting(){
        val m=lens("7",75,11f,true)
        var reading by mutableStateOf(FinderOpticLabel(FinderOpticProof.NOT_CONFIRMED))
        compose.setContent { SpektraTheme(dark=true,dynamicColor=false){
            CameraLensDial(listOf(m),m,true,finder=reading){}
        }}
        compose.onNodeWithText(label(R.string.camera_optic_not_confirmed)).assertExists()
        compose.runOnIdle{reading=FinderOpticLabel(FinderOpticProof.CONFIRMED,"7",75,11f)}
        compose.onNodeWithText(label(R.string.camera_optic_live,"#7 · ≈75 mm")).assertExists()
    }
    @Test fun lensSetupIsNonmodalAndOnlyAConfirmedShutterCanExpose() {
        val gate=ManualOpticFormatConsent();val shots=mutableListOf<CameraSaveChoice>()
        compose.setContent { SpektraTheme(dark=true,dynamicColor=false) {
            if(gate.open)ManualOpticFormatDialog({gate.chooseJpeg()?.let{shots+=it}},gate::dismiss)
        } }
        compose.onNodeWithText(label(R.string.camera_manual_format_title)).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(!gate.open)
            assertEquals(null, gate.chooseJpeg())
            assertTrue(!gate.beforeShutter(CameraSaveChoice.ALBUM))
            // A second hardware key or accessibility click cannot replace the pending choice.
            assertTrue(!gate.beforeShutter(CameraSaveChoice.APP_ONLY))
        }
        compose.onNodeWithText(label(R.string.camera_manual_format_raw)).performClick()
        compose.runOnIdle{assertTrue(!gate.open);assertTrue(shots.isEmpty())
            assertTrue(!gate.beforeShutter(CameraSaveChoice.APP_ONLY))}
        compose.onNodeWithText(label(R.string.camera_manual_format_jpeg)).performClick()
        compose.runOnIdle{assertEquals(listOf(CameraSaveChoice.APP_ONLY),shots);assertEquals(null,gate.chooseJpeg())
            assertTrue(gate.beforeShutter(CameraSaveChoice.APP_ONLY))}
        val next=ManualOpticFormatConsent(); assertTrue(!next.open)
        assertEquals(null,next.chooseJpeg()) // Selecting JPEG before pressing the shutter never triggers a capture.
    }

    @Test fun unityShortcutNeverPinsAutoButManualTeleStillCanChooseMain() {
        val main = lens("M",23,6f,true)
        val tele = lens("T",69,18f,true)
        val anchors = listOf(OpticAnchor(1f,main),OpticAnchor(3f,tele))
        var pinned by mutableStateOf<CameraHardwareLens?>(null)
        val commands = mutableListOf<Float>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CameraZoomRing(1f,8f,2f,true,0f,true,{},physicalAnchors=anchors,
                    pinned=pinned,onSelectOptic={pinned=it},onZoom={commands+=it})
            }
        }
        compose.onNodeWithContentDescription("1×").performClick()
        compose.runOnIdle { assertNull(pinned); assertEquals(listOf(1f),commands); pinned=tele }
        compose.onNodeWithContentDescription("1×").performClick()
        compose.runOnIdle { assertEquals(main,pinned); assertEquals(listOf(1f),commands) }
    }

    @Test fun physicalShortcutsRequestExactModuleAndDoNotDigitalZoomToTele(){
        val main=lens("M",23,6f,true).copy(sensorDiagonalMm=9.0)
        val near=lens("T",69,12f,false).copy(sensorDiagonalMm=6.0)
        val far=lens("P",99,17.2f,true).copy(sensorDiagonalMm=6.0)
        val anchors=opticalAnchors(main,listOf(main,near,far))
        var chosen by mutableStateOf<CameraHardwareLens?>(null)
        val commands=mutableListOf<Float>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,2f)){
                SpektraTheme(dark=true,dynamicColor=false) {
                    CameraZoomRing(1f,8f,1f,true,0f,true,{},physicalAnchors=anchors,
                        pinned=chosen,onSelectOptic={chosen=it},onZoom={commands+=it})
                }
            }
        }
        compose.onNodeWithContentDescription("4.3×").performClick()
        compose.runOnIdle{assertEquals(far,chosen);assertTrue(commands.isEmpty())}
        compose.onNodeWithContentDescription("4.3×").performClick()
        compose.runOnIdle{assertEquals(listOf(1f),commands)}
        compose.onNodeWithContentDescription("3×").performClick()
        compose.runOnIdle{assertEquals(near,chosen)}
        compose.onNodeWithContentDescription("2×").assertDoesNotExist()
        compose.onNodeWithContentDescription("5×").assertDoesNotExist()
    }
}

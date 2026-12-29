// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
class NativeOpticUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private fun module(id:String,mm:Int,raw:Boolean)=NativeOpticModule(id,listOf(
        NativeOpticRoute("0",id,listOf(5f),mm,90,if(raw)listOf(Size(4096,3072))else emptyList(),
            listOf(Size(4096,3072)),listOf(Size(640,480)),listOf(0,1,1,2))))
    private fun str(id:Int,vararg values:Any)=RuntimeEnvironment.getApplication().getString(id,*values)
    @Test fun failedOpticOffersSystemCameraWithoutStartingAnExposure(){
        var screen by mutableIntStateOf(0)
        var exposures=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                when(screen){
                    0->OpticRecoveryDialog(native={screen=2},system={screen=1},dismiss={screen=3})
                    1->SystemCameraReturn(close={screen=3},open={_,_->exposures++})
                    else->Unit
                }
            }
        }
        compose.onNodeWithText(str(R.string.camera_system_title)).assertIsDisplayed().performClick()
        compose.onNodeWithText(str(R.string.camera_system_import)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.camera_system_launch)).assertIsDisplayed()
        compose.onNodeWithText(str(android.R.string.cancel)).performClick()
        compose.runOnIdle { assertEquals(3,screen);assertEquals(0,exposures) }
    }
    @Test fun separatePhysicalOpticsAndFormatAtLargeTextNeverTriggerAShot(){
        val wide=module("1",18,false);val tele=module("2",75,true)
        var selected by mutableStateOf<NativeOpticModule?>(null)
        var format by mutableStateOf(NativeOpticFormat.RAW)
        var picker by mutableStateOf(false)
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,2f)){
                SpektraTheme(dark=true,dynamicColor=false){
                    NativeOpticSelector(selected,format,true,"ready",chooseLens={picker=true},chooseFormat={format=it})
                    if(picker)NativeOpticPicker(listOf(wide,tele),selected?.sensor,format,{picker=false}){
                        selected=it;picker=false
                    }
                }
            }
        }
        compose.onNodeWithText(str(R.string.camera_native_optics_choose)).performClick()
        val entry=compose.onNodeWithText(str(R.string.camera_lens_mm,75,"2"))
        entry.assertExists()
        if(!entry.isDisplayed())entry.performScrollTo()
        entry.performClick()
        compose.runOnIdle{assertEquals(tele,selected);assertEquals(NativeOpticFormat.RAW,format)}
        compose.onNodeWithText(str(R.string.camera_lens_mm,75,"2")).performClick()
        val other=compose.onNodeWithText(str(R.string.camera_lens_mm,18,"1"))
        if(!other.isDisplayed())other.performScrollTo()
        other.performClick()
        compose.runOnIdle{assertEquals(wide,selected);assertEquals(NativeOpticFormat.RAW,format)}
        compose.onNodeWithText("JPEG").performClick()
        compose.runOnIdle{assertEquals(NativeOpticFormat.JPEG,format);assertEquals(wide,selected)}
    }

    @Test fun choosingNativeInsteadOfJpegCancelsArmedShutterWithoutAnotherExposure(){
        val consent=ManualOpticFormatConsent()
        var jpegShots=0
        var nativeConnections=0
        assertFalse(consent.beforeShutter(CameraSaveChoice.ALBUM))
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                if(consent.open)ManualOpticFormatDialog(
                    onJpeg={if(consent.chooseJpeg()!=null)jpegShots++},
                    onKeepRaw=consent::dismiss,
                    onNative={consent.dismiss();nativeConnections++})
            }
        }
        compose.onNodeWithText(str(R.string.camera_native_optics_try_raw)).performClick()
        compose.runOnIdle{
            assertEquals(1,nativeConnections);assertEquals(0,jpegShots)
            assertFalse(consent.open);assertFalse(consent.accepted)
            assertNull(consent.chooseJpeg())
        }
    }
}

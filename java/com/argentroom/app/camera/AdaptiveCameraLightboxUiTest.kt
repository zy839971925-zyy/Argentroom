// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.R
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
@Config(sdk=[35],qualifiers="de-w600dp-h320dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveCameraLightboxUiTest{
 @get:Rule(order=0)val host=ComposeHostActivityRule()
 @get:Rule(order=1)val compose=createComposeRule()
 @Test fun largeTextLandscapeKeepsARecognizablePhotoAndAllReviewActions(){
    RuntimeEnvironment.setFontScale(2f)
    val app=RuntimeEnvironment.getApplication()
    val negative=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
    val print=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
    val report=CameraCaptureReport(
        CameraShutterEvidence(CapturePlanRoute.CROP,true,false,2f,2f,23,23,6.4f,null),
        CaptureActualInput.DNG,CaptureFallback.NONE,CameraPixelLimit.MP12,2f,
        CaptureSourceHeader(null,6.75f,24),null,
        CaptureDecodedGeometry(CaptureExtent(4080,3060),CaptureExtent(2040,1530)),
        CaptureRenderGeometry(CaptureExtent(2040,1530),CaptureExtent(2040,1530),CaptureExtent(2040,1530)),
        CaptureExtent(2040,1530))
    val shot=SpCameraShot(1,Uri.parse("content://fixture/source.dng"),"source.dng","Fujifilm Velvia 100",
        SpShotPhase.DONE,negative.asImageBitmap(),print.asImageBitmap(),null,captureReport=report)
    var opened=0
    var shown by mutableStateOf(true)
    var width by mutableStateOf(600.dp)
    compose.setContent{
        SpektraTheme(dark=true,dynamicColor=false){
            CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                Box(Modifier.size(width,320.dp)){
                    if(shown)CameraLightbox(shot,true,onClose={},onEditOriginal={opened++})
                }
            }
        }
    }
    compose.waitForIdle()
    val bmp=compose.onRoot().captureToImage().asAndroidBitmap()
    if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
        val folder=File("build/reports/desk-proofs").apply{mkdirs()}
        folder.resolve("camera-lightbox-landscape-2x.png").outputStream()
            .use{assertTrue(bmp.compress(Bitmap.CompressFormat.PNG,100,it))}
    }
    fun text(id:Int)=compose.onNodeWithText(app.getString(id))
    val picture=compose.onNodeWithContentDescription(app.getString(R.string.camera_drive_print_thumb))
    println("actual fitted photo bounds="+picture.fetchSemanticsNode().boundsInRoot)
    picture.assertIsDisplayed().assertHeightIsAtLeast(100.dp)
    text(R.string.camera_drive_camera_thumb).assertIsDisplayed().performClick().assertIsSelected()
    compose.onNodeWithContentDescription(app.getString(R.string.camera_drive_camera_thumb)).assertIsDisplayed().assertHeightIsAtLeast(100.dp)
    // The selection lives in the same review when actual window bounds
    // cross the adaptive breakpoint, independently of physical orientation.
    compose.runOnIdle{width=410.dp}
    text(R.string.camera_drive_camera_thumb).assertIsSelected()
    compose.runOnIdle{width=600.dp}
    text(R.string.camera_drive_camera_thumb).assertIsDisplayed().assertIsSelected()
    compose.onNodeWithContentDescription(app.getString(R.string.camera_drive_camera_thumb))
        .assertIsDisplayed().assertHeightIsAtLeast(100.dp)
    text(R.string.capture_evidence_title).performScrollTo().assertIsDisplayed().performClick()
    compose.onNode(isDialog()).assertIsDisplayed()
    text(R.string.spcam_back).performClick()
    compose.onNode(isDialog()).assertDoesNotExist()
    text(R.string.camera_drive_camera_thumb).assertIsSelected()
    text(R.string.camera_proof_edit).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    compose.runOnIdle{assertEquals(1,opened);shown=false}
    compose.waitForIdle()
    negative.recycle();print.recycle()
 }
}

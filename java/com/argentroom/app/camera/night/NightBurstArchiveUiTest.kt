// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.camera.*
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.engine.ColorSpace
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h680dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NightBurstArchiveUiTest{
    @get:Rule(order=0)val host=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    @Test fun actualGroupViewKeepsPartialOriginalsAndNeverOffersFalselyFusedFrame(){
        val vault=NightBurstVault{directory->java.nio.channels.FileChannel.open(directory.toPath(),java.nio.file.StandardOpenOption.READ).use{it.force(true)}}
        val app=RuntimeEnvironment.getApplication()
        bindCameraTestProviders(app)
        val plan=NightBurstPlan(3,256,256,null,4.25f,1,"0")
        val capture=SpCameraStorage.newCapture(app)
        val settings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.CLASSIC,ColorSpace.SRGB,95,
            FrameSpec(FilmBorder.STRIP_135),false,true,false,rawFraming=CameraRawFraming(1f,listOf(256 to 256),4.25f,true,1),
            shutterEvidence=CameraShutterEvidence(CapturePlanRoute.NIGHT_BURST_RAW,true,false,1f,1f,23,23,4.25f,null))
        capture.recordShutter(SpCameraCaptureFiles.Request("fujifilm_velvia_100","BALANCED",0f,true,appOnly=true,shotSettings=settings,dedicatedRawOnly=true))
        val group=vault.create(app,plan,capture);group.begin()
        val original=ByteArray((plan.pixels*2+36).toInt()){(it*27).toByte()}
        val sha=MessageDigest.getInstance("SHA-256").digest(original).joinToString(""){"%02x".format(it.toInt() and 255)}
        val file=group.frame(0);file.writeBytes(original);group.retain(NightBurstRetained(0,file,sha,original.size.toLong()))
        var opened:Uri?=null
        try{
            RuntimeEnvironment.setFontScale(2f)
            compose.setContent{
                SpektraTheme(dark=true,dynamicColor=false){
                    CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                        NightBurstArchiveDialog(onClose={},onOpenEditor={opened=it},vault=vault)
                    }
                }
            }
            val inspect=app.getString(R.string.camera_night_archive_inspect)
            compose.waitUntil(10000){compose.onAllNodesWithText(inspect).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(inspect).performScrollTo().performClick()
            val count=app.getString(R.string.camera_night_archive_verified,1,3)
            compose.waitUntil(10000){compose.onAllNodesWithText(count).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(count).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_night_archive_no_merge)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_night_archive_merged)).assertDoesNotExist()
            compose.onNodeWithText(app.getString(R.string.camera_night_archive_frame,1)).performScrollTo().assertIsDisplayed()
            if(System.getenv("ARGENTROOM_STUDIO_PROOFS")=="1"){
                val bitmap=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                File("build/reports/studio").apply{mkdirs()}.resolve("camera-night-original-group-large.png")
                    .outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
            }
            compose.onNodeWithText(app.getString(R.string.camera_proof_edit)).performScrollTo().assertIsDisplayed().performClick()
            compose.waitUntil(10000){opened!=null}
            val uri=opened!!
            assertArrayEquals(original,app.contentResolver.openInputStream(uri)!!.use{it.readBytes()})
            assertEquals(CapturePlanRoute.NIGHT_RAW_FRAME,SpCameraStorage.retainedShutter(app,uri)!!.shotSettings!!.shutterEvidence!!.plan)
            assertArrayEquals(original,file.readBytes())
        }finally{
            opened?.let{uri->
                val copy=SpCameraCaptureFiles(SpCameraStorage.directory(app),uri.lastPathSegment!!.substringBeforeLast('.'))
                copy.original(true).delete();copy.discard();copy.discardUncapturedShutter()
            }
            group.directory.deleteRecursively();capture.discard();capture.discardUncapturedShutter()
        }
    }
    @Test fun actualReviewControlsSwitchSameRegionAndOpenExactReferenceIdentity(){
        val app=RuntimeEnvironment.getApplication()
        val crop=com.argentroom.app.render.CropBox(40,60,960,720)
        val detail=com.argentroom.app.render.CropBox(264,164,512,512)
        fun frame(color:Int):NightBurstSourceProof.Frame{
            // UI ownership/selection test, not a mocked sensor quality claim.
            val overview=Bitmap.createBitmap(960,720,Bitmap.Config.ARGB_8888).apply{eraseColor(color)}
            val center=Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888).apply{eraseColor(color)}
            return NightBurstSourceProof.Frame(overview,center,crop,4032,3020,detail)
        }
        val reference=frame(0xff503B29.toInt());val merged=frame(0xff5A412A.toInt())
        val pair=NightBurstSourceProof.Pair(0,reference,merged,AutoCloseable{})
        val selection=java.util.concurrent.atomic.AtomicInteger(-2)
        val vault=NightBurstVault{}
        try{
            RuntimeEnvironment.setFontScale(2f)
            compose.setContent{
                SpektraTheme(dark=true,dynamicColor=false){
                    CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                        NightSourceProofDialog(java.util.UUID.fromString("00000000-0000-4000-8000-000000000001"),
                            onClose={},vault=vault,onEdit={selection.set(it?:-1)},testLoad={pair})
                    }
                }
            }
            compose.waitUntil(10000){compose.onAllNodesWithTag("night.proof.merged").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("night.proof.merged").performScrollTo().assertIsSelected()
            compose.onNodeWithTag("night.proof.reference").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("night.proof.list").performScrollToNode(hasTestTag("night.proof.overview"))
            compose.onNodeWithTag("night.proof.overview").assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("night.proof.list").performScrollToNode(hasTestTag("night.proof.image"))
            compose.onNodeWithTag("night.proof.image").assertIsDisplayed()
                .assertContentDescriptionEquals(app.getString(R.string.camera_night_compare_reference))
            if(System.getenv("ARGENTROOM_STUDIO_PROOFS")=="1"){
                val bitmap=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                File("build/reports/studio").apply{mkdirs()}.resolve("camera-night-real-pair-controls-large.png")
                    .outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
            }
            compose.onNodeWithTag("night.proof.list").performScrollToNode(hasTestTag("night.proof.edit"))
            compose.onNodeWithTag("night.proof.edit").assertIsDisplayed().performClick()
            assertEquals(0,selection.get())
            compose.onNodeWithTag("night.proof.list").performScrollToNode(hasTestTag("night.proof.merged"))
            compose.onNodeWithTag("night.proof.merged").assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("night.proof.list").performScrollToNode(hasTestTag("night.proof.edit"))
            compose.onNodeWithTag("night.proof.edit").assertIsDisplayed().performClick()
            assertEquals(-1,selection.get())
        }finally{ /* Actual dialog disposal releases the owned pair. */ }
    }

}

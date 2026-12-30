// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.exifinterface.media.ExifInterface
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
class CameraArchiveContactUiTest{
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    @Test fun realArchiveSearchShowsSourceThumbnailAndPassesOnlyTheVisibleRollAtLargeText(){checkSearch(2f)}
    @Test fun normalTextRealArchiveSearchAndContactCard(){checkSearch(1f)}
    @Test fun realNativeDecodedRawContactIsClearlyLabeledAndStillOpensTheOriginal(){
        val raw=System.getenv("ARGENTROOM_CONTACT_DNG")
        val f32=System.getenv("ARGENTROOM_CONTACT_F32")
        org.junit.Assume.assumeTrue("native-decoded licensed RAW fixture not requested",raw!=null&&f32!=null)
        bindCameraTestProviders(app)
        val fixture=archiveProofFixture(app,1_744_100_000_000L,useReal=true)
        assertTrue(CameraPrintLedger(app).seal(fixture.receipt,fixture.uri))
        val w=759;val h=1012
        val data=java.nio.ByteBuffer.allocateDirect(w*h*12).order(java.nio.ByteOrder.nativeOrder())
        File(checkNotNull(f32)).inputStream().channel.use{channel->while(data.hasRemaining())check(channel.read(data)>0)}
        data.rewind()
        val linear=com.argentroom.engine.LinearImage(data,w,h)
        val contact=try{com.argentroom.app.render.sampledDisplayRegionBitmap(linear,
            com.argentroom.app.render.CropBox(0,0,w,h),1440)}finally{linear.close()}
        try{
            assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,
                ExistingArchiveContact(fixture.uri,contact.asImageBitmap(),ArchiveContactKind.RAW_PROOF)))
            var chosen:Uri?=null
            compose.setContent{
                var open by remember{mutableStateOf(true)}
                SpektraTheme(dark=true,dynamicColor=false){
                    Box(Modifier.fillMaxSize()){
                        if(open)CameraOriginalArchiveDialog(onClose={open=false},onOpenInEditor={uri->chosen=uri;open=false})
                    }
                }
            }
            val list=compose.onNodeWithTag("camera.archive.list")
            val provenance=hasText(app.getString(R.string.camera_archive_linear_proof))
            compose.waitUntil(10_000){
                runCatching{list.performScrollToNode(provenance);true}.getOrDefault(false)
            }
            compose.onNode(provenance).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_archive_companion_proof)).assertDoesNotExist()
            if(System.getenv("ARGENTROOM_CONTACT_PROOFS")=="1"){
                val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                File("build/reports/original-archive").also{it.mkdirs()}.resolve("real-raw-contact.png").outputStream().use{
                    assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
                }
            }
            val edit=hasText(app.getString(R.string.camera_proof_edit))
            list.performScrollToNode(edit)
            compose.onNode(edit).performClick()
            compose.runOnIdle{assertEquals(fixture.uri,chosen)}
        }finally{contact.recycle()}
    }
    @Test fun retainedRawWithoutAnEmbeddedPreviewShowsOnlyTheBoundCameraContactLabel(){
        bindCameraTestProviders(app)
        val fixture=archiveProofFixture(app,1_744_000_000_000L,useReal=true)
        assertTrue(CameraPrintLedger(app).seal(fixture.receipt,fixture.uri))
        val contact=Bitmap.createBitmap(384,288,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
        try{
            assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,
                ExistingArchiveContact(fixture.uri,contact.asImageBitmap(),ArchiveContactKind.SAME_SHUTTER_JPEG)))
            var chosen:Uri?=null
            compose.setContent{
                var open by remember{mutableStateOf(true)}
                SpektraTheme(dark=true,dynamicColor=false){
                    Box(Modifier.fillMaxSize()){
                        if(open)CameraOriginalArchiveDialog(onClose={open=false},onOpenInEditor={uri->chosen=uri;open=false})
                    }
                }
            }
            val list=compose.onNodeWithTag("camera.archive.list")
            val provenance=hasText(app.getString(R.string.camera_archive_companion_proof))
            compose.waitUntil(10_000){
                runCatching{list.performScrollToNode(provenance);true}.getOrDefault(false)
            }
            compose.onNode(provenance).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_archive_raw_preview)).assertDoesNotExist()
            val edit=hasText(app.getString(R.string.camera_proof_edit))
            list.performScrollToNode(edit)
            compose.onNode(edit).performClick()
            compose.runOnIdle{assertEquals(fixture.uri,chosen)}
        }finally{contact.recycle()}
    }
    private fun checkSearch(fontScale:Float){
        RuntimeEnvironment.setFontScale(fontScale)
        bindCameraTestProviders(app)
        val older=SpCameraStorage.newCapture(app,1_700_000_000_000L)
        archiveJpegFixture(app,older,ExifInterface.ORIENTATION_NORMAL)
        val newer=SpCameraStorage.newCapture(app,1_740_000_000_000L)
        val jpg=archiveJpegFixture(app,newer,ExifInterface.ORIENTATION_ROTATE_90)
        newer.dng.writeBytes(byteArrayOf(1,2,3));checkNotNull(newer.retainCompleted(true))
        val expected=CameraOriginalArchive.list(app).originals.single{it.name==jpg.name}
        var chosen:Uri?=null;var roll:List<CameraOriginalEntry>?=null
        compose.setContent{
            var open by remember{mutableStateOf(true)}
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,fontScale),LocalSpReduceMotion provides true){
                    Box(Modifier.fillMaxSize()){
                        if(open)CameraOriginalArchiveDialog(onClose={open=false},onOpenInEditor={error("not a roll edit")},
                            onOpenRoll={uri,entries->chosen=uri;roll=entries;open=false})
                    }
                }
            }
        }
        val list=compose.onNodeWithTag("camera.archive.list")
        // Backup information remains accessible without crowding every
        // contact card. The important uninstall warning stays visible.
        val about=hasTestTag("camera.archive.about")
        list.performScrollToNode(about)
        compose.onNode(about).assertIsDisplayed().performClick()
        val detail=hasText(app.getString(R.string.camera_archive_privacy))
        list.performScrollToNode(detail)
        compose.onNode(detail).assertIsDisplayed()
        list.performScrollToNode(about)
        compose.onNode(about).performClick()
        val query=hasTestTag("camera.archive.query")
        compose.waitUntil(10_000){
            runCatching{list.performScrollToNode(query);true}.getOrDefault(false)
        }
        compose.onNode(query).assertIsDisplayed().performTextReplacement(expected.shutter.take(10).replace(':','-')+" jpg")
        val thumbnail=hasText(app.getString(R.string.camera_archive_jpeg_preview))
        val name=hasText(expected.name)
        list.performScrollToNode(name)
        compose.waitUntil(10_000){
            runCatching{list.performScrollToNode(thumbnail);true}.getOrDefault(false)
        }
        compose.onNode(thumbnail).assertIsDisplayed()
        if(System.getenv("ARGENTROOM_ARCHIVE_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/original-archive").also{it.mkdirs()}.resolve(if(fontScale>1f)"large-text-contact.png" else "normal-text-contact.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        val edit=hasText(app.getString(R.string.camera_proof_edit))
        list.performScrollToNode(edit)
        compose.onNode(edit).assertIsDisplayed().assertHasClickAction().performClick()
        compose.runOnIdle{assertEquals(expected.uri,chosen);assertEquals(listOf(expected),roll)}
        compose.onNode(isDialog()).assertDoesNotExist()
    }
}

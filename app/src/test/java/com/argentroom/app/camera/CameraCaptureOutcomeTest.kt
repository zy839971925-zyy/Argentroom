// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.net.Uri
import com.argentroom.app.R
import com.argentroom.app.library.readPhotoInfo
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.render.MemoryBudgetDeniedException
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.MemoryBudgetStage
import com.argentroom.libraw.DecodeStatus
import com.argentroom.libraw.RawDecodeException
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraCaptureOutcomeTest{
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun providers()=bindCameraTestProviders(app)
    private val choice=CameraShutterEvidence(CapturePlanRoute.MAX_NATIVE,true,false,3.4f,3.4f,23,23,6.4f,
        CaptureExtent(8192,6144))
    private fun request(evidence:CameraShutterEvidence?=choice)=SpCameraCaptureFiles.Request(
        "fujifilm_velvia_100","CENTER_WEIGHTED",0f,true,appOnly=true,
        shotSettings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.CLASSIC,
          ColorSpace.SRGB,95,FrameSpec.NONE,false,true,true,shutterEvidence=evidence,
          pixelLimit=CameraPixelLimit.MAX))
    private fun jpg(file:File,color:Int){
        val b=Bitmap.createBitmap(48,32,Bitmap.Config.ARGB_8888)
        try{b.eraseColor(color);file.outputStream().use{assertTrue(b.compress(Bitmap.CompressFormat.JPEG,95,it))}}
        finally{b.recycle()}
    }
    private fun fixture():File{
        val path=System.getenv("ARGENTROOM_STRICT_RAW_FIXTURE")
        if(System.getenv("ARGENTROOM_STRICT_RAW_PROOF")!="1")org.junit.Assume.assumeTrue("CC0 real DNG",path!=null)
        return File(requireNotNull(path)).also{
            assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",shaGeometry(it))
        }
    }
    @Test fun actualRetainedPairHasOnlyItsOwnRequestAndFileKindAfterReopen(){
        val source=fixture()
        val capture=SpCameraStorage.newCapture(app,1726789051000)
        val old=SpCameraStorage.newCapture(app,1726789051000)
        try{
            capture.recordShutter(request())
            source.copyTo(capture.dng)
            jpg(capture.jpeg,0xff736435.toInt())
            val rawHash=shaGeometry(capture.dng);val jpgHash=shaGeometry(capture.jpeg)
            assertNull(CameraRequestedCapture.read(app,SpCameraStorage.uriFor(app,capture.dng)))
            val raw=checkNotNull(capture.retainCompleted(true));val jpeg=checkNotNull(capture.retainCompleted(false))
            val rawUri=SpCameraStorage.uriFor(app,raw);val jpegUri=SpCameraStorage.uriFor(app,jpeg)
            val expected=CameraRequestedCapture(choice,CameraPixelLimit.MAX,CaptureActualInput.DNG)
            assertEquals(expected,CameraRequestedCapture.read(app,rawUri))
            assertEquals(expected.copy(archivedFileKind=CaptureActualInput.JPEG),CameraRequestedCapture.read(app,jpegUri))
            // Actual photo information reads the durable record, not a
            // process-local result; no public print receipt has been made.
            val info=readPhotoInfo(app,rawUri,null,null,null)
            assertEquals(expected,info.captureRequest);assertNull(info.captureReport)
            assertNull(readPhotoInfo(app,rawUri,null,null,null){false}.captureRequest)
            old.recordShutter(request(null));jpg(old.jpeg,0xffa02040.toInt())
            val oldUri=SpCameraStorage.uriFor(app,checkNotNull(old.retainCompleted(false)))
            assertNull(CameraRequestedCapture.read(app,oldUri))
            assertNull(CameraRequestedCapture.read(app,Uri.parse("content://external/photos/1")))
            assertEquals(rawHash,shaGeometry(raw));assertEquals(jpgHash,shaGeometry(jpeg))
            assertEquals(rawHash,shaGeometry(source))
        }finally{
            for(c in listOf(capture,old)){c.original(true).delete();c.original(false).delete();c.discard()}
        }
    }
    @Test fun occupiedRetainedNameCannotClaimTheNewShutterRequest(){
        val capture=SpCameraStorage.newCapture(app,1726789052000)
        try{
            capture.recordShutter(request())
            jpg(capture.original(false),0xff778899.toInt())
            jpg(capture.jpeg,0xffae1205.toInt())
            val old=shaGeometry(capture.original(false));val current=shaGeometry(capture.jpeg)
            assertNotEquals(old,current)
            assertNull(CameraRequestedCapture.read(app,SpCameraStorage.uriFor(app,capture.original(false))))
            assertEquals(old,shaGeometry(capture.original(false)));assertEquals(current,shaGeometry(capture.jpeg))
        }finally{capture.original(false).delete();capture.discard()}
    }
    @Test fun typedRejectionsAreDistinctFromSuccessfulLegacyJpegFallbackAndOldShot(){
        val reasons=listOf(
            CameraRawFramingMismatch() to CaptureRawRejection.GEOMETRY,
            OutOfMemoryError("test") to CaptureRawRejection.MEMORY,
            MemoryBudgetDeniedException(320L,MemoryBudgetStage.DECODE) to CaptureRawRejection.MEMORY,
            RawDecodeException("test",DecodeStatus.NO_MEMORY.code,0) to CaptureRawRejection.MEMORY,
            RawDecodeException("test",DecodeStatus.UNPACK.code,0) to CaptureRawRejection.DECODE,
            java.io.IOException("test") to CaptureRawRejection.DECODE)
        val shot=SpCameraShot(1L,Uri.parse("content://camera/one.dng"),"one.dng","Velvia",
            SpShotPhase.FAILED,null,null,null,failed=true,retainOnlyRaw=true)
        for((error,reason) in reasons){
            assertEquals(reason,CaptureRawRejection.from(error))
            assertNotEquals(CaptureFallback.NONE,reason.legacyFallback)
            val actual=shot.copy(rawRejection=reason)
            assertEquals(reason.retainedLabel(),actual.reviewStatus())
            assertEquals(reason.retainedLabel(),actual.retainedReviewMessage(true))
            assertEquals(reason.retainedLabel(),RollNotices(emptyList()).read(listOf(actual)))
            assertEquals(R.string.camera_drive_temp_unavailable,actual.retainedReviewMessage(false))
            assertNull(actual.captureReport)
            assertEquals(R.string.camera_proof_no_preview,actual.copy(phase=SpShotPhase.DONE,failed=false).reviewStatus())
        }
        assertEquals(R.string.camera_proof_raw_retained,shot.reviewStatus())
        assertEquals(R.string.camera_raw_companion_kept,shot.copy(rawUnavailable=true,
            rawRejection=CaptureRawRejection.MEMORY).retainedReviewMessage(true))
        assertEquals(R.string.studio_camera_original_failed,shot.copy(phase=SpShotPhase.RETAIN_FAILED,
            rawRejection=CaptureRawRejection.GEOMETRY).retainedReviewMessage(true))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import com.argentroom.app.camera.CameraShotSettings
import com.argentroom.app.camera.CameraShutterEvidence
import com.argentroom.app.camera.CapturePlanRoute
import com.argentroom.app.camera.SpCameraCaptureFiles
import com.argentroom.app.camera.SpCameraCaptureResult.Input
import com.argentroom.app.camera.SpCameraCaptureResult.SavedImage
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FreshPairArchiveTest {
    private val request=SpCameraCaptureFiles.Request("fujifilm_velvia_100","CENTER_WEIGHTED",0f,true,
        appOnly=true,shotSettings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.CLASSIC,
            ColorSpace.SRGB,97,FrameSpec(FilmBorder.STRIP_135),false,true,false,shutterEvidence=CameraShutterEvidence(
                CapturePlanRoute.FRESH_CAMERA_X,true,false,1f,1f,23,23,6.81f,null)))
    private fun withDir(body:(File)->Unit){
        val dir=Files.createTempDirectory("fresh-existing-archive").toFile().canonicalFile
        try{body(dir)}finally{dir.deleteRecursively()}
    }
    private fun rawSource():File{
        val path=System.getenv("ARGENTROOM_FRESH_PAIR_DNG")
        org.junit.Assume.assumeTrue("fixed actual DNG fixture not supplied",path!=null)
        return File(requireNotNull(path)).also{assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",FreshPairStage.digest(it,it.length()))}
    }
    @Test fun actualAdmittedInterruptedRawRecoversWithoutPublicationOrRecipeLoss()=withDir{dir->
        val stem="Argentroom_20261228_102030_000"
        val files=SpCameraCaptureFiles(dir,stem);files.prepare();files.recordShutter(request)
        assertNotNull(FreshPairRecovery.forAdmittedCapture(files))
        val actual=rawSource();val stage=FreshPairStage(files.dng,FreshPairStage.Kind.RAW)
        val complete=FreshDngStageWriter.write(requireNotNull(files.dng.parentFile),reserve={stage.begin()}){out->actual.inputStream().use{it.copyTo(out)}} as FreshDngStage.Complete
        val proof=FreshPairStage.Proof(123,4032,3024,1,complete.bytes,complete.sha256)
        stage.sealFromWriter(complete.file,proof) // process interruption before target link
        assertFalse(files.dng.exists());assertNull(files.readQueued())
        assertEquals(1,FreshPairRecovery.discover(dir).size)
        val recovered=SpCameraCaptureFiles(dir,stem)
        assertEquals(mapOf(FreshPairStage.Kind.RAW to proof),FreshPairRecovery.recoverAdmitted(recovered))
        val original=recovered.retainAvailablePrivate(preferRaw=true)
        assertEquals(recovered.original(true),original)
        assertEquals(proof.sha256,FreshPairStage.digest(original!!,proof.bytes))
        assertEquals(request,recovered.readShutter());assertNull(recovered.readQueued());assertNull(recovered.readInterrupted())
        val uri=android.net.Uri.parse("content://com.argentroom.app.camera/captures/"+original!!.name)
        val attempt=com.argentroom.app.camera.CameraReviewAttempt(1L,stem,uri)
        val editor=com.argentroom.app.camera.resolveCameraEditorTarget(attempt,emptyList(),android.net.Uri.parse("content://unrelated/old.jpg"))!!
        assertEquals(uri,editor.original);assertTrue(editor.shot==null)
        assertTrue(FreshPairRecovery.discover(dir).isEmpty());assertEquals(proof.sha256,FreshPairStage.digest(actual,actual.length()))
        println("ACTUAL_ARCHIVE recovered ${proof.bytes} bytes original ${proof.sha256}, appOnly and shutter recipe retained without print")
    }
    @Test fun validWriterReceiptWithoutExactRawShutterAdmissionCannotBeClaimed()=withDir{dir->
        val files=SpCameraCaptureFiles(dir,"Argentroom_20261228_102030_001");files.prepare()
        val stage=FreshPairStage(files.dng,FreshPairStage.Kind.RAW);val actual=rawSource()
        val complete=FreshDngStageWriter.write(requireNotNull(files.dng.parentFile),reserve={stage.begin()}){out->actual.inputStream().use{it.copyTo(out)}} as FreshDngStage.Complete
        stage.sealFromWriter(complete.file,FreshPairStage.Proof(22,4032,3024,1,complete.bytes,complete.sha256))
        assertNull(FreshPairRecovery.forAdmittedCapture(files));assertTrue(FreshPairRecovery.discover(dir).isEmpty())
        assertTrue(FreshPairRecovery.recoverAdmitted(files).isEmpty());assertTrue(stage.part.isFile);assertTrue(stage.seal.isFile)
        assertFalse(files.dng.exists());assertFalse(files.original(true).exists())
    }
    @Test fun successfulOnePairCanUseExistingPrivateQueueAndOriginalRetention()=withDir{dir->
        val files=SpCameraCaptureFiles(dir,"Argentroom_20261228_102030_002");files.prepare();files.recordShutter(request)
        val pair=FreshPairRecovery.forAdmittedCapture(files)!!
        val real=rawSource();val rawStage=FreshPairStage(files.dng,FreshPairStage.Kind.RAW)
        val raw=FreshDngStageWriter.write(requireNotNull(files.dng.parentFile),reserve={rawStage.begin()}){out->real.inputStream().use{it.copyTo(out)}} as FreshDngStage.Complete
        assertNull(pair.accept(SavedImage.DNG,raw.file,FreshPairStage.Proof(24,4032,3024,1,raw.bytes,raw.sha256)))
        val jpegStage=FreshPairStage(files.jpeg,FreshPairStage.Kind.JPEG)
        val jpeg=FreshCompanionJpeg.writeEncoded(java.nio.ByteBuffer.wrap(actualJpegFixture()),81,53,24,0,jpegStage)
            as FreshCompanionJpeg.Outcome.Complete
        val terminal=pair.accept(SavedImage.JPEG,jpeg.file,jpeg.proof) as FreshPairIntake.Event.Terminal
        assertEquals(Input.RAW,terminal.input)
        // Actual existing journal and archive APIs. The independently valid
        // JPEG/DNG are storage fixtures, NOT an actual same-sensor shutter.
        files.enqueue(request);assertEquals(request,files.readQueued());files.start()
        val original=files.keepOriginal(true,retainBackupDng=true)
        assertEquals(files.original(true),original);assertEquals(raw.sha256,FreshPairStage.digest(original,raw.bytes))
        assertEquals(request,files.readShutter());assertNull(files.readQueued());assertNull(files.readInterrupted())
        assertEquals(raw.sha256,FreshPairStage.digest(real,real.length()));assertNull(pair.timeout())
    }
    @Test fun malformedReceiptCannotBeReinterpretedByLegacyStartupRecovery()=withDir{dir->
        val files=SpCameraCaptureFiles(dir,"Argentroom_20261228_102030_003");files.prepare()
        files.recordShutter(request)
        val stage=FreshPairStage(files.dng,FreshPairStage.Kind.RAW)
        val actual=rawSource()
        val done=FreshDngStageWriter.write(requireNotNull(files.dng.parentFile),reserve={stage.begin()}){out->actual.inputStream().use{it.copyTo(out)}} as FreshDngStage.Complete
        val proof=FreshPairStage.Proof(25,4032,3024,1,done.bytes,done.sha256)
        stage.sealFromWriter(done.file,proof)
        // A completed-looking target from an interrupted link followed by an
        // invalid receipt is NOT the legacy unsealed ordinary camera file.
        java.nio.file.Files.createLink(files.dng.toPath(),stage.part.toPath())
        stage.seal.writeText("version=1\n")
        assertTrue(files.hasFreshPairStaging())
        assertFalse(FreshPairRecovery.recoverSafe(files))
        assertTrue(files.dng.exists());assertTrue(stage.part.exists())
        assertFalse(files.original(true).exists());assertNull(files.readQueued())
        assertEquals(proof.sha256,FreshPairStage.digest(actual,proof.bytes))
    }
    @Test fun loneUnsealedPartDoesNotAuthorizeAnyPublishOrDelete()=withDir{dir->
        val files=SpCameraCaptureFiles(dir,"Argentroom_20261228_102030_004");files.prepare();files.recordShutter(request)
        val stage=FreshPairStage(files.dng,FreshPairStage.Kind.RAW)
        stage.begin().writeBytes(byteArrayOf(1,2,3,4))
        assertEquals(1,FreshPairRecovery.discover(dir).size)
        assertTrue(FreshPairRecovery.recoverSafe(files))
        files.discardUncapturedShutter()
        assertTrue(stage.part.exists());assertNotNull(files.readShutter())
        assertFalse(files.dng.exists());assertNull(files.readQueued())
    }

}

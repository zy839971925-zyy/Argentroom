// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.rawDigestHex
import com.argentroom.app.camera.freshraw.FreshPairStage
import com.argentroom.app.camera.freshraw.FreshPairRecovery
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class NativeClaimedPublicationTest{
    private val stem="Argentroom_20261229_102030_000"
    private val rawSize=RawSize(32,24)
    private val bytes=ByteArray(1900){(it*19).toByte()} // opaque completion transport test, not a real DNG
    private val req=SpCameraCaptureFiles.Request("kodak_portra_400","MATRIX",0f,true,appOnly=true,
        dedicatedRawOnly=true,shotSettings=CameraShotSettings("kodak_portra_400","kodak_2383",
            ColourIntent.CLASSIC,ColorSpace.SRGB,95,FrameSpec.NONE,false,true,false,
            rawFraming=CameraRawFraming(1f,listOf(32 to 24),6f,true),
            shutterEvidence=CameraShutterEvidence(CapturePlanRoute.NATIVE_OPTIC_RAW,true,false,1f,1f,23,23,6f,null,strictRaw=true)))
    private class NoLinks:CameraOriginalIo by JvmCameraOriginalIo{
        var links=0
        var failDirectory:File?=null
        override fun linkNoReplace(source:File,target:File){links++;throw IOException("simulated Android SELinux EACCES")}
        override fun syncDirectory(path:File){
            if(path==failDirectory)throw IOException("injected directory fsync failure")
            JvmCameraOriginalIo.syncDirectory(path)
        }
    }
    private fun room(request:SpCameraCaptureFiles.Request=req,body:(File,NoLinks,SpCameraCaptureFiles)->Unit){
        val dir=Files.createTempDirectory("native-private-claimed").toFile().canonicalFile
        val io=NoLinks()
        val capture=SpCameraCaptureFiles(dir,stem,CameraOriginalPromotion(io))
        try{
            capture.prepare();assertTrue(capture.reserveStem())
            if(request.shotSettings?.shutterEvidence?.plan==CapturePlanRoute.NATIVE_OPTIC_RAW)capture.recordNativeShutter(request)
            else capture.recordShutter(request)
            body(dir,io,capture)
            assertEquals(0,io.links)
        }finally{dir.deleteRecursively()}
    }
    private fun write(files:SpCameraCaptureFiles):MaxRawStaging{
        val stage=MaxRawStaging(files.dng,publishOwned=checkNotNull(files.claimedWriter()))
        stage.begin()
        stage.part.outputStream().use{it.write(bytes);it.fd.sync()}
        stage.sealVerified(rawSize,MessageDigest.getInstance("SHA-256").digest(bytes).rawDigestHex())
        return stage
    }
    @Test fun actualPrivateRenameRetainsSameInodeWithoutAnyLinkAttempt()=room{_,_,files->
        val stage=write(files)
        val key=JvmCameraOriginalIo.state(stage.part)!!.key
        assertEquals(files.dng,stage.publish())
        assertFalse(stage.part.exists())
        val retained=files.retainDngOnly()
        assertEquals(key,JvmCameraOriginalIo.state(retained)!!.key)
        assertArrayEquals(bytes,retained.readBytes())
        assertEquals(req,files.readShutter())
        assertNull(files.readQueued())
    }
    @Test fun restartAfterSealBeforePublishPreservesOriginalAndNeverEnqueues()=room{dir,io,files->
        val stage=write(files)
        val originalKey=JvmCameraOriginalIo.state(stage.part)!!.key
        val restart=SpCameraCaptureFiles(dir,stem,CameraOriginalPromotion(io))
        assertTrue(restart.recoverMaximumRaw())
        val retained=restart.retainAvailablePrivate(true)!!
        assertEquals(originalKey,JvmCameraOriginalIo.state(retained)!!.key)
        assertArrayEquals(bytes,retained.readBytes())
        assertNull(restart.readQueued())
        assertFalse(restart.hasMaximumRawStaging())
    }
    @Test fun directorySyncFailureAfterRenameKeepsVerifiedSealAndRecoverableBytes()=room{dir,io,files->
        val stage=write(files)
        io.failDirectory=files.dng.parentFile
        assertTrue(runCatching{stage.publish()}.isFailure)
        assertTrue(files.dng.exists());assertTrue(stage.seal.exists());assertFalse(stage.part.exists())
        assertFalse(files.original(true).exists())
        io.failDirectory=null
        val restarted=SpCameraCaptureFiles(dir,stem,CameraOriginalPromotion(io))
        assertTrue(restarted.recoverMaximumRaw())
        assertArrayEquals(bytes,restarted.retainDngOnly().readBytes())
    }
    @Test fun occupiedTargetAndOutsideNamesAreNeverReplaced()=room{dir,_,files->
        val stage=write(files);val other=File(dir,"unrelated").apply{writeText("KEEP")}
        assertTrue(runCatching{files.nativePublisher()(stage.part,other)}.isFailure)
        files.dng.writeText("different original")
        assertTrue(runCatching{stage.publish()}.isFailure)
        assertEquals("different original",files.dng.readText())
        assertEquals("KEEP",other.readText());assertArrayEquals(bytes,stage.part.readBytes())
    }

    @Test fun claimedLegacySingleRawPlansUseTheSameNoLinksCommitAndPreserveTheirExistingReceipts(){
        for(plan in listOf(CapturePlanRoute.NATIVE_RAW,CapturePlanRoute.MAX_NATIVE)){
            val settings=requireNotNull(req.shotSettings)
            val evidence=requireNotNull(settings.shutterEvidence)
            val legacy=req.copy(shotSettings=settings.copy(shutterEvidence=evidence.copy(
                plan=plan,requestedMaximum=if(plan==CapturePlanRoute.MAX_NATIVE)CaptureExtent(32,24)else null)))
            room(legacy){dir,io,files->
                val stage=write(files)
                val before=JvmCameraOriginalIo.state(stage.part)!!.key
                val restarted=SpCameraCaptureFiles(dir,stem,CameraOriginalPromotion(io))
                assertTrue(restarted.recoverMaximumRaw())
                val preserved=restarted.retainDngOnly()
                assertEquals(before,JvmCameraOriginalIo.state(preserved)!!.key)
                assertArrayEquals(bytes,preserved.readBytes())
                assertEquals(legacy,restarted.readShutter())
                assertNull(restarted.readQueued())
            }
        }
    }
    @Test fun twoFreshPairStagesRemainSeparateAndNeverPublishASecondShutterDuringRecovery(){
        val settings=requireNotNull(req.shotSettings)
        val evidence=requireNotNull(settings.shutterEvidence)
        val fresh=req.copy(dedicatedRawOnly=false,shotSettings=settings.copy(
            shutterEvidence=evidence.copy(plan=CapturePlanRoute.FRESH_CAMERA_X)))
        room(fresh){dir,io,files->
            val owned=checkNotNull(files.claimedWriter())
            // Completion-transport fixture; no claim of a decoded photographic DNG.
            val stages=listOf(FreshPairStage(files.dng,FreshPairStage.Kind.RAW,publishOwned=owned),
                FreshPairStage(files.jpeg,FreshPairStage.Kind.JPEG,publishOwned=owned))
            val parts=listOf(bytes,bytes.reversedArray())
            stages.zip(parts).forEachIndexed{index,(stage,payload)->
                val part=stage.begin();part.outputStream().use{it.write(payload);it.fd.sync()}
                stage.sealFromWriter(part,FreshPairStage.Proof(100L+index,32,24,1,
                    part.length(),FreshPairStage.digest(part,part.length())))
            }
            val reopened=SpCameraCaptureFiles(dir,stem,CameraOriginalPromotion(io))
            assertTrue(FreshPairRecovery.recoverSafe(reopened))
            assertArrayEquals(parts[0],reopened.retainDngOnly().readBytes())
            assertArrayEquals(parts[1],reopened.retainCompleted(false)!!.readBytes())
            assertNull(reopened.readQueued())
            assertEquals(fresh,reopened.readShutter())
            assertFalse(reopened.hasFreshPairStaging())
        }
    }
}

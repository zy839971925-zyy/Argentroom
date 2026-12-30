// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import com.argentroom.app.camera.*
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
class NativeJpegRecoveryTest {
    private fun directory(body:(File)->Unit){
        val dir=Files.createTempDirectory("native-single-jpeg").toFile().canonicalFile
        try{body(dir)}finally{dir.deleteRecursively()}
    }
    private fun request(plan:CapturePlanRoute=CapturePlanRoute.NATIVE_JPEG)=SpCameraCaptureFiles.Request(
        "fujifilm_velvia_100","CENTER_WEIGHTED",0f,false,appOnly=true,
        shotSettings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.CLASSIC,
            ColorSpace.SRGB,97,FrameSpec(FilmBorder.STRIP_135),false,true,false,
            shutterEvidence=CameraShutterEvidence(plan,false,false,1f,1f,23,23,6f,null,strictRaw=false)))
    private fun prepare(dir:File,admission:SpCameraCaptureFiles.Request?):Pair<SpCameraCaptureFiles,FreshPairStage>{
        val files=SpCameraCaptureFiles(dir,"Argentroom_20261229_102030_000")
        files.prepare();assertTrue(files.reserveStem())
        val native=admission?.shotSettings?.shutterEvidence?.plan==CapturePlanRoute.NATIVE_JPEG
        admission?.let{if(native)files.recordNativeShutter(it)else files.recordOrdinaryShutter(it)}
        return files to FreshPairStage(files.jpeg,FreshPairStage.Kind.JPEG,
            publishOwned=if(native)files.nativePublisher()else null)
    }
    @Test fun verifiedNativeJpegRecoversExactBytesPrivatelyAfterProcessDeathBeforeRename()=directory{dir->
        val req=request();val (files,stage)=prepare(dir,req)
        val source=actualJpegFixture()
        stage.begin().writeBytes(source)
        val proof=FreshPairStage.Proof(1234,81,53,1,stage.part.length(),FreshPairStage.digest(stage.part,stage.part.length()))
        stage.sealFromWriter(stage.part,proof)
        assertFalse(files.jpeg.exists());assertNull(files.readQueued())
        val recovered=FreshPairRecovery.discover(dir).single()
        assertTrue(FreshPairRecovery.recoverSafe(recovered))
        val original=recovered.retainAvailablePrivate(false)!!
        assertArrayEquals(source,original.readBytes())
        assertEquals(req,recovered.readShutter());assertNull(recovered.readQueued())
        assertFalse(recovered.original(true).exists());assertTrue(FreshPairRecovery.discover(dir).isEmpty())
    }
    @Test fun sameLengthTamperingOrUnsealedBytesMustNeverBecomeAReadyOriginal()=directory{dir->
        val (files,stage)=prepare(dir,request())
        val src=actualJpegFixture();stage.begin().writeBytes(src)
        assertFalse(FreshPairRecovery.recoverSafe(files))
        assertTrue(stage.part.exists());assertNotNull(files.readShutter())
        val proof=FreshPairStage.Proof(900,81,53,1,stage.part.length(),FreshPairStage.digest(stage.part,stage.part.length()))
        stage.sealFromWriter(stage.part,proof)
        val changed=src.copyOf();changed[changed.lastIndex]=(changed.last().toInt() xor 1).toByte()
        stage.part.writeBytes(changed)
        assertFalse(FreshPairRecovery.recoverSafe(files));assertFalse(files.jpeg.exists())
        assertFalse(files.original(false).exists());assertArrayEquals(changed,stage.part.readBytes())
    }
    @Test fun sealedSingleJpegDoesNotGrantPermissionUnderOtherCapturePlans()=directory{dir->
        val (files,stage)=prepare(dir,request(CapturePlanRoute.JPEG))
        stage.begin().writeBytes(actualJpegFixture())
        val proof=FreshPairStage.Proof(321,81,53,1,stage.part.length(),FreshPairStage.digest(stage.part,stage.part.length()))
        stage.sealFromWriter(stage.part,proof)
        assertTrue(FreshPairRecovery.discover(dir).isEmpty());assertFalse(FreshPairRecovery.recoverSafe(files))
        assertFalse(files.jpeg.exists());assertTrue(stage.part.isFile)
    }
}

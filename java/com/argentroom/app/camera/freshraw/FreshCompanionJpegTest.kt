// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import javax.imageio.ImageIO

/** Actual AndroidX EXIF metadata writes under Robolectric; no camera HAL claim. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FreshCompanionJpegTest {
    private fun directory(body:(File)->Unit){
        val dir=Files.createTempDirectory("actual-fresh-companion").toFile().canonicalFile
        try{body(dir)}finally{dir.deleteRecursively()}
    }
    private fun stage(dir:File,label:String)=FreshPairStage(File(dir,"$label.jpg"),FreshPairStage.Kind.JPEG)
    private fun iccJpeg():ByteArray{
        val src=actualJpegFixture(true)
        val data="ICC_PROFILE\u0000".encodeToByteArray()+byteArrayOf(1,1)+
            ICC_Profile.getInstance(ColorSpace.CS_sRGB).data
        val len=data.size+2
        val segment=byteArrayOf(-1,-30,(len shr 8).toByte(),len.toByte())+data
        return src.copyOfRange(0,2)+segment+src.copyOfRange(2,src.size)
    }
    private fun pixels(data:ByteArray):IntArray{
        val im=ImageIO.read(ByteArrayInputStream(data));return im.getRGB(0,0,im.width,im.height,null,0,im.width)
    }
    @Test fun actualExifQuarterTurnsPreserveEveryCodingBitAndIndependentDecodedPixels()=directory{dir->
        val src=iccJpeg();val expected=FreshJpegEnvelope.inspect(ByteBuffer.wrap(src))!!
        for(turn in listOf(0,90,180,270)){
            val stage=stage(dir,"turn_$turn")
            val out=FreshCompanionJpeg.writeEncoded(ByteBuffer.wrap(src),81,53,1234L,turn,stage)
            assertTrue("$turn: $out",out is FreshCompanionJpeg.Outcome.Complete)
            out as FreshCompanionJpeg.Outcome.Complete
            assertEquals(turn,ExifInterface(out.file).rotationDegrees)
            val actual=out.file.readBytes();val coding=FreshJpegEnvelope.inspect(ByteBuffer.wrap(actual))!!
            assertEquals(expected.codingSha,coding.codingSha)
            assertEquals(expected.nonExifMetadataSha,coding.nonExifMetadataSha)
            assertArrayEquals(pixels(src),pixels(actual))
            if(turn==0)assertArrayEquals(src,actual)
            stage.sealFromWriter(out.file,out.proof);val target=stage.publishWriter()
            assertEquals(out.proof.sha256,FreshPairStage.digest(target,target.length()))
            println("ACTUAL_EXIF turn=$turn bytes=${target.length()} coding=${coding.codingSha} metadata=${coding.nonExifMetadataSha}")
        }
    }
    @Test fun alreadyOrientedHalJpegIsNotRotatedOrRewrittenAgain()=directory{dir->
        val original=File(dir,"source.jpg").apply{writeBytes(actualJpegFixture())}
        ExifInterface(original).also{it.setAttribute(ExifInterface.TAG_ORIENTATION,"6");it.saveAttributes()}
        assertEquals(90,ExifInterface(original).rotationDegrees)
        val bytes=original.readBytes();val stage=stage(dir,"already")
        val good=FreshCompanionJpeg.writeEncoded(ByteBuffer.wrap(bytes),81,53,100,90,stage)
        assertTrue("$good",good is FreshCompanionJpeg.Outcome.Complete)
        assertArrayEquals(bytes,(good as FreshCompanionJpeg.Outcome.Complete).file.readBytes())
        val wrong=stage(dir,"wrong")
        assertTrue(FreshCompanionJpeg.writeEncoded(ByteBuffer.wrap(bytes),81,53,101,180,wrong) is FreshCompanionJpeg.Outcome.Refused)
        assertFalse(wrong.seal.exists());assertFalse(wrong.destination.exists())
        assertArrayEquals(bytes,original.readBytes())
    }
    @Test fun malformedOrWrongGeometryAndMirrorCannotBecomeProvedCompanion()=directory{dir->
        val source=actualJpegFixture();val wrong=stage(dir,"dim")
        assertTrue(FreshCompanionJpeg.writeEncoded(ByteBuffer.wrap(source),80,53,1,0,wrong) is FreshCompanionJpeg.Outcome.Refused)
        assertFalse(wrong.occupied())
        val malformed=stage(dir,"trunc")
        assertTrue(FreshCompanionJpeg.writeEncoded(ByteBuffer.wrap(source.copyOf(source.size-2)),81,53,2,0,malformed) is FreshCompanionJpeg.Outcome.Refused)
        assertFalse(malformed.occupied())
        val original=File(dir,"mirrored.jpg").apply{writeBytes(source)}
        ExifInterface(original).also{it.setAttribute(ExifInterface.TAG_ORIENTATION,"2");it.saveAttributes()}
        assertTrue(ExifInterface(original).isFlipped)
        val mirror=stage(dir,"mirror")
        assertTrue(FreshCompanionJpeg.writeEncoded(ByteBuffer.wrap(original.readBytes()),81,53,3,0,mirror) is FreshCompanionJpeg.Outcome.Refused)
        assertFalse(mirror.destination.exists());assertFalse(mirror.seal.exists())
    }
}

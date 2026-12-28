// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import com.argentroom.app.camera.SpCameraCaptureResult.Input
import com.argentroom.app.camera.SpCameraCaptureResult.SavedImage
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

internal fun actualJpegFixture(progressive:Boolean=false):ByteArray{
    val image=BufferedImage(81,53,BufferedImage.TYPE_INT_RGB)
    for(y in 0 until image.height)for(x in 0 until image.width)
        image.setRGB(x,y,((x*3 and 255) shl 16)or((y*4 and 255) shl 8)or((x*y)and 255))
    val bytes=ByteArrayOutputStream()
    val writer=ImageIO.getImageWritersByFormatName("jpeg").next()
    try{ImageIO.createImageOutputStream(bytes).use{out->
        writer.output=out
        val options=writer.defaultWriteParam
        if(progressive)options.progressiveMode=ImageWriteParam.MODE_DEFAULT
        writer.write(null,javax.imageio.IIOImage(image,null,null),options)
    }}finally{writer.dispose()}
    return bytes.toByteArray()
}

class FreshPairIntakeTest {
    private fun envelope(b:ByteArray)=FreshJpegEnvelope.inspect(ByteBuffer.wrap(b))
    private fun segment(marker:Int,bytes:ByteArray)=
        byteArrayOf(-1,marker.toByte(),((bytes.size+2) shr 8).toByte(),(bytes.size+2).toByte())+bytes
    private fun insert(original:ByteArray,marker:ByteArray)=original.copyOfRange(0,2)+marker+original.copyOfRange(2,original.size)
    @Test fun actualBaselineAndProgressiveJpegAreBoundedAndNoDecodeNeeded(){
        for(progressive in listOf(false,true)){
            val jpeg=actualJpegFixture(progressive);val actual=envelope(jpeg)!!
            assertEquals(81,actual.width);assertEquals(53,actual.height);assertEquals(jpeg.size,actual.bytes)
            val same=envelope(jpeg+ByteArray(4096))!!
            assertEquals(actual,same)
            assertNull(envelope(jpeg+byteArrayOf(1)));assertNull(envelope(jpeg+jpeg))
            for(i in 0 until jpeg.size)assertNull("prefix $i",envelope(jpeg.copyOf(i)))
        }
    }
    @Test fun codingAndIccStayIndependentOfExifMetadata(){
        val jpeg=actualJpegFixture();val a=envelope(jpeg)!!
        val marker=segment(0xe1,"Exif\u0000\u0000".encodeToByteArray()+ByteArray(12))
        val b=envelope(insert(jpeg,marker))!!
        assertEquals(a.codingSha,b.codingSha);assertEquals(a.nonExifMetadataSha,b.nonExifMetadataSha)
        val icc=segment(0xe2,"ICC_PROFILE\u0000".encodeToByteArray()+byteArrayOf(1,1,7))
        val c=envelope(insert(jpeg,icc))!!
        assertEquals(a.codingSha,c.codingSha);assertNotEquals(a.nonExifMetadataSha,c.nonExifMetadataSha)
        assertNull(envelope(insert(insert(jpeg,marker),marker))) // ambiguous Exif
        assertNull(envelope(insert(jpeg,segment(0xe2,"MPF\u0000".encodeToByteArray()+ByteArray(8)))))
    }
    @Test fun duplicateByteBufferDoesNotTouchCallerPositionAndCancellationIsReal(){
        val b=ByteBuffer.wrap(actualJpegFixture());b.position(53);val p=b.position()
        assertNotNull(FreshJpegEnvelope.inspect(b));assertEquals(p,b.position())
        assertThrows(java.util.concurrent.CancellationException::class.java){FreshJpegEnvelope.inspect(b){true}}
    }
    private fun withDir(body:(File)->Unit){
        val dir=Files.createTempDirectory("fresh-pair-test-").toFile().canonicalFile
        try{body(dir)}finally{dir.deleteRecursively()}
    }
    private fun stage(dir:File,kind:FreshPairStage.Kind,stem:String="Argentroom_20261228_095000_000",
        sync:((File)->Unit)?=null)=File(dir,"$stem.${kind.extension}").let{target->
        sync?.let{FreshPairStage(target,kind,it)}?:FreshPairStage(target,kind)
    }
    private fun data(kind:FreshPairStage.Kind)=if(kind==FreshPairStage.Kind.JPEG)actualJpegFixture()
        else byteArrayOf(73,73,42,0,8,0,0,0)+ByteArray(131072){(it*17).toByte()}
    private fun complete(stage:FreshPairStage,timestamp:Long):Pair<File,FreshPairStage.Proof>{
        val file=stage.begin();val bytes=data(stage.kind)
        file.outputStream().use{it.write(bytes);it.fd.sync()}
        val proof=FreshPairStage.Proof(timestamp,81,53,1,file.length(),FreshPairStage.digest(file,file.length()))
        return file to proof
    }
    @Test fun bothCallbackOrdersUseSameProductRawPolicyExactlyOnce()=withDir{dir->
        for(rawFirst in listOf(false,true)){
            val j=stage(dir,FreshPairStage.Kind.JPEG,stem="shot_$rawFirst")
            val r=stage(dir,FreshPairStage.Kind.RAW,stem="shot_$rawFirst")
            val pair=FreshPairIntake(j,r,dir)
            val order=if(rawFirst)listOf(r,j)else listOf(j,r)
            for((i,s) in order.withIndex()){
                // Approximate-sync sensors can have differing timestamps;
                // both came from this one callback invocation.
                val (file,p)=complete(s,1234L+i)
                val kind=if(s.kind==FreshPairStage.Kind.RAW)SavedImage.DNG else SavedImage.JPEG
                val result=pair.accept(kind,file,p)
                if(i==0)assertNull(result)else{
                    val final=result as FreshPairIntake.Event.Terminal
                    assertEquals(Input.RAW,final.input);assertEquals(setOf(SavedImage.DNG,SavedImage.JPEG),final.sources.keys)
                }
                assertEquals(p.sha256,FreshPairStage.digest(s.destination,p.bytes))
                assertNull(pair.accept(kind,file,p))
            }
            assertNull(pair.timeout())
        }
    }
    @Test fun timeoutNeverPublishesCompanionInsteadOfRequestedRawAndLateRawPreserved()=withDir{dir->
        val j=stage(dir,FreshPairStage.Kind.JPEG);val r=stage(dir,FreshPairStage.Kind.RAW)
        val pair=FreshPairIntake(j,r,dir);val (f,p)=complete(j,123)
        assertNull(pair.accept(SavedImage.JPEG,f,p))
        assertEquals(Input.RETAIN_JPEG_ONLY,(pair.timeout() as FreshPairIntake.Event.Terminal).input)
        val (rf,rp)=complete(r,124)
        assertEquals(FreshPairIntake.Event.LateOriginal(SavedImage.DNG,r.destination),pair.accept(SavedImage.DNG,rf,rp))
        assertEquals(rp.sha256,FreshPairStage.digest(r.destination,rp.bytes));assertNull(pair.timeout())
    }
    @Test fun rawSuccessThenCompanionFailureOnlyRetainsOriginal()=withDir{dir->
        val j=stage(dir,FreshPairStage.Kind.JPEG);val r=stage(dir,FreshPairStage.Kind.RAW)
        val pair=FreshPairIntake(j,r,dir);val (f,p)=complete(r,123)
        assertNull(pair.accept(SavedImage.DNG,f,p))
        val final=pair.fail() as FreshPairIntake.Event.Terminal
        assertEquals(Input.RETAIN_RAW_ONLY,final.input);assertEquals(mapOf(SavedImage.DNG to r.destination),final.sources)
        assertNull(pair.fail());assertNull(pair.timeout())
    }
    @Test fun interruptedSealAndInterruptedTargetLinkRecoverExactCompleteBytes()=withDir{dir->
        for(failAt in listOf(1,2)){
            var calls=0
            val a=stage(dir,FreshPairStage.Kind.RAW,stem="shot_$failAt",sync={if(++calls==failAt)throw IOException("stop")})
            val (part,p)=complete(a,543)
            assertThrows(IOException::class.java){a.sealFromWriter(part,p);a.publishWriter()}
            val b=FreshPairStage(a.destination,a.kind)
            val found=b.recover()
            assertEquals(p,found);assertEquals(p.sha256,FreshPairStage.digest(a.destination,p.bytes))
            assertFalse(b.part.exists());assertFalse(b.seal.exists())
        }
    }
    @Test fun damageAndUnsealedPartsCannotBeClaimed()=withDir{dir->
        val a=stage(dir,FreshPairStage.Kind.RAW,stem="unsealed")
        complete(a,42);assertNull(FreshPairStage(a.destination,a.kind).recover());assertTrue(a.part.exists())
        val b=stage(dir,FreshPairStage.Kind.RAW,stem="damaged");val (file,p)=complete(b,43)
        b.sealFromWriter(file,p);java.io.RandomAccessFile(file,"rw").use{it.seek(8);it.write(99)}
        assertNull(FreshPairStage(b.destination,b.kind).recover());assertFalse(b.destination.exists())
        assertTrue(b.seal.exists());assertTrue(b.part.exists())
    }
    @Test fun conflictingDestinationIsNeverOverwrittenOrDeleted()=withDir{dir->
        val s=stage(dir,FreshPairStage.Kind.RAW);val (file,p)=complete(s,123)
        s.sealFromWriter(file,p);val existing="not this shutter".encodeToByteArray();s.destination.writeBytes(existing)
        assertThrows(IOException::class.java){s.publishWriter()};assertNull(FreshPairStage(s.destination,s.kind).recover())
        assertArrayEquals(existing,s.destination.readBytes());assertTrue(s.seal.exists());assertTrue(s.part.exists())
    }
    @Test fun differentShuttersCannotShareOnePairAdapter()=withDir{dir->
        val j=stage(dir,FreshPairStage.Kind.JPEG,stem="one");val r=stage(dir,FreshPairStage.Kind.RAW,stem="two")
        assertThrows(IllegalArgumentException::class.java){FreshPairIntake(j,r,dir)}
    }
}

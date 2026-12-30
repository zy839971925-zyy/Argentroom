// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Minimal independent TIFF writer for metadata contract regressions.
 * These are generated Bayer fixtures, not evidence of physical camera support.
 * The real-public-DNG evidence has a separate provenance record. */
class NightDynamicBlackContractTest {
    private data class Tag(val type:Int,val count:Int,val bytes:ByteArray)
    private fun buffer(n:Int)=ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun ints(vararg a:Int)=Tag(4,a.size,buffer(a.size*4).apply{a.forEach{putInt(it)}}.array())
    private fun shorts(vararg a:Int)=Tag(3,a.size,buffer(a.size*2).apply{a.forEach{putShort(it.toShort())}}.array())
    private fun bytes(vararg a:Int)=Tag(1,a.size,a.map{it.toByte()}.toByteArray())
    private fun rationals(a:List<Int>,den:Int=4,signed:Boolean=false)=Tag(
        if(signed)10 else 5,a.size,buffer(a.size*8).apply{a.forEach{putInt(it);putInt(den)}}.array()
    )
    private fun doubles(vararg a:Double)=Tag(12,a.size,buffer(a.size*8).apply{a.forEach{putDouble(it)}}.array())
    private fun sha(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun seal(f:File)=NightDngContract.Sealed(f,sha(f.readBytes()))
    private val reference= listOf(256,257,255,256)
    private fun fixture(dir:File,index:Int,black:List<Int> = reference,white:Int=1023,iso:Int=400,
        noise:Double=.0001,wb:List<Int> = listOf(2,4,3),blackType:Int=5):NightDngContract.Sealed {
        val side=256;val rawBytes=side*side*2
        val t=sortedMapOf(
            254 to ints(0),256 to ints(side),257 to ints(side),258 to shorts(16),
            259 to shorts(1),262 to shorts(32803),273 to ints(0),274 to shorts(1),
            277 to shorts(1),278 to ints(side),279 to ints(rawBytes),284 to shorts(1),
            33421 to shorts(2,2),33422 to bytes(0,1,1,2),
            50706 to bytes(1,4,0,0),50707 to bytes(1,3,0,0),50710 to bytes(0,1,2),
            50711 to shorts(1),50713 to shorts(2,2),
            50714 to if(blackType==5)rationals(black) else doubles(*black.map{it/4.0}.toDoubleArray()),
            50717 to shorts(white),
            50721 to rationals(listOf(4,0,0,0,4,0,0,0,4),signed=true),
            50728 to rationals(wb),50778 to shorts(21),
            51041 to doubles(noise,.000002,noise,.000002,noise,.000002),
            33434 to rationals(listOf(1),60),34855 to shorts(iso),37386 to rationals(listOf(5),1)
        )
        val first=8;var cursor=(first+2+t.size*12+4+7) and -8
        val dataStart=(cursor+t.values.sumOf{if(it.bytes.size>4)(it.bytes.size+1) and -2 else 0}+7) and -8
        t[273]=ints(dataStart)
        val out=buffer(dataStart+rawBytes);out.put('I'.code.toByte());out.put('I'.code.toByte());out.putShort(42);out.putInt(first);out.putShort(t.size.toShort())
        for((id,tag) in t){
            out.putShort(id.toShort());out.putShort(tag.type.toShort());out.putInt(tag.count)
            if(tag.bytes.size<=4)out.put(tag.bytes.copyOf(4)) else {
                out.putInt(cursor);val next=out.position();out.position(cursor);out.put(tag.bytes)
                cursor+=(tag.bytes.size+1) and -2;out.position(next)
            }
        }
        out.putInt(0);out.position(dataStart);repeat(side*side){out.putShort((300+index).toShort())}
        return seal(File(dir,"source-$index.dng").also{it.writeBytes(out.array())})
    }
    private fun group(block:(File,List<NightDngContract.Sealed>)->Unit){
        val dir=Files.createTempDirectory("argent-night-dynamic").toFile()
        try{block(dir,listOf(fixture(dir,0),fixture(dir,1,listOf(258,257,256,256)),fixture(dir,2,listOf(254,259,255,257))))}
        finally{dir.deleteRecursively()}
    }
    @Test fun exactPerPhaseOffsetsAcceptedWithoutChangingAnySource(){
        group{d,files->
            val c=NightDngContract.validate(files,0)
            assertEquals(listOf(64f,64.25f,63.75f,64f),c[0].black)
            assertEquals(listOf(64.5f,64.25f,64f,64f),c[1].black)
            assertEquals(listOf(63.5f,64.75f,63.75f,64.25f),c[2].black)
            assertTrue(files.all{seal(it.file).sha256==it.sha256})
            // The archived v1 linear-scratch writer cannot silently accept
            // dynamic calibrations; only native v2 passes exact phase levels.
            val bad=runCatching{NightDngContract.write(files,0,files[0],File(d,"legacy.dng"))}
            assertEquals("burst calibration changed",bad.exceptionOrNull()?.message)
            assertFalse(File(d,"legacy.dng").exists())
        }
    }
    @Test fun largerDriftAndAnyOtherCalibrationOrExposureChangeRemainRefused(){
        group{d,files->
            val mutations=listOf(
                fixture(d,10,listOf(261,257,255,256)),
                fixture(d,11,white=1022),fixture(d,12,iso=401),
                fixture(d,13,noise=.0002),fixture(d,14,wb=listOf(3,4,3)),
                fixture(d,15,blackType=12)
            )
            for(x in mutations)assertTrue(runCatching{
                NightDngContract.validate(listOf(files[0],x,files[2]),0)
            }.isFailure)
            assertTrue((files+mutations).all{seal(it.file).sha256==it.sha256})
        }
    }
    @Test fun referenceCalibrationAndPayloadAreRetainedInExplicitNativeDerivative(){
        group{d,files->
            val raw=buffer(256*256*2).apply{repeat(256*256){putShort((100+it%211).toShort())}}.array()
            val receipt=NightDngContract.NativeReceipt(files.map{it.sha256},0,256,256,16384,16384,
                listOf(0 to 0,1 to 1,1 to -1),sha(raw))
            val target=File(d,"output.dng")
            val result=NightDngContract.writeNative(files,receipt,raw.inputStream(),target)
            assertEquals(2,result.algorithm);assertEquals(seal(target).sha256,result.sha256)
            // Independently read the basic TIFF entry fields, no imaging claim.
            fun tag(data:ByteArray,id:Int,size:Int):ByteArray? {
                val p=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                p.position(4);val start=p.int;p.position(start);val n=p.short.toInt() and 65535
                repeat(n){
                    val key=p.short.toInt() and 65535;p.short;p.int
                    val inline=ByteArray(4);p.get(inline)
                    if(key==id){
                        if(size<=4)return inline.copyOf(size)
                        val offset=ByteBuffer.wrap(inline).order(ByteOrder.LITTLE_ENDIAN).int
                        return data.copyOfRange(offset,offset+size)
                    }
                }
                return null
            }
            val inData=files[0].file.readBytes();val out=target.readBytes()
            assertArrayEquals(tag(inData,50714,32),tag(out,50714,32))
            assertArrayEquals(tag(inData,50717,2),tag(out,50717,2))
            assertArrayEquals(tag(inData,50728,24),tag(out,50728,24))
            assertArrayEquals(tag(inData,33422,4),tag(out,33422,4))
            assertNull(tag(out,51041,48)) // no fictional single-frame noise profile on the derivative
            assertArrayEquals(raw,out.copyOfRange(out.size-raw.size,out.size))
            assertTrue(runCatching{NightDngContract.writeNative(files,receipt,raw.inputStream(),target)}.isFailure)
            assertEquals(result.sha256,seal(target).sha256)
            assertTrue(files.all{seal(it.file).sha256==it.sha256})
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class NativeRaw16InputStreamTest {
    private fun tight(w:Int,h:Int):ByteArray=ByteArray(w*h*2){i->(i*53+(i/2/w)*7).toByte()}
    private fun buffer(bytes:ByteArray,w:Int,h:Int,row:Int,pixel:Int,origin:Int,tail:Boolean):ByteBuffer{
        val n=origin+if(tail)row*h else (h-1)*row+(w-1)*pixel+2
        val result=ByteBuffer.allocateDirect(n)
        for(y in 0 until h)for(x in 0 until w)for(c in 0..1)
            result.put(origin+y*row+x*pixel+c,bytes[(y*w+x)*2+c])
        result.position(origin)
        return result
    }
    @Test fun exactFullStreamWithoutLastPaddingOrImageSizedIntermediate(){
        val w=11;val h=7;val tight=tight(w,h)
        for((row,pixel,origin) in listOf(Triple(w*2,2,0),Triple(32,2,0),Triple(48,4,9),Triple(36,3,3))){
            for(tail in listOf(false,true)){
                val b=buffer(tight,w,h,row,pixel,origin,tail)
                val stream=NativeRaw16InputStream(b,w,h,row,pixel)
                val scratch=ByteArray(19);val out=ByteArrayOutputStream()
                var calls=0
                while(true){
                    val n=stream.read(scratch,3,1+(calls++%12))
                    if(n<0)break
                    assertTrue(n>0);out.write(scratch,3,n)
                }
                assertArrayEquals(tight,out.toByteArray())
                assertEquals(-1,stream.read());assertEquals(0,stream.read(scratch,0,0))
                assertEquals(origin,b.position())
                val direct=row==w*2&&pixel==2&&origin==0 || tail&&pixel==2&&origin==0
                assertEquals(direct,nativeDirectRaw16Supported(b,w,h,row,pixel))
            }
        }
    }
    @Test fun mixedSingleByteBulkAndSkipPreservePositionAndEof(){
        val w=9;val h=3;val expected=tight(w,h)
        val b=buffer(expected,w,h,44,4,7,false)
        val stream=NativeRaw16InputStream(b,w,h,44,4)
        assertEquals(expected[0].toInt() and 255,stream.read())
        assertEquals(17L,stream.skip(17))
        val out=ByteArray(7)
        assertEquals(7,stream.read(out))
        assertArrayEquals(expected.copyOfRange(18,25),out)
        assertEquals((expected.size-25).toLong(),stream.skip(Long.MAX_VALUE))
        assertEquals(0,stream.available());assertEquals(-1,stream.read())
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import com.argentroom.app.render.*
import org.junit.Test
import org.junit.Assert.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.lang.management.ManagementFactory

/** Real P3+mono gain bytes; timing is the Kotlin band conversion on this host,
 * not phone performance, Android camera speed, or a whole export.
 * The upstream libultrahdr reference and source-intent regressions are separate tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActualScalarGainMemoTest {
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(""){ "%02x".format(it) }
    @Test fun actualFullFramesMemoIsBitIdenticalToOriginalAndMeasureInterleavedBands(){
        val folder=System.getenv("ARGENTROOM_JPEG_HDR_FIXTURES")
        require(!folder.isNullOrBlank()){"must supply the pinned public fixtures"}
        val clock=ManagementFactory.getThreadMXBean()
        require(clock.isCurrentThreadCpuTimeSupported)
        for((name,digest) in listOf(
            "ultrahdr-01.jpg" to "b52c5f4b9f7c8e831ebe78c3338d6ed1b9a4d3aa4b6c30be7a1851294e094403",
            "ultrahdr-05.jpg" to "9db9e5476c9075dfcdb2ba88843c3f81ceba1b515db2ad7cef415828026ba852",
        )){
            val file=File(folder,name);val bytes=file.readBytes();assertEquals(digest,sha(bytes))
            val header=JpegGainMapFallback.inspect(bytes.inputStream())
            val opts=BitmapFactory.Options().apply {
                inPreferredConfig=Bitmap.Config.ARGB_8888
                inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
            }
            val base=checkNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts))
            var attached:Bitmap?=null
            try{
                assertEquals(4080,base.width);assertEquals(3072,base.height)
                val profile=base.colorSpace as ColorSpace.Rgb
                assertEquals(ColorSpace.get(ColorSpace.Named.DISPLAY_P3),profile)
                // Use the independently validated actual authored gain raster.
                base.gainmap=null
                attached=checkNotNull(JpegGainMapFallback.attach(bytes,header,base))
                val gain=checkNotNull(tryExtractGainMap(base));assertTrue(gain.singleChannel)
                val matrixLut=checkNotNull(BitmapInputProfile.table(profile))
                val matrix=FloatArray(9){i-> matrixLut[((i%3)*256+255)*3+i/3]}
                val lut=FloatArray(256){ profile.eotf.applyAsDouble(it/255.0).toFloat() }
                val packed=ByteBuffer.allocate(base.byteCount)
                base.copyPixelsToBuffer(packed)
                val rgba=packed.array();val width=base.width;val height=base.height
                val rowBand=(512*1024/width).coerceAtLeast(1)
                val baseTime=LongArray(5);val candidateTime=LongArray(5)
                val baseWall=LongArray(5);val candidateWall=LongArray(5)
                for(round in -2..4){
                    var y=0
                    while(y<height) {
                        val rows=minOf(rowBand,height-y);val input=FloatArray(width*rows*3)
                        for(ry in 0 until rows) for(x in 0 until width){
                            val i=(ry+y)*base.rowBytes+x*4;val j=(ry*width+x)*3
                            for(c in 0..2)input[j+c]=lut[rgba[i+c].toInt() and 255]
                        }
                        val a=input.copyOf();val b=input.copyOf()
                        fun render(out:FloatArray,memo:Boolean) {
                            val t=clock.currentThreadCpuTime;val wall=System.nanoTime()
                            convertSdrBandWithGainMap(
                                intArrayOf(),width,rows,y,height,gain.pixels,gain.width,gain.height,
                                true,gain.params,lut,matrix,out,linearBase=true,alphaPlane=gain.alphaPlane,
                                allowScalarMemo=memo,
                            )
                            if(round>=0){
                                (if(memo)candidateTime else baseTime)[round]+=clock.currentThreadCpuTime-t
                                (if(memo)candidateWall else baseWall)[round]+=System.nanoTime()-wall
                            }
                        }
                        if(round%2==0){render(a,false);render(b,true)}else{render(b,true);render(a,false)}
                        assertTrue("Float word mismatch in $name row=$y",a.contentEquals(b))
                        y+=rows
                    }
                }
                fun p50(a:LongArray)=a.sorted()[2]/1e6
                println("actual $name 4080x3072 P3 gamma=${gain.params.gamma.contentToString()} " +
                    "${width.toLong()*height*3} FP32 values exact each pass; conversion CPU p50 ms ${p50(baseTime)} -> ${p50(candidateTime)} " +
                    "wall p50 ms ${p50(baseWall)} -> ${p50(candidateWall)}")
                assertEquals(digest,sha(file.readBytes()))
            }finally{base.gainmap=null;base.recycle();attached?.recycle()}
        }
    }
}

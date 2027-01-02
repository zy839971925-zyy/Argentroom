// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Gainmap
import com.argentroom.app.render.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the actual Android Bitmap ingestion, not just a hand-written
 * pixel sampler. The attached synthetic Gainmap enters the same extraction,
 * banding and exact ProPhoto conversion as a decoded HDR JPEG. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UltraHdrRepeatBitmapTest {
    @Test fun attachedRgbAndAlphaGainmapsUseOnlyTheProvenFastRouteAndMatchLegacyBits(){
        val color=ColorSpace.get(ColorSpace.Named.SRGB)
        val w=1025;val h=1027;val gw=65;val gh=47
        val base=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888,false,color)
        try{
            val pixels=IntArray(w*h){i->0xff000000.toInt() or ((i*31783) and 0xffffff)}
            base.setPixels(pixels,0,w,0,0,w,h)
            // Android's actual code readback is the legacy reference.
            base.getPixels(pixels,0,w,0,0,w,h)
            val lut=FloatArray(256){i->
                val c=i/255f
                if(c<=.04045f)c/12.92f else Math.pow((c+.055)/1.055,2.4).toFloat()
            }
            val matrix=linearProPhotoFromSrgbMatrixCopy()
            for(kind in listOf("repeat-rgb","random-rgb","repeat-alpha")){
                val mono=kind=="repeat-alpha"
                val gain=if(mono)Bitmap.createBitmap(gw,gh,Bitmap.Config.ALPHA_8)
                    else Bitmap.createBitmap(gw,gh,Bitmap.Config.ARGB_8888,false,color)
                try{
                    if(mono){
                        val bytes=ByteArray(gain.byteCount){i->if(i%gain.rowBytes<gw)127 else 3}
                        gain.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
                    }else{
                        val r=Random(547188)
                        gain.setPixels(IntArray(gw*gh){ if(kind=="repeat-rgb")0xffacc86e.toInt()
                            else 0xff000000.toInt() or r.nextInt(1 shl 24) },0,gw,0,0,gw,gh)
                    }
                    val gm=Gainmap(gain)
                    gm.setRatioMin(1f,1f,1f);gm.setRatioMax(4f,5f,6f)
                    gm.setGamma(.73f,1.25f,.9f);gm.setEpsilonSdr(.001f,.002f,.003f)
                    gm.setEpsilonHdr(.003f,.002f,.001f)
                    gm.displayRatioForFullHdr=4f;gm.minDisplayRatioForHdrTransition=1f
                    base.gainmap=gm
                    val extracted=checkNotNull(tryExtractGainMap(base))
                    val expected=FloatArray(w*h*3)
                    convertSdrBandWithGainMap(pixels,w,h,0,h,extracted.pixels,gw,gh,
                        extracted.singleChannel,extracted.params,lut,matrix,expected,
                        alphaPlane=extracted.alphaPlane)
                    val timing=DecodeTimings()
                    bitmapToLinearProPhoto(base,timings=timing).use{image->
                        assertTrue("$kind must reconstruct actual HDR",timing.reconstructedHdrGainMap)
                        assertEquals("$kind route",kind!="random-rgb",timing.usedRepeatedGainMapKernel)
                        assertEquals(JpegHdrInputEvidence.RECONSTRUCTED,timing.jpegHdrEvidence)
                        image.acquireDataLease().use{lease->
                            val result=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                            assertEquals(expected.size,result.remaining())
                            for(i in expected.indices)if(expected[i].toRawBits()!=result.get().toRawBits())
                                fail("$kind actual image differs at sample $i")
                        }
                    }
                }finally{base.gainmap=null;gain.recycle()}
            }
        }finally{base.recycle()}
    }
}

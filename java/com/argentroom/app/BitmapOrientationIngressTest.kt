// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.editor.*
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import com.argentroom.engine.LinearImage
import com.argentroom.libraw.WhiteBalance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Genuine Android BitmapFactory JPEG decode and ExifInterface on the host.
 * The NDK fusion itself has independent CPU and device-side acceptance tests;
 * Robolectric must exercise the real old fallback without a JNI fiction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitmapOrientationIngressTest {
    private data class Frame(val width:Int,val height:Int,val words:IntArray)
    private fun capture(image:LinearImage):Frame = image.use {
        it.acquireDataLease().use { l ->
            val p=l.data.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer()
            Frame(it.width,it.height,IntArray(p.remaining()){p.get()})
        }
    }
    private fun equal(a:Frame,b:Frame,message:String) {
        assertEquals(message,a.width,b.width);assertEquals(message,a.height,b.height)
        assertArrayEquals(message,a.words,b.words)
    }
    private fun raster(space:ColorSpace,alpha:Boolean=false):Bitmap {
        val bitmap=Bitmap.createBitmap(37,29,Bitmap.Config.ARGB_8888,alpha,space)
        val pixels=ByteBuffer.allocate(bitmap.byteCount).order(ByteOrder.nativeOrder())
        for(y in 0 until bitmap.height)for(x in 0 until bitmap.width){
            val a=if(alpha && (x+y)%5==0)128 else 255
            pixels.putInt((a shl 24) or ((x*17+y*7 and 255) shl 16) or ((y*23+x*11 and 255) shl 8) or (x*3+y*19 and 255))
        }
        pixels.rewind();bitmap.copyPixelsFromBuffer(pixels);return bitmap
    }
    @Test fun actualJpegAllExifAndManualTurnsMatchOriginalPipeline()=runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        for(name in listOf(ColorSpace.Named.SRGB,ColorSpace.Named.DISPLAY_P3)){
            val bitmap=raster(ColorSpace.get(name))
            try {
                for(tag in 1..8){
                    val file=File.createTempFile("arg-orient-",".jpg",ctx.cacheDir)
                    try{
                        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,100,it)) }
                        ExifInterface(file).apply{setAttribute(ExifInterface.TAG_ORIENTATION,tag.toString());saveAttributes()}
                        val bytes=file.readBytes();val uri=Uri.fromFile(file)
                        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                        BitmapFactory.decodeFile(file.path,bounds)
                        assertEquals(bitmap.width,bounds.outWidth);assertEquals(bitmap.height,bounds.outHeight)
                        if(name==ColorSpace.Named.DISPLAY_P3)assertTrue("actual encoded JPEG profile",bounds.outColorSpace?.isWideGamut==true)
                        val exif=readExifOrientation(ctx,uri);assertEquals(ExifOrientation.fromExif(tag),exif)
                        for(manual in SourceRotation.entries){
                            val expected=capture(decodeToLinearProPhoto(ctx,uri,128).orientedForDecode(exif,manual))
                            val timing=DecodeTimings()
                            val actual=capture(decodeToLinearProPhoto(ctx,uri,128,exif=exif,manual=manual,timings=timing))
                            equal(expected,actual,"$name EXIF=$tag manual=$manual")
                            assertEquals(exif.rotation.then(manual).degrees,timing.orientationDegrees)
                            assertEquals(exif.flipH,timing.orientationMirrored)
                            // Real production source decoder must not apply the
                            // orientation a second time after ingress.
                            val request=SourceDecodeRequest(ctx,uri,SourceKind.PHOTO,false,WhiteBalance.AS_SHOT,
                                6504f,1f,manual,0f,0f,false,"kodak_portra_400")
                            equal(expected,capture(decodeSourceRequest(request,128,Dispatchers.Unconfined).image),
                                "source decoder applied geometry exactly once")
                        }
                        assertArrayEquals(bytes,file.readBytes())
                    }finally{file.delete()}
                }
            }finally{bitmap.recycle()}
        }
    }

    @Test fun transparentAndRealGainmapNeverEnterOpaqueFusion() {
        val srgb=ColorSpace.get(ColorSpace.Named.SRGB)
        val exif=ExifOrientation(SourceRotation.CW270,true)
        val manual=SourceRotation.CW180
        val transparent=raster(srgb,alpha=true)
        val base=raster(srgb)
        val gain=Bitmap.createBitmap(7,5,Bitmap.Config.ARGB_8888,false,srgb)
        try{
            gain.eraseColor(0xff9f9f9f.toInt())
            val map=Gainmap(gain)
            map.setRatioMin(1f,1f,1f);map.setRatioMax(4f,4f,4f)
            map.setGamma(1f,1f,1f);map.setEpsilonSdr(0f,0f,0f);map.setEpsilonHdr(0f,0f,0f)
            map.displayRatioForFullHdr=4f;map.minDisplayRatioForHdrTransition=1f
            base.gainmap=map;assertTrue(base.hasGainmap())
            for(source in listOf(transparent,base)){
                val before=DecodeTimings()
                val expected=capture(bitmapToLinearProPhoto(source,timings=before).orientedForDecode(exif,manual))
                val timing=DecodeTimings()
                val result=capture(bitmapToOrientedLinearProPhoto(source,exif,manual,timings=timing))
                equal(expected,result,"transparent/HDR preserved")
                assertFalse(timing.fusedOrientation)
                assertEquals(before.reconstructedHdrGainMap,timing.reconstructedHdrGainMap)
                if(source===base) assertTrue("real actual Gainmap reconstruction",timing.reconstructedHdrGainMap)
                assertFalse(source.isRecycled)
            }
        }finally{transparent.recycle();base.recycle();gain.recycle()}
    }

    @Test fun ownedSourceIsRecycledOnCancellationAndLegacyHandoff(){
        val bitmap=raster(ColorSpace.get(ColorSpace.Named.SRGB))
        try{
            bitmapToOrientedLinearProPhoto(bitmap,ExifOrientation(SourceRotation.CW90,false),
                SourceRotation.NONE,isCancelled={true},ownsSourceBitmap=true)
            fail("expected cancellation")
        }catch(_:CancellationException){}
        assertTrue(bitmap.isRecycled)
        val next=raster(ColorSpace.get(ColorSpace.Named.SRGB))
        bitmapToOrientedLinearProPhoto(next,ExifOrientation(SourceRotation.CW270,true),
            SourceRotation.CW180,allowFused=false,ownsSourceBitmap=true).use{image->
            assertTrue(next.isRecycled);assertEquals(29,image.width);assertEquals(37,image.height)
        }
    }
}

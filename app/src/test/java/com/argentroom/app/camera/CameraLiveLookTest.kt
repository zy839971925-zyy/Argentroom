// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace as AndroidColorSpace
import android.graphics.Paint
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.bitmapToLinearProPhoto
import com.argentroom.app.render.simResultToBitmapGraded
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SpektraEngine
import java.io.File
import java.io.DataOutputStream
import java.security.MessageDigest
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraLiveLookTest {
    private fun pixels(b:Bitmap):IntArray=IntArray(b.width*b.height).also{
        b.getPixels(it,0,b.width,0,0,b.width,b.height)
    }
    private data class Error(val mean:Double,val p95:Int,val max:Int)
    private fun error(a:IntArray,b:IntArray):Error {
        require(a.size==b.size && a.isNotEmpty())
        val d=IntArray(a.size*3)
        for(i in a.indices)for(c in 0..2){val s=c*8
            d[i*3+c]=abs(((a[i] ushr s) and 255)-((b[i] ushr s) and 255))}
        d.sort()
        return Error(d.average(),d[(d.size*.95).toInt().coerceAtMost(d.lastIndex)],d.last())
    }
    private fun pack(file:File,width:Int,height:Int,pixels:IntArray) {
        require(width*height==pixels.size)
        file.parentFile!!.mkdirs()
        DataOutputStream(file.outputStream().buffered()).use{out->
            out.writeInt(width);out.writeInt(height)
            pixels.forEach(out::writeInt)
        }
    }
    private fun writeHardwareProof(film:String,source:Bitmap,table:CameraLiveLookTable,expected:IntArray) {
        // RuntimeShader draws only on Android hardware Canvas; a JVM
        // software Canvas cannot prove it. Emit exact source, table and
        // independently calculated expectations for a disposable real
        // API35 HardwareBufferRenderer test (no shipping code/keys).
        val out=File("build/reports/camera-live-look/gpu-proof")
        pack(File(out,"$film-input.argb"),source.width,source.height,pixels(source))
        pack(File(out,"$film-expected.argb"),source.width,source.height,expected)
        val bmp=table.bitmap()
        try{pack(File(out,"$film-atlas.argb"),bmp.width,bmp.height,pixels(bmp))}
        finally{bmp.recycle()}
        val p3=AndroidColorSpace.get(AndroidColorSpace.Named.DISPLAY_P3)
        val connector=AndroidColorSpace.connect(p3,
            AndroidColorSpace.get(AndroidColorSpace.Named.LINEAR_EXTENDED_SRGB))
        val wide=Bitmap.createBitmap(24,4,Bitmap.Config.RGBA_F16,true,p3)
        try {
            val patches=listOf(floatArrayOf(1f,0f,0f),floatArrayOf(0f,1f,0f),
                floatArrayOf(0f,0f,1f),floatArrayOf(1f,.3f,0f),
                floatArrayOf(.1f,.95f,.4f),floatArrayOf(.4f,.3f,.6f))
            val canvas=Canvas(wide)
            for((x,color) in patches.withIndex()){
                canvas.drawRect((x*4).toFloat(),0f,(x*4+4).toFloat(),4f,
                    Paint().apply { setColor(android.graphics.Color.pack(color[0],color[1],color[2],1f,p3)) })
            }
            var outside=0
            val wideExpected=IntArray(wide.width*wide.height){i->
                val c=wide.getColor(i%wide.width,i/wide.width)
                val linear=connector.transform(floatArrayOf(c.red(),c.green(),c.blue()))
                if(linear.any{it<0f||it>1f})outside++
                table.sampleLinearSrgb(linear[0],linear[1],linear[2])
            }
            assertTrue("actual P3 source outside sRGB",outside>0)
            pack(File(out,"$film-p3-expected.argb"),wide.width,wide.height,wideExpected)
            println("CAMERA_LIVE_WIDE_EXPECTATION film=$film outsideSrgb=$outside")
        } finally {wide.recycle()}
    }

    @Test fun actualFilmAndPaperCubeVersusIndependentPointwiseNativeRenderOnRealIspJpeg() {
        val assets=System.getenv("ARGENTROOM_JPEG_HOST_ENGINE_ASSETS")
        val fixture=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")?.let{File(it,"indoor-0006.jpg")}
        if(System.getenv("ARGENTROOM_CAMERA_LIVE_LOOK_PROOF")=="1"){assertNotNull(assets);assertNotNull(fixture)}
        else assumeTrue("requires pinned native JNI and actual physical-camera source",assets!=null&&fixture!=null)
        val sourceFile=checkNotNull(fixture)
        val hash=MessageDigest.getInstance("SHA-256").digest(sourceFile.readBytes()).joinToString(""){"%02x".format(it)}
        assertEquals("b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137",hash)
        val decoded=checkNotNull(BitmapFactory.decodeFile(sourceFile.path,BitmapFactory.Options().apply{inSampleSize=8}))
        val srgb=AndroidColorSpace.get(AndroidColorSpace.Named.SRGB)
        val source=Bitmap.createBitmap(96,72,Bitmap.Config.ARGB_8888,true,srgb)
        Canvas(source).drawBitmap(decoded,null,android.graphics.Rect(0,0,96,72),Paint(Paint.FILTER_BITMAP_FLAG))
        decoded.recycle()
        val samples=pixels(source)
        val variants=listOf(
            Triple("fujifilm_velvia_100",true,0f),
            Triple("kodak_portra_400",false,0f),
            Triple("cinestill_800t",false,.7f),
        )
        try {
            SpektraEngine(checkNotNull(assets)).use{engine->
                for((film,positive,ev) in variants){
                    val state=ParamsState().apply{
                        filmProfile=film;printProfile="kodak_2383";scanFilm=positive
                        outputColorSpace=ColorSpace.SRGB;savingCctfEncoding=true
                        exposureCompensationEv=ev;autoExposure=true
                        // Confirm a post-engine pointwise grade is also baked.
                        saturation=if(film=="kodak_portra_400")12f else 0f
                        vibrance=if(film=="kodak_portra_400")8f else 0f
                    }
                    val config=CameraLiveLookConfig.from(state)
                    assertFalse(config.params.camera.autoExposure)
                    assertEquals(ev,config.params.camera.exposureCompensationEv,0f)
                    assertFalse(config.params.filmRender.grain.active)
                    assertFalse(config.params.filmRender.halation.active)
                    assertFalse(config.params.io.crop)
                    assertTrue(state.autoExposure) // Never mutate the shot settings.
                    val start=System.nanoTime()
                    val bake=engine.bakeCubeLut(config.params,CameraLiveLookTable.DIMENSION,SpektraEngine.SHAPER_SRGB)
                    val table=parseCameraLookTable(bake.text,config)
                    val bakeMs=(System.nanoTime()-start)/1e6
                    bake.reportOutcome(AppRenderOutcome.CONSUMED)
                    val direct=bitmapToLinearProPhoto(source).use{img->
                        engine.simulate(img,config.params).use{result->
                            simResultToBitmapGraded(result,true,config.saturation,config.vibrance,config.gamut,
                                filmicLc=config.filmicLc).also{result.reportOutcome(AppRenderOutcome.CONSUMED)}
                        }
                    }
                    val approximate=IntArray(samples.size){table.sampleSrgb(samples[it])}
                    val ref=pixels(direct);direct.recycle()
                    val interpolation=error(approximate,ref)
                    println("CAMERA_LIVE_LUT film=$film paper=${config.params.printProfile} ev=$ev dimension=${table.size} input=actual_isp_srgb size=96x72 bakeMs=$bakeMs rawVsPreview=false nativePointwiseError=$interpolation")
                    assertTrue("native pointwise oracle $film: $interpolation",interpolation.mean<=3.0 && interpolation.p95<=8)
                    assertTrue("a real colour effect",error(approximate,samples).mean>3.0)
                    // Constructor compiles actual AGSL / uniforms on
                    // native Skia. Rasterization is separately hardware-only.
                    CameraLiveLookShader.shader(table)
                    writeHardwareProof(film,source,table,approximate)
                }
            }
        } finally{source.recycle()}
    }

    @Test fun atlasBoundsIdentityAndNonFiniteGuard() {
        assertThrows(IllegalArgumentException::class.java){
            CameraLiveLookTable.fromBlueFastCube(2,FloatArray(24){Float.NaN})
        }
        // Blue varies fastest in the engine. Distinct outputs on each axis
        // detect accidental R/B swaps even without a native engine.
        val n=2;val rgb=FloatArray(24)
        for(r in 0..1)for(g in 0..1)for(b in 0..1){
            val i=((r*n+g)*n+b)*3
            rgb[i]=r.toFloat();rgb[i+1]=g.toFloat();rgb[i+2]=b.toFloat()
        }
        val table=CameraLiveLookTable.fromBlueFastCube(2,rgb)
        assertEquals(0xff000000.toInt(),table.sampleSrgb(0xff000000.toInt()))
        assertEquals(0xffffffff.toInt(),table.sampleSrgb(0xffffffff.toInt()))
        val red=table.sampleSrgb(0xffff0000.toInt())
        assertTrue(((red ushr 16)and 255)>((red ushr 8)and 255))
        assertTrue(((red ushr 16)and 255)>(red and 255))
    }
}

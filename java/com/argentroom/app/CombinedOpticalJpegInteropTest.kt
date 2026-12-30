// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.ColorSpace as AndroidColorSpace
import android.net.Uri
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.render.BitmapInputProfile
import com.argentroom.app.render.JpegHdrInputEvidence
import com.argentroom.app.source.SourceDecodeRequest
import com.argentroom.app.source.SourceKind
import com.argentroom.app.source.decodeSourceRequest
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraEngine
import com.argentroom.engine.SpektraParams
import com.argentroom.libraw.WhiteBalance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CombinedOpticalJpegInteropTest {
    private fun digest(file:File):String=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    private fun pixels(input:LinearImage):FloatArray=input.acquireDataLease().use{
        val f=it.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        FloatArray(f.remaining()).also{out->f.get(out)}
    }
    private fun sameBits(a:FloatArray,b:FloatArray){
        assertEquals(a.size,b.size)
        for(i in a.indices)assertEquals("pixel word $i",a[i].toRawBits(),b[i].toRawBits())
    }
    private fun diff(a:FloatArray,b:FloatArray):Pair<Double,Double>{
        require(a.size==b.size)
        var high=0.0;var sum=0.0
        for(i in a.indices){
            assertTrue(a[i].isFinite()&&b[i].isFinite())
            val d=abs(a[i].toDouble()-b[i]);high=maxOf(high,d);sum+=d*d
        }
        return high to sqrt(sum/a.size)
    }
    @Test fun actualTaggedJpegEntersSamePhysicalPrintForCameraAndGallery()=runBlocking{
        val dir=System.getenv("ARGENTROOM_COMBINED_JPEG")
        val assets=System.getenv("ARGENTROOM_COMBINED_ENGINE")
        if(System.getenv("ARGENTROOM_COMBINED_REQUIRED")=="1"){
            assertNotNull(dir);assertNotNull(assets)
        }else assumeTrue("Directed proof supplies actual tagged JPEG and native JNI",dir!=null&&assets!=null)
        val root=File(checkNotNull(dir))
        val original=File(root,"actual-original.jpg")
        val derivative=File(root,"real-scene-p3.jpg")
        val originalSha=digest(original);val derivativeSha=digest(derivative)
        assertEquals("10d5c5e7b830546ef60c1166aa72870a265d5e7ef65baf96e92f246c530e273d",originalSha)
        // Actual independently encoded ICC derivative, not a retag of sRGB code values.
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(derivative.path,bounds)
        val options=BitmapFactory.Options().apply{inPreferredConfig=android.graphics.Bitmap.Config.ARGB_8888}
        BitmapInputProfile.request(bounds,options)
        val tagged=requireNotNull(BitmapFactory.decodeFile(derivative.path,options))
        try {
            val actual = requireNotNull(BitmapInputProfile.table(tagged.colorSpace))
            val expected = requireNotNull(BitmapInputProfile.table(AndroidColorSpace.get(AndroidColorSpace.Named.DISPLAY_P3)))
            assertEquals(actual.size,expected.size)
            assertTrue("actual decoded ICC must retain the P3 matrix/TRC rather than sRGB",
                actual.indices.maxOf{abs(actual[it]-expected[it])}<.003f)
            println("COMBINED_P3 actualTag=${tagged.colorSpace?.name} id=${tagged.colorSpace?.id}")
        } finally {tagged.recycle()}
        val ctx=RuntimeEnvironment.getApplication()
        fun request(file:File,camera:Boolean)=SourceDecodeRequest(ctx,Uri.fromFile(file),SourceKind.PHOTO,false,
            WhiteBalance.AS_SHOT,6500f,0f,SourceRotation.NONE,0f,0f,false,"kodak_portra_400",
            jpegBaseOnly=camera,cameraJpegPixelLimit=if(camera)12_000_000L else null)
        val s=ParamsState().apply {
            filmProfile="kodak_portra_400";printProfile="kodak_portra_endura"
            scanFilm=false;digitalIntermediate=false;autoExposure=false
            filmGammaFactor=.7f;printGammaFactor=1.4f;exposureCompensationEv=2f
            enlargerLensBlur=20f;printMidgrayReferenceModelVersion=1
            printExposureCompensation=true;filmFormatMm=8f
            grainActive=false;halationActive=false;glareActive=false;couplersActive=false
            scanLensBlur=0f;scanUnsharpMask=0f to 0f;extendedDynamicRange=false
            outputColorSpace=ColorSpace.SRGB;savingCctfEncoding=true
        }
        val historicalJson=Presets.encode(s).apply{
            getJSONObject("enlarger").remove("lensBlurModelVersion")
            getJSONObject("print").remove("midgrayReferenceModelVersion")
        }
        val historical=ParamsState().also{Presets.decode(historicalJson,it)}
        assertEquals(0f,historical.toParams().enlarger.effectiveLensBlur,0f)
        assertEquals(0,historical.toParams().printRender.midgrayReferenceModelVersion)
        fun params(v:ParamsState,fast:Boolean):SpektraParams=v.toParams(previewMaxSizeOverride=640).let{
            it.copy(settings=it.settings.copy(fastRender=fast,gpuPreview=false,gpuExport=false,
                useEnlargerLut=false,useScannerLut=false,fastExportNoise=false))
        }
        val gallery=decodeSourceRequest(request(derivative,false),640,Dispatchers.Default)
        val camera=decodeSourceRequest(request(derivative,true),640,Dispatchers.Default)
        val ordinary=decodeSourceRequest(request(original,false),640,Dispatchers.Default)
        try {
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,gallery.jpegHdrEvidence)
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,camera.jpegHdrEvidence)
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,ordinary.jpegHdrEvidence)
            assertFalse(gallery.usedPlatformFallback);assertFalse(camera.usedPlatformFallback)
            assertEquals(gallery.image.width,camera.image.width);assertEquals(gallery.image.height,camera.image.height)
            sameBits(pixels(gallery.image),pixels(camera.image))
            SpektraEngine(checkNotNull(assets)).use{engine->
                fun render(input:LinearImage,p:SpektraParams):FloatArray=engine.simulate(input,p).use{result->
                    assertEquals(input.width,result.width);assertEquals(input.height,result.height)
                    result.acquireDataLease().use{lease->
                        val f=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                        FloatArray(f.remaining()).also{v->f.get(v);result.reportOutcome(AppRenderOutcome.CONSUMED)}
                    }
                }
                val old=render(gallery.image,params(historical,false))
                val exact=render(gallery.image,params(s,false))
                val fast=render(gallery.image,params(s,true))
                val cameraPrint=render(camera.image,params(s,false))
                sameBits(exact,cameraPrint)
                val effect=diff(old,exact)
                val error=diff(exact,fast)
                println("COMBINED_REAL_JPEG P3 source=${gallery.image.width}x${gallery.image.height} ordinary=${ordinary.image.width}x${ordinary.image.height} camera gallery exact word equality=true optical effect=$effect fastExact=$error")
                assertTrue("both versioned models must have an actual optical effect",effect.first>.01)
                assertTrue("Fast/Exact combined real photograph bound $error",error.first<.008&&error.second<.0008)
                // The actual original (not only a generated ICC derivative) also
                // goes through the ordinary entry and same physical settings.
                val realOriginal=render(ordinary.image,params(s,false))
                assertTrue(realOriginal.isNotEmpty()&&realOriginal.all{it.isFinite()})
            }
            assertEquals(originalSha,digest(original));assertEquals(derivativeSha,digest(derivative))
        }finally{gallery.image.close();camera.image.close();ordinary.image.close()}
    }
}

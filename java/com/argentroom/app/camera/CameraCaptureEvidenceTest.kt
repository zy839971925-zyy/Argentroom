// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.render.engineCropBox
import com.argentroom.app.source.SourceDecodeRequest
import com.argentroom.app.source.SourceKind
import com.argentroom.app.source.decodeSourceRequest
import com.argentroom.engine.ColorSpace
import com.argentroom.libraw.RawDecoderRoute
import com.argentroom.libraw.RawPacking
import com.argentroom.libraw.RawPixelLayout
import com.argentroom.libraw.WhiteBalance
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],manifest=Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraCaptureEvidenceTest {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val settings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.BALANCED,
        ColorSpace.SRGB,95,FrameSpec.NONE,false,true,true,pixelLimit=CameraPixelLimit.MP12)
    private fun actualJpeg(file:File,w:Int,h:Int){
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try{
            bitmap.eraseColor(android.graphics.Color.rgb(119,145,194))
            file.outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it))}
        }finally{bitmap.recycle()}
    }
    @Test fun realJpegEncodedBoundsAndOrientationAreDistinctFromActualDecodedGeometry():Unit=runBlocking{
        val original=File(ctx.cacheDir,"capture-facts.jpg");val print=File(ctx.cacheDir,"capture-print.jpg")
        actualJpeg(original,1200,900)
        ExifInterface(original).apply{
            setAttribute(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_FOCAL_LENGTH,"27/4")
            setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,"24")
            saveAttributes()
        }
        val originalHash=MessageDigest.getInstance("SHA-256").digest(original.readBytes())
        val request=SourceDecodeRequest(ctx,Uri.fromFile(original),SourceKind.PHOTO,false,
            WhiteBalance.AS_SHOT,6504f,1f,SourceRotation.NONE,0f,0f,false,"fujifilm_velvia_100",jpegBaseOnly=true)
        val fact=CameraAttemptFacts(CaptureActualInput.JPEG,CaptureFallback.RAW_GEOMETRY)
        decodeSourceRequest(request,640,Dispatchers.Default).image.use{image->
            assertEquals(CaptureExtent(480,640),CaptureExtent(image.width,image.height))
            val crop=engineCropBox(image.width,image.height,.5f to .5f,.7f to .7f)
            fact.decoded=CaptureDecodedGeometry(CaptureExtent(image.width,image.height),CaptureExtent(crop.width,crop.height))
            // Independent actual staged JPEG header, with an outer border.
            fact.rendered=CaptureRenderGeometry(CaptureExtent(crop.width,crop.height),CaptureExtent(400,400),CaptureExtent(432,448))
            actualJpeg(print,432,448)
            fact.encoded=encodedImageExtent(print)
        }
        val report=checkNotNull(fact.report(settings,original))
        assertEquals(CaptureExtent(1200,900),report.sourceHeader.jpegFile)
        assertEquals(6.75f,report.sourceHeader.focalMm!!,.001f)
        assertEquals(24,report.sourceHeader.equivalentMm)
        assertEquals(CaptureExtent(480,640),report.decode.decoded)
        assertEquals(CaptureExtent(448,448),report.decode.linearCrop)
        assertEquals(CaptureExtent(432,448),report.encoded)
        assertEquals(report,CameraCaptureReport.read(report.json()))
        assertArrayEquals(originalHash,MessageDigest.getInstance("SHA-256").digest(original.readBytes()))
        original.delete();print.delete()
    }

    @Test fun noLateNativeRawFactCanPolluteSubsequentJpegAndNoUnknownPrecisionIsInvented(){
        val raw=CameraAttemptFacts(CaptureActualInput.DNG,CaptureFallback.NONE)
        val jpeg=CameraAttemptFacts(CaptureActualInput.JPEG,CaptureFallback.RAW_MEMORY)
        raw.precision=CaptureRawPrecision(RawDecoderRoute.LIBRAW_NATIVE,RawPixelLayout.LINEAR,RawPacking.LOSSY_COMPRESSED,
            16,8,16,false,1)
        val geom=CaptureDecodedGeometry(CaptureExtent(640,480),CaptureExtent(640,480))
        val renders=CaptureRenderGeometry(CaptureExtent(640,480),CaptureExtent(640,480),CaptureExtent(650,500))
        jpeg.decoded=geom;jpeg.rendered=renders;jpeg.encoded=CaptureExtent(650,500)
        val file=File(ctx.cacheDir,"fallback-evidence.jpg");actualJpeg(file,640,480)
        val fallback=checkNotNull(jpeg.report(settings,file))
        assertEquals(CaptureActualInput.JPEG,fallback.input)
        assertEquals(CaptureFallback.RAW_MEMORY,fallback.fallback)
        assertNull(fallback.rawPrecision)
        assertNull(raw.decoded);assertNull(raw.report(settings,file))
        assertNull(CameraCaptureReport.read(JSONObject(fallback.json().toString()).put("version",99)))
        assertNull(CameraCaptureReport.read(JSONObject(fallback.json().toString()).put("decoded",org.json.JSONArray().put(0).put(100))))
        file.delete()
    }

    @Test fun developExposureOptionalFieldsAreExactAndNeverInventUnknownMeasurements(){
        val file=File(ctx.cacheDir,"exposure-receipt.jpg");actualJpeg(file,64,48)
        val p=com.argentroom.engine.CameraParams(exposureCompensationEv=.75f,autoExposureMethod="spot_point",
            autoExposureLocked=true,autoExposureLockEv=-1.25f,meteringPoint=.3f to .7f,meteringPointRotation=0)
        val fact=CameraAttemptFacts(CaptureActualInput.JPEG,CaptureFallback.NONE)
        fact.observeDevelopExposure(p)
        val extent=CaptureExtent(64,48)
        fact.decoded=CaptureDecodedGeometry(extent,extent)
        fact.rendered=CaptureRenderGeometry(extent,extent,extent);fact.encoded=extent
        val report=checkNotNull(fact.report(settings,file))
        val actual=report.developExposure!!
        assertEquals(SpCameraMetering.SPOT_POINT,actual.mode)
        assertEquals(.75f,actual.filmCompensationEv)
        assertEquals(com.argentroom.app.look.ExposureMeterAnchor("spot_point",-1.25f,.3f,.7f,0),actual.frozen)
        assertEquals(report,CameraCaptureReport.read(report.json()))
        val old=report.copy(developExposure=null)
        assertEquals(old,CameraCaptureReport.read(report.json().apply{remove("developExposure")}))
        for(bad in listOf(
            actual.json().put("filmEV","0.75"),
            actual.json().put("mode","unknown"),
            actual.json().apply{getJSONObject("frozen").put("x",2)},
            actual.json().apply{getJSONObject("frozen").put("ev","-1.25")},
            actual.json().apply{getJSONObject("frozen").put("rotation",90.5)},
            actual.json().put("mode","AVERAGE"),
        )) assertEquals(old,CameraCaptureReport.read(report.json().put("developExposure",bad)))
        val rawAttempt=CameraAttemptFacts(CaptureActualInput.DNG,CaptureFallback.NONE)
        rawAttempt.observeDevelopExposure(p.copy(autoExposureLockEv=-3f))
        assertEquals(actual,fact.developExposure)
        val off=CaptureDevelopExposure.from(p.copy(autoExposure=false))!!
        assertEquals(SpCameraMetering.OFF,off.mode);assertNull(off.frozen)
        val oldStyle=CaptureDevelopExposure.from(p.copy(autoExposureMethod="center_weighted",autoExposureLocked=false))!!
        assertEquals(SpCameraMetering.CENTER_WEIGHTED,oldStyle.mode);assertNull(oldStyle.frozen)
        assertNull(CaptureDevelopExposure.from(p.copy(autoExposureMethod="unknown")))
        assertNull(CaptureDevelopExposure.from(p.copy(meteringPoint=null)))
        file.delete()
    }

    @Test fun nativeMaximumRequestAndActualDecodedSizeRemainSeparate(){
        val choice=CameraShutterEvidence(CapturePlanRoute.MAX_NATIVE,true,false,3.4f,3.4f,23,23,6.4f,CaptureExtent(8192,6144))
        val fact=CameraAttemptFacts(CaptureActualInput.DNG,CaptureFallback.NONE)
        val actual=CaptureExtent(6144,8192)
        val extent=CameraRawFraming(3.4f,listOf(8192 to 6144),6.4f,true).extent(actual.width.toFloat()/actual.height,false)
        val crop=engineCropBox(actual.width,actual.height,.5f to .5f,extent)
        val effective=CaptureExtent(crop.width,crop.height)
        fact.decoded=CaptureDecodedGeometry(actual,effective)
        fact.rendered=CaptureRenderGeometry(effective,effective,CaptureExtent(effective.width+100,effective.height+100))
        fact.encoded=fact.rendered!!.canvas
        val s=settings.copy(shutterEvidence=choice,rawFraming=CameraRawFraming(3.4f,listOf(8192 to 6144),6.4f,true))
        // Fixture is a genuine JPEG; a DNG observation never reads its
        // primary/thumbnail dimensions as sensor information.
        val mockHeader=File(ctx.cacheDir,"metadata-only.jpg");actualJpeg(mockHeader,32,24)
        val report=checkNotNull(fact.report(s,mockHeader))
        assertEquals(CaptureExtent(8192,6144),report.choice!!.requestedMaximum)
        assertEquals(CaptureExtent(6144,8192),report.decode.decoded)
        assertTrue(effective.pixels<5_000_000);assertTrue(effective.pixels>4_000_000)
        assertNull(report.sourceHeader.jpegFile)
        assertNull(report.rawPrecision)
        assertEquals(report,CameraCaptureReport.read(report.json()))
        mockHeader.delete()
    }
    @Test fun realNativeFactsAreOptionalAndSeparateFromPlannedAndDecodedState(){
        val native=checkNotNull(CameraNativeEvidence.from(com.argentroom.app.camera.maxraw.NativeRawReceipt(
            com.argentroom.app.camera.maxraw.RawSize(4080,3072),"0","2",900_000L,6.81f,0,false,6)))
        assertEquals(CaptureExtent(4080,3072),native.raw)
        assertEquals(native,CameraNativeEvidence.read(native.json()))
        assertNull(CameraNativeEvidence.read(JSONObject(native.json().toString()).put("pixelMode",1)))
        val choice=CameraShutterEvidence(CapturePlanRoute.NATIVE_RAW,true,false,2f,2f,23,23,6.81f,null)
        val spot=CameraFilmSpot(.3f,.7f,.75f)
        val snapshot=settings.copy(shutterEvidence=choice,nativeCapture=native,filmSpot=spot,
            rawFraming=CameraRawFraming(2f,listOf(4080 to 3072),6.81f,true,6))
        assertEquals(snapshot,CameraShotSettings.decode(snapshot.encode()))
        // Combined feature integration: either optional version-3 field
        // may be absent in an earlier durable queue record. The two distinct
        // meters and the genuine native capture receipt must never collide.
        val withoutNative=checkNotNull(CameraShotSettings.decode(JSONObject(snapshot.encode()).apply{remove("nativeCapture")}.toString()))
        assertNull(withoutNative.nativeCapture);assertEquals(spot,withoutNative.filmSpot)
        val withoutSpot=checkNotNull(CameraShotSettings.decode(JSONObject(snapshot.encode()).apply{remove("filmSpot")}.toString()))
        assertNull(withoutSpot.filmSpot);assertEquals(native,withoutSpot.nativeCapture)
        val geometry=CaptureDecodedGeometry(CaptureExtent(3056,4064),CaptureExtent(1528,2032))
        val fact=CameraAttemptFacts(CaptureActualInput.DNG,CaptureFallback.NONE)
        fact.decoded=geometry
        fact.rendered=CaptureRenderGeometry(geometry.linearCrop,geometry.linearCrop,geometry.linearCrop)
        fact.encoded=geometry.linearCrop
        val f=File(ctx.cacheDir,"native-fact-header.jpg");actualJpeg(f,32,24)
        val report=checkNotNull(fact.report(snapshot,f))
        assertEquals(native,report.nativeCapture)
        assertEquals(geometry,report.decode)
        assertEquals(report,CameraCaptureReport.read(report.json()))
        f.delete()
    }
    @Test fun actualDngCalibrationIsOptionalAndCannotPolluteJpegReceipt(){
        val path=System.getenv("ARGENTROOM_DNG_CALIBRATION_FIXTURES")
        org.junit.Assume.assumeTrue("public DNG fixtures enabled in dedicated CI",!path.isNullOrBlank())
        val raw=File(requireNotNull(path),"indoor-merged.dng")
        val before=MessageDigest.getInstance("SHA-256").digest(raw.readBytes())
        val fact=CameraAttemptFacts(CaptureActualInput.DNG,CaptureFallback.NONE)
        val size=CaptureExtent(3036,4048)
        fact.decoded=CaptureDecodedGeometry(size,size)
        fact.rendered=CaptureRenderGeometry(size,CaptureExtent(2997,3996),CaptureExtent(2997,3996))
        fact.encoded=fact.rendered!!.canvas
        val report=checkNotNull(fact.report(settings,raw))
        val calibration=checkNotNull(report.sourceHeader.rawCalibration)
        assertEquals(DngNeutral(.559055,1.0,.409449),calibration.neutral)
        assertEquals(436,calibration.iso);assertEquals(-.74,calibration.baselineExposureEv!!,0.0)
        assertEquals(17884158.0/1073741824,calibration.exposureSeconds!!,0.0)
        assertNull(calibration.whiteXY);assertNull(report.nativeCapture)
        assertEquals(report,CameraCaptureReport.read(JSONObject(report.json().toString())))
        val old=JSONObject(report.json().toString()).apply{getJSONObject("source").remove("rawCalibration")}
        assertEquals(report.copy(sourceHeader=report.sourceHeader.copy(rawCalibration=null)),CameraCaptureReport.read(old))
        val partial=JSONObject(report.json().toString()).apply{
            getJSONObject("source").getJSONObject("rawCalibration").put("neutral",org.json.JSONArray().put(0).put(1).put(1)).put("iso","436")
        }
        assertEquals(report.copy(sourceHeader=report.sourceHeader.copy(rawCalibration=calibration.copy(neutral=null,iso=null))),CameraCaptureReport.read(partial))
        val forged=JSONObject(report.json().toString()).put("input","JPEG")
        assertNull(requireNotNull(CameraCaptureReport.read(forged)).sourceHeader.rawCalibration)
        assertNull(CaptureSourceHeader.read(raw,CaptureActualInput.JPEG).rawCalibration)
        assertArrayEquals(before,MessageDigest.getInstance("SHA-256").digest(raw.readBytes()))
    }
    @Test fun anonymousDiagnosticIdSurvivesAnActualReceiptRoundTripButUntrustedTextNeverBecomesLogContent(){
        val trace=newCaptureTrace();assertNotEquals(newCaptureTrace(),trace);assertEquals(16,trace.length)
        val choice=CameraShutterEvidence(CapturePlanRoute.JPEG,false,false,null,null,null,null,null,null,trace=trace)
        assertEquals(trace,CameraShutterEvidence.read(choice.json())?.trace)
        assertNull(CameraShutterEvidence.read(choice.json().apply{put("trace","private/path/file")})?.trace)
        assertEquals(choice.copy(trace=null),CameraShutterEvidence.read(choice.json().apply{remove("trace")}))
    }
}

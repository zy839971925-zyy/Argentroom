// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.camera.maxraw.NativeExposureIntent
import com.argentroom.app.look.ExposureMeterAnchor
import com.argentroom.engine.CameraParams
import com.argentroom.libraw.RawDecoderRoute
import com.argentroom.libraw.RawPacking
import com.argentroom.libraw.RawPixelLayout
import com.argentroom.libraw.RawPrecisionDescriptor
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** The evidence is read-only. None of these dimensions authorize allocation,
 * a crop, a RAW route, or a public MediaStore write. */
internal data class CaptureExtent(val width:Int,val height:Int){
    init{require(width in 1..65535&&height in 1..65535&&width.toLong()*height<=1_000_000_000L)}
    val pixels get()=width.toLong()*height
    fun json()=JSONArray().put(width).put(height)
    companion object{
        fun of(w:Int,h:Int):CaptureExtent?=runCatching{CaptureExtent(w,h)}.getOrNull()
        fun read(array:JSONArray):CaptureExtent{
            require(array.length()==2)
            return CaptureExtent(array.getInt(0),array.getInt(1))
        }
    }
}

internal enum class CapturePlanRoute(val wire:String,val raw:Boolean=false){
    FRONT("front_camera"),UNSUPPORTED("raw_unsupported"),JPEG("user_jpeg"),
    BIND_REFUSED("raw_bind_refused"),BOUND_JPEG("bound_jpeg"),
    UNCONFIRMED("zoom_unconfirmed"),NO_LENS_RAW("active_lens_no_raw"),
    CROP("linear_raw_crop",true),OPTICAL("optical_raw",true),
    ZOOM_JPEG("non_unity_zoom_jpeg"),UNITY("unity_raw",true),
    MAX_NATIVE("native_max_raw",true), NATIVE_RAW("native_full_raw",true), NATIVE_OPTIC_RAW("native_optic_raw",true), NATIVE_JPEG("native_jpeg"), FRESH_CAMERA_X("fresh_camerax_raw",true),
    NIGHT_BURST_RAW("night_burst_raw",true), NIGHT_RAW_FRAME("night_raw_frame",true);
    companion object{
        fun read(code:String)=entries.firstOrNull{it.wire==code}
    }
}

/** Request-scoped, optional diagnostics. These are public camera route IDs
 * (not device IDs). Missing EXIF/physical results never prove a still lens.
 * No CaptureResult timestamps, paths, location, image or device serial. */
internal data class RequestedOpticReceipt(val logical:String,val child:String?,
    val seenDevice:String?,val seenChild:String?,val physicalFrame:String?) {
    companion object {
        private val safeId=Regex("[A-Za-z0-9_.:-]{1,64}")
        private fun String?.safe()=this?.takeIf{safeId.matches(it)}
        fun from(route:CameraHardwareLens?,seen:CameraOpticsObservation?):RequestedOpticReceipt? {
            val parent=route?.logicalId.safe() ?: return null
            return RequestedOpticReceipt(parent,route?.physicalId.safe(),seen?.logicalCameraId.safe(),
                seen?.physicalId.safe(),seen?.physicalOutputResultId.safe())
        }
        fun read(j:JSONObject?):RequestedOpticReceipt? {
            if(j==null)return null
            fun id(key:String)=(j.opt(key) as? String).safe()
            return RequestedOpticReceipt(id("logical")?:return null,id("child"),id("seenDevice"),
                id("seenChild"),id("physicalFrame"))
        }
    }
    fun json()=JSONObject().put("logical",logical).putNullable("child",child)
        .putNullable("seenDevice",seenDevice).putNullable("seenChild",seenChild)
        .putNullable("physicalFrame",physicalFrame)
}

/** Snapshot made with the confirmed hardware control at the shutter. The
 * observed optic is PREVIEW metadata, not proof of a still capture's lens. */
internal data class CameraShutterEvidence(
    val plan:CapturePlanRoute,
    val requestedRaw:Boolean,
    val quickJpeg:Boolean,
    val requestedZoom:Float?,
    val confirmedZoom:Float?,
    val selectedEquivalentMm:Int?,
    val previewEquivalentMm:Int?,
    val previewFocalMm:Float?,
    val requestedMaximum:CaptureExtent?,
    val requestedSensorExposure:NativeExposureIntent? = null,
    // Old snapshots were explicitly RAW-only. New ordinary CameraX shots
    // distinguish a RAW preference from the strict experimental contract.
    val strictRaw:Boolean = requestedRaw && !quickJpeg,
    val requestedOptic:RequestedOpticReceipt?=null,
    /** Optional random per-shutter ID only. No device identity, path, or capture time. */
    val trace:String?=null,
){
    init{
        require(listOfNotNull(requestedZoom,confirmedZoom).all{it.isFinite()&&it in .01f..1000f})
        require(listOfNotNull(selectedEquivalentMm,previewEquivalentMm).all{it in 1..1200})
        require(previewFocalMm==null||previewFocalMm.isFinite()&&previewFocalMm in .01f..10000f)
        require(plan!=CapturePlanRoute.MAX_NATIVE||requestedMaximum!=null)
        require(!strictRaw || requestedRaw && !quickJpeg)
        require(trace==null || validCaptureTrace(trace)!=null)
    }
    fun json()=JSONObject().put("plan",plan.wire).put("requestedRaw",requestedRaw)
        .put("quickJpeg",quickJpeg).put("strictRaw",strictRaw).putNullable("requestedZoom",requestedZoom?.toDouble())
        .putNullable("confirmedZoom",confirmedZoom?.toDouble())
        .putNullable("selectedEquivalentMm",selectedEquivalentMm)
        .putNullable("previewEquivalentMm",previewEquivalentMm)
        .putNullable("previewFocalMm",previewFocalMm?.toDouble())
        .putNullable("requestedMaximum",requestedMaximum?.json()).apply {
            requestedSensorExposure?.let { put("requestedSensorExposure",it.json()) }
            requestedOptic?.let {put("requestedOptic",it.json())}
            trace?.let{put("trace",it)}
        }
    companion object{
        fun read(json:JSONObject):CameraShutterEvidence?=runCatching{
            CameraShutterEvidence(
                requireNotNull(CapturePlanRoute.read(json.getString("plan"))),
                json.getBoolean("requestedRaw"),json.getBoolean("quickJpeg"),
                json.floatOrNull("requestedZoom"),json.floatOrNull("confirmedZoom"),
                json.intOrNull("selectedEquivalentMm"),json.intOrNull("previewEquivalentMm"),
                json.floatOrNull("previewFocalMm"),json.extentOrNull("requestedMaximum"),
                if(json.has("requestedSensorExposure")) requireNotNull(json.optJSONObject("requestedSensorExposure")?.readNativeExposure())
                    .also { require(it.index != 0) } else null,
                if(json.has("strictRaw")) requireNotNull(json.get("strictRaw") as? Boolean)
                    else json.getBoolean("requestedRaw") && !json.getBoolean("quickJpeg"),
                RequestedOpticReceipt.read(json.optJSONObject("requestedOptic")),validCaptureTrace(json.opt("trace") as? String),
            )
        }.getOrNull()
    }
}

private val tracePattern=Regex("[0-9a-f]{16}")
internal fun validCaptureTrace(value:String?)=value?.takeIf(tracePattern::matches)
internal fun newCaptureTrace()=java.util.UUID.randomUUID().toString().replace("-","").take(16)
private fun NativeExposureIntent.json() = JSONObject().put("index",index).put("numerator",numerator).put("denominator",denominator)
private fun JSONObject.readNativeExposure(): NativeExposureIntent? = runCatching {
    // JSON integer fields must actually be integral. Malformed optional
    // diagnostics are ignored without invalidating a legitimate old RAW.
    fun exact(key: String): Int {
        val value = get(key)
        require(value is Number && value.toDouble() == value.toInt().toDouble())
        return value.toInt()
    }
    NativeExposureIntent(exact("index"),exact("numerator"),exact("denominator"))
}.getOrNull()

/** Facts only from the independently validated RAW Image and the same
 * timestamp CaptureResult; persisted after successful private file sealing. */
internal data class CameraNativeEvidence(
    val raw:CaptureExtent,val cameraId:String,val physicalId:String?,
    val timestampNs:Long,val focalMm:Float,val pixelMode:Int?,val maximum:Boolean,val orientation:Int,
    val sensorExposure:NativeExposureIntent? = null,
){
    init{
        require(cameraId.length in 1..80 && (physicalId==null||physicalId.length in 1..80))
        require(timestampNs>0L&&focalMm.isFinite()&&focalMm in .01f..10000f)
        require(pixelMode==null||pixelMode in 0..1)
        require(orientation in setOf(1,3,6,8))
        require(pixelMode==null||maximum==(pixelMode==1))
    }
    fun json()=JSONObject().put("raw",raw.json()).put("cameraId",cameraId).putNullable("physicalId",physicalId)
        .put("timestampNs",timestampNs).put("focalMm",focalMm.toDouble()).putNullable("pixelMode",pixelMode)
        .put("maximum",maximum).put("orientation",orientation).apply {
            sensorExposure?.let { put("sensorExposure",it.json()) }
        }
    companion object{
        fun from(r:com.argentroom.app.camera.maxraw.NativeRawReceipt)=runCatching{
            CameraNativeEvidence(CaptureExtent(r.raw.width,r.raw.height),r.cameraId,r.physicalId,
                r.timestampNs,r.focalMm,r.reportedPixelMode,r.maximum,r.orientation,r.sensorExposure)
        }.getOrNull()
        fun read(j:JSONObject)=runCatching{
            CameraNativeEvidence(CaptureExtent.read(j.getJSONArray("raw")),j.getString("cameraId"),
                if(j.isNull("physicalId"))null else j.getString("physicalId"),j.getLong("timestampNs"),
                j.getDouble("focalMm").toFloat(),j.intOrNull("pixelMode"),j.getBoolean("maximum"),j.getInt("orientation"),
                j.optJSONObject("sensorExposure")?.readNativeExposure())
        }.getOrNull()
    }
}

/** Actual still identity for explicit native JPEG (not EXIF guess or
 * preview selection). The controller records it only after the exact
 * Image/CaptureResult match and successful encoded writer. Frame number is
 * local to that session; no image timestamp or device serial in this receipt. */
internal data class CameraNativeJpegEvidence(
    val image:CaptureExtent,val encoded:CaptureExtent,val cameraId:String,val physicalId:String?,
    val frame:Long,val focalMm:Float?,val orientation:Int,
){
    init{
        require(diagnosticOpticId(cameraId)!=null&&(physicalId==null||diagnosticOpticId(physicalId)!=null))
        require(frame>=0&&orientation in setOf(0,1,3,6,8))
        require(focalMm==null||focalMm.isFinite()&&focalMm in .01f..10000f)
        require(image==encoded||image.width==encoded.height&&image.height==encoded.width)
    }
    fun json()=JSONObject().put("image",image.json()).put("encoded",encoded.json())
        .put("cameraId",cameraId).putNullable("physicalId",physicalId).put("frame",frame)
        .putNullable("focalMm",focalMm?.toDouble()).put("orientation",orientation)
    companion object{
        fun read(j:JSONObject)=runCatching{
            CameraNativeJpegEvidence(CaptureExtent.read(j.getJSONArray("image")),CaptureExtent.read(j.getJSONArray("encoded")),
                j.getString("cameraId"),if(j.isNull("physicalId"))null else j.getString("physicalId"),
                j.getLong("frame"),j.floatOrNull("focalMm"),j.getInt("orientation"))
        }.getOrNull()
    }
}

internal enum class CaptureActualInput{DNG,JPEG}
internal enum class CaptureFallback{NONE,RAW_PAIR_UNAVAILABLE,RAW_GEOMETRY,RAW_MEMORY,RAW_DECODE}

/** An observed RAW rejection is NOT a JPEG fallback. Only the original
 * attempt may report its own typed decode failure, and an unprinted
 * request after process death cannot reconstruct this transient cause. */
internal enum class CaptureRawRejection(val legacyFallback:CaptureFallback){
    GEOMETRY(CaptureFallback.RAW_GEOMETRY),
    MEMORY(CaptureFallback.RAW_MEMORY),
    DECODE(CaptureFallback.RAW_DECODE);
    companion object{
        fun from(cause:Throwable):CaptureRawRejection=when(cause){
            is CameraRawFramingMismatch->GEOMETRY
            is OutOfMemoryError->MEMORY
            is com.argentroom.libraw.RawDecodeException->
                if(cause.status==com.argentroom.libraw.DecodeStatus.NO_MEMORY)MEMORY else DECODE
            else->DECODE
        }
    }
}

/** Read-only request facts, not proof that a print was published or a
 * particular sensor was actually used. Reuse the exact existing retained
 * shutter identity; no new receipt, decode, thumbnail, or file hash. */
internal data class CameraRequestedCapture(
    val choice:CameraShutterEvidence,
    val pixelLimit:CameraPixelLimit,
    val archivedFileKind:CaptureActualInput,
){
    companion object{
        fun read(context:android.content.Context,original:android.net.Uri):CameraRequestedCapture?{
            val request=SpCameraStorage.retainedShutter(context,original)?:return null
            val settings=request.shotSettings?:return null
            val choice=settings.shutterEvidence?:return null
            return CameraRequestedCapture(choice,settings.pixelLimit,
                if(SpCameraStorage.isDng(context,original))CaptureActualInput.DNG else CaptureActualInput.JPEG)
        }
    }
}


internal data class CaptureDecodedGeometry(val decoded:CaptureExtent,val linearCrop:CaptureExtent){
    init{require(linearCrop.width<=decoded.width&&linearCrop.height<=decoded.height)}
}

/** Actual dimensions at successive, distinct existing render/export stages.
 * The film engine can include its physical rebate in [rendered], while the
 * optional outer paper/metadata frame belongs to [canvas]. */
internal data class CaptureRenderGeometry(
    val rendered:CaptureExtent,val photo:CaptureExtent,val canvas:CaptureExtent,
){
    init{require(photo.width<=rendered.width&&photo.height<=rendered.height)}
}

/** Keep only known facts from the genuine native precision descriptor. A
 * declared/processed 16-bit DNG is not necessarily a 16-bit sensor mosaic. */
internal data class CaptureRawPrecision(
    val route:RawDecoderRoute,val layout:RawPixelLayout,val packing:RawPacking,
    val declaredBits:Int?,val effectiveBits:Int?,val processedBits:Int?,
    val halfSize:Boolean,val nativeGridStep:Int,
){
    init{
        require(route==RawDecoderRoute.LIBRAW_NATIVE||route==RawDecoderRoute.MANAGED_LINEAR)
        require(listOfNotNull(declaredBits,effectiveBits,processedBits).all{it in 1..64})
        require(nativeGridStep in 1..65535)
    }
    fun json()=JSONObject().put("route",route.name).put("layout",layout.name).put("packing",packing.name)
        .putNullable("declaredBits",declaredBits).putNullable("effectiveBits",effectiveBits)
        .putNullable("processedBits",processedBits).put("halfSize",halfSize).put("gridStep",nativeGridStep)
    companion object{
        fun from(p:RawPrecisionDescriptor):CaptureRawPrecision?=runCatching{
            CaptureRawPrecision(p.decoderRoute,p.pixelLayout,p.packing,p.declaredBitsPerSample,
                p.effectiveBitsPerSample,p.processedBitsPerSample,p.halfSizeRequested,p.outputSubsampleStep)
        }.getOrNull()
        fun read(json:JSONObject):CaptureRawPrecision?=runCatching{
            CaptureRawPrecision(RawDecoderRoute.valueOf(json.getString("route")),
                RawPixelLayout.valueOf(json.getString("layout")),RawPacking.valueOf(json.getString("packing")),
                json.intOrNull("declaredBits"),json.intOrNull("effectiveBits"),json.intOrNull("processedBits"),
                json.getBoolean("halfSize"),json.getInt("gridStep"))
        }.getOrNull()
    }
}

internal data class CaptureSourceHeader(
    /** Actual JPEG bounds, before EXIF orientation; never the DNG IFD's
     * potentially unrelated embedded thumbnail dimensions. */
    val jpegFile:CaptureExtent?,
    val focalMm:Float?,
    val equivalentMm:Int?,
    val rawCalibration:DngInputCalibration?=null,
){
    init{
        require(focalMm==null||focalMm.isFinite()&&focalMm in .01f..10000f)
        require(equivalentMm==null||equivalentMm in 1..1200)
    }
    fun json()=JSONObject().putNullable("jpegFile",jpegFile?.json())
        .putNullable("focal",focalMm?.toDouble()).putNullable("equivalent",equivalentMm).apply{
            rawCalibration?.present()?.let{put("rawCalibration",it.json())}
        }
    companion object{
        fun read(file:File,input:CaptureActualInput):CaptureSourceHeader{
            val exif=runCatching{ExifInterface(file)}.getOrNull()
            val f=if(input==CaptureActualInput.DNG) CameraDngMetadata.read(file).focalMm else
                exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH,Double.NaN)?.toFloat()
                    ?.takeIf{it.isFinite()&&it in .01f..10000f}
            val eq=exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,0)
                ?.takeIf{it in 1..1200}
            return CaptureSourceHeader(if(input==CaptureActualInput.JPEG)encodedImageExtent(file)else null,f,eq,
                if(input==CaptureActualInput.DNG)DngInputCalibrationReader.read(file)else null)
        }
        fun read(json:JSONObject)=CaptureSourceHeader(json.extentOrNull("jpegFile"),
            json.floatOrNull("focal"),json.intOrNull("equivalent"),
            json.optJSONObject("rawCalibration")?.readDngCalibration())
    }
}

/** The final encoded JPEG is already staged; read only the bounds, not a
 * second image decode. Null leaves a genuinely unknown field. */
internal fun encodedImageExtent(file:File):CaptureExtent?=runCatching{
    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeFile(file.path,opts)
    CaptureExtent.of(opts.outWidth,opts.outHeight)
}.getOrNull()

/** Values observed at the actual native render boundary. Hardware exposure,
 * scene-linear auto metering and manual film compensation are different facts.
 * Classic auto meters have no retained scalar; do not measure them again. */
internal data class CaptureDevelopExposure(
    val mode:SpCameraMetering,
    val filmCompensationEv:Float,
    val frozen:ExposureMeterAnchor?=null,
    val sceneMeterEv:Double?=null,
){
    init {
        require(filmCompensationEv.isFinite()&&filmCompensationEv in SpCameraDevelop.EV_MIN..SpCameraDevelop.EV_MAX)
        require(frozen==null||frozen.method==mode.method)
        require(sceneMeterEv == null || (sceneMeterEv.isFinite() && mode != SpCameraMetering.OFF))
        frozen?.let{anchor->
            if(anchor.method=="adaptive_matrix")require(anchor.x==null&&anchor.y==null&&anchor.rotation==null)
        }
    }
    fun json()=JSONObject().put("mode",mode.name).put("filmEV",filmCompensationEv.toDouble()).apply{
        frozen?.let{put("frozen",it.json())}
        sceneMeterEv?.let{put("sceneMeterEV",it)}
    }
    companion object {
        fun from(p:CameraParams):CaptureDevelopExposure?=runCatching{
            val mode=if(!p.autoExposure)SpCameraMetering.OFF else
                requireNotNull(SpCameraMetering.entries.singleOrNull{it.method==p.autoExposureMethod})
            val anchor=when{
                !p.autoExposure||!p.autoExposureLocked->null
                mode==SpCameraMetering.ADAPTIVE_MATRIX->ExposureMeterAnchor("adaptive_matrix",p.autoExposureLockEv)
                mode==SpCameraMetering.SPOT_POINT->ExposureMeterAnchor("spot_point",p.autoExposureLockEv,
                    p.meteringPoint?.first,p.meteringPoint?.second,p.meteringPointRotation)
                else->null // no provenance for a frozen scalar in a legacy method
            }
            CaptureDevelopExposure(mode,p.exposureCompensationEv,anchor)
        }.getOrNull()
        fun read(j:JSONObject):CaptureDevelopExposure?=runCatching{
            val mode=SpCameraMetering.valueOf(j.getString("mode"))
            val ev=j.get("filmEV") as Number
            val anchor=if(j.has("frozen")) {
                val a=j.getJSONObject("frozen")
                require(a.get("ev") is Number)
                for(key in listOf("x","y")) if(!a.isNull(key)) require(a.get(key) is Number)
                if(!a.isNull("rotation")) {
                    val r=a.get("rotation") as Number
                    require(r.toDouble()==r.toInt().toDouble())
                }
                requireNotNull(ExposureMeterAnchor.read(a))
            }else null
            val measured = if(j.has("sceneMeterEV")) (j.get("sceneMeterEV") as Number).toDouble() else null
            CaptureDevelopExposure(mode,ev.toFloat(),anchor,measured)
        }.getOrNull()
    }
}

/** Optional extension of the existing hash-bound print receipt. Older
 * receipts do not claim facts they did not record. A malformed or unknown
 * optional report must never invalidate original/recipe recovery. */
internal data class CameraCaptureReport(
    val choice:CameraShutterEvidence?,
    val input:CaptureActualInput,
    val fallback:CaptureFallback,
    val pixelLimit:CameraPixelLimit,
    val rawCropRatio:Float,
    val sourceHeader:CaptureSourceHeader,
    val rawPrecision:CaptureRawPrecision?,
    val decode:CaptureDecodedGeometry,
    val render:CaptureRenderGeometry,
    val encoded:CaptureExtent?,
    val nativeCapture:CameraNativeEvidence?=null,
    val developExposure:CaptureDevelopExposure?=null,
    val nativeJpegCapture:CameraNativeJpegEvidence?=null,
){
    init{
        require(rawCropRatio.isFinite()&&rawCropRatio in 1f..100f)
        require(input==CaptureActualInput.DNG||rawPrecision==null&&rawCropRatio==1f)
        require(input==CaptureActualInput.JPEG||sourceHeader.jpegFile==null&&fallback==CaptureFallback.NONE)
        require(nativeCapture==null||input==CaptureActualInput.DNG)
        require(nativeJpegCapture==null||input==CaptureActualInput.JPEG&&choice?.plan==CapturePlanRoute.NATIVE_JPEG&&fallback==CaptureFallback.NONE)
        require(pixelLimit.pixels==null||render.photo.pixels<=requireNotNull(pixelLimit.pixels))
    }
    fun json()=JSONObject().put("version",1).putNullable("choice",choice?.json())
        .put("input",input.name).put("fallback",fallback.name).put("cap",pixelLimit.name)
        .put("rawCropRatio",rawCropRatio.toDouble()).put("source",sourceHeader.json())
        .putNullable("precision",rawPrecision?.json())
        .put("decoded",decode.decoded.json()).put("linearCrop",decode.linearCrop.json())
        .put("rendered",render.rendered.json()).put("photo",render.photo.json())
        .put("canvas",render.canvas.json()).putNullable("encoded",encoded?.json())
        .putNullable("nativeCapture",nativeCapture?.json()).apply{
            developExposure?.let{put("developExposure",it.json())}
            nativeJpegCapture?.let{put("nativeJpegCapture",it.json())}
        }
    companion object{
        fun read(json:JSONObject?):CameraCaptureReport?=runCatching{
            val j=checkNotNull(json);require(j.getInt("version")==1)
            CameraCaptureReport(j.optJSONObject("choice")?.let{checkNotNull(CameraShutterEvidence.read(it))},
                CaptureActualInput.valueOf(j.getString("input")),CaptureFallback.valueOf(j.getString("fallback")),
                CameraPixelLimit.valueOf(j.getString("cap")),j.getDouble("rawCropRatio").toFloat(),
                CaptureSourceHeader.read(j.getJSONObject("source")).let{header->
                    if(j.getString("input")==CaptureActualInput.DNG.name)header else header.copy(rawCalibration=null)
                },
                j.optJSONObject("precision")?.let{checkNotNull(CaptureRawPrecision.read(it))},
                CaptureDecodedGeometry(CaptureExtent.read(j.getJSONArray("decoded")),CaptureExtent.read(j.getJSONArray("linearCrop"))),
                CaptureRenderGeometry(CaptureExtent.read(j.getJSONArray("rendered")),CaptureExtent.read(j.getJSONArray("photo")),CaptureExtent.read(j.getJSONArray("canvas"))),
                j.extentOrNull("encoded"),j.optJSONObject("nativeCapture")?.let(CameraNativeEvidence::read),
                j.optJSONObject("developExposure")?.let(CaptureDevelopExposure::read),
                j.optJSONObject("nativeJpegCapture")?.let(CameraNativeJpegEvidence::read))
        }.getOrNull()
    }
}

/** Each attempted develop owns its own facts. An old cancelled native RAW
 * callback can update only that discarded attempt, never a subsequent JPEG. */
internal class CameraAttemptFacts(val input:CaptureActualInput,val fallback:CaptureFallback){
    @Volatile var precision:CaptureRawPrecision?=null
    var decoded:CaptureDecodedGeometry?=null
    var rendered:CaptureRenderGeometry?=null
    var encoded:CaptureExtent?=null
    var developExposure:CaptureDevelopExposure?=null

    fun observeFilmMeter(ev:Double) { if(ev.isFinite()) developExposure=developExposure?.copy(sceneMeterEv=ev) }

    fun observeDevelopExposure(params:CameraParams) { developExposure=CaptureDevelopExposure.from(params) }

    fun report(settings:CameraShotSettings,original:File):CameraCaptureReport?=runCatching{
        CameraCaptureReport(settings.shutterEvidence,input,fallback,settings.pixelLimit,
            if(input==CaptureActualInput.DNG)settings.rawFraming.zoom else 1f,
            CaptureSourceHeader.read(original,input),
            precision.takeIf{input==CaptureActualInput.DNG},checkNotNull(decoded),checkNotNull(rendered),encoded,
            settings.nativeCapture.takeIf{input==CaptureActualInput.DNG},developExposure,
            settings.nativeJpegCapture.takeIf{input==CaptureActualInput.JPEG&&settings.shutterEvidence?.plan==CapturePlanRoute.NATIVE_JPEG})
    }.getOrNull()
}

private fun JSONObject.putNullable(key:String,value:Any?)=put(key,value?:JSONObject.NULL)
private fun JSONObject.floatOrNull(key:String)=if(isNull(key))null else getDouble(key).toFloat()
private fun JSONObject.intOrNull(key:String)=if(isNull(key))null else getInt(key)
private fun JSONObject.extentOrNull(key:String)=if(isNull(key))null else CaptureExtent.read(getJSONArray(key))

private fun DngInputCalibration.json()=JSONObject().apply{
    neutral?.let{put("neutral",JSONArray().put(it.first).put(it.second).put(it.third))}
    whiteXY?.let{put("whiteXY",JSONArray().put(it.x).put(it.y))}
    iso?.let{put("iso",it)}
    exposureSeconds?.let{put("exposureSeconds",it)}
    baselineExposureEv?.let{put("baselineEV",it)}
}
private fun JSONObject.readDngCalibration():DngInputCalibration?{
    fun number(key:String):Double?=(opt(key) as? Number)?.toDouble()?.takeIf{it.isFinite()}
    fun numericArray(key:String,size:Int):List<Double>?=runCatching{
        val a=getJSONArray(key);require(a.length()==size)
        (0 until size).map{(a.get(it) as Number).toDouble().also{n->require(n.isFinite())}}
    }.getOrNull()
    return DngInputCalibration(
        numericArray("neutral",3)?.let{runCatching{DngNeutral(it[0],it[1],it[2])}.getOrNull()},
        numericArray("whiteXY",2)?.let{runCatching{DngWhiteXY(it[0],it[1])}.getOrNull()},
        number("iso")?.takeIf{it in 1.0..10_000_000.0&&it==it.toInt().toDouble()&&it!=65535.0}?.toInt(),
        number("exposureSeconds")?.takeIf{it>0&&it<=86400},
        number("baselineEV")?.takeIf{it in -32.0..32.0},
    ).present()
}

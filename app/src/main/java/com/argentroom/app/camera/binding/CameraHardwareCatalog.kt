// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.SystemClock
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import com.argentroom.app.diagnostics.cameraXProviderInventory
import kotlin.math.hypot
import kotlin.math.roundToInt

/** An opt-in physical/standalone lens exposed by Android, not a guessed telephoto.
 * A logical camera remains available for devices that reject individual outputs. */
internal data class CameraHardwareLens(
    val id: String,
    val logicalId: String,
    val physicalId: String?,
    val front: Boolean,
    val equivalentMm: Int?,
    val actualFocalMm: Float?,
    val rawSizes: List<Size>,
    val jpegSizes: List<Size>,
    /** Camera2 maximum-mode streams are separate from the normal CameraX session. */
    val maximumModeRaw: Size?,
    val maximumReadout: MaximumReadout? = null,
    /** Exact match to the default logical camera optics, not a focal-length guess. */
    val mainMatch: Boolean = false,
    val reportsRawCapability: Boolean? = null,
    val rawStreamMapReadable: Boolean = false,
    /** All focal lengths the public camera actually advertises. */
    val focalChoicesMm: List<Float> = emptyList(),
    val sensorDiagonalMm: Double? = null,
    /** Camera2 PRIVATE/SurfaceTexture normal-mode sizes for this specific module, not its parent. */
    val previewSizes: List<Size> = emptyList(),
    val maxDigitalZoom: Float? = null,
    /** True only if both optical and control metadata establish fixed focus. */
    val fixedFocus: Boolean? = null,
    /** Trust for *displaying* relative fields of view, independent from any RAW capability. */
    val unityOpticalReference:Boolean=false,
    val reportedLogicalMulti:Boolean?=null,
    val analysisSizes:List<Size> = emptyList(),
    val focusTrigger:FocusTriggerKind=FocusTriggerKind.UNKNOWN,
    /** Both normal JPEG size queries returned. Nonempty partial evidence is not exclusive. */
    val jpegStreamMapReadable: Boolean = false,
) {
    /** Lack of a physical capability alone is not a contradiction to an
     * actually bound logical RAW+JPEG capture. A listed stream is evidence of
     * a candidate; absent/unreadable metadata is explicitly unknown. */
    val opticalRawSupport: Boolean? get() = when {
        rawSizes.isNotEmpty() -> true
        rawStreamMapReadable && reportsRawCapability == false -> false
        else -> null
    }
    val largestRaw: Long get() = rawSizes.maxOfOrNull { it.width.toLong() * it.height } ?: 0
    val largestJpeg: Long get() = jpegSizes.maxOfOrNull { it.width.toLong() * it.height } ?: 0

    @androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
    fun selector(): CameraSelector = CameraSelector.Builder()
        .requireLensFacing(if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
        .addCameraFilter { cameras -> cameras.filter {
            runCatching { Camera2CameraInfo.from(it).cameraId == logicalId }.getOrDefault(false)
        } }
        .apply { physicalId?.let { setPhysicalCameraId(it) } }
        .build()
}

/** The physical list describes public modules, not guaranteed session support.
 * Never discard a tele/ultrawide merely because its id is a logical child or
 * because the optional native RAW adapter cannot use it. Prefer a directly
 * openable route when Android exposes that same globally unique sensor id.
 * Keep one-lens logical children visible alongside Auto; Auto is a different
 * route and may switch sensors. */
internal fun publicCameraLensChoices(available:List<CameraHardwareLens>):List<CameraHardwareLens> {
    val direct=available.filter{it.physicalId==null}.map{it.front to it.logicalId}.toSet()
    // Multiple logical groups may all contain the same telephoto sensor.
    // One menu row per actual public module, but keep all routes in the catalog.
    return available.filter{it.physicalId==null||(it.front to it.physicalId) !in direct}
        .distinctBy{it.front to (it.physicalId?:it.logicalId)}
        .takeIf{it.size>1||it.any{lens->lens.physicalId!=null}}.orEmpty()
}

/** Use an actual provider facing only as a recovery for an unreadable or
 * contradictory optional Camera2 catalogue key. Unknown optics/RAW remain
 * unknown; this does NOT qualify an actual RAW capture or physical output. */
internal data class ProviderCameraFacing(val front:Boolean,val trustCharacteristics:Boolean)
internal fun resolveProviderCameraFacing(providerFacing:Int?,metadataFacing:Int?):ProviderCameraFacing? {
    fun front(value:Int?)=when(value){
        CameraSelector.LENS_FACING_FRONT->true
        CameraSelector.LENS_FACING_BACK->false
        else->null
    }
    // This app has only front/back routes; an explicitly external provider
    // entry must not masquerade as a rear standalone lens.
    if(providerFacing==CameraSelector.LENS_FACING_EXTERNAL)return null
    val provider=front(providerFacing);val metadata=front(metadataFacing)
    if(provider!=null)return ProviderCameraFacing(provider,metadata!=null&&metadata==provider)
    return metadata?.let{ProviderCameraFacing(it,true)}
}

@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun cameraHardwareCatalog(context: Context, provider: ProcessCameraProvider): List<CameraHardwareLens> {
    val manager = context.getSystemService(CameraManager::class.java) ?: return emptyList()
    fun characteristics(id: String): CameraCharacteristics? =
        runCatching { manager.getCameraCharacteristics(id) }.getOrNull()

    fun make(logicalId: String, physicalId: String?, c: CameraCharacteristics, front: Boolean): CameraHardwareLens {
        fun <T> optional(key:CameraCharacteristics.Key<T>):T? = runCatching{c.get(key)}.getOrNull()
        val map = optional(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun ordinary(format: Int) = readPhysicalSizes(
            normal = { checkNotNull(map).getOutputSizes(format)?.toList() },
            slow = { checkNotNull(map).getHighResolutionOutputSizes(format)?.toList() },
            usable = { it.width > 0 && it.height > 0 },
        )
        val ordinaryRaw=ordinary(ImageFormat.RAW_SENSOR)
        val ordinaryJpeg=ordinary(ImageFormat.JPEG)
        val afModes=optional(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        val focals=optional(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty()
            .filter{it.isFinite()&&it>0f}.distinct().sorted()
        val focal = focals.firstOrNull()
        val sensor = optional(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val diagonal=sensor?.takeIf{it.width>0f&&it.height>0f}
            ?.let{hypot(it.width.toDouble(),it.height.toDouble())}
        val mm = if (focal!=null&&diagonal!=null)
            (focal * hypot(36.0,24.0)/diagonal).takeIf{it.isFinite()&&it in 1.0..1200.0}?.roundToInt() else null
        val maxRaw = if (Build.VERSION.SDK_INT >= 31 &&
            optional(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR) == true
        ) runCatching {
            val maximum = optional(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
            // The slow high-resolution list can be separate on BURST_CAPTURE devices.
            // Neither list belongs to CameraX's ordinary-pixel-mode session.
            buildList {
                addAll(runCatching { maximum?.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() }.getOrDefault(emptyList()))
                addAll(runCatching { maximum?.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() }.getOrDefault(emptyList()))
            }.filter { it.width > 0 && it.height > 0 }.maxByOrNull { it.width.toLong() * it.height }
        }.getOrNull() else null
        return CameraHardwareLens(
            id = if (physicalId == null) "camera:$logicalId" else "camera:$logicalId/physical:$physicalId",
            logicalId = logicalId, physicalId = physicalId, front = front, equivalentMm = mm,
            actualFocalMm = focal?.takeIf { it.isFinite() && it > 0f },
            // The physical capability list and stream map are not always
            // equivalent on logical multi-camera HALs. Keep the stream sizes
            // as candidates, never as proof that CameraX can bind a RAW.
            // The actual saved native DNG is still checked before development.
            rawSizes = ordinaryRaw.values,
            reportedLogicalMulti = if(Build.VERSION.SDK_INT<28) false else optional(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA),
            jpegSizes = ordinaryJpeg.values,
            jpegStreamMapReadable = ordinaryJpeg.complete,
            analysisSizes = ordinary(ImageFormat.YUV_420_888).values,
            reportsRawCapability = optional(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW),
            rawStreamMapReadable = ordinaryRaw.complete,
            focalChoicesMm=focals,sensorDiagonalMm=diagonal,
            maxDigitalZoom=optional(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)?.takeIf { it.isFinite() && it>=1f },
            fixedFocus=fixedFocusFact(optional(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),afModes),
            focusTrigger=focusTriggerFact(afModes),
            previewSizes=runCatching { map?.getOutputSizes(android.graphics.SurfaceTexture::class.java)
                ?.filter { it.width>0 && it.height>0 }?.distinct().orEmpty() }.getOrDefault(emptyList()),
            maximumModeRaw = maxRaw,
            maximumReadout = if (Build.VERSION.SDK_INT >= 31 && maxRaw != null) {
                runCatching{maximumReadout(c,maxRaw)}.getOrNull()
            } else null,
        )
    }

    // Use exactly the inventory actually observed from this provider. Its
    // report-local diagnostic view never performs another camera open.
    val advertised=provider.availableCameraInfos.map{info->
        info to runCatching{Camera2CameraInfo.from(info).cameraId}.getOrNull()
    }
    val inventory=cameraXProviderInventory.record(advertised.map{it.second},SystemClock.elapsedRealtime())
    if(inventory.complete){
        val unavailable=runCatching{manager.cameraIdList.count{inventory.offered(it)==false}}.getOrDefault(0)
        if(unavailable>0)android.util.Log.i("Argentroom","Camera2 public routes absent from last complete CameraX inventory: $unavailable")
    }else android.util.Log.i("Argentroom","CameraX inventory incomplete; absent logical routes remain unknown")

    return buildList {
        val defaultBackId = runCatching {
            Camera2CameraInfo.from(provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA)).cameraId
        }.getOrNull()
        for ((info,id) in advertised) {
            if(id==null)continue
            val c=characteristics(id)
            val metadataFacing = runCatching { c?.get(CameraCharacteristics.LENS_FACING) }.getOrNull()
            val observed=resolveProviderCameraFacing(runCatching{info.lensFacing}.getOrNull(), metadataFacing)?:continue
            val front=observed.front
            if(metadataFacing!=null&&!observed.trustCharacteristics){
                // Explicit facing contradiction: preserve only the known public parent.
                add(uncharacterizedLens(id,null,front));continue
            }
            val group = if (Build.VERSION.SDK_INT >= 28)
                discoverPhysicalGroup({ c?.takeIf { observed.trustCharacteristics }?.physicalCameraIds }, { publicSelectorChildren(info) })
            else PhysicalGroup(emptySet(), PhysicalGroupSource.CAMERA2)
            if (group.source == PhysicalGroupSource.CAMERAX_SELECTORS) {
                // A reported selector is an attemptable route, NOT physical capture proof.
                com.argentroom.app.diagnostics.Diag.i("optic catalogue: camera2 group unavailable; " +
                    "public CameraX child selectors=" + group.ids.size)
            }
            if (c == null || !observed.trustCharacteristics || group.source == PhysicalGroupSource.UNKNOWN) {
                addAll(uncharacterizedRoutes(id, front, group.ids))
                continue // no validated basis for a default lens, optical ratio or RAW capability
            }
            val choices=runCatching {
                val children=group.ids
                if(children.isEmpty())listOf(make(id,null,c,front).copy(mainMatch=!front && id==defaultBackId,unityOpticalReference=!front && id==defaultBackId))
                // The default standalone rear device is an actual unity reference,
                // even if the HAL also exposes independent tele/ultrawide IDs.
                else {
                    val logicalFocals=runCatching{c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty()}.getOrDefault(emptyList())
                    val logicalFocal=logicalFocals.firstOrNull()
                    val logicalSize=runCatching{c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)}.getOrNull()
                    val entries=children.sorted().map{physical->
                        val child=characteristics(physical)
                        val lens=child?.let{runCatching{make(id,physical,it,front)}.getOrNull()}?:uncharacterizedLens(id,physical,front)
                        val childSize=runCatching{child?.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)}.getOrNull()
                        val sizeAndFocalMatch=id==defaultBackId&&!front&&logicalFocal!=null&&
                            lens.actualFocalMm!=null&&kotlin.math.abs(logicalFocal-lens.actualFocalMm)<.05f&&
                            logicalSize!=null&&childSize!=null&&
                            kotlin.math.abs(logicalSize.width-childSize.width)<.05f&&
                            kotlin.math.abs(logicalSize.height-childSize.height)<.05f
                        lens.copy(mainMatch=sizeAndFocalMatch&&lens.rawSizes.isNotEmpty(),
                            unityOpticalReference=sizeAndFocalMatch&&logicalFocals.distinct().size==1&&lens.focalChoicesMm.distinct().size==1)
                    }
                    // Never auto-pin when optional metadata cannot identify
                    // exactly one actual native optic.
                    val oneRaw=entries.count{it.mainMatch}==1
                    val oneOptic=entries.count{it.unityOpticalReference}==1
                    entries.map{it.copy(mainMatch=oneRaw&&it.mainMatch,unityOpticalReference=oneOptic&&it.unityOpticalReference)}
                }
            }.getOrElse{listOf(uncharacterizedLens(id,null,front))}
            addAll(choices)
        }
    }.distinctBy { it.id }.sortedWith(compareBy({ it.front }, { it.equivalentMm ?: Int.MAX_VALUE }, { it.id }))
}

/** This is the bound source's ordinary RAW stream, not maximum-pixel-mode or
 * CROPPED_RAW. Sizes from an unpinned aggregate are only candidate geometry:
 * they can admit a shutter, not establish which sensor supplied its pixels. */
@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun cameraRawFieldCandidate(context: Context, provider: ProcessCameraProvider, selector: CameraSelector,
    explicit: CameraHardwareLens?): FinderBoundRawField? = runCatching {
    if (explicit != null) return@runCatching explicit.boundRawField()
    val id = Camera2CameraInfo.from(provider.getCameraInfo(selector)).cameraId
    val c = context.getSystemService(CameraManager::class.java)?.getCameraCharacteristics(id)
        ?: return@runCatching null
    val focals = runCatching { c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) }.getOrNull()
    val logical = Build.VERSION.SDK_INT >= 28 && (runCatching {
        c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
    }.getOrNull() == true || runCatching { c.physicalCameraIds.isNotEmpty() }.getOrNull() != false)
    val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return@runCatching null
    val ordinary = runCatching { map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() }.getOrDefault(emptyList()) +
        runCatching { map.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() }
            .getOrDefault(emptyList())
    finderBoundRawField(ordinary, focals?.singleOrNull(), logical || (focals?.size ?: 0) > 1)
}.getOrNull()

/** Evidence for a separate Camera2 session. A reported combination count never
 * proves that a given physical RAW + JPEG pair can be opened or delivered. */
internal data class MaximumReadout(
    val pixels: Size?,
    val active: String?,
    val preCorrection: String?,
    val frameNs: Long?,
    val stallNs: Long?,
    val combinations: Int?,
    val pixelModeKey: Boolean?,
    val rawCapability: Boolean?,
)

@androidx.annotation.RequiresApi(31)
private fun maximumReadout(c: CameraCharacteristics, raw: Size): MaximumReadout {
    // Read optional characteristics independently. One broken vendor key must
    // not remove otherwise working ordinary lenses from the catalogue.
    val map = runCatching { c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION) }.getOrNull()
    return MaximumReadout(
        pixels = runCatching { c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION) }.getOrNull(),
        active = runCatching { c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.toShortString() }.getOrNull(),
        preCorrection = runCatching {
            c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.toShortString()
        }.getOrNull(),
        frameNs = runCatching { map?.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, raw) }.getOrNull(),
        stallNs = runCatching { map?.getOutputStallDuration(ImageFormat.RAW_SENSOR, raw) }.getOrNull(),
        combinations = runCatching { c.get(CameraCharacteristics.SCALER_MANDATORY_MAXIMUM_RESOLUTION_STREAM_COMBINATIONS)?.size }.getOrNull(),
        pixelModeKey = runCatching {
            android.hardware.camera2.CaptureRequest.SENSOR_PIXEL_MODE in c.availableCaptureRequestKeys
        }.getOrNull(),
        rawCapability = runCatching {
            c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        }.getOrNull(),
    )
}

/** A live Camera2 result, not the requested physical ID. CameraX remains the
 * sole session owner; the callback only observes capture metadata. */
internal data class CameraOpticsObservation(val physicalId: String?, val focalMm: Float?, val zoomRatio: Float?,
    val sensorExposureIndex: Int? = null,
    /** Positive evidence from the physical output's own result map. */
    val physicalOutputResultId: String? = null, val logicalCameraId:String? = null)
/** Retained only for a current opt-in native shutter, never in Compose state. */
internal data class NativePreviewEvidence(
    val session:android.hardware.camera2.CameraCaptureSession,
    val result:android.hardware.camera2.TotalCaptureResult,
    val receivedNs:Long,
)

@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun observeCameraOptics(
    builder: androidx.camera.core.Preview.Builder,
    onNativePreview: ((NativePreviewEvidence)->Unit)? = null,
    requestedPhysicalId:String? = null,
    onStillMetadata: ((android.hardware.camera2.CameraCaptureSession,android.hardware.camera2.CaptureRequest,android.hardware.camera2.TotalCaptureResult)->Unit)?=null,
    onSessionClosed: ((android.hardware.camera2.CameraCaptureSession)->Unit)?=null,
    onFinderFrame: ((android.hardware.camera2.CaptureResult) -> Unit)?=null,
    onOptics: (CameraOpticsObservation) -> Unit,
) {
    val extender=androidx.camera.camera2.interop.Camera2Interop.Extender(builder)
    extender.setSessionCaptureCallback(object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: android.hardware.camera2.CameraCaptureSession,
                request: android.hardware.camera2.CaptureRequest,
                result: android.hardware.camera2.TotalCaptureResult,
            ) {
                // The exact still callback is offered before the preview-only
                // filter below. No latest-preview metadata can serialize RAW.
                onStillMetadata?.invoke(session,request,result)
                val intent=request.get(android.hardware.camera2.CaptureRequest.CONTROL_CAPTURE_INTENT)
                val previewIntent=android.hardware.camera2.CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW
                // Some legacy logical repeating requests omit the key. Do
                // not unnecessarily break their diagnostics, but never let
                // a still report or an untyped pinned result prove preview.
                if(intent!=previewIntent&&(intent!=null||requestedPhysicalId!=null))return
                val physicalResults = if(Build.VERSION.SDK_INT>=28)runCatching{
                    if (Build.VERSION.SDK_INT >= 31) result.physicalCameraTotalResults
                    else {
                        @Suppress("DEPRECATION")
                        result.physicalCameraResults
                    }
                }.getOrDefault(emptyMap()) else emptyMap()
                val provenResults=physicalResults.filter{(id,frame)->
                    frame.frameNumber==result.frameNumber &&
                    (Build.VERSION.SDK_INT<31 || (frame as? android.hardware.camera2.TotalCaptureResult)?.cameraId==id)
                }
                val requestedResult=requestedPhysicalId?.let{provenResults[it]}
                val activeId = if (Build.VERSION.SDK_INT >= 29) runCatching {
                    result.get(android.hardware.camera2.CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
                }.getOrNull() else null
                // The logical-active id can denote a different module when
                // the explicitly requested physical output is present.
                val id = reportedPhysicalLensId(requestedPhysicalId,provenResults.keys,activeId)
                val physicalResult=requestedResult?:id?.let{provenResults[it]}
                val focal = runCatching {
                    (physicalResult ?: result).get(android.hardware.camera2.CaptureResult.LENS_FOCAL_LENGTH)
                }.getOrNull()?.takeIf { it.isFinite() && it > 0f }
                val zoom = if (Build.VERSION.SDK_INT >= 30) runCatching {
                    result.get(android.hardware.camera2.CaptureResult.CONTROL_ZOOM_RATIO)
                }.getOrNull()?.takeIf { it.isFinite() && it > 0f } else null
                val evIndex = runCatching {
                    result.get(android.hardware.camera2.CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)
                }.getOrNull()
                if(intent==previewIntent)onFinderFrame?.invoke(physicalResult ?: result)
                onOptics(CameraOpticsObservation(id, focal, zoom, evIndex, if(physicalResult!=null)id else null,session.device.id))
                if(intent==previewIntent)onNativePreview?.invoke(NativePreviewEvidence(session,result,android.os.SystemClock.elapsedRealtimeNanos()))
            }
        })
    if(onSessionClosed!=null)extender.setSessionStateCallback(object:android.hardware.camera2.CameraCaptureSession.StateCallback(){
        override fun onConfigured(session:android.hardware.camera2.CameraCaptureSession)=Unit
        override fun onConfigureFailed(session:android.hardware.camera2.CameraCaptureSession){onSessionClosed.invoke(session)}
        override fun onClosed(session:android.hardware.camera2.CameraCaptureSession){onSessionClosed.invoke(session)}
    })
}

/** CameraX 1.6.2 single-camera bind does not consume the selector's
 * physical id. Set the Camera2Interop use-case option on ALL surfaces.
 * These methods only request a route; real callback proof is still required. */
@androidx.annotation.OptIn(markerClass=[ExperimentalCamera2Interop::class])
internal fun pinPhysicalOutput(builder:androidx.camera.core.Preview.Builder,id:String?) {
    if(id!=null) androidx.camera.camera2.interop.Camera2Interop.Extender(builder).setPhysicalCameraId(id)
}
@androidx.annotation.OptIn(markerClass=[ExperimentalCamera2Interop::class])
internal fun pinPhysicalOutput(builder:androidx.camera.core.ImageCapture.Builder,id:String?) {
    if(id!=null) androidx.camera.camera2.interop.Camera2Interop.Extender(builder).setPhysicalCameraId(id)
}
@androidx.annotation.OptIn(markerClass=[ExperimentalCamera2Interop::class])
internal fun pinPhysicalOutput(builder:androidx.camera.core.ImageAnalysis.Builder,id:String?) {
    if(id!=null) androidx.camera.camera2.interop.Camera2Interop.Extender(builder).setPhysicalCameraId(id)
}

internal fun reportedPhysicalLensId(requested:String?,physicalResultIds:Set<String>,logicalActive:String?):String? =
    requested?.takeIf{it in physicalResultIds} ?: logicalActive

internal enum class PhysicalLensProof{NOT_PINNED,CONFIRMED,AWAITING,CONTRADICTED}
internal fun physicalLensProof(expected:CameraHardwareLens?, observed:CameraOpticsObservation?):PhysicalLensProof {
    val id=expected?.physicalId ?: return PhysicalLensProof.NOT_PINNED
    val actual=observed?.physicalId ?: return PhysicalLensProof.AWAITING
    if(observed.logicalCameraId!=null&&observed.logicalCameraId!=expected.logicalId)return PhysicalLensProof.CONTRADICTED
    // A logical device may report its main camera while an independent
    // physical surface is being served. A logical active ID by itself
    // neither proves nor contradicts the explicitly pinned physical stream.
    if(observed.physicalOutputResultId==null)return PhysicalLensProof.AWAITING
    if(actual!=id)return PhysicalLensProof.CONTRADICTED
    val focal=observed.focalMm
    val listed=expected.focalChoicesMm.ifEmpty{listOfNotNull(expected.actualFocalMm)}
    if(focal!=null&&listed.isNotEmpty()&&listed.none{kotlin.math.abs(it-focal)<=maxOf(.1f,it*.05f)})
        return PhysicalLensProof.CONTRADICTED
    // A logical active id alone is not proof of a pinned output stream.
    // Android's TotalCaptureResult contains the physical result for an
    // actually requested physical surface. If the vendor omits it, remain
    // unconfirmed and offer Auto rather than silently relabel another lens.
    return if(observed.physicalOutputResultId==id)PhysicalLensProof.CONFIRMED else PhysicalLensProof.AWAITING
}

internal fun resolveActiveCameraOptics(
    choices: List<CameraHardwareLens>, observation: CameraOpticsObservation?, logicalId: String? = observation?.logicalCameraId,
): CameraHardwareLens? {
    observation ?: return null
    val byId = observation.physicalId?.let { id ->
        val matching=choices.filter { it.physicalId == id || (it.physicalId == null && it.logicalId == id) }
        // Keep the actual parent→child route even if the UI deduplicates
        // a globally exposed direct camera. Never reopen another device
        // just because its sensor ID is also independently accessible.
        if(logicalId!=null) matching.singleOrNull{it.logicalId==logicalId}
        else matching.singleOrNull{it.physicalId==null} ?: matching.singleOrNull()
    }
    fun CameraHardwareLens.withObservedFocal(focal:Float?):CameraHardwareLens? {
        if(focal==null)return takeIf{focalChoicesMm.size<=1}
        if(!focal.isFinite()||focal<=0f)return null
        val candidates=focalChoicesMm.ifEmpty{listOfNotNull(actualFocalMm)}
        // Only a public, listed focal or its normal reporting tolerance is
        // accepted. Never invent a continuous optical zoom range or switch
        // between unrelated physical sensors using focal length alone.
        if(candidates.isEmpty()||candidates.none{kotlin.math.abs(it-focal)<=maxOf(.1f,it*.05f)}) return null
        if(candidates.size==1)return this
        val observedEquivalent=sensorDiagonalMm?.let{(focal*hypot(36.0,24.0)/it)}
            ?.takeIf{it.isFinite()&&it in 1.0..1200.0}?.roundToInt()
        return copy(actualFocalMm=focal,equivalentMm=observedEquivalent?:equivalentMm)
    }
    // A reported but unknown or ambiguous ID must not be replaced by a focal guess.
    if (observation.physicalId != null) return byId?.withObservedFocal(observation.focalMm)
    val focal = observation.focalMm ?: return null
    return choices.filter{logicalId==null||it.logicalId==logicalId}.mapNotNull{it.withObservedFocal(focal)}.singleOrNull()

}

/** Focus-mode facts and a physical continuity token need real camera identity,
 * not a menu choice or a focal-only guess. A pinned output needs its own
 * result; an unpinned logical camera may report its actual active module.
 * Missing/temporary metadata yields unknown without cancelling old AF. */
internal fun focusOpticEvidence(catalog:List<CameraHardwareLens>,bound:FinderSession?,
    selected:CameraHardwareLens?,seen:CameraOpticsObservation?):CameraHardwareLens? {
    bound?:return null
    fun matches(lens:CameraHardwareLens)=lens.logicalId==bound.logicalId && lens.front==bound.front
    if(selected!=null){
        if(!matches(selected)||bound.optic!=FinderOptic.from(selected))return null
        return selected.takeIf{
            if(it.physicalId==null)it.reportedLogicalMulti==false
            else physicalLensProof(it,seen)==PhysicalLensProof.CONFIRMED
        }
    }
    if(bound.optic!=null)return null
    val child=seen?.physicalId
    if(child!=null){
        if(seen?.logicalCameraId!=bound.logicalId)return null
        return catalog.singleOrNull{matches(it)&&it.physicalId==child}
    }
    return catalog.singleOrNull{matches(it)&&it.physicalId==null&&it.reportedLogicalMulti==false}
}

internal fun CameraHardwareLens.boundRawField(): FinderBoundRawField? =
    finderBoundRawField(rawSizes, actualFocalMm, physicalId == null && reportedLogicalMulti == true ||
        focalChoicesMm.size > 1)

internal fun CameraHardwareLens.rawGeometry(): Pair<List<Pair<Int, Int>>, Float?>? =
    boundRawField()?.takeUnless { it.provisional }?.geometry

internal fun maximumRawExifOrientation(manager: CameraManager, cameraId: String, rotation: Int): Int? =
    runCatching {
        val sensor = manager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION)
            ?: return null
        val displayDegrees = when (rotation) {
            android.view.Surface.ROTATION_0 -> 0
            android.view.Surface.ROTATION_90 -> 90
            android.view.Surface.ROTATION_180 -> 180
            android.view.Surface.ROTATION_270 -> 270
            else -> return null
        }
        when ((sensor - displayDegrees + 360) % 360) {
            0 -> 1
            90 -> 6
            180 -> 3
            270 -> 8
            else -> null
        }
    }.getOrNull()


@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal fun actualCameraFinderSession(camera:androidx.camera.core.Camera,front:Boolean,selected:CameraHardwareLens?):FinderSession? =
    runCatching{
        val id=Camera2CameraInfo.from(camera.cameraInfo).cameraId
        if(id.isBlank()||(selected!=null&&selected.logicalId!=id))null else
            FinderSession(id,front,selected?.let(FinderOptic::from))
    }.getOrNull()

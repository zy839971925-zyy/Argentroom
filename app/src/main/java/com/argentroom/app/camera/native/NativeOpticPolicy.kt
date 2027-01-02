// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Size
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A public route describes a candidate, not a proven stream combination.
 * A hidden physical child is NEVER independently opened. */
internal data class NativeOpticRoute(
    val parent: String,
    val child: String?,
    val focalChoices: List<Float>,
    val equivalentMm: Int?,
    val orientation: Int?,
    val raw: List<Size>,
    val jpeg: List<Size>,
    val preview: List<Size>,
    val bayer: List<Int>?,
    // Public advertisement is distinct from DngCreator-compatible geometry.
    val dngRaw:List<Size> = raw,
) {
    val sensor: String get() = child ?: parent
}
internal data class NativeOpticModule(val sensor: String, val routes: List<NativeOpticRoute>) {
    val equivalentMm get() = routes.firstNotNullOfOrNull { it.equivalentMm }
    val rawAdvertised get() = routes.any { it.raw.isNotEmpty() }
    val jpegAdvertised get() = routes.any { it.jpeg.isNotEmpty() }
}
internal enum class NativeOpticFormat(val imageFormat: Int) {
    RAW(ImageFormat.RAW_SENSOR), JPEG(ImageFormat.JPEG)
}
internal data class NativeOpticTuple(
    val route: NativeOpticRoute, val format: NativeOpticFormat, val image: Size, val preview: Size,
) {
    val previewMatchesStill get()=abs(preview.ratio()/image.ratio()-1.0)<=.02
}
private fun Size.area() = width.toLong() * height
private fun Size.validNativeSize() = width in 1..32768 && height in 1..32768
private fun Size.ratio() = maxOf(width,height).toDouble()/minOf(width,height)

/** Direct standalone IDs are tried before pinned child outputs; every retry
 * must preserve the same public physical sensor and explicitly chosen format. */
internal fun nativeOpticModules(routes: List<NativeOpticRoute>): List<NativeOpticModule> =
    routes.distinctBy { it.parent to it.child }.groupBy { it.sensor }
        .map { (id, candidates) ->
            NativeOpticModule(id,candidates.sortedWith(compareBy({ it.child != null }, { it.parent })))
        }.sortedWith(compareBy({ it.equivalentMm ?: Int.MAX_VALUE }, { it.sensor }))

/** A finite ordinary-pixel-mode negotiation. Prefer highest advertised
 * ordinary RAW, below that a conservative readout of this exact same sensor.
 * These are not maximum-mode/UHR stream maps and may be refused by the HAL.
 * A different preview aspect is not silently treated as the same framing. */
internal fun nativeOpticAttempts(module: NativeOpticModule, format: NativeOpticFormat): List<NativeOpticTuple> {
    val alternates = mutableListOf<NativeOpticTuple>()
    val routes = module.routes.flatMap { r ->
        if(r.sensor!=module.sensor || r.orientation !in listOf(0,90,180,270)) return@flatMap emptyList()
        val still=(if(format==NativeOpticFormat.RAW)r.dngRaw.takeIf{r.bayer!=null}.orEmpty() else r.jpeg)
            .filter { it.validNativeSize()&&it.area()<=120_000_000L }.distinct().sortedByDescending { it.area() }
        val captureSizes=listOfNotNull(still.firstOrNull(),
            still.firstOrNull{it.area()<=20_000_000L},still.getOrNull(1),still.lastOrNull()).distinct()
        val previews=r.preview.filter{it.validNativeSize()}.distinct()
        captureSizes.flatMap { size ->
            val exact=previews.filter{abs(it.ratio()/size.ratio()-1.0)<=.02}.sortedByDescending{it.area()}
            // Some modules publish only a different PRIVATE aspect. Keep an
            // honest candidate (with a finder warning) instead of excluding
            // the sensor entirely. The retained RAW stays uncropped.
            val matching=if(exact.isNotEmpty())exact else previews.sortedWith(
                compareBy<Size>{abs(it.ratio()/size.ratio()-1.0)}.thenByDescending{it.area()})
            val nominal=matching.firstOrNull{it.area()<=1920L*1080L}
                ?: matching.lastOrNull()
            val smaller=matching.firstOrNull{it.area()<=1280L*720L}
            // A PRIVATE size and a RAW size individually advertised by a
            // physical camera need not work together. If the HAL rejects the
            // preferred choices, a conservative alternate may still work.
            // Only the finder aspect changes; the existing warning remains.
            val alternate=if(exact.isEmpty())null else previews.asSequence()
                .filter{it !in exact && it.area()<=1280L*720L}
                .sortedWith(compareBy<Size>{abs(it.ratio()/size.ratio()-1.0)}.thenByDescending{it.area()})
                .firstOrNull()
            if(alternate!=null)alternates+=NativeOpticTuple(r,format,size,alternate)
            listOfNotNull(nominal,smaller).distinct().map{NativeOpticTuple(r,format,size,it)}
        }
    }
    // Try a primary candidate for each real route before multiple readout
    // sizes on one parent. A HAL's first advertised combination may fail.
    val grouped=routes.groupBy{it.route.parent to it.route.child}.values
    val maxDepth=grouped.maxOfOrNull{it.size}?:0
    val preferred=(0 until maxDepth).flatMap{depth->grouped.mapNotNull{it.getOrNull(depth)}}.take(8)
    // Never evict or delay a previously tried combination from the bounded
    // retry budget, even when several routes alias one physical sensor.
    return preferred + alternates.sortedByDescending{it.image.area()}.take(8-preferred.size)
}

/** After a *still* rejection, changing only preview size would retry the
 * same readout. Offer the next different output on this exact sensor, only
 * when the photographer asks. Never select JPEG or fire the shutter here. */
internal fun nextNativeRawReadout(attempts:List<NativeOpticTuple>,current:Int):Int? {
    val previous=attempts.getOrNull(current)?:return null
    if(previous.format!=NativeOpticFormat.RAW)return null
    return (current+1 until attempts.size).firstOrNull{n->
        val next=attempts[n]
        next.format==previous.format && next.route.sensor==previous.route.sensor &&
            (next.image!=previous.image || next.route.parent!=previous.route.parent ||
                next.route.child!=previous.route.child)
    }
}

internal fun nativeBayerPattern(cfa:Int?):List<Int>?=when(cfa){
    CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB->listOf(0,1,1,2)
    CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG->listOf(1,0,2,1)
    CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG->listOf(1,2,0,1)
    CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR->listOf(2,1,1,0)
    else->null
}

/** DngCreator's native writer classifies UHR from image dimensions; a
 * coincident ordinary/maximum sensor-array extent is ambiguous even if the
 * desired request used DEFAULT. Only ordinary full-buffer geometry is valid. */
internal fun nativeDngNormalSizes(c:CameraCharacteristics,advertised:List<Size>):List<Size>{
    val pixel=runCatching{c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)}.getOrNull()
    val pre=runCatching{c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)}
        .getOrNull()?.let{Size(it.width(),it.height())}
    val full=listOfNotNull(pixel,pre).filter{it.validNativeSize()}
    if(full.isEmpty())return emptyList()
    val ultra=Build.VERSION.SDK_INT>=31&&runCatching{c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR)}.getOrNull()==true
    val ambiguous=if(ultra)listOfNotNull(
        runCatching{c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)}.getOrNull(),
        runCatching{c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)}
            .getOrNull()?.let{Size(it.width(),it.height())},
    )else emptyList()
    return nativeDngSizeChoices(advertised,full,ambiguous)
}
internal fun nativeDngSizeChoices(advertised:List<Size>,full:List<Size>,ambiguous:List<Size>)=
    advertised.filter{it.validNativeSize()&&it in full&&it !in ambiguous}.distinct()

@RequiresApi(28)
internal fun nativeOpticCatalog(manager:CameraManager):List<NativeOpticModule>{
    fun characteristics(id:String)=runCatching{manager.getCameraCharacteristics(id)}.getOrNull()
    fun make(parent:String,child:String?,c:CameraCharacteristics):NativeOpticRoute?=runCatching{
        // No front mirror ambiguity in the new rear-only optical workbench.
        // CameraX continues to serve the front camera as before.
        if(c.get(CameraCharacteristics.LENS_FACING)!=CameraMetadata.LENS_FACING_BACK)return null
        val map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun ordinary(format:Int):List<Size>{
            val normal=runCatching{map?.getOutputSizes(format)?.toList().orEmpty()}.getOrDefault(emptyList())
            val high=runCatching{map?.getHighResolutionOutputSizes(format)?.toList().orEmpty()}.getOrDefault(emptyList())
            return (normal+high).distinct().filter{it.validNativeSize()}
        }
        val focals=runCatching{c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)}
            .getOrNull()?.filter{it.isFinite()&&it>0f}?.distinct()?.sorted().orEmpty()
        val sensor=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val equivalent=if(sensor!=null&&sensor.width>0f&&sensor.height>0f&&focals.size==1)
            (focals.single()*hypot(36.0,24.0)/hypot(sensor.width.toDouble(),sensor.height.toDouble()))
                .takeIf{it.isFinite()&&it in 1.0..1200.0}?.roundToInt() else null
        val ordinaryRaw=ordinary(ImageFormat.RAW_SENSOR)
        NativeOpticRoute(parent,child,focals,equivalent,c.get(CameraCharacteristics.SENSOR_ORIENTATION),
            ordinaryRaw,ordinary(ImageFormat.JPEG),
            runCatching{map?.getOutputSizes(SurfaceHolder::class.java)?.toList().orEmpty()}.getOrDefault(emptyList()),
            nativeBayerPattern(c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)),
            dngRaw=nativeDngNormalSizes(c,ordinaryRaw))
    }.getOrNull()
    val ids=runCatching{manager.cameraIdList.toList()}.getOrDefault(emptyList())
    val routes=buildList{
        for(id in ids){
            val c=characteristics(id)?:continue
            val children=runCatching{c.physicalCameraIds}.getOrDefault(emptySet())
            if(children.isEmpty()){
                // Ambiguous logical metadata is not a manual physical route.
                val logical=runCatching{c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)}.getOrNull()
                if(logical!=true)make(id,null,c)?.let(::add)
            }else{
                children.sorted().forEach{child->characteristics(child)?.let{make(id,child,it)}?.let(::add)}
            }
        }
    }
    return nativeOpticModules(routes)
}

/** Basic transport checks; they never infer packed RAW10/12 from word16.
 * The last row is permitted to omit its end padding, as Android specifies. */
internal fun nativeRaw16Extent(width:Int,height:Int,rowStride:Int,pixelStride:Int,remaining:Long):Boolean{
    if(width !in 1..32768||height !in 1..32768||pixelStride<2||rowStride<2||remaining<0)return false
    val row=(width-1L)*pixelStride+2
    return row<=rowStride && (height-1L)*rowStride+row<=remaining
}

internal fun nativeSameFrame(parentFrame:Long, sourceFrame:Long, expectedTimestamp:Long?, imageTimestamp:Long,
    expectedFormat:Int, imageFormat:Int, expectedWidth:Int, expectedHeight:Int, imageWidth:Int,imageHeight:Int)=
    parentFrame>=0L&&parentFrame==sourceFrame&&imageTimestamp>0&&imageTimestamp==expectedTimestamp&&
        expectedFormat==imageFormat&&expectedWidth==imageWidth&&expectedHeight==imageHeight

internal fun nativeRearExif(sensor:Int,deviceRotation:Int):Int?=
    when(((sensor-quarterDegrees(deviceRotation))%360+360)%360){ 0->1;90->6;180->3;270->8;else->null }

/** Preview disposal follows the owned session, not the user's newer requested
 * tuple. The renderer may change it only after the actual close fence. */
internal fun nativeDisplayedTuple(owned:NativeOpticTuple?,released:Boolean,requested:NativeOpticTuple?)=
    owned.takeUnless{released}?:requested

/** A public capability candidate, never a guarantee that the HAL will open it.
 * CameraX cannot safely use a parent's DngCreator for a pinned physical child.
 * Start the already explicit native workbench on that exact sensor only when
 * the photographer chose the child, wants RAW and a native tuple is offered.
 * Auto/standalone CameraX, explicit JPEG and incompatible active controls stay
 * on their ordinary paths. No fallback to a different sensor is implied. */
internal fun preferredPinnedNativeRaw(request:CameraHardwareLens?, modules:List<NativeOpticModule>,
    rawRequested:Boolean, nativeControlsSuitable:Boolean):String? {
    val sensor=request?.physicalId ?: return null
    if(request.front || !rawRequested || !nativeControlsSuitable)return null
    val module=modules.singleOrNull { it.sensor==sensor } ?: return null
    return sensor.takeIf { nativeOpticAttempts(module,NativeOpticFormat.RAW).isNotEmpty() }
}

/** Returning the current unpinned, actually bound Auto camera to its own
 * unity stop is an ordinary zoom action, not an explicit physical lock.
 * The unity reference may be advertised through an alias of the same sensor.
 * Never apply this exception to another sensor, parent, or manually pinned
 * camera. An optional active-physical preview result is not required. */
internal fun retainAutoUnityStop(anchor:OpticAnchor?,unity:CameraHardwareLens?,
    bound:FinderSession?,range:ClosedFloatingPointRange<Float>?):Boolean =
    anchor!=null && unity!=null && bound!=null && range!=null && bound.optic==null &&
        anchor.ratio==1f && 1f in range && bound.front==unity.front &&
        bound.logicalId==unity.logicalId && opticalModule(anchor.route)==opticalModule(unity)

/** A same-result sensor ID is strong evidence; optional focal metadata missing
 * is NOT a reason to block the finder. But a positive contradiction to the
 * selected sensor's public focal list cannot be used to rewrite its expected
 * focal length and grant a different camera's DNG calibration. */
internal fun nativeFocalContradicts(advertised:List<Float>, observed:Float?):Boolean {
    val choices=advertised.filter{it.isFinite()&&it>0f}
    val focal=observed?.takeIf{it.isFinite()&&it>0f}?:return false
    return choices.isNotEmpty() && choices.none { abs(it-focal)<=maxOf(.1f,it*.05f) }
}

/** Use the selected physical sensor's own characteristics, not its logical parent.
 * Unknown metadata or evidence of an actual grouped pattern stays conservative. */
internal fun ignoreSpuriousOrdinaryBinning(c:CameraCharacteristics,mode:Int?,reported:Boolean?):Boolean {
    if(Build.VERSION.SDK_INT<31 || reported!=true)return false
    return runCatching {
        val caps=c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?:return false
        val factor=c.get(CameraCharacteristics.SENSOR_INFO_BINNING_FACTOR)
        contradictoryOrdinaryBinningFlag(reported,mode==CameraMetadata.SENSOR_PIXEL_MODE_DEFAULT,
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps &&
                nativeBayerPattern(c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))!=null,
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in caps,
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING in caps,
            factor?.width,factor?.height)
    }.getOrDefault(false)
}

/** Only for DEFAULT, non-CROPPED_RAW tuples from nativeDngNormalSizes.
 * RAW crop uses sensor coordinates. Image.cropRect uses buffer coordinates.
 * Accept a redundant full readout, never a translated or partial readout.
 * A zero sentinel needs independent evidence from both static extents.
 * The optional exception accepts the entire calibrated active area in a full
 * pixel-array RAW buffer (e.g. the crop excludes optical-black margins only).
 * A caller opting into it MUST independently check the written DNG ActiveArea
 * and original plane extent, not trim/relabel the buffer or its CFA. */
internal fun ordinaryGeometryIssue(
    mode:Int?, binning:Boolean?, raw:android.graphics.Rect?, image:android.graphics.Rect,
    full:android.graphics.Rect, pre:android.graphics.Rect?, pixels:Size?,
    allowActiveAreaCrop:Boolean=false,
):String? {
    if(mode!=null && mode!=CameraMetadata.SENSOR_PIXEL_MODE_DEFAULT)return "pixel_mode"
    if(binning==true)return "raw_binning"
    if(full.isEmpty || full.left!=0 || full.top!=0)return "buffer_size"
    val pixelMatch=pixels?.width==full.width() && pixels.height==full.height()
    val preMatch=pre!=null && pre.width()==full.width() && pre.height()==full.height()
    if(!pixelMatch && !preMatch)return "sensor_size"
    // A real active area is nonempty and inside the sensor pixel array.
    // Refuse malformed static metadata even if one size happened to match.
    if(pre!=null && (pre.isEmpty || pre.left<0 || pre.top<0 ||
        (pixels!=null && (pre.right>pixels.width || pre.bottom>pixels.height))))return "sensor_area"
    val redundantZero=pre==full && pixelMatch && raw==android.graphics.Rect()
    if(raw!=null && !redundantZero && raw!=pre && !(pixelMatch && raw==full))return "raw_crop"
    if(image!=full && !(allowActiveAreaCrop && pixelMatch && pre!=null && image==pre && full.contains(pre)))return "buffer_crop"
    return null
}

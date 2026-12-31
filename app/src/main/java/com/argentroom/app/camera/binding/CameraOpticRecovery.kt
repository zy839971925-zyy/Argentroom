// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import androidx.camera.core.resolutionselector.ResolutionSelector

/** A menu choice is a physical module, not a specific route into it. An
 * independently accessible sensor may also be exposed through a logical
 * parent; identical focal lengths do NOT identify the same hardware. */
internal data class OpticBindAttempt(val route: CameraHardwareLens, val compatible: Boolean)

internal fun opticBindAttempts(request:CameraHardwareLens, catalog:List<CameraHardwareLens>):List<OpticBindAttempt> {
    val module = request.physicalId ?: request.logicalId
    val routes = (listOf(request) + catalog.filter {
        it.front == request.front && (it.physicalId ?: it.logicalId) == module
    }).distinctBy { it.id }
    return routes.flatMap { listOf(OpticBindAttempt(it,false),OpticBindAttempt(it,true)) }
}

/** CameraX orders these sizes in *sensor* coordinates. The compatibility
 * path keeps its ordering and offers only buffers which this exact child
 * advertises. Never transpose or invent a stream size, including at 90°.
 * No metadata: allow regular CameraX negotiation. Known disjoint maps:
 * fail this route, not every lens and not ordinary Auto. */
internal fun opticStreamSizes(offered:List<Size>, child:Set<Size>):List<Size> =
    orderedPhysicalSizes(offered, child, complete = true)

// Keep the original JVM entry as well as the explicit completeness-aware overload.
// A default Kotlin parameter alone would remove the one-argument bytecode method.
internal fun opticStreamSelector(sizes: List<Size>): ResolutionSelector =
    opticStreamSelector(sizes, complete = true)

internal fun opticStreamSelector(sizes: List<Size>, complete: Boolean): ResolutionSelector {
    val allowed=sizes.toSet()
    return ResolutionSelector.Builder().apply {
        if(allowed.isNotEmpty()) setResolutionFilter { offered, _ -> orderedPhysicalSizes(offered,allowed,complete) }
    }.build()
}

/** A logical camera may advertise 0.6×–100× by switching modules. That is
 * not a pinned sensor's zoom range. In manual mode never offer another
 * lens's wider field or promise undocumented digital magnification. Auto
 * keeps the camera's full reported range, including optical hand-offs. */
internal fun finderZoomRange(route:CameraHardwareLens?,low:Float,high:Float):ClosedFloatingPointRange<Float>? {
    if(!low.isFinite() || !high.isFinite() || low<=0f || low>1f || high<1f) return null
    if(route==null) return low..high
    val ceiling=route.maxDigitalZoom?.takeIf { it.isFinite() && it>=1f }
        ?: if(route.physicalId==null) high else 1f
    return 1f..minOf(high,ceiling)
}

/** A logical active camera can legitimately differ from a pinned physical output.
 * Do not interrupt the shutter just because its physical result was omitted. Actual
 * output conflicts and real bind/preview failures still warrant a recovery action. */
internal fun manualOpticNeedsRecovery(
    proof: PhysicalLensProof,
    wrongSize: Boolean,
    bindExhausted: Boolean,
    previewStalled: Boolean,
): Boolean = proof == PhysicalLensProof.CONTRADICTED || wrongSize || bindExhausted || previewStalled

/** Race-safe bound on negotiation. Stale callbacks, a shutter already
 * issued, or an unsupported explicit RAW experiment cannot start another
 * exposure or take ownership of a newer request. Exhaustion has no Auto
 * target: the photographer must select it deliberately. */
internal enum class OpticRetry { KEEP, NEXT, EXHAUSTED }
internal fun opticRetry(attempts:List<OpticBindAttempt>,index:Int,failed:OpticBindAttempt?,
    selectedSame:Boolean,busy:Boolean,experiment:Boolean):OpticRetry = when {
    failed==null || attempts.getOrNull(index)!=failed || !selectedSame || busy -> OpticRetry.KEEP
    experiment || index==attempts.lastIndex -> OpticRetry.EXHAUSTED
    else -> OpticRetry.NEXT
}

/** A physical shortcut is a request for this module, not a zoom command on
 * some other camera. Relative focal length alone is invalid across sensors. */
internal data class OpticAnchor(val ratio:Float,val route:CameraHardwareLens)
internal fun opticalModule(l:CameraHardwareLens?)=l?.let { it.front to (it.physicalId?:it.logicalId) }
internal fun opticalAnchors(default:CameraHardwareLens?,routes:List<CameraHardwareLens>):List<OpticAnchor> =
    opticalAnchors(default,routes,null)

internal fun opticalAnchors(default:CameraHardwareLens?,routes:List<CameraHardwareLens>,
    unityFocal:FinderUnityFocal?):List<OpticAnchor>{
    fun field(l:CameraHardwareLens?,measured:FinderUnityFocal?=null):Double? {
        l?:return null
        // Multiple physical focal lengths are not individually selectable
        // with a CameraX zoom-ratio command. Keep the module in the menu.
        val f=(if(l.focalChoicesMm.distinct().size>1) measured?.takeIf{it.routeId==l.id}?.focalMm
            else l.actualFocalMm)?.takeIf{it.isFinite()&&it>0}?:return null
        return l.sensorDiagonalMm?.takeIf{it.isFinite()&&it>0}?.let{f/it}
    }
    val ref=field(default,unityFocal)?:return emptyList()
    return routes.asSequence().filter{it.front==default?.front}
        .mapNotNull{route ->
            val q=field(route)?.let{it/ref}?.takeIf{it.isFinite()&&it in .01..100.0}?:return@mapNotNull null
            OpticAnchor(q.toFloat(),route)
        }.distinctBy{opticalModule(it.route)}.sortedBy{it.ratio}.toList()
}

/** No equally labelled control may select an arbitrary sensor. Ambiguous
 * same-FOV modules remain separate, selectable entries in the lens menu. */
internal fun opticMarkLabel(ratio:Float):Float = (kotlin.math.round(ratio*10f)/10f).takeIf { it>0f }?:ratio
internal fun uniqueOpticMarks(available:List<OpticAnchor>)=available.groupBy{opticMarkLabel(it.ratio)}
    .values.mapNotNull{it.singleOrNull()}.sortedBy{it.ratio}
internal fun visibleOpticMarks(values:List<Float>,slots:Int):List<Float> {
    if(values.isEmpty())return listOf(1f)
    if(values.size<=slots)return values
    val center=values.minBy{kotlin.math.abs(kotlin.math.ln(it))}
    if(slots<=1)return listOf(center)
    val output=mutableSetOf(center,values.last())
    if(slots>=3)output.add(values.first())
    for(it in values)if(output.size<slots)output.add(it)
    return output.sorted()
}


/** Actual unity observation takes priority over static naming, particularly on variable-optical
 * parents. Never infer a baseline by picking the first/smallest focal length. */
internal fun finderOpticalUnity(routes:List<CameraHardwareLens>,observedAtUnity:String?):CameraHardwareLens? =
    routes.singleOrNull{observedAtUnity!=null && it.id==observedAtUnity}
        ?:routes.singleOrNull{it.unityOpticalReference}

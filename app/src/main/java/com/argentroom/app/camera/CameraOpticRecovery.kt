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
    if(child.isEmpty()) offered else offered.filter { it in child }

internal fun opticStreamSelector(sizes:List<Size>):ResolutionSelector {
    val allowed=sizes.toSet()
    return ResolutionSelector.Builder().apply {
        if(allowed.isNotEmpty()) setResolutionFilter { offered, _ -> opticStreamSizes(offered,allowed) }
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

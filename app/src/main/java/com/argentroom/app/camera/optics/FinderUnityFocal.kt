// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/** Scale for *other* fixed optical anchors. Never sends a lens command or claims which
 * intermediate focal lengths a variable lens can select. The value is generation-local. */
internal data class FinderUnityFocal(val routeId: String, val focalMm: Float)

internal fun measuredFinderUnityFocal(
    route: CameraHardwareLens,
    result: CameraOpticsObservation?,
): FinderUnityFocal? {
    if (route.focalChoicesMm.distinct().size <= 1 || result == null) return null
    if (result.logicalCameraId != route.logicalId) return null
    // A 1× UI request alone is not a physical focal measurement; wait for this frame.
    val ratio = result.zoomRatio ?: return null
    if (!ratio.isFinite() || kotlin.math.abs(ratio - 1f) > .001f) return null
    val child = route.physicalId
    if (child != null) {
        if (result.physicalId != child || result.physicalOutputResultId != child) return null
    } else if (route.reportedLogicalMulti != false ||
        (result.physicalId != null && result.physicalId != route.logicalId)) return null
    val mm = result.focalMm?.takeIf { it.isFinite() && it > 0f } ?: return null
    if (route.focalChoicesMm.none { listed ->
        listed.isFinite() && listed > 0f && kotlin.math.abs(mm - listed) <= maxOf(.1f, listed * .05f)
    }) return null
    return FinderUnityFocal(route.id, mm)
}

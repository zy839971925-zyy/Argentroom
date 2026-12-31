// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/** Display ratios are relative to the ordinary rear view, never to the bound telephoto.
 * Unknown digital reach means only the optical anchor is proven, not another sensor's range. */
private fun OpticAnchor.globalMax(measured: Map<String, Float>): Float {
    val cap = (measured[route.id] ?: route.maxDigitalZoom)?.takeIf { it.isFinite() && it >= 1f } ?: 1f
    return (ratio * cap).takeIf { it.isFinite() } ?: ratio
}

/** A rendered "5×" label is deliberately not a sensor identifier. Two sensors with
 * the same rounded label may nevertheless have entirely disjoint physical framing
 * ranges. In Auto the transport may use those ranges; the UI still omits ambiguous
 * shortcut labels and the manual lens menu still shows each real module. If maps
 * overlap, lack an upper limit, or only meet at one boundary, keep this conservative:
 * the ordinary camera/manual selection is preferable to guessing which sensor won. */
internal class FinderTransportChoices(anchors: List<OpticAnchor>) {
    private val groups = anchors.sortedBy { it.ratio }.groupBy { opticMarkLabel(it.ratio) }.values
    private val singles = groups.mapNotNull { it.singleOrNull() }
    private val collisions = groups.filter { it.size > 1 }
    fun routes(measured: Map<String, Float>): List<OpticAnchor> {
        if (collisions.isEmpty()) return singles
        return buildList {
            addAll(singles)
            for (group in collisions) {
                var lastMax = 0f
                val disjoint = group.all { mark ->
                    val limit = measured[mark.route.id] ?: mark.route.maxDigitalZoom
                    val hi = limit?.let { mark.ratio * it }
                    val valid = limit != null && limit.isFinite() && limit >= 1f &&
                        hi != null && hi.isFinite() && mark.ratio > lastMax
                    if (valid) lastMax = checkNotNull(hi)
                    valid
                }
                if (disjoint) addAll(group)
            }
        }.sortedBy { it.ratio }
    }
}

internal fun opticalDialRange(marks: List<OpticAnchor>, home: ClosedFloatingPointRange<Float>,
                              measured: Map<String, Float>): ClosedFloatingPointRange<Float> {
    var low = home.start
    var high = home.endInclusive
    for (mark in marks) {
        if (mark.ratio == 1f) continue // Home is the actual unpinned session, not its child.
        low = minOf(low, mark.ratio)
        high = maxOf(high, mark.globalMax(measured))
    }
    return low..high
}

/** A dial can span disjoint routes. Snap a genuine gap to its closest field of view instead
 * of showing a target no sensor can frame. Relative distance is symmetric going in/out. */
internal fun reachableZoom(marks: List<OpticAnchor>, target: Float,
                           home: ClosedFloatingPointRange<Float>, measured: Map<String, Float>): Float {
    var closest = target.coerceIn(home.start, home.endInclusive)
    if (closest == target) return target
    fun distance(value: Float) = maxOf(target / value, value / target)
    for (mark in marks) {
        if (mark.ratio == 1f) continue
        val candidate = target.coerceIn(mark.ratio, mark.globalMax(measured))
        if (candidate == target) return target
        if (distance(candidate) < distance(closest)) closest = candidate
    }
    return closest
}

/** Choose the longest optical anchor that can actually frame the request. Prefer the ordinary
 * route at unity. Hysteresis is only temporary while dragging across an optical seam. */
internal fun automaticModule(marks: List<OpticAnchor>, target: Float, bound: OpticAnchor?,
                             dragging: Boolean, measured: Map<String, Float> = emptyMap(),
                             home: ClosedFloatingPointRange<Float>? = null): OpticAnchor? {
    if (!target.isFinite() || target <= 0f) return null
    if (dragging && bound != null && bound.ratio > 1f && target in bound.ratio * .97f..bound.ratio) return bound
    if (dragging && bound == null && target > .97f && target < 1f && home?.contains(target) != false) return null
    // A shorter-than-unity module may be the only source able to reach an unusual
    // request, but never prefer cropping it over home when home itself can frame it.
    val longest = marks.lastOrNull { mark ->
        mark.ratio != 1f && mark.ratio <= target && target <= mark.globalMax(measured)
    }
    if (longest != null && (longest.ratio > 1f || target < 1f || home?.contains(target) == false)) return longest
    // Absence of a reported ceiling is not a rejection. On an existing dial range allow a
    // candidate rebind, without advertising extra reach. The bound range settles the attempt.
    return marks.lastOrNull { mark ->
        (if (target >= 1f) mark.ratio > 1f else mark.ratio < 1f) && mark.ratio <= target &&
            measured[mark.route.id] == null && mark.route.maxDigitalZoom == null
    }
}

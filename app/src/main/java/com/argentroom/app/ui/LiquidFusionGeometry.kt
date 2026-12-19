/* Argentroom — UI-only elastic geometry. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.ui

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A capsule occupies the inside of the unchanged touch target. The short axis is always Y:
 * a vertical toolbar transposes its coordinates before computing its silhouette.
 */
internal object LiquidFusionGeometry {
    data class Pill(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val cx get() = (left + right) * .5f
        val cy get() = (top + bottom) * .5f
        val height get() = bottom - top
        val radius get() = min(right - left, height) * .5f
        fun transposed() = Pill(top, left, bottom, right)
        fun shifted(dx: Float, dy: Float) = Pill(left + dx, top + dy, right + dx, bottom + dy)

        /** The short axis gains more width while the edge nearest the touch is drawn toward it. */
        fun swell(press: Float, unit: Float): Pill {
            val lift = fraction(press)
            val dx = (3.1f * unit).coerceAtMost((right - left) * .12f) * lift
            val dy = (2.4f * unit).coerceAtMost(height * .10f) * lift
            return Pill(left - dx, top - dy, right + dx, bottom + dy)
        }

        fun usable() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            right > left && bottom > top
    }

    data class Neck(
        val x0: Float, val x1: Float, val curve: Float,
        val rise0: Float, val rise1: Float,
        val top0: Float, val top1: Float, val waistTop: Float,
        val bottom0: Float, val bottom1: Float, val waistBottom: Float,
    )

    fun fraction(value: Float): Float = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

    /**
     * No bridge at rest, across rows, or across intentional spacing. The attachment points
     * lie just inside each capsule's curved cap; the centerline closes to zero width before
     * disconnecting, rather than leaving a rectangular seam or a permanent fused strip.
     */
    fun neck(a: Pill, b: Pill, aPress: Float, bPress: Float, unit: Float): Neck? {
        if (!a.usable() || !b.usable() || !unit.isFinite() || unit <= 0f) return null
        if (a.cx >= b.cx || abs(a.cy - b.cy) > min(a.height, b.height) * .22f) return null
        val press = maxOf(fraction(aPress), fraction(bPress))
        if (press <= .02f) return null
        val ra = a.radius
        val rb = b.radius
        val reach = min(15f * unit, min(ra, rb) * .79f)
        val gap = (b.left - a.right).coerceAtLeast(0f)
        val start = gap / reach
        if (press <= start) return null
        // Weight both contact and separation. Distant neighbours only get a thin join.
        val u = ((press - start) / (1f - .54f * start)).coerceIn(0f, 1f)
        val blend = u * u * (3f - 2f * u)
        if (blend < .001f) return null
        val inset = .035f + .48f * blend
        val inA = ra * inset
        val inB = rb * inset
        val x0 = a.right - inA
        val x1 = b.left + inB
        if (x0 >= x1) return null
        val arcA = sqrt(inA * (2f * ra - inA))
        val arcB = sqrt(inB * (2f * rb - inB))
        val ha = a.height * .5f - ra + arcA
        val hb = b.height * .5f - rb + arcB
        val mid = (a.cy + b.cy) * .5f
        val hw = min(ra, rb) * .67f * blend
        val curve = (x1 - x0) * .21f
        // Match the actual circular tangent at both ends. A horizontal handle
        // on a sloping cap produces a visible kink once the paths are united.
        return Neck(
            x0, x1, curve,
            min(curve * (ra - inA) / arcA, .88f * (ha - hw)),
            min(curve * (rb - inB) / arcB, .88f * (hb - hw)),
            a.cy - ha, b.cy - hb, mid - hw,
            a.cy + ha, b.cy + hb, mid + hw,
        )
    }
}

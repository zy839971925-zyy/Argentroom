// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A long press is a *second* gesture. Ordinary taps, scrolling and the
 * old horizontal editor scrub don't acquire this state. Capture dimensions
 * once: a resize, consumed pointer or second finger aborts the transaction. */
internal class PagePull(
    private val viewport: IntSize,
    private val count: Int,
    private val pitch: Float,
    private val scroll: Int,
    private val rtl: Boolean,
    private val origin: Offset,
    private val threshold: Float,
) {
    private var cancelled = false
    private fun Offset.validPoint() = this != Offset.Unspecified && x.isFinite() && y.isFinite()
    private fun index(x: Float): Int {
        val reading = if (rtl) viewport.width - x else x
        return ((reading + scroll) / pitch).toInt().coerceIn(0, count - 1)
    }

    /** Within the arm radius the release is a no-op. A horizontal pull
     * lands where it points. A vertical pull can reach offscreen tabs
     * (larger fonts), advancing one tab per notch. Up = next in reading
     * order, down = previous. Going back to the origin disarms, always. */
    fun sample(point: Offset, size: IntSize, currentScroll: Int, valid: Boolean): PullSample? {
        if (cancelled || !valid || viewport != size || currentScroll != scroll || count < 2 ||
            viewport.width <= 0 || viewport.height <= 0 || !pitch.isFinite() || pitch <= 0f ||
            !threshold.isFinite() || threshold <= 0f || !point.validPoint() || !origin.validPoint() ||
            origin.x !in 0f..viewport.width.toFloat() || origin.y !in 0f..viewport.height.toFloat()
        ) {
            cancelled = true
            return null
        }
        val start = index(origin.x)
        val delta = point - origin
        if (!delta.validPoint()) {
            cancelled = true
            return null
        }
        val inside = delta.getDistanceSquared() < threshold * threshold
        val x = index(point.x)
        val notch = max(viewport.height.toFloat(), 2f * threshold)
        val force = Offset(
            (delta.x / max(threshold, pitch)).coerceIn(-1f, 1f),
            (delta.y / notch).coerceIn(-1f, 1f),
        )
        if (inside) return PullSample(point, start, false, force, origin.x)
        val next = when {
            // Starting on a divider must not turn a vertical pull the other
            // way because of a pixel of sideways drift. A deliberate sideways
            // crossing still points directly at a page, including on diagonals.
            x != start && (abs(delta.x) >= threshold || abs(delta.x) >= abs(delta.y)) -> x
            abs(delta.y) >= threshold || abs(delta.y) > abs(delta.x) -> {
                val pastArm = (abs(delta.y) - threshold).coerceAtLeast(0f)
                val steps = 1 + min(count - 2, (pastArm / notch).toInt())
                (start + (if (delta.y < 0f) steps else -steps) + count) % count
            }
            else -> {
                val forward = (delta.x > 0f) != rtl
                (start + (if (forward) 1 else -1) + count) % count
            }
        }
        return PullSample(point, next, true, force, origin.x)
    }
}

internal data class PullSample(
    val at: Offset, val page: Int, val commit: Boolean, val tension: Offset, val homeX: Float,
    val leftPx: Float? = null, val badge: Boolean = true, val aimPx: Float? = null,
)

/** Screen coordinates. As the finger runs out of headroom the badge rounds
 * the fingertip instead of jumping from above it to below. Keep the chosen
 * side for the whole gesture, even when the pointer crosses the midline. */
internal fun pullBadge(
    root: IntSize, finger: Offset, homeX: Float, badge: Size, rim: Float, gap: Float,
): Offset? {
    val w = badge.width
    val h = badge.height
    val maxX = root.width - w - rim
    val maxY = root.height - h - rim
    if (maxX < rim || maxY < rim) return null
    val above = finger.y - gap - h
    val below = finger.y + gap
    val u = ((rim - above) / (gap + h)).coerceIn(0f, 1f)
    val t = u * u * (3f - 2f * u)
    val side = if (homeX <= root.width * .5f) 1f else -1f
    val arc = side * (w * .5f + gap * .7f) * (4f * t * (1f - t))
    val x = finger.x - w * .5f + arc
    val y = max(above, rim) * (1f - t) + below * t
    return Offset(x.coerceIn(rim, maxX), y.coerceIn(rim, maxY))
}

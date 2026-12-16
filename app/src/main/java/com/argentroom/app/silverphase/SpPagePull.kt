// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.ui.geometry.Offset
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
        if (inside) return PullSample(point, start, false, force)
        val next = when {
            x != start -> x
            abs(delta.y) >= threshold -> {
                val steps = 1 + min(count - 2, ((abs(delta.y) - threshold) / notch).toInt())
                (start + (if (delta.y < 0f) steps else -steps) + count) % count
            }
            else -> {
                val forward = (delta.x > 0f) != rtl
                (start + (if (forward) 1 else -1) + count) % count
            }
        }
        return PullSample(point, next, true, force)
    }
}

internal data class PullSample(val at: Offset, val page: Int, val commit: Boolean, val tension: Offset)

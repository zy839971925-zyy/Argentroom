// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

/**
 * Pure, layout-only hit test for a horizontal segmented rail.
 * Never reads animated visual positions, spring state, or shell paint transforms.
 */
internal fun dockSlotAt(
    x: Float,
    viewport: Int,
    scroll: Int,
    pitch: Float,
    count: Int,
    rtl: Boolean,
): Int {
    if (count <= 1 || !x.isFinite() || !pitch.isFinite() || pitch <= 0f || viewport <= 0) return 0
    val reading = if (rtl) viewport - x else x
    val logical = reading + scroll
    return (logical / pitch).toInt().coerceIn(0, count - 1)
}

/**
 * Monotonic C1 decay of the initial off-center grip offset as total finger travel accumulates.
 * Because [cumulativeTravelPx] never decreases during a gesture, micro-tremors around the
 * touch-down point cannot produce a V-shaped reversal cusp.
 */
internal fun monotonicGripFactor(cumulativeTravelPx: Float, pitch: Float): Float {
    if (!cumulativeTravelPx.isFinite() || !pitch.isFinite() || pitch <= 0f) return 0f
    val span = pitch * 0.65f
    val u = (cumulativeTravelPx.coerceAtLeast(0f) / span).coerceIn(0f, 1f)
    val rem = 1f - u
    return rem * rem
}

/**
 * Deadzoned, saturated shell strain from displacement and smoothed velocity (px/s).
 * Prevents sub-pixel capacitive noise and 1 ms coalesced events from shaking the capsule
 * during a stationary hold or slow drag.
 */
internal fun smoothVelocityStrain(
    dx: Float,
    dy: Float,
    velocityXPxPerSec: Float,
    pitch: Float,
    height: Float,
    deadzonePx: Float,
): Offset {
    if (!dx.isFinite() || !dy.isFinite() || !pitch.isFinite() || pitch <= 0f ||
        !height.isFinite() || height <= 0f
    ) return Offset.Zero
    val safeDeadzone = deadzonePx.coerceAtLeast(0f)
    val safeVx = if (velocityXPxPerSec.isFinite()) velocityXPxPerSec else 0f
    val stationary = abs(dx) < safeDeadzone && abs(dy) < safeDeadzone && abs(safeVx) < safeDeadzone * 12f
    if (stationary) return Offset.Zero

    val effDx = when {
        abs(dx) <= safeDeadzone -> 0f
        dx > 0f -> dx - safeDeadzone
        else -> dx + safeDeadzone
    }
    val effDy = when {
        abs(dy) <= safeDeadzone -> 0f
        dy > 0f -> dy - safeDeadzone
        else -> dy + safeDeadzone
    }
    val dispX = effDx / (abs(effDx) + pitch * 0.85f)
    val normV = safeVx / (pitch * 6.5f)
    val velX = normV / (abs(normV) + 1.25f)
    val sx = (0.58f * dispX + 0.42f * velX).coerceIn(-1f, 1f)
    val sy = (effDy / (abs(effDy) + height * 0.95f)).coerceIn(-1f, 1f)
    return Offset(sx, sy)
}

/**
 * Explicitly decoupled capsule interaction snapshot:
 *  - [selectedSlot]: authoritative logical selection owned by the parent screen.
 *  - [pressedSlot]: physical slot currently pressed on DOWN (cleared once dragging starts,
 *    released, or cancelled). Only this slot may show press-down bounce feedback.
 *  - [hoveredSlot]: slot currently aimed at during hold/drag (for readout & tint coverage).
 *  - [isDragging]: true once the pointer leaves tap mode into horizontal or vertical drag.
 *  - [dragLeftPx]: continuous reading-order lens position while dragging, else null.
 */
internal data class CapsuleInteractionState(
    val selectedSlot: Int? = null,
    val pressedSlot: Int? = null,
    val hoveredSlot: Int? = null,
    val isDragging: Boolean = false,
    val dragLeftPx: Float? = null,
) {
    fun onDown(hitSlot: Int): CapsuleInteractionState = copy(
        pressedSlot = hitSlot,
        hoveredSlot = hitSlot,
        isDragging = false,
        dragLeftPx = null,
    )

    fun onEnterDrag(targetSlot: Int, leftPx: Float?): CapsuleInteractionState = copy(
        pressedSlot = null,
        hoveredSlot = targetSlot,
        isDragging = true,
        dragLeftPx = leftPx,
    )

    fun onDrag(targetSlot: Int, leftPx: Float?): CapsuleInteractionState = copy(
        pressedSlot = null,
        hoveredSlot = targetSlot,
        isDragging = true,
        dragLeftPx = leftPx,
    )

    fun onRelease(): CapsuleInteractionState = copy(
        pressedSlot = null,
        hoveredSlot = null,
        isDragging = false,
        dragLeftPx = null,
    )

    fun onCancel(): CapsuleInteractionState = copy(
        pressedSlot = null,
        hoveredSlot = null,
        isDragging = false,
        dragLeftPx = null,
    )
}

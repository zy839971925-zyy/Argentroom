// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Rect
import com.argentroom.app.R
import kotlin.math.abs

/** Non-drag crop edits. Directions are on the photo, not text direction.
 * Move by 2% of the full axis; scale the longer normalized span by five
 * percentage points. The scale is shared by both axes, so it preserves
 * the current frame's pixel ratio, including fixed panoramic gates. */
internal enum class CropStep(@StringRes val label: Int) {
    SMALLER(R.string.crop_step_smaller),
    LARGER(R.string.crop_step_larger),
    LEFT(R.string.crop_step_left),
    RIGHT(R.string.crop_step_right),
    UP(R.string.crop_step_up),
    DOWN(R.string.crop_step_down);

    /** null means this action would have no visible effect at the limit. */
    fun target(r: Rect): Rect? {
        if (!r.isFinite || r.isEmpty) return null
        val next = when (this) {
            LEFT -> r.translate(-minOf(.02f, r.left), 0f)
            RIGHT -> r.translate(minOf(.02f, 1f - r.right), 0f)
            UP -> r.translate(0f, -minOf(.02f, r.top))
            DOWN -> r.translate(0f, minOf(.02f, 1f - r.bottom))
            SMALLER, LARGER -> {
                val span = maxOf(r.width, r.height)
                val shortest = minOf(r.width, r.height)
                val scale = when (this) {
                    SMALLER -> maxOf(1f - .05f / span, minOf(1f, MIN_CROP_SPAN / shortest))
                    else -> minOf(1f + .05f / span, 1f / span)
                }
                val w = minOf(1f, r.width * scale)
                val h = minOf(1f, r.height * scale)
                val l = (r.center.x - w * .5f).coerceIn(0f, 1f - w)
                val t = (r.center.y - h * .5f).coerceIn(0f, 1f - h)
                Rect(l, t, l + w, t + h)
            }
        }
        return next.takeIf { visiblyDifferent(r, next) }
    }
}

internal fun visiblyDifferent(a: Rect, b: Rect): Boolean =
    abs(a.left - b.left) > 1e-6f || abs(a.top - b.top) > 1e-6f ||
        abs(a.right - b.right) > 1e-6f || abs(a.bottom - b.bottom) > 1e-6f

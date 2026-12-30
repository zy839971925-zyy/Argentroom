// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.hasSemantic
import com.argentroom.app.masks.MaskComponent.Radial
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.ui.EnhancedSlider

internal typealias RadialEdit = (Radial) -> Radial

/** Work on the live layer. A queued callback must not replace a new gradient or skin mask. */
internal fun List<LocalAdjustment>.editRadial(index: Int, transform: RadialEdit): List<LocalAdjustment> {
    val adjustment = getOrNull(index) ?: return this
    val mask = adjustment.mask
    if (mask.hasSemantic) return this
    val old = mask.components.firstOrNull()?.shape as? Radial ?: return this
    val next = mask.withPrimaryShape(transform(old))
    if (next === mask) return this
    return toMutableList().also { it[index] = adjustment.copy(mask = next) }
}

/** Display a legacy rotation on a single dial without rewriting the stored angle. */
internal fun radialDial(degrees: Float): Float {
    if (!degrees.isFinite()) return 0f
    val angle = degrees % 360f
    return when {
        angle > 180f -> angle - 360f
        angle < -180f -> angle + 360f
        else -> angle
    }
}

/**
 * A single Size control is safe only for equal normalized radii. Unequal
 * radii from a preset, a rotated mask or an on-photo drag always get their
 * own controls; making them equal is a separate, named edit.
 */
@Composable
internal fun RadialControls(shape: Radial, edit: (RadialEdit) -> Unit) {
    val pulse = rememberSpHaptics()
    val reduce = LocalSpReduceMotion.current
    var expanded by remember { mutableStateOf(false) }
    val unequal = shape.rx != shape.ry
    val split = expanded || unequal
    EnhancedSlider(
        stringResource(R.string.tool_masks_position_x), shape.cx, 0f..1f,
        { v -> edit { it.copy(cx = v) } }, step = .01f, decimals = 2, default = .5f,
    )
    EnhancedSlider(
        stringResource(R.string.tool_masks_position_y), shape.cy, 0f..1f,
        { v -> edit { it.copy(cy = v) } }, step = .01f, decimals = 2, default = .5f,
    )
    val action = when {
        unequal -> R.string.mask_axes_equal
        split -> R.string.mask_axes_link
        else -> R.string.mask_axes_separate
    }
    OutlinedButton(
        onClick = {
            pulse.select()
            if (unequal) edit { it.copy(ry = it.rx) }
            expanded = !split
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        AxisGlyph(shape)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(action))
    }
    Column(if (reduce) Modifier else Modifier.animateContentSize(tween(180))) {
        val help = stringResource(R.string.tool_masks_size_help)
        if (split) {
            EnhancedSlider(
                stringResource(R.string.mask_axes_x), shape.rx, .02f..1f,
                { v ->
                    expanded = true
                    edit { it.copy(rx = v) }
                },
                step = .01f, decimals = 2, default = .3f,
            )
            EnhancedSlider(
                stringResource(R.string.mask_axes_y), shape.ry, .02f..1f,
                { v ->
                    expanded = true
                    edit { it.copy(ry = v) }
                },
                step = .01f, decimals = 2, default = .3f,
                tooltip = stringResource(R.string.mask_axes_fraction),
            )
            if (unequal) {
                EnhancedSlider(
                    stringResource(R.string.mask_axes_angle), radialDial(shape.angleDeg), -180f..180f,
                    { v -> edit { it.copy(angleDeg = v) } },
                    step = 1f, decimals = 0, default = 0f,
                )
            }
        } else {
            EnhancedSlider(
                stringResource(R.string.tool_masks_size), shape.rx, .02f..1f,
                { v -> edit { if (it.rx == it.ry) it.copy(rx = v, ry = v) else it } },
                step = .01f, decimals = 2, default = .3f, tooltip = help,
            )
        }
    }
    EnhancedSlider(
        stringResource(R.string.tool_masks_feather), shape.feather, 0f..1f,
        { v -> edit { it.copy(feather = v) } },
        step = .01f, decimals = 2, default = .5f,
        tooltip = stringResource(R.string.tool_masks_feather_help),
    )
}

/** A small square coordinate key, not an aspect-correct image preview. */
@Composable
private fun AxisGlyph(shape: Radial) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(26.dp)) {
        val radiusX = shape.rx.takeIf { it.isFinite() && it > 0f } ?: return@Canvas
        val radiusY = shape.ry.takeIf { it.isFinite() && it > 0f } ?: return@Canvas
        val longest = maxOf(radiusX, radiusY)
        val half = size.minDimension * .41f
        val x = (radiusX / longest * half).coerceAtLeast(1.dp.toPx())
        val y = (radiusY / longest * half).coerceAtLeast(1.dp.toPx())
        rotate(radialDial(shape.angleDeg)) {
            drawOval(ink, center - Offset(x, y), Size(2f * x, 2f * y), style = Stroke(1.5.dp.toPx()))
            drawLine(ink, center - Offset(x, 0f), center + Offset(x, 0f), 1.dp.toPx())
            drawCircle(ink, 2.dp.toPx(), center + Offset(x, 0f))
        }
    }
}

/* Argentroom — local optical control for the process and library rails. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** One deformation for the painted rim and the inner refracting surface. */
internal fun dockLensScale(width: Float, px: Float, lift: Float, pull: Offset, stretch: Float): Offset {
    val vertical = kotlin.math.abs(pull.y)
    val sx = lift * (1f + stretch) - vertical * .038f
    val sy = lift * (1f - stretch * 1.32f) + vertical * .065f
    return Offset(
        sx.coerceIn(.72f, 1f + 24f * px / width.coerceAtLeast(1f)),
        sy.coerceIn(.72f, 1.29f),
    )
}

/** Resolve the same dragged capsule for both materials, including RTL and resisted ends. */
@Composable
internal fun Modifier.studioLens(
    segment: Dp,
    positionPx: () -> Float,
    opacity: () -> Float = { 1f },
    expansion: () -> Float = { 1f },
    tension: () -> Offset = { Offset.Zero },
    stretch: () -> Float = { 0f },
    refract: Boolean = true,
): Modifier = controlLens(opacity = opacity, refract = refract) {
    val pitch = segment.toPx()
    val width = (pitch - 6.dp.toPx()).coerceIn(0f, size.width)
    val height = (size.height - 8.dp.toPx()).coerceAtLeast(0f)
    val rtl = layoutDirection == LayoutDirection.Rtl
    val pos = positionPx()
    val base = pos.coerceIn(0f, (size.width - pitch).coerceAtLeast(0f))
    val x = lensLeft(size.width, width, pitch, base, rtl)
    val pull = tension()
    val scale = dockLensScale(width, density, expansion(), pull, stretch())
    val cx = x + width * .5f + (if (rtl) base - pos else pos - base)
    val cy = size.height * .5f + pull.y * 1.28.dp.toPx()
    lensBounds(cx, cy, width * scale.x, height * scale.y)
}

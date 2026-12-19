/* Argentroom — local optical control for the process and library rails. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.glassPalette
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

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

/**
 * Selected indicator only: never duplicates or warps foreground glyphs. If this
 * rail floats over Compose content, StudioDockStack handles the real background.
 */
@Composable
internal fun Modifier.studioLens(
    segment: Dp,
    positionPx: () -> Float,
    opacity: () -> Float = { 1f },
    expansion: () -> Float = { 1f },
    tension: () -> Offset = { Offset.Zero },
    stretch: () -> Float = { 0f },
): Modifier {
    val chrome = LocalStudioChrome.current
    val palette = glassPalette()
    val material = MaterialTheme.colorScheme.secondaryContainer
    val offset = rememberUpdatedState(positionPx)
    val fade = rememberUpdatedState(opacity)
    val growth = rememberUpdatedState(expansion)
    val force = rememberUpdatedState(tension)
    val wobble = rememberUpdatedState(stretch)
    return then(remember(segment, chrome, material, palette) {
        Modifier.drawWithCache {
            val segmentWidth = segment.toPx()
            val railWidth = size.width.roundToInt()
            val w = (segmentWidth - 6.dp.toPx()).roundToInt().coerceIn(0, railWidth)
            val h = (size.height - 8.dp.toPx()).roundToInt().coerceAtLeast(0)
            val top = (size.height - h) * .5f
            val rect = Size(w.toFloat(), h.toFloat())
            val radius = CornerRadius(rect.minDimension * .5f)
            val rtl = layoutDirection == LayoutDirection.Rtl
            val rim = Brush.linearGradient(
                0f to Color.White.copy(alpha = .68f), .24f to palette.ink.copy(alpha = .11f),
                .66f to palette.ink.copy(alpha = .025f), 1f to Color.White.copy(alpha = .39f),
                end = Offset(rect.width, rect.height),
            )
            val fill = Brush.verticalGradient(
                0f to palette.lens.copy(alpha = .91f),
                .38f to palette.lens.copy(alpha = if (palette.light) .74f else .64f),
                .82f to palette.lens.copy(alpha = .69f),
                1f to palette.lens.copy(alpha = .89f), endY = h.toFloat(),
            )
            val lip = Stroke(.65.dp.toPx())
            val glow = Brush.radialGradient(
                listOf(Color.White.copy(alpha = if (palette.light) .22f else .13f), Color.Transparent),
                center = Offset(w * .5f, h * .34f), radius = maxOf(1f, h * .93f),
            )
            onDrawWithContent {
                val alpha = fade.value().coerceIn(0f, 1f)
                if (w == 0 || h == 0 || alpha <= 0f) {
                    drawContent()
                    return@onDrawWithContent
                }
                val pos = offset.value()
                // Clamp the base once, then add only the resisted distance.
                // Otherwise the 3dp end inset gets counted twice on reversal.
                val base = pos.coerceIn(0f, (size.width - segmentWidth).coerceAtLeast(0f))
                val x = lensLeft(size.width, rect.width, segmentWidth, if (chrome.glass) base else pos, rtl)
                val lift = if (chrome.glass) growth.value().coerceIn(.72f, 1.235f) else 1f
                val pull = force.value()
                val deformation = dockLensScale(rect.width, 1.dp.toPx(), lift, pull, wobble.value())
                val beyond = if (chrome.glass) pos - base else 0f
                val cx = x + rect.width * .5f + if (rtl) -beyond else beyond
                // Preserve target coordinates and render foreground glyphs only once.
                val slide = pull.y * top * .32f
                translate(cx - rect.width * .5f, top + slide) {
                    scale(deformation.x, deformation.y, pivot = Offset(w * .5f, h * .5f)) {
                        if (!chrome.glass || chrome.opaque) {
                            drawRoundRect(
                                if (chrome.glass) palette.lens else material,
                                size = rect, cornerRadius = radius, alpha = alpha,
                            )
                        } else {
                            drawRoundRect(
                                Color.Black, topLeft = Offset(0f, .85.dp.toPx()), size = rect,
                                cornerRadius = radius, alpha = alpha * if (palette.light) .08f else .16f,
                            )
                            val contact = ((lift - 1f) * 5f).coerceIn(0f, 1f)
                            drawRoundRect(fill, size = rect, cornerRadius = radius, alpha = alpha * (1f - .28f * contact))
                            if (contact > 0f) drawRoundRect(glow, size = rect, cornerRadius = radius, alpha = alpha * contact)
                            drawRoundRect(
                                rim, size = rect, cornerRadius = radius, alpha = alpha, style = lip,
                            )
                        }
                    }
                }
                drawContent()
            }
        }
    })
}

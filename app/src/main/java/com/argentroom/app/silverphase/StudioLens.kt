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
): Modifier {
    val chrome = LocalStudioChrome.current
    val palette = glassPalette()
    val material = MaterialTheme.colorScheme.secondaryContainer
    val offset = rememberUpdatedState(positionPx)
    val fade = rememberUpdatedState(opacity)
    val growth = rememberUpdatedState(expansion)
    val force = rememberUpdatedState(tension)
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
            onDrawWithContent {
                val alpha = fade.value().coerceIn(0f, 1f)
                if (w == 0 || h == 0 || alpha <= 0f) {
                    drawContent()
                    return@onDrawWithContent
                }
                val x = lensLeft(size.width, rect.width, segmentWidth, offset.value(), rtl)
                val lift = if (chrome.glass) growth.value().coerceIn(.72f, 1.235f) else 1f
                val pull = force.value()
                val horizontal = kotlin.math.abs(pull.x)
                val vertical = kotlin.math.abs(pull.y)
                // Keep the optical centre under the contact. The soft rim may
                // overhang the ends slightly, without enlarging the hit box.
                val sx = minOf(lift + horizontal * .145f - vertical * .038f, 1f + 23.dp.toPx() / rect.width)
                val sy = (lift + vertical * .085f - horizontal * .112f).coerceAtMost(1.255f)
                val cx = x + rect.width * .5f
                // Preserve target coordinates and render foreground glyphs only once.
                val slide = pull.y * top * .32f
                translate(cx - rect.width * .5f, top + slide) {
                    scale(sx, sy, pivot = Offset(w * .5f, h * .5f)) {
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
                            drawRoundRect(fill, size = rect, cornerRadius = radius, alpha = alpha)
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

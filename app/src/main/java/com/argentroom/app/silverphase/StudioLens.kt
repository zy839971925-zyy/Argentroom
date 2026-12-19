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
    val material = MaterialTheme.colorScheme.secondaryContainer
    val offset = rememberUpdatedState(positionPx)
    val fade = rememberUpdatedState(opacity)
    val growth = rememberUpdatedState(expansion)
    val force = rememberUpdatedState(tension)
    return then(remember(segment, chrome, material) {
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
                0f to SpStyle.lensRimCool, .32f to SpStyle.lensRimMid,
                .64f to SpStyle.lensRimFade, 1f to SpStyle.lensRimWarm, end = Offset(rect.width, rect.height),
            )
            val fill = Brush.verticalGradient(
                listOf(SpStyle.lensFillTop, SpStyle.lensFillMid, SpStyle.lensFillBottom),
                endY = h.toFloat(),
            )
            onDrawWithContent {
                val alpha = fade.value().coerceIn(0f, 1f)
                if (w == 0 || h == 0 || alpha <= 0f) {
                    drawContent()
                    return@onDrawWithContent
                }
                val x = lensLeft(size.width, rect.width, segmentWidth, offset.value(), rtl)
                val lift = if (chrome.glass) growth.value().coerceIn(.72f, 1.06f) else 1f
                val pull = force.value()
                val horizontal = kotlin.math.abs(pull.x)
                val vertical = kotlin.math.abs(pull.y)
                val squeeze = horizontal * .12f - vertical * .055f
                val stretch = vertical * .075f - horizontal * .065f
                // Preserve target coordinates and render foreground glyphs only once.
                val slide = pull.y * top * .32f
                translate(x, top + slide) {
                    scale(lift + squeeze, lift + stretch, pivot = Offset(w * .5f, h * .5f)) {
                        if (!chrome.glass || chrome.opaque) {
                            drawRoundRect(
                                if (chrome.glass) SpStyle.lensSolid else material,
                                size = rect, cornerRadius = radius, alpha = alpha,
                            )
                        } else {
                            drawRoundRect(fill, size = rect, cornerRadius = radius, alpha = alpha)
                            drawRoundRect(
                                rim, size = rect, cornerRadius = radius, alpha = alpha, style = Stroke(.8.dp.toPx()),
                            )
                        }
                    }
                }
                drawContent()
            }
        }
    })
}

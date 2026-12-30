// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

internal fun menuSpring(opening: Boolean) = spring<Float>(
    dampingRatio = if (opening) .86f else .90f,
    stiffness = if (opening) 620f else 760f,
    visibilityThreshold = .001f,
)

private fun ramp(x: Float): Float {
    val u = x.coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

/**
 * Hardware-friendly rounded-rect morph from the anchor control to the open menu.
 * Replaces the previous per-frame CPU SDF ray-march and 72-vertex arbitrary polygon clip
 * which caused visible main-thread frame drops when opening menus.
 */
@Composable
internal fun Modifier.menuDrop(
    anchor: () -> Rect?,
    progress: () -> Float,
    destination: (() -> Rect)? = null,
    useAnchorBounds: Boolean = false,
    fitInkInside: Boolean = false,
): Modifier {
    val palette = glassPalette()
    val chrome = LocalStudioChrome.current
    val opaque = chrome.opaque || !chrome.glass
    val outline = MaterialTheme.colorScheme.outlineVariant
    val background = if (!chrome.glass) MaterialTheme.colorScheme.surfaceContainerHigh
        else if (opaque) palette.solid else palette.base
    return drawWithCache {
        val clipShape = Path()
        val stroke = Stroke(if (opaque) 1.dp.toPx() else .75.dp.toPx())
        val endRadius = 20.dp.toPx()
        val pad = 4.dp.toPx()
        val shadowOffset = 4.dp.toPx()
        onDrawWithContent {
            val end = destination?.invoke() ?: Rect(Offset.Zero, size)
            val from = anchor() ?: return@onDrawWithContent
            if (end.width <= 0f || end.height <= 0f) return@onDrawWithContent
            val p = progress().coerceIn(0f, 1f)
            if (p <= .001f) return@onDrawWithContent
            val diameter = (from.size.minDimension - 2 * pad).coerceAtLeast(1f)
            val seed = diameter * .55f
            val initialW = if (useAnchorBounds) from.width else seed
            val initialH = if (useAnchorBounds) from.height else seed
            val w = initialW + (end.width - initialW) * p
            val h = initialH + (end.height - initialH) * p * (.68f + .32f * p)
            val center = lerp(from.center, end.center, p)
            val card = Rect(center - Offset(w * .5f, h * .5f), Size(w, h))
            val cap = min(w, h) * .5f
            val radius = cap - (cap - min(cap, endRadius)) * ramp((p - .25f) / .75f)
            val corner = CornerRadius(radius)
            val alpha = ramp(p / .16f)
            if (!opaque) {
                val spread = shadowOffset * (.4f + .6f * p)
                drawRoundRect(
                    SpektraBrand.scrim,
                    topLeft = card.topLeft + Offset(-spread * .45f, spread * .55f),
                    size = Size(w + spread * .9f, h + spread * .9f),
                    cornerRadius = CornerRadius(radius + spread * .45f),
                    alpha = .12f * alpha,
                )
            }
            drawRoundRect(background, card.topLeft, card.size, corner, alpha = alpha * if (opaque) 1f else .965f)
            if (p > .22f) {
                // A circle of radius r cuts r·(1−1/√2) off the corners of the
                // largest axis-aligned safe rectangle. Fit the *whole* content
                // plate into that rectangle before revealing its ink; a final-
                // size line clipped against a half-open capsule loses letters.
                // The terminal fit is exactly 1, so hit zones and glyphs agree.
                val safe = radius * .29289322f
                val fullSafe = min(endRadius, end.size.minDimension * .5f) * .29289322f
                val zoom = if (fitInkInside) min(
                    (w - safe * 2) / (end.width - fullSafe * 2).coerceAtLeast(1f),
                    (h - safe * 2) / (end.height - fullSafe * 2).coerceAtLeast(1f),
                ).coerceIn(.001f,1f) else .84f + .16f * p
                clipShape.rewind()
                clipShape.addRoundRect(RoundRect(card, corner))
                clipPath(clipShape) {
                    translate(center.x - end.center.x, center.y - end.center.y) {
                        scale(zoom, zoom, end.center) { this@onDrawWithContent.drawContent() }
                    }
                }
            }
            if (!chrome.glass) drawRoundRect(outline, card.topLeft, card.size, corner, alpha = alpha * .55f, style = stroke)
            else if (opaque) drawRoundRect(palette.outline, card.topLeft, card.size, corner, alpha = alpha, style = stroke)
            else if (chrome.glass) drawRoundRect(palette.rim(card.topLeft, card.bottomRight), card.topLeft, card.size, corner, alpha = alpha, style = stroke)
        }
    }
}

/** Smooth GPU-only ink reveal with zero per-frame BlurEffect render-target churn. */
@Composable
internal fun Modifier.menuInk(start: Float = .22f, fullyVisible: Float = .80f,
    progress: () -> Float): Modifier = graphicsLayer {
    val p = progress().coerceIn(0f, 1f)
    alpha = ramp((p - start) / (fullyVisible - start))
}

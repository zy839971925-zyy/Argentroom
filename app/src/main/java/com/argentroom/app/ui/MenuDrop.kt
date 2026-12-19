// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.ui

import androidx.compose.material3.MaterialTheme
import android.os.Build
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun menuSpring(opening: Boolean) = spring<Float>(
    dampingRatio = if (opening) .755f else .73f,
    stiffness = if (opening) 400f else 535f,
    visibilityThreshold = .001f,
)

private fun ramp(x: Float): Float {
    val u = x.coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

// 72 rays x 9 binary-search steps = 648 SDF evaluations/frame (down from 144 x 13 = 1,872),
// keeping contour error < 0.2 px while cutting main-thread drop-separation work by ~2.9x.
private val directions = Array(72) {
    val a = it * Math.PI / 36
    Offset(cos(a).toFloat(), sin(a).toFloat())
}

/** A rounded card and the shrinking drop share one smooth distance field.
 * Only trace during separation. At rest use the exact native round rect.
 * The ray origin is inside both bodies, including on a reversed transition. */
private fun Path.joinDrop(card: Rect, r: Float, source: Offset, drop: Float, blend: Float) {
    rewind()
    if (blend < .5f || drop < .5f) {
        addRoundRect(RoundRect(card, CornerRadius(r)))
        return
    }
    val center = card.center
    val hw = (card.width * .5f - r).coerceAtLeast(0f)
    val hh = (card.height * .5f - r).coerceAtLeast(0f)
    val core = Offset(source.x.coerceIn(center.x - hw, center.x + hw),
        source.y.coerceIn(center.y - hh, center.y + hh))
    val delta = source - core
    val bud = core + delta * min(1f, .96f * r / delta.getDistance().coerceAtLeast(.01f))
    val origin = lerp(bud, center, min(.86f, .82f * drop / (center - bud).getDistance().coerceAtLeast(.01f)))
    val reach = card.width + card.height + drop + blend
    for (i in directions.indices) {
        val ray = directions[i]
        var lo = 0f
        var hi = reach
        repeat(9) {
            val mid = (lo + hi) * .5f
            val x = origin.x + ray.x * mid
            val y = origin.y + ray.y * mid
            val qx = abs(x - center.x) - hw
            val qy = abs(y - center.y) - hh
            val u = maxOf(qx, 0f)
            val v = maxOf(qy, 0f)
            val box = sqrt(u * u + v * v) + min(maxOf(qx, qy), 0f) - r
            val dx = x - bud.x
            val dy = y - bud.y
            val circle = sqrt(dx * dx + dy * dy) - drop
            val mix = (blend - abs(box - circle)).coerceAtLeast(0f)
            if (min(box, circle) - .25f * mix * mix / blend <= 0f) lo = mid else hi = mid
        }
        val x = origin.x + ray.x * lo
        val y = origin.y + ray.y * lo
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** Paint in the coordinate system of the popup or the editor overlay. The
 * actual menu always has its final layout. No photo or window readback. */
@Composable
internal fun Modifier.menuDrop(
    anchor: () -> Rect?,
    progress: () -> Float,
    destination: (() -> Rect)? = null,
): Modifier {
    val palette = glassPalette()
    val chrome = LocalStudioChrome.current
    val opaque = chrome.opaque || !chrome.glass
    val background = if (!chrome.glass) MaterialTheme.colorScheme.surfaceContainerHigh
        else if (opaque) palette.solid else palette.base
    return drawWithCache {
        val path = Path()
        val stroke = Stroke(if (opaque) 1.dp.toPx() else .75.dp.toPx())
        val endRadius = 20.dp.toPx()
        val pad = 4.dp.toPx()
        onDrawWithContent {
            val end = destination?.invoke() ?: Rect(Offset.Zero, size)
            val from = anchor() ?: return@onDrawWithContent
            if (end.width <= 0f || end.height <= 0f) return@onDrawWithContent
            val p = progress().coerceIn(0f, 1f)
            if (p <= .001f) return@onDrawWithContent
            val diameter = (from.size.minDimension - 2 * pad).coerceAtLeast(1f)
            val seed = diameter * .48f
            val w = seed + (end.width - seed) * p
            val h = seed + (end.height - seed) * p * (.64f + .36f * p)
            val arc = 4f * p * (1f - p)
            val side = if (end.center.y >= from.center.y) 1f else -1f
            val dip = min(18.dp.toPx(), abs(end.center.y - from.center.y) * .21f)
            val center = lerp(from.center, end.center, p) + Offset(0f, side * arc * dip)
            val card = Rect(center - Offset(w * .5f, h * .5f), Size(w, h))
            val cap = min(w, h) * .5f
            val radius = cap - (cap - min(cap, endRadius)) * ramp((p - .32f) / .68f)
            val bud = lerp(from.center, center, .25f * p)
            val join = (1f - ramp((p - .56f) / .28f)) * (.03f + .97f * ramp(p / .25f))
            path.joinDrop(card, radius, bud, diameter * (.5f - .37f * p), join * 20.dp.toPx())
            val alpha = ramp(p / .12f)
            if (!opaque) {
                for (i in 1..3) {
                    val spread = pad * i * .55f
                    translate(0f, spread * .65f) {
                        scale(1f + spread / w, 1f + spread / h, center) {
                            drawPath(path, SpektraBrand.scrim, alpha = .045f * alpha)
                        }
                    }
                }
            }
            drawPath(path, background, alpha * if (opaque) 1f else .965f)
            if (p > .27f) {
                val zoom = .62f + .38f * p
                clipPath(path) {
                    translate(center.x - end.center.x, center.y - end.center.y) {
                        scale(zoom, zoom, end.center) { this@onDrawWithContent.drawContent() }
                    }
                }
            }
            if (chrome.glass && opaque) drawPath(path, palette.outline, alpha, style = stroke)
            else if (chrome.glass) drawPath(path, palette.rim(card.topLeft, card.bottomRight), alpha, style = stroke)
        }
    }
}

/** A small set of reusable blur levels, applied to the bounded menu text
 * layer only. Older devices and opaque mode keep the same reveal timing. */
@Composable
internal fun Modifier.menuInk(progress: () -> Float): Modifier {
    val blur = Build.VERSION.SDK_INT >= 31 && LocalStudioChrome.current.glass && !LocalStudioChrome.current.opaque
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val filters = remember(blur, density) {
        if (!blur) emptyList() else List(10) {
            val sigma = (it + 1) * .56f * density
            BlurEffect(sigma, sigma, TileMode.Decal)
        }
    }
    return graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        alpha = ramp((p - .27f) / .63f)
        renderEffect = filters.getOrNull(((1f - p) * 13f).roundToInt() - 1)
    }
}

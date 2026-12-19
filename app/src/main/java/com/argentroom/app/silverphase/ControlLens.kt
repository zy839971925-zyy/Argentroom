// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.glassPalette

internal fun lensBounds(x: Float, y: Float, w: Float, h: Float) =
    Rect(Offset(x - w * .5f, y - h * .5f), Size(w, h))

@Composable
internal fun thumbPressure(held: Boolean) = animateFloatAsState(
    if (held && !LocalSpReduceMotion.current) 1f else 0f,
    if (LocalSpReduceMotion.current) SpMotion.snap() else spring(dampingRatio = .68f, stiffness = 520f),
    label = "thumbPressure",
)

/**
 * Only record the control's own track or labels. Never sample the editor preview.
 * The Library dock already has a separate optical scene below its text.
 */
@Composable
internal fun Modifier.controlLens(
    thumb: Boolean = false,
    toggle: (() -> Float)? = null,
    opacity: () -> Float = { 1f },
    refract: Boolean = true,
    bounds: DrawScope.() -> Rect,
): Modifier {
    val chrome = LocalStudioChrome.current
    val palette = glassPalette()
    val colors = MaterialTheme.colorScheme
    val shape = rememberUpdatedState(bounds)
    val fade = rememberUpdatedState(opacity)
    val check = rememberUpdatedState(toggle)
    val isSwitch = toggle != null
    return then(remember(chrome, palette, colors, thumb, isSwitch, refract) {
        Modifier.drawWithCache {
            val glass = chrome.glass && !chrome.opaque
            val optics = if (Build.VERSION.SDK_INT >= 33 && glass && chrome.refract && refract &&
                size.width * size.height in 1f..400000f
            ) runCatching { ControlOptics(density, thumb) }.getOrNull() else null
            val layer = if (optics != null) obtainGraphicsLayer() else null
            val fill = when {
                isSwitch -> colors.surface.copy(alpha = if (glass) .83f else 1f)
                !glass -> if (thumb) colors.primary else colors.secondaryContainer
                thumb -> palette.lens.copy(alpha = .38f)
                else -> palette.lens.copy(alpha = .82f)
            }
            val stroke = Stroke(.85.dp.toPx())
            val line = 2.5.dp.toPx()
            onDrawWithContent {
                val alpha = fade.value().coerceIn(0f, 1f)
                val box = shape.value(this)
                if (alpha == 0f || box.isEmpty) {
                    drawContent()
                    return@onDrawWithContent
                }
                val radius = CornerRadius(box.size.minDimension * .5f)
                if (!thumb) drawRoundRect(fill, box.topLeft, box.size, radius, alpha = alpha)
                val effect = if (Build.VERSION.SDK_INT >= 33 && layer != null && optics != null &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated
                ) optics.effect(box) else null
                if (layer != null && effect != null) {
                    layer.record { this@onDrawWithContent.drawContent() }
                    if (layer.renderEffect !== effect) layer.renderEffect = effect
                    drawLayer(layer)
                } else drawContent()
                if (thumb) drawRoundRect(fill, box.topLeft, box.size, radius, alpha = alpha)
                if (glass) {
                    // Both gradients move with the local lens, never with the rail's origin.
                    val shine = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (palette.light) .53f else .20f),
                        .28f to Color.Transparent, .73f to Color.Transparent,
                        1f to Color.Black.copy(alpha = .12f),
                        startY = box.top, endY = box.bottom,
                    )
                    val rim = Brush.linearGradient(
                        0f to Color.White.copy(alpha = .92f),
                        .24f to Color.White.copy(alpha = .28f),
                        .47f to palette.outline.copy(alpha = .16f),
                        .73f to Color.Black.copy(alpha = .19f),
                        1f to Color.White.copy(alpha = .69f),
                        start = box.topLeft, end = box.bottomRight,
                    )
                    drawRoundRect(shine, box.topLeft, box.size, radius, alpha = alpha)
                    drawRoundRect(rim, box.topLeft, box.size, radius, alpha = alpha, style = stroke)
                }
                if (isSwitch) {
                    val p = check.value?.invoke() ?: 0f
                    val ink = colors.onSurface.copy(alpha = ((p - .45f) / .55f).coerceIn(0f, 1f))
                    val corner = box.center + Offset(-1.dp.toPx(), 3.dp.toPx())
                    drawLine(ink, box.center - Offset(5.dp.toPx(), 1.dp.toPx()), corner, 2.dp.toPx())
                    drawLine(ink, corner, box.center + Offset(5.dp.toPx(), -4.dp.toPx()), 2.dp.toPx())
                } else if (thumb) {
                    val dy = box.height * .28f
                    val mark = if (glass) palette.ink else colors.onPrimary
                    drawRoundRect(mark, box.center - Offset(line / 2, dy), Size(line, 2 * dy), CornerRadius(line / 2), alpha = alpha)
                }
            }
        }
    })
}

@RequiresApi(33)
private class ControlOptics(density: Float, thumb: Boolean) {
    private val shader = RuntimeShader(CONTROL_OPTICS).apply {
        setFloatUniform("px", density)
        setFloatUniform("strength", if (thumb) 1f else .68f)
    }
    private var previous: Rect? = null
    private var cached: RenderEffect? = null
    private var failed = false

    fun effect(box: Rect): RenderEffect? {
        if (failed || previous == box) return cached
        previous = box
        cached = runCatching {
            shader.setFloatUniform("lens", box.center.x, box.center.y, box.width / 2, box.height / 2)
            android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "pixels").asComposeRenderEffect()
        }.getOrElse {
            failed = true
            null
        }
        return cached
    }
}

// Sample an inward ray along the stadium normal. Displacement tends to zero
// at the silhouette, with a narrow curved shoulder and a much calmer centre.
private const val CONTROL_OPTICS = """
uniform shader pixels;
uniform float4 lens;
uniform float px;
uniform float strength;

half4 main(float2 p) {
    float2 q = p - lens.xy;
    float2 halfBox = lens.zw;
    float radius = min(halfBox.x, halfBox.y);
    float2 d = q - clamp(q, -halfBox + radius, halfBox - radius);
    float len = length(d);
    float inset = radius - len;
    if (inset <= 0.0) return pixels.eval(p);
    float t = clamp(inset / max(0.5, min(8.0 * px, radius * 0.58)), 0.0, 1.0);
    float bend = 4.0 * t * (1.0 - t);
    float2 ray = d / max(len, 0.01) * (3.4 * px * bend);
    ray += clamp(q * 0.072, float2(-1.8 * px), float2(1.8 * px)) * smoothstep(0.0, 0.75, t);
    return pixels.eval(p - strength * ray);
}
"""

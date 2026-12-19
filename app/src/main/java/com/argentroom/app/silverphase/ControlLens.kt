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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.SpektraBrand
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
 * Provides continuous spherical-cap refraction of underlying content with ZERO
 * bright white specular edge highlights on hold.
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
                thumb -> palette.lens.copy(alpha = .34f)
                else -> palette.lens.copy(alpha = if (palette.light) .58f else .52f)
            }
            val calmBorder = Stroke(.65.dp.toPx())
            val hairline = palette.outline.copy(alpha = if (palette.light) .16f else .14f)
            val subtleShadow = SpektraBrand.scrim.copy(alpha = if (palette.light) .06f else .16f)
            val line = 2.5.dp.toPx()
            val checkStroke = 2.dp.toPx()
            val checkOff1 = Offset(-5.dp.toPx(), -1.dp.toPx())
            val checkOff2 = Offset(-1.dp.toPx(), 3.dp.toPx())
            val checkOff3 = Offset(5.dp.toPx(), -4.dp.toPx())
            onDrawWithContent {
                val alpha = fade.value().coerceIn(0f, 1f)
                val box = shape.value(this)
                if (alpha == 0f || box.isEmpty) {
                    drawContent()
                    return@onDrawWithContent
                }
                val radius = CornerRadius(box.size.minDimension * .5f)
                if (!thumb) {
                    if (glass) drawRoundRect(subtleShadow, box.topLeft + Offset(0f, 1.dp.toPx()), box.size, radius, alpha = alpha)
                    drawRoundRect(fill, box.topLeft, box.size, radius, alpha = alpha)
                }
                val effect = if (Build.VERSION.SDK_INT >= 33 && layer != null && optics != null &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated
                ) optics.effect(box) else null
                if (layer != null && effect != null) {
                    layer.record { this@onDrawWithContent.drawContent() }
                    if (layer.renderEffect !== effect) layer.renderEffect = effect
                    drawLayer(layer)
                } else drawContent()
                if (thumb) drawRoundRect(fill, box.topLeft, box.size, radius, alpha = alpha)
                // Calm depth contour only — NO bright white specular edge highlight on hold.
                if (glass) {
                    drawRoundRect(hairline, box.topLeft, box.size, radius, alpha = alpha, style = calmBorder)
                }
                if (isSwitch) {
                    val p = check.value?.invoke() ?: 0f
                    val ink = colors.onSurface.copy(alpha = ((p - .45f) / .55f).coerceIn(0f, 1f))
                    val corner = box.center + checkOff2
                    drawLine(ink, box.center + checkOff1, corner, checkStroke)
                    drawLine(ink, corner, box.center + checkOff3, checkStroke)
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
        setFloatUniform("strength", if (thumb) 1.05f else .82f)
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

// Smooth spherical-cap stadium refraction with subtle optical magnification and zero rim glare.
private const val CONTROL_OPTICS = """
uniform shader pixels;
uniform float4 lens;
uniform float px;
uniform float strength;

half4 main(float2 p) {
    float2 q = p - lens.xy;
    float2 halfBox = lens.zw;
    float radius = max(1.0, min(halfBox.x, halfBox.y));
    float2 d = q - clamp(q, -halfBox + radius, halfBox - radius);
    float len = length(d);
    float dNorm = clamp(len / radius, 0.0, 1.0);
    if (dNorm >= 1.0) return pixels.eval(p);
    float h = sqrt(max(0.0, 1.0 - dNorm * dNorm));
    float slope = dNorm / max(0.28, h);
    float2 n = d / max(len, 0.01);
    float2 ray = n * (2.6 * px * slope * (1.0 - smoothstep(0.92, 1.0, dNorm)));
    ray += clamp(q * 0.068, float2(-2.1 * px), float2(2.1 * px)) * h;
    return pixels.eval(p - strength * ray);
}
"""

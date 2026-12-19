/* Argentroom — local optical control for the process and library rails. GPLv3. */
package com.argentroom.app.silverphase

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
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
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome
import kotlin.math.roundToInt

/**
 * Draw a selected indicator without an independent input or semantics node. The content is
 * recorded once per draw, not once per segment. The shader samples the local moving crop of
 * that display list, never the camera SurfaceView, preview framebuffer or gallery bitmaps.
 * CacheDrawScope owns and releases both layers. No bitmap readback or polling animation.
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
            // Compile once per size/style, never once per frame. A vendor rejecting the shader
            // falls back to a static directional rim, as do software canvases and older devices.
            val effect = if (chrome.refract && Build.VERSION.SDK_INT >= 33 &&
                lensFitsBudget(railWidth, size.height.roundToInt(), w)
            ) runCatching { railEffect(w, h, density) }.getOrNull() else null
            val backing = if (effect != null) obtainGraphicsLayer() else null
            val lens = if (effect != null) obtainGraphicsLayer().also { it.renderEffect = effect } else null
            val bounds = IntSize(w, h)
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
                // Only the lens moves. Glyph hit regions and the layout never
                // follow the distortion. Keep the shader's copied text legible.
                val slide = if (pull.y == 0f) 0f else pull.y * top * .32f
                if (backing != null && lens != null && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                    backing.record { this@onDrawWithContent.drawContent() }
                    drawLayer(backing)
                    lens.record(size = bounds) {
                        drawRect(SpStyle.lensBacking)
                        translate(-x, -top) { drawLayer(backing) }
                    }
                    lens.alpha = alpha
                    // Protect glyph edges when closing: no large-scale duplicate of the label.
                    val scale = 1f + (lift - 1f) * .25f
                    lens.scaleX = scale + squeeze * .35f
                    lens.scaleY = scale + stretch * .35f
                    translate(x, top + slide * .4f) { drawLayer(lens) }
                } else {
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
        }
    })
}

@RequiresApi(33)
private fun railEffect(w: Int, h: Int, density: Float): androidx.compose.ui.graphics.RenderEffect {
    val shader = RuntimeShader(OPTICAL_RAIL)
    shader.setFloatUniform("extent", w.toFloat(), h.toFloat())
    shader.setFloatUniform("px", density)
    return RenderEffect.createRuntimeShaderEffect(shader, "scene").asComposeRenderEffect()
}

/*
 * A rounded lens with a flat optical centre: only the edge of the selected segment bends
 * the passing symbols. Two opposed highlights trace its convex rim. Output is premultiplied.
 */
private const val OPTICAL_RAIL = """
uniform shader scene;
uniform float2 extent;
uniform float px;

half4 main(float2 p) {
    float2 b = extent * 0.5;
    float r = min(b.x, b.y);
    float2 q = p - b;
    float2 n = q - clamp(q, -b + r, b - r);
    float d = length(n);
    float inset = r - d;
    if (inset < -0.5) return half4(0);
    n /= max(d, 0.001);
    // Convex shoulder (2nd order towards the unaffected interior); keep a single
    // sample and short optical reach, so labels do not smear while navigating.
    float shoulder = max(0.0, 1.0 - inset / min(r, 8.0 * px));
    float bend = shoulder * shoulder * 4.2 * px;
    float2 bent = clamp(p - n * bend, float2(0.5), extent - 0.5);
    half3 light = scene.eval(bent).rgb;
    float facing = dot(n, float2(-0.54, -0.84166));
    float spec = abs(facing);
    spec = spec * spec;
    spec = spec * spec * spec;
    float hairline = 1.0 - smoothstep(0.15 * px, 1.2 * px, inset);
    float lip = smoothstep(.25 * px, 1.7 * px, inset) *
        (1.0 - smoothstep(1.7 * px, 3.8 * px, inset));
    float backingShade = lip * (.065 + .065 * max(-facing, 0.0));
    float sheen = (1.0 - smoothstep(0.0, b.y, p.y)) * .045;
    float reflection = hairline * (.18 + .57 * spec) + shoulder * (.025 + .13 * spec) + sheen;
    half3 tint = mix(half3(1.0, .891, .765), half3(.831, .925, 1.0), half(.5 + .5 * facing));
    half3 color = mix(light * half(1.0 - backingShade), tint, half(clamp(reflection, 0.0, .86)));
    return half4(color, 1.0) * half(smoothstep(-0.5, 0.5, inset));
}
"""

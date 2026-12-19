/* Argentroom — region-limited refraction of Compose content BEHIND a dock. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.silverphase

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.glassPalette
import kotlin.math.roundToInt

private class StudioDockSource(val scene: GraphicsLayer) {
    val origin = mutableStateOf(Offset.Unspecified)
    // Updated synchronously when the producer is drawn before its overlay. Never invalidates the UI.
    var drawn = false
}

private val LocalStudioDockSource = staticCompositionLocalOf<StudioDockSource?> { null }

/**
 * Only enclose paintable Compose content, with a separate sibling overlay above it. This does
 * not take a screenshot, sample AndroidView/SurfaceView, use an image copy, or allocate a
 * full-window render target. The whole scene is a normal display list drawn in place; an
 * optical consumer can replay a CLIPPED REGION of it into a bounded filter target.
 */
@Composable
internal fun StudioDockStack(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    scene: @Composable BoxScope.() -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    if (!enabled || !LocalStudioChrome.current.refract || LocalSpReduceMotion.current) {
        Box(modifier) {
            scene()
            CompositionLocalProvider(LocalStudioDockSource provides null) { overlay() }
        }
        return
    }
    val layer = rememberGraphicsLayer()
    val source = remember(layer) { StudioDockSource(layer) }
    Box(modifier) {
        Box(
            Modifier.matchParentSize()
                .onGloballyPositioned { source.origin.value = it.positionInRoot() }
                .drawWithContent {
                    if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                        source.drawn = false
                        drawContent()
                    } else {
                        layer.record { this@drawWithContent.drawContent() }
                        source.drawn = true
                        drawLayer(layer)
                    }
                },
            content = scene,
        )
        CompositionLocalProvider(LocalStudioDockSource provides source) { overlay() }
    }
}

/** Draws the actual backdrop first. Foreground labels are always direct and never refracted. */
@Composable
internal fun Modifier.studioDockBackdrop(
    focusX: (Float) -> Float,
    pull: () -> Offset,
    segmentPx: Float,
    lift: () -> Float,
    stretch: () -> Float,
): Modifier {
    val chrome = LocalStudioChrome.current
    if (!chrome.glass) return this
    val source = LocalStudioDockSource.current
    val origin = remember { mutableStateOf(Offset.Unspecified) }
    val focus = rememberUpdatedState(focusX)
    val force = rememberUpdatedState(pull)
    val rise = rememberUpdatedState(lift)
    val wobble = rememberUpdatedState(stretch)
    val opaque = chrome.opaque
    val palette = glassPalette()
    return then(remember(chrome, source, palette, segmentPx) {
        Modifier.onGloballyPositioned { origin.value = it.positionInRoot() }.drawWithCache {
            val px = 1.dp.toPx()
            val bounds = DockSample.fitting(size.width.roundToInt(), size.height.roundToInt(), px * 3f)
            val opt = if (source != null && bounds != null && Build.VERSION.SDK_INT >= 33 && chrome.refract)
                runCatching { StudioDockEffect(bounds, px, segmentPx, palette.light) }.getOrNull() else null
            val clipped = if (opt != null) obtainGraphicsLayer().also { it.clip = true } else null
            val margin = bounds?.pad?.toFloat() ?: 0f
            val rect = bounds?.let { IntSize(it.extentX, it.extentY) }
            val foundation = palette.base
            val fallback = if (opaque) palette.solid else foundation.copy(alpha = .88f)
            val radius = CornerRadius(size.minDimension * .5f)
            val border = Stroke(px * if (opaque) 1.5f else 1.1f)
            onDrawWithContent {
                val src = source?.origin?.value
                val dst = origin.value
                var sampled = false
                if (Build.VERSION.SDK_INT >= 33 && clipped != null && opt != null && rect != null &&
                    source != null && source.drawn && src != null && src.isSpecified && dst.isSpecified &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated
                ) {
                    val tension = force.value()
                    val scale = dockLensScale(
                        segmentPx - 6f * px, px, 1f + .195f * rise.value(), tension, wobble.value(),
                    )
                    val input = DockDragOptics.from(
                        focus.value(size.width), size.width, tension.x, tension.y, scale.x, scale.y,
                    )
                    // Some vendor drivers reject particular RuntimeShader uniforms or filter nodes.
                    // Fall back and stop retrying until the cache is rebuilt at a new size.
                    val effect = opt.update(input)
                    if (effect != null) {
                        val shift = src - dst + Offset(margin, margin)
                        clipped.record(size = rect) {
                            drawRect(foundation)
                            translate(shift.x, shift.y) { drawLayer(source.scene) }
                        }
                        if (clipped.renderEffect !== effect) clipped.renderEffect = effect
                        translate(-margin, -margin) { drawLayer(clipped) }
                        sampled = true
                    }
                }
                if (!sampled) {
                    drawRoundRect(fallback, cornerRadius = radius)
                    if (!opaque) drawRoundRect(palette.sheen, cornerRadius = radius)
                    if (opaque) drawRoundRect(palette.outline, cornerRadius = radius, style = border)
                    else drawRoundRect(palette.edge, cornerRadius = radius, style = border)
                }
                drawContent()
            }
        }
    })
}

@RequiresApi(33)
private class StudioDockEffect(sample: DockSample, density: Float, pitch: Float, light: Boolean) {
    private val shader = RuntimeShader(STUDIO_DOCK_OPTICS).apply {
        setFloatUniform("extent", sample.width.toFloat(), sample.height.toFloat())
        setFloatUniform("margin", sample.pad.toFloat())
        setFloatUniform("density", density)
        setFloatUniform("pitch", pitch)
        setFloatUniform("day", if (light) 1f else 0f)
    }
    private var last: DockDragOptics? = null
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null
    private var failed = false

    fun update(input: DockDragOptics): androidx.compose.ui.graphics.RenderEffect? {
        if (failed || input == last) return effect
        last = input
        // The filter captures a snapshot of uniforms. Rebind only for changed, quantized motion.
        effect = runCatching {
            shader.setFloatUniform("contact", input.focus, input.stretchX, input.stretchY)
            shader.setFloatUniform("lensScale", input.widthBin / 128f, input.heightBin / 128f)
            RenderEffect.createRuntimeShaderEffect(shader, "scene").asComposeRenderEffect()
        }.getOrElse {
            failed = true
            null
        }
        return effect
    }
}

/** No photographic data baked in. 'scene' must be the sibling content behind the real dock. */
internal const val STUDIO_DOCK_OPTICS = """
uniform shader scene;
uniform float2 extent;
uniform float margin;
uniform float density;
uniform float3 contact;
uniform float2 lensScale;
uniform float pitch;
uniform float day;

half4 main(float2 p) {
    float2 u = p - float2(margin);
    float2 halfBox = 0.5 * extent;
    float radius = min(halfBox.y, halfBox.x);
    float2 q = u - halfBox;
    float2 o = q - clamp(q, -halfBox + radius, halfBox - radius);
    float dist = length(o);
    float inset = radius - dist;
    if (inset < -0.6) return half4(0);
    float2 n = o / max(0.001, dist);

    // A round bevel has zero slope at the face. Keep the steepest rays
    // inside the aperture and limit the lateral separation to a fraction of a dp.
    float width = max(1.0, min(7.0 * density, radius * 0.37));
    float t = clamp(1.0 - inset / width, 0.0, 1.0);
    float bevel = 1.0 - sqrt(max(0.0, 1.0 - 0.94 * t * t));
    float2 ray = -n * (0.89 * width * bevel);

    // A second, moving convex surface inside the dock. No label pixels
    // enter this pass. Both sides of the inner shoulder taper continuously.
    float2 pull = contact.yz;
    float2 lensCenter = float2(contact.x * extent.x, halfBox.y + 1.28 * density * pull.y);
    float2 local = (u - lensCenter) / max(lensScale, float2(0.7));
    float r = max(1.0, radius - 4.0 * density);
    float span = max(0.0, pitch * 0.5 - 3.0 * density - r);
    local.x -= clamp(local.x, -span, span);
    float len = length(local);
    float inside = r - len;
    float lobe = smoothstep(-density, 3.0 * density, inside)
        * (1.0 - smoothstep(3.0 * density, max(4.0 * density, r), inside));
    ray += (local / max(1.0, len) * 2.35 - pull * 1.4) * density * lobe;
    float2 uv = clamp(p + ray, float2(1.0), extent + float2(2.0 * margin - 1.0));
    half3 sceneColor = scene.eval(uv).rgb;
    if (t > 0.0) {
        float2 split = n * (0.23 * density * t * t);
        sceneColor.r = scene.eval(uv + split).r;
        sceneColor.b = scene.eval(uv - split).b;
    }
    half3 base = mix(half3(0.084, 0.092, 0.106), half3(0.975, 0.981, 0.995), half(day));
    // Protect label contrast on both a snow field and a black frame.
    float transmission = 0.22 + 0.24 * bevel + 0.095 * lobe;
    half3 color = mix(base, sceneColor, half(transmission));
    float2 light = normalize(float2(-0.54, -0.84) + 0.19 * pull);
    float facing = dot(n, light);
    float glint = pow(max(0.0, facing), 6.0) + 0.60 * pow(max(0.0, -facing), 8.0);
    float line = 1.0 - smoothstep(0.0, max(1.0, 0.76 * density), inset);
    float shade = (1.0 - glint) * (0.045 * t + (0.08 + 0.12 * day) * line);
    color *= half(1.0 - shade);
    float shine = glint * (0.48 * line + 0.095 * t * t) + 0.034 * lobe;
    color = mix(color, half3(1.0), half(shine));
    return half4(color, 1.0) * half(smoothstep(-0.6, 0.6, inset));
}
"""

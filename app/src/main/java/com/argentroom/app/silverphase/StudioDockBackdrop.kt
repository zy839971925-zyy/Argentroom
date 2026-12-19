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
import androidx.compose.ui.graphics.Brush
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
): Modifier {
    val chrome = LocalStudioChrome.current
    if (!chrome.glass) return this
    val source = LocalStudioDockSource.current
    val origin = remember { mutableStateOf(Offset.Unspecified) }
    val focus = rememberUpdatedState(focusX)
    val force = rememberUpdatedState(pull)
    val opaque = chrome.opaque
    return onGloballyPositioned { origin.value = it.positionInRoot() }.drawWithCache {
        val px = 1.dp.toPx()
        val bounds = DockSample.fitting(size.width.roundToInt(), size.height.roundToInt(), px * 10f)
        val opt = if (source != null && bounds != null && Build.VERSION.SDK_INT >= 33 && chrome.refract)
            runCatching { StudioDockEffect(bounds, px) }.getOrNull() else null
        val clipped = if (opt != null) obtainGraphicsLayer().also { it.clip = true } else null
        val margin = bounds?.pad?.toFloat() ?: 0f
        val rect = bounds?.let { IntSize(it.extentX, it.extentY) }
        val foundation = Color(0xFF242426)
        val fallback = if (opaque) foundation else Color(0xDE24272C)
        val radius = CornerRadius(size.minDimension * .5f)
        val gloss = Brush.verticalGradient(listOf(Color(0x2DC8DAF2), Color.Transparent, Color(0x17ECD4B9)))
        val rim = Brush.linearGradient(listOf(Color(0x99D7E6F8), Color(0x26FFFFFF), Color(0x83F1D6B9)))
        val border = Stroke(px)
        onDrawWithContent {
            val src = source?.origin?.value
            val dst = origin.value
            var sampled = false
            if (Build.VERSION.SDK_INT >= 33 && clipped != null && opt != null && rect != null &&
                source != null && source.drawn && src != null && src.isSpecified && dst.isSpecified &&
                drawContext.canvas.nativeCanvas.isHardwareAccelerated
            ) {
                val tension = force.value()
                val input = DockDragOptics.from(focus.value(size.width), size.width, tension.x, tension.y)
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
                if (!opaque) drawRoundRect(gloss, cornerRadius = radius)
                if (opaque) drawRoundRect(Color(0xFFA4A8AE), cornerRadius = radius, style = border)
                else drawRoundRect(rim, cornerRadius = radius, style = border)
            }
            drawContent()
        }
    }
}

@RequiresApi(33)
private class StudioDockEffect(sample: DockSample, density: Float) {
    private val shader = RuntimeShader(STUDIO_DOCK_OPTICS).apply {
        setFloatUniform("extent", sample.width.toFloat(), sample.height.toFloat())
        setFloatUniform("margin", sample.pad.toFloat())
        setFloatUniform("density", density)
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
half4 main(float2 p) {
    float2 u = p - float2(margin);
    float2 halfBox = 0.5 * extent;
    float radius = min(halfBox.y, halfBox.x);
    float2 q = u - halfBox;
    float2 o = q - clamp(q, -halfBox + radius, halfBox - radius);
    float dist = length(o);
    float inset = radius - dist;
    if (inset < -0.6) return half4(0);
    float2 normal = o / max(0.001, dist);
    float shoulder = 1.0 - smoothstep(0.0, min(radius, 9.5 * density), inset);
    float touch = 1.0 - smoothstep(0.0, max(1.0, extent.y * 1.35), abs(u.x - contact.x * extent.x));
    float2 pull = contact.yz * touch;
    float2 bend = normal * shoulder * shoulder * (5.8 + length(pull) * 2.2) * density;
    float2 lookup = clamp(p - bend - pull * (shoulder * 1.8 + 1.5) * density,
        float2(0.5), extent + float2(margin * 2.0 - 0.5));
    half3 incoming = scene.eval(lookup).rgb;
    // Deliberate dark glass tint retains the measured scene; text itself never goes into scene.
    half3 transmitted = mix(incoming, half3(0.088, 0.095, 0.111), half(0.55 - 0.06 * touch * length(pull)));
    float angle = dot(normal, float2(-0.60, -0.80));
    float edge = 1.0 - smoothstep(0.12 * density, 1.1 * density, inset);
    float spec = abs(angle);
    spec = spec * spec; spec = spec * spec;
    float light = edge * (0.17 + 0.48 * spec) + shoulder * (0.026 + 0.06 * spec);
    half3 rim = mix(half3(1.0, 0.88, 0.74), half3(0.79, 0.89, 1.0), half(0.5 + 0.5 * angle));
    half coverage = half(smoothstep(-0.6, 0.6, inset));
    return half4(mix(transmitted, rim, half(clamp(light, 0.0, 0.76))), 1.0) * coverage;
}
"""

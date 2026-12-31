/* Argentroom — region-limited continuous refraction of Compose content BEHIND a dock. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.silverphase

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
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

@Composable
internal fun hasStudioDockSource(): Boolean = LocalStudioDockSource.current != null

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
    /** MD3 frost is independent of the old refraction theme. */
    frosted: Boolean = false,
    scene: @Composable BoxScope.() -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val chrome = LocalStudioChrome.current
    val capture = if (frosted) chrome.blurDock else chrome.refract && !LocalSpReduceMotion.current
    if (!enabled || !capture) {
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

/**
 * Real MD3 frost: replay just this capsule's bounded background rectangle, then blur the
 * pixels with RenderEffect on capable Android hardware. No live bitmap, readback, reflection,
 * zoom, dispersion, duplicate icon layer or full-window blur. Parent clips to its own pill.
 *
 * The editor owns a native surface and reserves its dock's safe area. It deliberately does
 * not record that surface; [allowUnsampledTransparency] permits a stable translucent tint
 * there, without claiming a blur of GLES pixels. If a gallery sample cannot be admitted,
 * use the opaque material (never put text over busy unblurred imagery).
 */
@Composable
internal fun Modifier.studioFrostedDock(allowUnsampledTransparency: Boolean = false): Modifier {
    val chrome = LocalStudioChrome.current
    val source = LocalStudioDockSource.current
    val colors = MaterialTheme.colorScheme
    val foundation = colors.surface
    val light = foundation.luminance() > .5f
    val tintAlpha = dockFrostTintAlpha(light)
    val origin = remember { mutableStateOf(Offset.Unspecified) }
    return then(Modifier.onGloballyPositioned { origin.value = it.positionInRoot() }.drawWithCache {
        val px = 1.dp.toPx()
        // More of the photograph at the rim, a quiet background behind the label.
        val veil = Brush.verticalGradient(
            0f to foundation.copy(alpha = tintAlpha - .13f),
            .38f to foundation.copy(alpha = tintAlpha),
            .78f to foundation.copy(alpha = tintAlpha + .03f),
            1f to foundation.copy(alpha = tintAlpha - .08f),
        )
        val bounds = if (source != null && chrome.blurDock)
            DockSample.fitting(size.width.roundToInt(), size.height.roundToInt(), 16f * px) else null
        val effect = if (bounds != null && Build.VERSION.SDK_INT >= 31)
            runCatching { frostEffect((8f * px).coerceIn(2f, 24f)) }.getOrNull() else null
        val layer = if (effect != null) obtainGraphicsLayer().also {
            it.clip = true
            it.renderEffect = effect
        } else null
        var failed = false
        onDrawWithContent {
            val src = source?.origin?.value
            val dst = origin.value
            var sampled = false
            if (!failed && layer != null && bounds != null && source != null &&
                source.drawn && src != null && src.isSpecified && dst.isSpecified &&
                drawContext.canvas.nativeCanvas.isHardwareAccelerated
            ) {
                sampled = runCatching {
                    val margin = bounds.pad.toFloat()
                    val shift = src - dst + Offset(margin, margin)
                    // Bounded overscan prevents dark transparent edge halos from the filter.
                    layer.record(size = IntSize(bounds.extentX, bounds.extentY)) {
                        drawRect(foundation)
                        translate(shift.x, shift.y) { drawLayer(source.scene) }
                    }
                    translate(-margin, -margin) { drawLayer(layer) }
                    drawRect(veil)
                }.isSuccess
                if (!sampled) failed = true
            }
            if (!sampled) {
                drawRect(
                    if (allowUnsampledTransparency && chrome.translucentDock)
                        colors.surfaceContainerHigh.copy(alpha = .88f) else colors.surfaceContainerHigh,
                )
            }
            drawContent()
        }
    })
}

@RequiresApi(31)
private fun frostEffect(radius: Float): androidx.compose.ui.graphics.RenderEffect =
    RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP).asComposeRenderEffect()

/**
 * Draws the live refracted backdrop first. Foreground labels are always direct and never refracted.
 * Holding or dragging intensifies natural position-dependent convex dome refraction and subtle
 * magnification with ZERO bright white edge highlight.
 */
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
            val bounds = DockSample.fitting(size.width.roundToInt(), size.height.roundToInt(), px * 12f)
            val opt = if (source != null && bounds != null && Build.VERSION.SDK_INT >= 33 && chrome.refract)
                runCatching { StudioDockEffect(bounds, px, segmentPx, palette.light) }.getOrNull() else null
            val clipped = if (opt != null) obtainGraphicsLayer().also { it.clip = true } else null
            val margin = bounds?.pad?.toFloat() ?: 0f
            val rect = bounds?.let { IntSize(it.extentX, it.extentY) }
            val foundation = palette.base
            val fallback = if (opaque) palette.solid else foundation.copy(alpha = .88f)
            val radius = CornerRadius(size.minDimension * .5f)
            val border = Stroke(px * if (opaque) 1f else .6f)
            val calmHairline = palette.outline.copy(alpha = if (palette.light) .14f else .16f)
            onDrawWithContent {
                val src = source?.origin?.value
                val dst = origin.value
                var sampled = false
                if (Build.VERSION.SDK_INT >= 33 && clipped != null && opt != null && rect != null &&
                    source != null && source.drawn && src != null && src.isSpecified && dst.isSpecified &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated
                ) {
                    val tension = force.value()
                    val currentLift = rise.value()
                    val scale = dockLensScale(
                        segmentPx - 6f * px, px, 1f + .16f * currentLift, tension, wobble.value(),
                    )
                    val input = DockDragOptics.from(
                        focusPx = focus.value(size.width),
                        width = size.width,
                        x = tension.x,
                        y = tension.y,
                        scaleX = scale.x,
                        scaleY = scale.y,
                        lift = currentLift,
                    )
                    // Some vendor drivers reject particular RuntimeShader uniforms or filter nodes.
                    // Fall back cleanly until the cache is rebuilt at a new size.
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
                    if (opaque) drawRoundRect(palette.outline, cornerRadius = radius, style = border)
                    else drawRoundRect(calmHairline, cornerRadius = radius, style = border)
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
        // Rebind only for changed motion; stationary frames reuse the exact RenderEffect.
        effect = runCatching {
            shader.setFloatUniform("contact", input.focus, input.stretchX, input.stretchY)
            shader.setFloatUniform("lensScale", input.scaleX, input.scaleY)
            shader.setFloatUniform("lift", input.lift)
            RenderEffect.createRuntimeShaderEffect(shader, "scene").asComposeRenderEffect()
        }.getOrElse {
            failed = true
            null
        }
        return effect
    }
}

/**
 * Physical two-surface optical refraction shader:
 *  1. Outer dock stadium: gentle micro-diffused live background with a smooth rounded bevel
 *     and a calm translucent tint that keeps icons/labels crisp on both bright and dark photos.
 *  2. Inner moving convex capsule lens: position-dependent spherical-cap refraction normal,
 *     continuous Snell-like ray bending, subtle magnification (stronger when held/dragged),
 *     and restrained radial dispersion on the curved dome shoulder.
 *
 * Intentionally emits NO bright white specular rim/edge highlight on hold.
 */
internal const val STUDIO_DOCK_OPTICS = """
uniform shader scene;
uniform float2 extent;
uniform float margin;
uniform float density;
uniform float3 contact;
uniform float2 lensScale;
uniform float lift;
uniform float pitch;
uniform float day;

half3 sampleSoft(float2 uv, float spread, float2 lo, float2 hi) {
    half3 c = scene.eval(clamp(uv, lo, hi)).rgb * half(0.36);
    float2 o1 = float2( spread,  spread * 0.5);
    float2 o2 = float2(-spread, -spread * 0.5);
    float2 o3 = float2(-spread * 0.5,  spread);
    float2 o4 = float2( spread * 0.5, -spread);
    c += scene.eval(clamp(uv + o1, lo, hi)).rgb * half(0.16);
    c += scene.eval(clamp(uv + o2, lo, hi)).rgb * half(0.16);
    c += scene.eval(clamp(uv + o3, lo, hi)).rgb * half(0.16);
    c += scene.eval(clamp(uv + o4, lo, hi)).rgb * half(0.16);
    return c;
}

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

    float2 uvMin = float2(1.0);
    float2 uvMax = extent + float2(2.0 * margin - 1.0);

    // Outer stadium bevel: smooth normal bending near the perimeter only.
    float bevelWidth = max(1.0, min(9.0 * density, radius * 0.42));
    float t = clamp(1.0 - inset / bevelWidth, 0.0, 1.0);
    float bevelCurve = 1.0 - sqrt(max(0.0, 1.0 - 0.90 * t * t));
    float2 outerRay = -n * (1.05 * bevelWidth * bevelCurve);

    // Inner moving convex capsule lens centered continuously at contact.x.
    float2 pull = contact.yz;
    float hold = clamp(lift, 0.0, 1.25);
    float2 lensCenter = float2(contact.x * extent.x, halfBox.y + 1.1 * density * pull.y);
    float2 safeScale = max(lensScale, float2(0.7));
    float2 local = (u - lensCenter) / safeScale;
    float r = max(2.0, radius - 3.5 * density);
    float span = max(0.0, pitch * 0.5 - 2.5 * density - r);
    float2 rel = float2(local.x - clamp(local.x, -span, span), local.y);
    float len = length(rel);
    float dNorm = clamp(len / r, 0.0, 1.0);
    float insideMask = 1.0 - smoothstep(0.86, 1.0, dNorm);

    // Analytical spherical-cap dome profile h = sqrt(1 - d^2) and slope gradient.
    float domeH = sqrt(max(0.0, 1.0 - dNorm * dNorm));
    float rimSlope = dNorm / max(0.24, domeH);
    float2 lensNormal = rel / max(0.5, len);
    float bendStrength = (2.8 + 4.4 * hold) * density;
    float2 refractRay = -lensNormal * (rimSlope * bendStrength * insideMask);
    // Gentle convex magnification centered on the lens (stronger while held/dragged).
    float mag = (0.045 + 0.045 * hold) * insideMask;
    float2 magShift = -local * mag;
    float2 totalRay = outerRay + refractRay + magShift - pull * (1.25 * density * insideMask);

    float2 sampleUv = p + totalRay;
    float disperse = (0.18 + 0.42 * hold) * density * rimSlope * insideMask * (1.0 - smoothstep(0.95, 1.0, dNorm));
    half3 refracted;
    if (disperse > 0.08) {
        float2 shift = lensNormal * disperse;
        half rCh = scene.eval(clamp(sampleUv + shift, uvMin, uvMax)).r;
        half gCh = scene.eval(clamp(sampleUv, uvMin, uvMax)).g;
        half bCh = scene.eval(clamp(sampleUv - shift, uvMin, uvMax)).b;
        refracted = half3(rCh, gCh, bCh);
    } else {
        refracted = scene.eval(clamp(sampleUv, uvMin, uvMax)).rgb;
    }

    // Outer frosted body micro-diffusion keeps busy grids calm without hiding the refracted lens.
    float frostSpread = (1.65 - 1.15 * insideMask) * density;
    half3 frosted = sampleSoft(p + outerRay, frostSpread, uvMin, uvMax);
    half3 sceneColor = mix(frosted, refracted, half(clamp(0.25 + 0.75 * insideMask, 0.0, 1.0)));

    half3 base = mix(half3(0.082, 0.086, 0.098), half3(0.955, 0.962, 0.978), half(day));
    // Higher clarity inside the moving refractive dome, especially while held/dragged.
    float bodyTrans = 0.24 + 0.14 * smoothstep(0.2, 0.95, t);
    float lensTrans = (0.48 + 0.26 * hold) * insideMask;
    float transmission = clamp(max(bodyTrans, lensTrans), 0.22, 0.78);
    half3 color = mix(base, sceneColor, half(transmission));

    // Very faint optical depth shading inside the lens edge — NO bright white rim highlight.
    float edgeLine = 1.0 - smoothstep(0.0, max(1.0, 0.85 * density), inset);
    float depthShade = (0.045 + 0.04 * day) * edgeLine + 0.035 * (1.0 - domeH) * insideMask * (1.0 - day);
    color *= half(1.0 - depthShade);

    // Subtle interior tint shift inside the held lens to preserve label readability without glare.
    half lensTint = half(insideMask * (0.04 + 0.035 * hold));
    color = mix(color, mix(half3(0.14, 0.145, 0.16), half3(1.0), half(day)), lensTint);

    return half4(color, 1.0) * half(smoothstep(-0.6, 0.6, inset));
}
"""

/** Draw-time deformation only. Slot pitch, semantics and pointer coordinates never move. */
internal fun DrawScope.drawStudioIndicator(
    left: Float, pitch: Float, rtl: Boolean, motion: DockMotion, tint: Color,
    alpha: Float, collapse: Float = 1f,
) {
    if (alpha <= 0f || pitch <= 0f) return
    val inset = SpDesign.dockInset.toPx()
    val lift = motion.lift().coerceIn(0f, 1f)
    val strain = motion.stretch().coerceIn(-.08f, .12f)
    val w = ((pitch - 2f * inset) * (1f + strain * .68f + .035f * lift))
        .coerceIn(1f, size.width.coerceAtLeast(1f))
    val h = ((size.height - 2f * inset) * collapse * (1f - strain * .32f + .05f * lift))
        .coerceIn(1f, size.height.coerceAtLeast(1f))
    val center = left + pitch * .5f
    val start = ((if (rtl) size.width - center else center) - w * .5f)
        .coerceIn(0f, (size.width - w).coerceAtLeast(0f))
    drawRoundRect(tint.copy(alpha = alpha.coerceIn(0f, 1f)),
        Offset(start, (size.height - h) * .5f), Size(w, h), CornerRadius(h * .5f))
}

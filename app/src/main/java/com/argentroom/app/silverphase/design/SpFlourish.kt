// SPDX-License-Identifier: GPL-3.0-only
/*
 * Argentroom — studio flourishes. Native Compose takes on a few interaction ideas the web
 * libraries popularised (React Bits "Blur Text", Aceternity "Aurora Background", Motion
 * Primitives "Glow Effect" / progressive edge masks, an image that "develops" in), redrawn for
 * a darkroom: slow, low-contrast, never on top of the photo's pixels and never carrying
 * information on its own. No web code, fonts, images or trademarks are copied.
 *
 * Every effect reads [LocalSpReduceMotion]: with Reduce Motion (or the system animator scale
 * at 0) each one collapses to its final, static state, so nothing is lost but the movement.
 * Animated values are read in the draw / layer phase wherever possible, so a running effect
 * invalidates drawing only and never recomposes the screen around it.
 */
package com.argentroom.app.silverphase

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal object SpFlourish {
    /** Characters the reveal front spans: wider = softer, more "developing" than typewriter. */
    const val REVEAL_SPREAD = 6f
    /** Reveal length grows with the text but never drags past [REVEAL_MAX_MS]. */
    const val REVEAL_BASE_MS = 360
    const val REVEAL_PER_CHAR_MS = 16
    const val REVEAL_MAX_MS = 820
    /** Blur radius (px) the first frame starts from; API 31+ only, alpha-only below. */
    const val REVEAL_BLUR_PX = 12f
    /** One full aurora drift. Long on purpose: ambience, not a screensaver. */
    const val AURORA_PERIOD_MS = 21_000
    /** A thumbnail "develops" from grey to colour over this long when it first arrives. */
    const val DEVELOP_MS = 460

    fun revealMillis(length: Int): Int =
        (REVEAL_BASE_MS + REVEAL_PER_CHAR_MS * length).coerceAtMost(REVEAL_MAX_MS)

    /**
     * The opacity of character [index] when the reveal is at [progress] (0..1) over [length]
     * characters. Pure so the cadence is unit-tested: monotonic in progress, 1 everywhere at 1.
     */
    fun revealAlpha(index: Int, length: Int, progress: Float): Float {
        if (progress >= 1f) return 1f
        if (progress <= 0f) return 0f
        val front = progress * (length + REVEAL_SPREAD)
        return ((front - index) / REVEAL_SPREAD).coerceIn(0f, 1f)
    }
}

/**
 * A heading that develops in: characters fade up in a soft front while the whole line
 * resolves from a light blur and settles 8dp. One [Text], so wrapping, ellipsis, font scale
 * and TalkBack (one node, one announcement) behave exactly like a plain Text. A new [key]
 * replays it; the same key never replays on recomposition or scroll.
 */
@Composable
internal fun SpRevealText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    key: Any? = text,
) {
    val reduce = LocalSpReduceMotion.current
    val base = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    val progress = remember(key) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(key, reduce) {
        if (reduce) progress.snapTo(1f)
        else progress.animateTo(1f, tween(SpFlourish.revealMillis(text.length), easing = SpMotion.EaseOut))
    }
    val p = progress.value
    val shown = if (p >= 1f) null else buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            // Keep surrogate pairs together so an emoji or rare CJK glyph never splits.
            val step = if (Character.isHighSurrogate(text[i]) && i + 1 < text.length) 2 else 1
            val a = SpFlourish.revealAlpha(i, text.length, p)
            withStyle(SpanStyle(color = base.copy(alpha = base.alpha * a))) { append(text, i, i + step) }
            i += step
        }
    }
    val layer = Modifier.graphicsLayer {
        val k = 1f - progress.value
        translationY = k * 8.dp.toPx()
        renderEffect = if (Build.VERSION.SDK_INT >= 31 && k > .02f) {
            val r = SpFlourish.REVEAL_BLUR_PX * k
            BlurEffect(r, r, TileMode.Decal)
        } else null
    }
    if (shown == null) {
        Text(text, modifier.then(layer), color = base, style = style, fontWeight = fontWeight, maxLines = maxLines, overflow = overflow)
    } else {
        Text(shown, modifier.then(layer), style = style, fontWeight = fontWeight, maxLines = maxLines, overflow = overflow)
    }
}

/**
 * A darkroom safelight behind a non-photo surface: two or three very soft colour pools that
 * drift over [SpFlourish.AURORA_PERIOD_MS]. The phase is read in the draw phase only. Static
 * under Reduce Motion. Keep [intensity] low; text over it must still meet contrast.
 */
internal fun Modifier.spAurora(tints: List<Color>, intensity: Float = .14f): Modifier = composed {
    val reduce = LocalSpReduceMotion.current
    val phase: State<Float> = if (reduce) remember { mutableFloatStateOf(.18f) } else
        rememberInfiniteTransition(label = "spAurora").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SpFlourish.AURORA_PERIOD_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "spAuroraPhase",
        )
    drawBehind {
        val t = phase.value * 2f * PI.toFloat()
        val n = tints.size.coerceAtLeast(1)
        tints.forEachIndexed { i, tint ->
            val o = i * (2f * PI.toFloat() / n)
            val cx = size.width * (.5f + .36f * cos(t + o))
            val cy = size.height * (.30f + .20f * sin(t * 2f + o))
            val r = size.maxDimension * (.52f + .08f * sin(t + o * 1.7f))
            val c = Offset(cx, cy)
            drawCircle(
                Brush.radialGradient(listOf(tint.copy(alpha = intensity), Color.Transparent), center = c, radius = r),
                radius = r, center = c,
            )
        }
    }
}

/**
 * The primary action breathes a coloured glow (elevation 6 → 14dp with a tinted ambient and
 * spot shadow, API 28+ tints, plain shadow below). Static mid-glow under Reduce Motion.
 */
internal fun Modifier.spGlow(color: Color, shape: Shape, enabled: Boolean = true): Modifier = composed {
    if (!enabled) return@composed Modifier
    val reduce = LocalSpReduceMotion.current
    val e: State<Float> = if (reduce) remember { mutableFloatStateOf(10f) } else
        rememberInfiniteTransition(label = "spGlow").animateFloat(
            initialValue = 6f, targetValue = 14f,
            animationSpec = infiniteRepeatable(tween(2400, easing = SpMotion.EaseInOut), RepeatMode.Reverse),
            label = "spGlowElevation",
        )
    // Read in the layer phase: breathing must not recompose the button on every frame.
    graphicsLayer {
        shadowElevation = e.value.dp.toPx()
        this.shape = shape
        clip = false
        ambientShadowColor = color
        spotShadowColor = color
    }
}

/**
 * Progressive edge mask for a horizontal scroller: an edge fades only while there is more to
 * scroll that way, so the row itself says "swipe" without a chevron. Mirrors for RTL.
 */
internal fun Modifier.spEdgeFade(scroll: ScrollState, rtl: Boolean, edge: Dp = 28.dp): Modifier = composed {
    val reduce = LocalSpReduceMotion.current
    val spec = if (reduce) SpMotion.snap<Float>() else SpMotion.easeOut<Float>(160)
    val back by animateFloatAsState(if (scroll.canScrollBackward) 1f else 0f, spec, label = "edgeBack")
    val forward by animateFloatAsState(if (scroll.canScrollForward) 1f else 0f, spec, label = "edgeForward")
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val w = edge.toPx().coerceAtMost(size.width / 3f)
        val left = if (rtl) forward else back
        val right = if (rtl) back else forward
        if (left > 0f) drawRect(
            Brush.horizontalGradient(0f to Color.Black.copy(alpha = 1f - left), 1f to Color.Black, startX = 0f, endX = w),
            size = Size(w, size.height), blendMode = BlendMode.DstIn,
        )
        if (right > 0f) drawRect(
            Brush.horizontalGradient(0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - right), startX = size.width - w, endX = size.width),
            topLeft = Offset(size.width - w, 0f), size = Size(w, size.height), blendMode = BlendMode.DstIn,
        )
    }
}

/**
 * A thumbnail that arrives while on screen develops in: grey → full colour, 0 → 1 opacity and
 * 1.035 → 1 scale, like a print in the tray. [develop] is 0 when the cell first showed a
 * placeholder, 1 for a cached thumbnail (no replay on scroll-back). Saturation needs API 31;
 * older devices keep the fade and settle.
 */
internal fun Modifier.spDevelopIn(develop: () -> Float): Modifier = graphicsLayer {
    val k = develop().coerceIn(0f, 1f)
    if (k >= 1f) {
        alpha = 1f
        scaleX = 1f
        scaleY = 1f
        renderEffect = null
        return@graphicsLayer
    }
    alpha = .35f + .65f * k
    val s = 1.035f - .035f * k
    scaleX = s; scaleY = s
    renderEffect = if (Build.VERSION.SDK_INT >= 31) {
        val cm = ColorMatrix().apply { setSaturation(k) }
        android.graphics.RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm)).asComposeRenderEffect()
    } else null
}

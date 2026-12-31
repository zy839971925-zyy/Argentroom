/*
 * Silverphase Android port — "一镜到底" container morph. GPLv3.
 *
 * A panel, drawer, menu or material browser grows out of the control that opened it and
 * shrinks back into it when it closes (哪里来回哪里去). Position, size, corner radius and
 * the surface's opacity are interpolated together from ONE progress value; the content is
 * laid out once at its final size and only clipped by the growing outline, so text is never
 * scaled or re-flowed while the frame moves, and it fades in after the frame has opened
 * ~40% (and fades out before the frame has shrunk back to ~40%).
 *
 * Why not SharedTransitionLayout/sharedBounds (verified present in compose-animation 1.12.1,
 * BOM 2026.09.00): its bounds animation is driven by the visibility Transition, and
 * SeekableTransitionState.animateTo(target, FiniteAnimationSpec) has no initial-velocity
 * parameter, so a swipe-down or predictive-back release cannot hand its velocity to the
 * finishing spring. One Animatable keeps the velocity across every interruption (open while
 * closing continues from the current value and velocity), which is what the motion brief
 * asks for. Curves are the iOS `.smooth(0.28)` spring (dampingRatio 1, stiffness 503.5).
 *
 * Every animated value is read in draw/layout/graphicsLayer lambdas only, never in
 * composition: a morph frame does not recompose the panel.
 *
 * Reduce Motion snaps geometry and opacity. Direct dragging stays under the finger.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Where a morph comes from: a control's bounds in root coordinates and its corner radius (px). */
internal data class SpOrigin(val rect: Rect, val radiusPx: Float)

/** Captures a control's root bounds into [into] so a morph can start from it. */
internal fun Modifier.spOriginOf(into: (SpOrigin) -> Unit, radiusPx: Float = -1f): Modifier =
    onGloballyPositioned { c: LayoutCoordinates ->
        val r = c.boundsInRoot()
        into(SpOrigin(r, if (radiusPx >= 0f) radiusPx else minOf(r.width, r.height) / 2f))
    }

@Stable
internal class SpMorphState(private val scope: CoroutineScope, initiallyReduced: Boolean = false) {
    /** Geometry progress: 0 = folded into its origin, 1 = fully open. */
    val progress = Animatable(0f)
    /** Opacity of the whole morph; < 1 only during a Reduce Motion fade. */
    val fade = Animatable(0f)
    /** Where the morph should be heading. */
    var isOpen by mutableStateOf(false)
        private set
    var origin by mutableStateOf<SpOrigin?>(null)
    var reduceMotion by mutableStateOf(initiallyReduced)
        private set
    var dropMotion = false
    /** Composed while open or still folding away; changes only at the edges, not per frame. */
    val visible by derivedStateOf { isOpen || progress.value > 0f || fade.value > 0f }
    /** Fully open and at rest (content may take focus, etc.). */
    val settled by derivedStateOf { isOpen && progress.value >= 1f && !progress.isRunning }

    /**
     * The value a gesture last asked for, written synchronously. track() hands the snap to a
     * coroutine; reading progress.value right after it would give the pre-snap value and drop
     * the delta of a second event that arrives before the coroutine runs.
     */
    private var tracked = Float.NaN

    /** Layoutlib / preview rendering: no frame clock to animate on, so morphs land at once. */
    internal var instant = false

    // A new main-thread command supersedes the previous transaction, including its
    // completion callback. Cancelling only Animatable would leave the other property and
    // callback from an older command alive (e.g. close → reopen → close or preference change).
    private var motionJob: Job? = null
    private var generation = 0L
    private var pendingClose: (() -> Unit)? = null

    private fun move(block: suspend (Long) -> Unit) {
        val token = ++generation
        motionJob?.cancel()
        // Same-frame snaps whenever the Animatable's mutex is free. A completion can
        // synchronously open a new panel, so do not replace its job with the completed one.
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { block(token) }
        if (generation == token) motionJob = job else job.cancel()
    }

    private fun finishClose(token: Long) {
        if (generation != token || isOpen) return
        val callback = pendingClose
        pendingClose = null
        callback?.invoke()
    }

    /**
     * Changing the accessibility preference must stop an already-running geometry spring.
     * During a gesture, transfer the same fraction between geometry and opacity instead
     * of jumping to either end. Returning to regular motion never replays an old transition.
     */
    fun updateReduceMotion(reduced: Boolean) {
        if (reduceMotion == reduced) return
        reduceMotion = reduced
        val drag = tracked.takeIf { !it.isNaN() }
        move { token ->
            if (drag != null) {
                if (reduced) {
                    progress.snapTo(1f)
                    fade.snapTo(drag)
                } else {
                    progress.snapTo(drag)
                    fade.snapTo(1f)
                }
            } else if (isOpen) {
                progress.snapTo(1f)
                fade.snapTo(1f)
            } else {
                fade.snapTo(0f)
                progress.snapTo(0f)
                finishClose(token)
            }
        }
    }

    fun open(from: SpOrigin? = origin, initialVelocity: Float = progress.velocity) {
        if (from != null) origin = from
        isOpen = true
        tracked = Float.NaN
        pendingClose = null
        move {
            if (instant || reduceMotion) {
                progress.snapTo(1f)
                fade.snapTo(1f)
            } else {
                fade.snapTo(1f)
                progress.animateTo(1f, if (dropMotion) menuSpring(true) else SpMotion.smooth028(0.001f), initialVelocity)
            }
        }
    }

    fun close(initialVelocity: Float = progress.velocity, onClosed: () -> Unit = {}) {
        isOpen = false
        tracked = Float.NaN
        pendingClose = onClosed
        move { token ->
            if (instant || reduceMotion) {
                fade.snapTo(0f)
                progress.snapTo(0f)
            } else {
                progress.animateTo(0f, if (dropMotion) menuSpring(false) else SpMotion.smooth028(0.001f), initialVelocity)
                fade.snapTo(0f)
            }
            finishClose(token)
        }
    }

    /** Close instantly (source change, leaving the editor). */
    fun dismissNow() {
        isOpen = false
        tracked = Float.NaN
        pendingClose = null
        move { fade.snapTo(0f); progress.snapTo(0f) }
    }

    /** A gesture drives the morph directly (swipe-down, predictive back). [p] in 0..1. */
    fun track(p: Float) {
        val v = p.coerceIn(0f, 1f)
        tracked = v
        move {
            if (reduceMotion) {
                progress.snapTo(1f)
                fade.snapTo(v)
            } else {
                progress.snapTo(v)
                fade.snapTo(1f)
            }
        }
    }

    /** Current gesture-visible progress (the last tracked value while a gesture runs). */
    val gestureProgress: Float get() = when {
        !tracked.isNaN() -> tracked
        reduceMotion -> fade.value
        else -> progress.value
    }

    /**
     * Ends a gesture. [velocity] in progress units per second (negative = closing). The finishing
     * spring starts from the release velocity, so there is no speed step at the hand-off.
     */
    fun release(velocity: Float, onClosed: () -> Unit) {
        val p = gestureProgress
        val dismiss = velocity < -1.5f || (p < 0.6f && velocity < 0.75f)
        if (dismiss) close(velocity, onClosed) else open(initialVelocity = velocity)
    }
}

@Composable
internal fun rememberSpMorphState(reduceMotion: Boolean, menu: Boolean = false): SpMorphState {
    val scope = rememberCoroutineScope()
    val inspection = androidx.compose.ui.platform.LocalInspectionMode.current
    val s = remember { SpMorphState(scope, reduceMotion).also { it.instant = inspection } }
    // Written after composition, never during it (no state write inside the composing frame).
    val drop = menu
    SideEffect { s.dropMotion = drop; s.updateReduceMotion(reduceMotion) }
    return s
}

/** Content fades in over the last 60% of the opening (and out over the first 60% of closing). */
private fun contentAlpha(p: Float) = ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)
/** The glass surface is opaque almost at once, so the morph reads as one object. */
private fun surfaceAlpha(p: Float) = (p / 0.18f).coerceIn(0f, 1f)

/**
 * Hosts one morph inside a full-size overlay box. [target] gives the open rectangle in this
 * box's coordinates; it is a function read only in the layout and draw phases, so a target that
 * follows a gesture (the panel's drag-to-resize) re-lays out and redraws the surface without
 * recomposing it. [targetRadius] is its corner radius in px. The origin (root coordinates) is
 * translated into this box with the box's own root position.
 */
@Composable
internal fun BoxScope.SpMorphSurface(
    state: SpMorphState,
    target: () -> Rect,
    targetRadius: Float,
    reduceTransparency: Boolean = false,
    surface: Boolean = true,
    /** Nested in another surface (the material browser in the panel): once open, its rim and
     *  shadow fade out so it reads as the same panel, not a second sheet stacked on it. */
    flushWhenOpen: Boolean = false,
    menu: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!state.visible) return
    // State read only in draw: a moved host redraws, it never recomposes.
    var hostOffset by remember { mutableStateOf(Offset.Zero) }
    val path = remember { Path() }
    val chrome = LocalStudioChrome.current
    val palette = glassPalette()
    val anchored = chrome.glass && menu && !state.reduceMotion &&
        state.origin?.rect?.let { it.width <= it.height * 1.6f } == true
    // Reads progress only inside the draw / layer lambdas below.
    fun currentRect(): Pair<Rect, Float> {
        val p = state.progress.value.coerceIn(0f, 1f)
        val t = target()
        val o = state.origin ?: return t to targetRadius
        val from = o.rect.translate(-hostOffset.x, -hostOffset.y)
        return lerp(from, t, p) to lerp(o.radiusPx, targetRadius, p)
    }
    // Keep the inspector considerably denser than floating navigation. A bright photo
    // (e.g. a strip's white sprockets) must never lower the legibility of parameter values.
    val optical = chrome.glass && !reduceTransparency && !chrome.opaque
    val fill = when {
        !chrome.glass -> MaterialTheme.colorScheme.surfaceContainerHigh
        menu -> if (optical) palette.base.copy(alpha = .955f) else palette.solid
        optical -> SpStyle.glassFill
        else -> SpStyle.canvas
    }
    val outline = MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .matchParentSize()
            .onGloballyPositioned {
                val pos = it.positionInRoot()
                if (hostOffset != pos) hostOffset = pos
            }
            .graphicsLayer { alpha = state.fade.value }
            .then(if (anchored) Modifier.menuDrop(
                anchor = { state.origin?.rect?.translate(-hostOffset.x, -hostOffset.y) },
                progress = { state.progress.value },
                destination = target,
            ) else Modifier.drawWithContent {
                val (r, rad) = currentRect()
                val p = state.progress.value.coerceIn(0f, 1f)
                path.rewind()
                if (chrome.glass) path.addLiquidCorners(r, rad)
                else path.addRoundRect(RoundRect(r, CornerRadius(rad)))
                if (surface) {
                    val sa = surfaceAlpha(p)
                    val edge = if (flushWhenOpen) sa * (1f - ((p - 0.6f) / 0.4f).coerceIn(0f, 1f)) else sa
                    // Soft drop shadow, painted (no blur pass), so the morph never re-blurs the photo.
                    if (optical) for (i in 1..2) {
                        val g = i * 3.dp.toPx()
                        drawRoundRect(
                            SpStyle.ink.copy(alpha = 0.10f * edge), r.topLeft - Offset(g, g * 0.4f),
                            Size(r.width + 2 * g, r.height + 2 * g), CornerRadius(rad + g),
                        )
                    }
                    drawPath(path, fill.copy(alpha = fill.alpha * sa))
                    if (optical) clipPath(path) {
                        drawRect(
                            Brush.verticalGradient(
                                0f to SpStyle.primary.copy(alpha = 0.07f * edge), 0.35f to SpStyle.primary.copy(alpha = 0.015f * edge),
                                1f to Color.Transparent, startY = r.top, endY = r.bottom,
                            ),
                            topLeft = r.topLeft, size = r.size,
                        )
                    }
                    if (optical) {
                        val reflection = palette.rim(r.topLeft, r.bottomRight)
                        drawPath(path, reflection, alpha = edge, style = Stroke(.68.dp.toPx()))
                    } else {
                        drawPath(path, outline, alpha = edge, style = Stroke(1.dp.toPx()))
                    }
                }
                clipPath(path) { this@drawWithContent.drawContent() }
            }),
    ) {
        Box(
            Modifier
                .layout { m, c ->
                    val t = target()
                    val w = t.width.roundToInt().coerceAtLeast(1)
                    val h = t.height.roundToInt().coerceAtLeast(1)
                    val pl = m.measure(Constraints.fixed(w, h))
                    layout(c.maxWidth, c.maxHeight) { pl.place(t.left.roundToInt(), t.top.roundToInt()) }
                }
                .then(if (anchored) Modifier.menuInk { state.progress.value } else Modifier.graphicsLayer {
                    alpha = if (state.reduceMotion) 1f else contentAlpha(state.progress.value.coerceIn(0f, 1f))
                })
                // While folding away the content takes no touches (they belong to what is underneath).
                .then(if (state.isOpen) Modifier else Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() } }
                }),
            content = content,
        )
    }
}


/** Approximate a continuously rounded lens with a fuller shoulder than a circular fillet.
 * Used for glass container transitions only: geometry and clipping still share one path. */
private fun Path.addLiquidCorners(rect: Rect, requested: Float) {
    val r = requested.coerceIn(0f, minOf(rect.width, rect.height).coerceAtLeast(0f) * .5f)
    val l = rect.left
    val t = rect.top
    val end = rect.right
    val b = rect.bottom
    val k = r * .30f
    moveTo(l + r, t)
    lineTo(end - r, t)
    cubicTo(end - k, t, end, t + k, end, t + r)
    lineTo(end, b - r)
    cubicTo(end, b - k, end - k, b, end - r, b)
    lineTo(l + r, b)
    cubicTo(l + k, b, l, b - k, l, b - r)
    lineTo(l, t + r)
    cubicTo(l, t + k, l + k, t, l + r, t)
    close()
}

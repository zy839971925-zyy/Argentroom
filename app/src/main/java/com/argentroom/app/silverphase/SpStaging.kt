// SPDX-License-Identifier: GPL-3.0-only
/*
 * Argentroom — staging. How content arrives on a screen, how a conditional row comes and goes,
 * and how a drawn curve gets from one shape to the next.
 *
 * Rules shared by everything in this file:
 *  - [LocalSpReduceMotion] and inspection mode (previews, screenshot goldens) show the final
 *    state at once.
 *  - Every animation is finite, and its value is read in the draw or layer phase.
 *  - Semantics never wait for an animation: a staged item is in the tree from its first frame,
 *    and content that is on its way out can be neither focused nor touched.
 */
package com.argentroom.app.silverphase

import android.os.SystemClock
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

internal object SpStaging {
    /** Delay between neighbours when a screen opens, and the last neighbour that still waits. */
    const val STEP_MS = 24
    const val LAST_STEP = 5
    /** Items first seen later than this after they were composed were scrolled to: no delay. */
    const val OPENING_MS = 260L
    const val ARRIVE_MS = 230
    const val DRAW_IN_MS = 720
    const val SHIMMER_MS = 1300
    /** A placeholder that is still empty after this many sweeps has probably failed: rest. */
    const val SHIMMER_SWEEPS = 4

    fun delayMillis(index: Int, sinceComposedMs: Long): Long =
        if (sinceComposedMs !in 0L..OPENING_MS) 0L
        else index.coerceIn(0, LAST_STEP).toLong() * STEP_MS

    /**
     * The rows to draw after a list changed from [shown] to [live]: every live key in its new
     * order, plus the removed ones, each still behind the neighbour it used to follow.
     */
    fun <K> mergeLeaving(shown: List<K>, live: List<K>): List<K> {
        val alive = live.toHashSet()
        if (shown.all { it in alive }) return live
        val out = ArrayList<K>(shown.size + live.size)
        out.addAll(live)
        var previous: K? = null
        for (k in shown) {
            if (k !in alive) {
                val at = previous?.let { out.indexOf(it) + 1 } ?: 0
                out.add(at, k)
            }
            previous = k
        }
        return out
    }
}

/** True where animations must not run at all: Reduce Motion, previews and screenshot goldens. */
@Composable
internal fun spMotionless(): Boolean = LocalSpReduceMotion.current || LocalInspectionMode.current

/**
 * One entrance, played the first time the thing is actually seen. [progress] runs 0 → 1.
 * Kept across navigation and rotation, so going back to a screen never replays it.
 */
@Stable
internal class SpArrival(done: Boolean, seen: Boolean) {
    val progress = Animatable(if (done) 1f else 0f)
    var seen by mutableStateOf(done || seen)
}

/** [whenSeen] false plays on composition: for panels that slide in from outside the window. */
@Composable
internal fun rememberSpArrival(
    index: Int = 0,
    spec: AnimationSpec<Float> = SpMotion.easeOut(SpStaging.ARRIVE_MS),
    whenSeen: Boolean = true,
): SpArrival {
    val still = spMotionless()
    var played by rememberSaveable { mutableStateOf(false) }
    val arrival = remember { SpArrival(played || still, !whenSeen) }
    val composedAt = remember { SystemClock.uptimeMillis() }
    LaunchedEffect(arrival, arrival.seen, still) {
        if (still) {
            arrival.progress.snapTo(1f)
            arrival.seen = true
        }
        if (!arrival.seen) return@LaunchedEffect
        played = true
        if (arrival.progress.value < 1f) {
            kotlinx.coroutines.delay(SpStaging.delayMillis(index, SystemClock.uptimeMillis() - composedAt))
            arrival.progress.animateTo(1f, spec)
        }
    }
    return arrival
}

/** Reports to [arrival] when the first pixel of this node is inside the window. */
internal fun Modifier.spSeenBy(arrival: SpArrival): Modifier =
    if (arrival.seen) this else onGloballyPositioned {
        if (!arrival.seen && !it.boundsInWindow().isEmpty) arrival.seen = true
    }

/**
 * A section settles at most 6dp and remains visible/hittable immediately.
 * Visible opening sections have a short stagger; later scrolled items do not wait.
 */
@Composable
internal fun Modifier.spStage(index: Int = 0, whenSeen: Boolean = true): Modifier {
    val arrival = rememberSpArrival(index, whenSeen = whenSeen)
    val still=spMotionless()
    return spSeenBy(arrival).graphicsLayer {
        val p = if(still)1f else arrival.progress.value
        // Interactive settings/shortcuts must never have an invisible but
        // clickable/accessible first frame. This is a visual settle, not
        // a delayed appearance or delayed activation.
        alpha = .92f + .08f*p
        translationY = (1f - p) * 6.dp.toPx()
    }
}

/** A small mark (a step number) that pops to size once, when it is first seen. */
@Composable
internal fun Modifier.spPopOnce(index: Int = 0): Modifier {
    val arrival = rememberSpArrival(index, SpMotion.pop(0.001f))
    val still=spMotionless()
    return spSeenBy(arrival).graphicsLayer {
        val p = if(still)1f else arrival.progress.value
        val s=.88f+.12f*p
        scaleX = s; scaleY = s
        alpha = (.92f+.08f*p).coerceIn(0f,1f)
    }
}

/** A soft highlight that crosses a loading placeholder a few times, then rests. */
@Composable
internal fun Modifier.spShimmer(tint: Color): Modifier {
    if (spMotionless()) return this
    val phase = remember { Animatable(0f) }
    LaunchedEffect(phase) {
        phase.animateTo(
            1f,
            repeatable(SpStaging.SHIMMER_SWEEPS, tween(SpStaging.SHIMMER_MS, easing = LinearEasing), RepeatMode.Restart),
        )
    }
    return drawWithCache {
        val band = size.width.coerceAtLeast(1f)
        val light = Brush.linearGradient(
            listOf(Color.Transparent, tint, Color.Transparent), Offset.Zero, Offset(band, band * .35f),
        )
        onDrawBehind {
            val p = phase.value
            if (p > 0f && p < 1f) translate(left = (p * 2f - 1f) * band) { drawRect(light) }
        }
    }
}

/**
 * A paragraph changing its wording: the old one goes, then the new one comes, in place. Moving
 * several lines past each other (as [spSwapTransition] does for a label) would be unreadable.
 */
internal fun <S> spParagraphTransition(reduce: Boolean): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
    if (reduce) EnterTransition.None togetherWith ExitTransition.None
    else fadeIn(tween(180, delayMillis = 90, easing = SpMotion.EaseOut)) togetherWith fadeOut(SpMotion.easeOut(90)) using
        SizeTransform(clip = false) { _, _ -> SpMotion.smooth028(IntSize.VisibilityThreshold) }
}

/**
 * Controls that exist only while [value] does. On removal immediately unmount
 * their whole interactive subtree, including keyboard focus and child pointer
 * nodes. Only a measured, inert space folds away. A stale callback cannot
 * survive the exit animation. On rapid undo the fresh value returns in place.
 */
@Composable
internal fun <T : Any> SpReveal(
    value: T?,
    modifier: Modifier = Modifier,
    spacing: Dp = 0.dp,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    var heightPx by remember { mutableIntStateOf(0) }
    val reduce=spMotionless()
    val density=LocalDensity.current
    AnimatedVisibility(
        visible = value != null,
        modifier = modifier,
        enter = SpMotion.revealPanel(reduce),
        exit = SpMotion.hidePanel(reduce),
    ) {
        if(value!=null)Column(
            Modifier.fillMaxWidth().onSizeChanged{heightPx=it.height},
            verticalArrangement=Arrangement.spacedBy(spacing),
        ){content(value)}
        else Spacer(Modifier.fillMaxWidth().height(with(density){heightPx.toDp()}))
    }
}

/** [SpReveal] for a plain condition. */
@Composable
internal fun SpRevealWhen(
    visible: Boolean,
    modifier: Modifier = Modifier,
    spacing: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) = SpReveal(if (visible) Unit else null, modifier, spacing) { content() }

private class LiveRow<T>(val key: Any, var item: T, var index: Int, val visible: MutableTransitionState<Boolean>) {
    var heightPx by mutableIntStateOf(0)
}

/**
 * A short, non-lazy list whose rows open when added and fold away when removed. What is there
 * on the first frame is simply there. [row] receives the row's index among the live [items].
 */
@Composable
internal fun <T> SpLiveRows(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    gap: Dp = 0.dp,
    row: @Composable (index: Int, item: T) -> Unit,
) {
    val reduce=spMotionless()
    val density=LocalDensity.current
    val rows = remember { ArrayList<LiveRow<T>>() }
    var opened by remember { mutableStateOf(false) }
    var folded by remember { mutableIntStateOf(0) }
    val order = remember(items, folded) {
        val known = rows.associateBy { it.key }
        val live = items.mapIndexed { i, item ->
            val k = key(item)
            known[k]?.also { it.item = item; it.index = i; it.visible.targetState = true }
                ?: LiveRow(k, item, i, MutableTransitionState(!opened).apply { targetState = true })
        }
        val alive = live.associateBy { it.key }
        val merged = SpStaging.mergeLeaving(
            rows.filter { it.key in alive || it.visible.currentState || !it.visible.isIdle }.map { it.key },
            live.map { it.key },
        ).map { k -> alive[k] ?: known.getValue(k).also { it.visible.targetState = false } }
        rows.clear()
        rows.addAll(merged)
        merged
    }
    LaunchedEffect(Unit) { opened = true }
    Column(modifier) {
        order.forEachIndexed { at, r ->
            key(r.key) {
                val leaving = !r.visible.targetState
                // Locals, so that the row content is recomposed when either of them changes.
                val index = r.index
                val item = r.item
                AnimatedVisibility(
                    visibleState = r.visible,
                    enter = SpMotion.revealPanel(reduce),
                    exit = SpMotion.hidePanel(reduce),
                ) {
                    if(!leaving)Column(
                        Modifier.fillMaxWidth().onSizeChanged{r.heightPx=it.height}
                            .padding(top = if (at > 0) gap else 0.dp),
                    ) { row(index, item) }
                    else Spacer(Modifier.fillMaxWidth().height(with(density){r.heightPx.toDp()}))
                }
                if (leaving && r.visible.isIdle) LaunchedEffect(r) { folded++ }
            }
        }
    }
}

/**
 * A sampled curve on its way from one shape to the next. Interrupting it starts the next leg
 * from the shape on screen, not from either end. Read [at] in the draw phase.
 */
@Stable
internal class SpMorph(private val from: FloatArray, private val to: FloatArray, immediate: Boolean) {
    internal val progress = Animatable(if (immediate || from.size != to.size || from.contentEquals(to)) 1f else 0f)
    val size: Int get() = to.size
    fun at(i: Int): Float = mix(i, progress.value)
    private fun mix(i: Int, p: Float) = if (p >= 1f) to[i] else from[i] + (to[i] - from[i]) * p
    /** How far the curve on screen still is from its target at [x] (0..1). Zero at rest. */
    fun lagAt(x: Float): Float {
        val p = progress.value
        if (p >= 1f || to.isEmpty()) return 0f
        val pos = x.coerceIn(0f, 1f) * (to.size - 1)
        val i = pos.toInt().coerceAtMost(to.size - 1)
        val j = (i + 1).coerceAtMost(to.size - 1)
        val f = pos - i
        return (mix(i, p) - to[i]) * (1f - f) + (mix(j, p) - to[j]) * f
    }

    fun snapshot(): FloatArray {
        val p = Snapshot.withoutReadObservation { progress.value }
        return FloatArray(to.size) { mix(it, p) }
    }
}

/** [immediate]: this change follows a finger, so it must be on screen in the same frame. */
@Composable
internal fun rememberSpMorph(target: FloatArray, immediate: Boolean): SpMorph {
    val still = spMotionless()
    val last = remember { arrayOfNulls<SpMorph>(1) }
    val morph = remember(target,immediate,still) {
        SpMorph(last[0]?.snapshot() ?: target, target, immediate || still || last[0] == null).also { last[0] = it }
    }
    LaunchedEffect(morph, still, immediate) {
        if (still||immediate) morph.progress.snapTo(1f)
        else if (morph.progress.value < 1f) morph.progress.animateTo(1f, SpMotion.easeOut(260))
    }
    return morph
}
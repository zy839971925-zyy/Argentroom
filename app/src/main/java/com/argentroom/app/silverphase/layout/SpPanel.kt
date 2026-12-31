/*
 * Silverphase Android port — the floating process panel. GPLv3.
 * CompactPhoneLayout (CompactPhoneEditor.swift) + processPanel (SilverphaseApp.swift:772-850):
 * 12dp gutters, 56dp tabs at the bottom, the panel floats above them; max 520dp and at most
 * 72% of the work area (25%..72% drag range, 176dp floor); ChromeSurface radius 24; a 34x3
 * capsule grip in a 14dp strip; a 44dp header whose title area also drags the height; the
 * header's right side holds the ellipsis (重置本工艺) and 收起面板, or 完成 while the material
 * list is open; a 1dp rule under the header; the body scrolls.
 *
 * Android additions for one-handed use (recorded in UI_SCREEN_MAP.md): header buttons are
 * 48dp touch targets; dragging the grip/title down past the smallest height, or pulling the
 * body down when it is scrolled to the top, folds the panel back into its tab under the
 * finger, and the release hands its velocity to the closing/re-opening spring.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.LiquidToolbarRow
import com.argentroom.app.ui.LocalStudioChrome
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp

/** CompactPhoneLayout geometry, in dp, for an editor work area of [w] x [h]. */
internal data class SpPhoneLayout(
    val tabsTop: Dp,
    val maxPanelHeight: Dp,
    val panelHeight: Dp,
    val panelBottom: Dp,
) {
    companion object {
        fun of(w: Dp, h: Dp, fraction: Float, showsPhotos: Boolean, tabsHeight: Dp = SpDesign.tabsHeight): SpPhoneLayout {
            val gap = SpDesign.gutter
            val tabsTop = maxOf(gap, h - tabsHeight - gap)
            val mediaH = if (showsPhotos) (if (h < 480.dp) 84.dp else SpDesign.browserHeight) else 0.dp
            val mediaTop = tabsTop - gap - mediaH
            val bottom = (if (showsPhotos) mediaTop else tabsTop) - gap
            val top = gap
            val maxH = maxOf(1.dp, minOf(SpDesign.panelMaxHeight, h * SpDesign.panelMaxFraction, bottom - top))
            val height = minOf(maxH, maxOf(minOf(176.dp, maxH), h * fraction.coerceIn(0.25f, 0.72f)))
            return SpPhoneLayout(tabsTop, maxH, height, bottom)
        }
    }
}

/**
 * Turns vertical drags into (a) height changes and (b) a fold-away once the height is at its
 * floor. [resize] takes a dy in px (positive = down) and returns the part it could not use.
 * [dismissDistancePx] is how far a drag must travel to fold the panel completely.
 */
internal class SpPanelDrag(
    private val morph: SpMorphState,
    private val resize: (Float) -> Float,
    private val dismissDistancePx: () -> Float,
    private val onDismissed: () -> Unit,
) {
    private val tracker = VelocityTracker()
    private var total = 0f
    private var folding = false

    fun start() { tracker.resetTracking(); total = 0f; folding = false }

    fun drag(dy: Float, timeMs: Long) {
        total += dy
        tracker.addPosition(timeMs, Offset(0f, total))
        apply(dy)
    }

    /** Returns the part of [dy] consumed. */
    fun apply(dy: Float): Float {
        val d = dismissDistancePx().coerceAtLeast(1f)
        if (dy > 0f) {
            val left = if (folding) dy else resize(dy)
            if (left > 0f) {
                folding = true
                morph.track(morph.gestureProgress - left / d)
            }
            return dy
        }
        // Up: first undo a fold in progress, then grow.
        if (folding) {
            val p = morph.gestureProgress
            val back = minOf(-dy / d, 1f - p)
            morph.track(p + back)
            if (p + back >= 1f) folding = false
            val usedPx = back * d
            val rest = dy + usedPx
            if (rest < 0f) resize(rest)
            return dy
        }
        resize(dy)
        return dy
    }

    val isFolding: Boolean get() = folding

    fun end(velocityY: Float? = null) {
        val vy = velocityY ?: tracker.calculateVelocity().y
        if (folding) {
            val d = dismissDistancePx().coerceAtLeast(1f)
            morph.release(-vy / d, onDismissed)
        }
        folding = false
    }

    /** Body scroll at its top: pulling further down folds the panel. */
    val nestedScroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (folding && available.y < 0f && source == NestedScrollSource.UserInput) return Offset(0f, apply(available.y))
            return Offset.Zero
        }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y > 0f && source == NestedScrollSource.UserInput) {
                if (!folding) folding = true
                val d = dismissDistancePx().coerceAtLeast(1f)
                morph.track(morph.gestureProgress - available.y / d)
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }
        override suspend fun onPreFling(available: Velocity): Velocity {
            if (folding) { end(available.y); return available }
            return Velocity.Zero
        }
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (folding) end(available.y)
            return Velocity.Zero
        }
    }
}

/** The panel's content inside its morph surface: grip, header, rule, body. */
@Composable
internal fun SpFloatingPanel(
    title: String,
    drag: SpPanelDrag,
    modifier: Modifier = Modifier,
    stage: SpStage? = null,
    actions: @Composable RowScope.() -> Unit = {},
    body: @Composable ColumnScope.() -> Unit,
) {
    // Only the grip changes shape. The touch strip, panel bounds, and
    // drag velocity still follow the gesture directly, even mid-transition.
    val reduce = LocalSpReduceMotion.current
    var dragging by remember(drag) { mutableStateOf(false) }
    val grip = animateFloatAsState(
        if (dragging) 1f else 0f,
        when {
            reduce -> SpMotion.snap()
            dragging -> SpMotion.pressIn()
            else -> SpMotion.smooth028(0.001f)
        },
        label = "panelGrip",
    )
    val dragMod = Modifier.pointerInput(drag) {
        detectVerticalDragGestures(
            onDragStart = { dragging = true; drag.start() },
            onDragEnd = { dragging = false; drag.end() },
            onDragCancel = { dragging = false; drag.end() },
        ) { ch, dy -> ch.consume(); drag.drag(dy, ch.uptimeMillis) }
    }
    Column(modifier.fillMaxSize().nestedScroll(drag.nestedScroll)) {
        // 14dp strip with the 34x3 capsule (the strip's touch height is padded to 20dp).
        Box(Modifier.fillMaxWidth().height(SpDesign.panelGrip + 6.dp).then(dragMod), contentAlignment = Alignment.Center) {
            Box(
                Modifier.width(34.dp).height(3.dp)
                    .graphicsLayer {
                        val p = SpControlFeedback.fraction(if (dragging) 1f else 0f, grip.value, reduce)
                        scaleX = if (reduce) 1f else 1f + 0.40f * p
                        scaleY = if (reduce) 1f else 1f + 0.25f * p
                        alpha = .32f + .36f * p
                    }
                    .background(SpStyle.primary, RoundedCornerShape(1.5.dp)),
            )
        }
        Row(
            Modifier.fillMaxWidth().height(SpDesign.hitSize).padding(end = SpDesign.unit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Echo the active dock glyph in the draggable header. Large type uses
            // the full width for the title and retains both 48dp actions.
            Row(
                Modifier.weight(1f).fillMaxSize().then(dragMod).padding(start = SpDesign.contentInset),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (stage != null && LocalDensity.current.fontScale <= 1.3f) {
                    Box(
                        Modifier.padding(end = 10.dp).size(32.dp)
                            .background(SpStyle.accent.copy(alpha = .13f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(stage.materialIcon, null, Modifier.size(21.dp), tint = SpStyle.accent)
                    }
                }
                SpPanelTitle(title, reduce)
            }
            if (LocalStudioChrome.current.glass) LiquidToolbarRow(alignment = Alignment.CenterVertically) { actions() }
            else actions()
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = SpDesign.contentInset).height(.75.dp).background(SpStyle.rule))
        Column(Modifier.fillMaxWidth().weight(1f), content = body)
    }
}

private class SpTitleCommit(var title: String)

/** Unlike a large story heading, an active tool name needs to be readable from
 * its first live frame (and announced only once). Give it a small settling
 * arrival in the draw layer, never crossfade the old tool's accessible title
 * against a second character-reveal/blur of the new one. */
@Composable
private fun SpPanelTitle(title: String, reduce: Boolean) {
    val still = reduce || LocalInspectionMode.current
    val last = remember { SpTitleCommit(title) }
    val p = remember(title, still) {
        Animatable(if (still || last.title == title) 1f else 0f)
    }
    SideEffect { last.title = title }
    LaunchedEffect(p) {
        if (p.value < 1f) p.animateTo(1f, SpMotion.smooth028(.005f))
    }
    Text(
        title,
        modifier = Modifier.semantics { heading() }.graphicsLayer {
            val f = if (still) 1f else p.value.coerceIn(0f, 1f)
            alpha = .84f + .16f * f
            translationY = (1f - f) * 2.dp.toPx()
        },
        style = SpDesign.panelTitle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Header text button such as 完成 (48dp touch target). */
@Composable
internal fun SpHeaderTextButton(title: String, onClick: () -> Unit) {
    Box(
        Modifier.height(SpDesign.hitSize).padding(end = 4.dp).spPressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(title, style = SpDesign.parameter.copy(color = SpStyle.accent), modifier = Modifier.padding(horizontal = 12.dp)) }
}

/** Size of the panel's fixed chrome above the body. */
internal val SpPanelChromeHeight: Dp = SpDesign.panelGrip + 6.dp + SpDesign.hitSize + 1.dp

/* Argentroom — elastic studio surfaces. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private typealias Pill = LiquidFusionGeometry.Pill
private typealias Neck = LiquidFusionGeometry.Neck

private class LiquidPane(
    val press: State<Float>,
    val highlight: State<Float>?,
    val drop: (() -> Float)?,
) {
    val global = mutableStateOf<Pill?>(null)
}

private class LiquidField {
    val panes = mutableStateListOf<LiquidPane>()
    val origin = mutableStateOf(Offset.Zero)
}

private data class LaidPane(val motion: LiquidPane, val pill: Pill)

private val LocalLiquidField = staticCompositionLocalOf<LiquidField?> { null }

@Composable
internal fun DetachedLiquidControls(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLiquidField provides null, content = content)
}

@Composable
internal fun hasLiquidToolbar(): Boolean = LocalLiquidField.current != null

/** Both styles share the same button geometry and motion. */
@Composable
internal fun LiquidToolbarRow(
    modifier: Modifier = Modifier,
    rowModifier: Modifier = Modifier,
    fallbackSurface: Modifier = Modifier,
    arrangement: Arrangement.Horizontal = Arrangement.Start,
    alignment: Alignment.Vertical = Alignment.Top,
    content: @Composable RowScope.() -> Unit,
) {
    LiquidToolbar(modifier, fallbackSurface = fallbackSurface) {
        Row(rowModifier, arrangement, alignment, content)
    }
}

/**
 * One paint surface for the toolbar chrome, no additional hit region. Fusion happens
 * strictly between explicitly registered controls. Cross-axis/layout changes do not
 * register new gestures, and no camera/photo buffers are captured or read back.
 *
 * Nearby controls move together on press without moving their content or target.
 * In opaque mode retain strong edges and solid backing; in reduced motion the
 * entire silhouette stays at rest, and focus/press still gives immediate feedback.
 */
@Composable
internal fun LiquidToolbar(
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    fallbackSurface: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val chrome = LocalStudioChrome.current
    val material = MaterialTheme.colorScheme
    val field = remember { LiquidField() }
    val reduce = LocalSpReduceMotion.current
    val opaque = chrome.opaque
    val palette = glassPalette()
    val fill = when {
        !chrome.glass -> material.surfaceContainerHigh
        opaque -> palette.solid
        else -> palette.base.copy(alpha = .92f)
    }
    val selectedInk = if (chrome.glass) palette.accent else material.primary
    val draw = Modifier
        .onGloballyPositioned {
            field.origin.value = it.positionInRoot()
        }
        .drawWithCache {
            val unit = 1.dp.toPx()
            val border = Stroke(if (opaque) unit else .68f * unit)
            val bodies = Path()
            val bridge = Path()
            val merged = Path()
            val piece = Path()
            val nextOutline = Path()
            // This list and its sort are cached by layout only; a finger never changes bounds
            // registrations or composition. Frames only advance normalized draw-space values.
            val origin = field.origin.value
            val panes = field.panes.mapNotNull { pane ->
                val located = pane.global.value ?: return@mapNotNull null
                val local = located.shifted(-origin.x, -origin.y)
                if (!local.usable()) return@mapNotNull null
                LaidPane(pane, if (vertical) local.transposed() else local)
            }.sortedBy { it.pill.cx }
            fun lift(pane: LaidPane) = if (reduce) 0f else LiquidFusionGeometry.fraction(pane.motion.press.value)
            // Pull the neighbouring glass toward the pressed control without moving its icon.
            fun body(index: Int): Pill {
                val pane = panes[index]
                val own = lift(pane)
                val p = pane.pill
                if (reduce) return p
                val transfer = pane.motion.drop?.invoke() ?: 0f
                if (transfer > 0f) {
                    val remaining = (1f - transfer / .38f).coerceIn(0f, 1f)
                    val dx = (p.right - p.left) * .5f * remaining
                    val dy = p.height * .5f * remaining
                    return Pill(p.cx - dx, p.cy - dy, p.cx + dx, p.cy + dy)
                }
                fun pull(other: LaidPane?, gap: Float): Float {
                    if (other == null || gap < 0f || gap >= 14f * unit ||
                        kotlin.math.abs(p.cy - other.pill.cy) > .22f * minOf(p.height, other.pill.height)
                    ) return 0f
                    return lift(other) * (1f - gap / (14f * unit))
                }
                val before = panes.getOrNull(index - 1)
                val after = panes.getOrNull(index + 1)
                val l = pull(before, p.left - (before?.pill?.right ?: p.left))
                val r = pull(after, (after?.pill?.left ?: p.right) - p.right)
                if (own + l + r == 0f) return p
                return p.swell(own + .42f * (l + r), unit).shifted((r - l) * 2.2f * unit, 0f)
            }
            onDrawBehind {
                var previous: Pill? = null
                var previousPress = 0f
                var bridged = false
                var overlapped = false
                val drawnPills = ArrayList<Pill>(panes.size)
                for (i in panes.indices) {
                    val press = lift(panes[i])
                    val pill = body(i)
                    if (!pill.usable()) {
                        previous = null
                        continue
                    }
                    drawnPills.add(pill)
                    val before = previous
                    if (before != null) {
                        if (before.right > pill.left) overlapped = true
                        if (LiquidFusionGeometry.neck(before, pill, previousPress, press, unit) != null) {
                            bridged = true
                        }
                    }
                    previous = pill
                    previousPress = press
                }
                if (!bridged && !overlapped) {
                    // Fast path for resting toolbars: zero Path allocations, unions, or path stroking.
                    for (i in drawnPills.indices) {
                        val shape = drawnPills[i]
                        val pill = if (vertical) shape.transposed() else shape
                        val top = Offset(pill.left, pill.top)
                        val sz = Size(pill.right - pill.left, pill.height)
                        val corner = CornerRadius(pill.radius)
                        drawRoundRect(fill, top, sz, corner)
                        if (chrome.glass && opaque) {
                            drawRoundRect(palette.outline, top, sz, corner, style = border)
                        } else if (chrome.glass) {
                            drawRoundRect(palette.sheen, top, sz, corner)
                            drawRoundRect(palette.rim(top, Offset(pill.right, pill.bottom)), top, sz, corner, style = border)
                        }
                    }
                } else {
                    bodies.rewind()
                    bridge.rewind()
                    previous = null
                    previousPress = 0f
                    var mergedBridged = false
                    for (i in panes.indices) {
                        val press = lift(panes[i])
                        val pill = body(i)
                        if (!pill.usable()) {
                            previous = null
                            continue
                        }
                        val actual = if (vertical) pill.transposed() else pill
                        val cap = RoundRect(Rect(actual.left, actual.top, actual.right, actual.bottom), CornerRadius(actual.radius))
                        val before = previous
                        if (before != null && before.right > pill.left) {
                            piece.rewind()
                            piece.addRoundRect(cap)
                            if (nextOutline.op(bodies, piece, PathOperation.Union)) {
                                bodies.rewind()
                                bodies.addPath(nextOutline)
                            } else bodies.addRoundRect(cap)
                        } else bodies.addRoundRect(cap)
                        if (before != null) LiquidFusionGeometry.neck(before, pill, previousPress, press, unit)?.let {
                            bridge.addNeck(it, vertical)
                            mergedBridged = true
                        }
                        previous = pill
                        previousPress = press
                    }
                    val outline = if (mergedBridged && merged.op(bodies, bridge, PathOperation.Union)) merged else bodies
                    drawPath(outline, fill)
                    if (chrome.glass && opaque) drawPath(outline, palette.outline, style = border)
                    else if (chrome.glass) {
                        drawPath(outline, palette.sheen)
                        drawPath(outline, palette.edge, style = border)
                    }
                }
                for (i in panes.indices) {
                    val highlight = panes[i].motion.highlight?.value ?: continue
                    if (highlight <= .001f) continue
                    val shape = body(i)
                    if (!shape.usable()) continue
                    val pill = if (vertical) shape.transposed() else shape
                    val w = pill.right - pill.left
                    val h = pill.bottom - pill.top
                    val radius = CornerRadius(pill.radius)
                    drawRoundRect(
                        selectedInk.copy(alpha = highlight.coerceIn(0f, 1f) * if (opaque) .28f else .20f),
                        Offset(pill.left, pill.top), Size(w, h), radius,
                    )
                }
            }
        }
    val backing = if (!chrome.glass && field.panes.isEmpty()) fallbackSurface else Modifier
    Box(modifier.then(backing).then(draw), contentAlignment = contentAlignment) {
        CompositionLocalProvider(LocalLiquidField provides field) { content() }
    }
}

private fun Path.addNeck(neck: Neck, vertical: Boolean) {
    fun move(x: Float, y: Float) { if (vertical) moveTo(y, x) else moveTo(x, y) }
    fun line(x: Float, y: Float) { if (vertical) lineTo(y, x) else lineTo(x, y) }
    fun cubic(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        if (vertical) cubicTo(y1, x1, y2, x2, y3, x3) else cubicTo(x1, y1, x2, y2, x3, y3)
    }
    val middle = (neck.x0 + neck.x1) * .5f
    val c = neck.curve
    move(neck.x0, neck.top0)
    cubic(neck.x0 + c, neck.top0 + neck.rise0, middle - c, neck.waistTop, middle, neck.waistTop)
    cubic(middle + c, neck.waistTop, neck.x1 - c, neck.top1 + neck.rise1, neck.x1, neck.top1)
    line(neck.x1, neck.bottom1)
    cubic(neck.x1 - c, neck.bottom1 - neck.rise1, middle + c, neck.waistBottom, middle, neck.waistBottom)
    cubic(middle - c, neck.waistBottom, neck.x0 + c, neck.bottom0 - neck.rise0, neck.x0, neck.bottom0)
    close()
}

/**
 * Observe the control's existing Compose interaction source, not another pointer handler.
 * `face` paints a stand-alone rim only when requested; ordinary cards keep their existing paint.
 */
@Composable
internal fun Modifier.liquidControl(
    interaction: InteractionSource,
    enabled: Boolean = true,
    selected: Boolean? = null,
    face: Boolean = false,
): Modifier {
    val chrome = LocalStudioChrome.current
    val rest = LocalSpReduceMotion.current
    val field = LocalLiquidField.current
    // Fast-path Material controls outside a LiquidToolbar with zero Animatable/coroutine allocation.
    if (!chrome.glass && field == null) return this
    val lift = rememberLiquidLift(interaction, enabled, rest)
    val focused = interaction.collectIsFocusedAsState()
    val highlight = if (selected == null) null else animateFloatAsState(
        if (selected) 1f else 0f,
        if (rest) SpMotion.snap() else SpMotion.easeOut(170),
        label = "liquidSelection",
    )
    val shown = rememberUpdatedState(enabled)
    val positioned = if (field != null) {
        val drop = LocalDropAmount.current
        val pane = remember(field, lift, highlight, drop) { LiquidPane(lift, highlight, drop) }
        DisposableEffect(field, pane) {
            field.panes.add(pane)
            onDispose { field.panes.remove(pane) }
        }
        onGloballyPositioned {
            // Do not use clipped bounds (e.g. while scrolling through a toolbar).
            val width = it.size.width.toFloat()
            val height = it.size.height.toFloat()
            val center = it.localToRoot(Offset(width * .5f, height * .5f))
            val p = center - Offset(width * .5f, height * .5f)
            val inset = (minOf(it.size.width, it.size.height) * .085f).coerceAtLeast(1f)
            pane.global.value = Pill(p.x + inset, p.y + inset, p.x + it.size.width - inset, p.y + it.size.height - inset)
        }
    } else this
    if (!chrome.glass) return positioned
    val opaque = chrome.opaque
    val palette = glassPalette()
    val rim = palette.ink
    return positioned.drawWithCache {
        val edge = Stroke(if (opaque) 1.dp.toPx() else .68.dp.toPx())
        val focusStroke = Stroke(2.dp.toPx())
        onDrawWithContent {
            val compress = LiquidFusionGeometry.fraction(lift.value)
            // For isolated buttons it is the surface that stretches, not the icon/text.
            val inset = if (field == null && face) 3.dp.toPx() else 5.dp.toPx()
            val w = (size.width - 2 * inset).coerceAtLeast(0f)
            val h = (size.height - 2 * inset).coerceAtLeast(0f)
            val grow = if (field == null && face && !rest) compress * 1.7.dp.toPx() else 0f
            val top = Offset(inset - grow, inset - grow * .67f)
            val dimensions = Size(w + grow * 2, h + grow * 1.34f)
            val radius = CornerRadius(dimensions.minDimension * .5f)
            if (field == null && face) {
                drawRoundRect(if (opaque) palette.solid else palette.base.copy(alpha = .86f), top, dimensions, radius)
                if (opaque) drawRoundRect(palette.outline, top, dimensions, radius, style = edge)
                else {
                    drawRoundRect(palette.sheen, top, dimensions, radius)
                    drawRoundRect(palette.edge, top, dimensions, radius, style = edge)
                }
                val selection = highlight?.value ?: 0f
                if (selection > .001f) {
                    drawRoundRect(palette.accent.copy(alpha = selection * .15f), top, dimensions, radius)
                }
            }
            if (compress > .001f && shown.value) {
                drawRoundRect(palette.ink.copy(alpha = compress * if (opaque) .12f else .105f), top, dimensions, radius)
            }
            drawContent()
            if (shown.value && focused.value) drawRoundRect(rim, top, dimensions, radius, style = focusStroke)
        }
    }
}


/**
 * A quick legitimate tap still gets a small elastic crest after release. A cancelled
 * gesture does not make a second pulse, and its identity can never release a later press.
 * None of these frames dispatch a click, update a recipe or survive a disposed pane.
 */
@Composable
private fun rememberLiquidLift(interaction: InteractionSource, enabled: Boolean, reduce: Boolean): State<Float> {
    val lift = remember(interaction) { Animatable(0f) }
    LaunchedEffect(interaction, enabled, reduce) {
        lift.snapTo(0f)
        if (!enabled) return@LaunchedEffect
        var contact: PressInteraction.Press? = null
        var motion: Job? = null
        interaction.interactions.collect { change ->
            when (change) {
                is PressInteraction.Press -> if (contact == null) {
                    contact = change
                    motion?.cancel()
                    motion = launch {
                        if (reduce) lift.snapTo(1f) else lift.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .79f, stiffness = 1050f))
                    }
                }
                is PressInteraction.Release -> if (contact === change.press) {
                    contact = null
                    motion?.cancel()
                    motion = launch {
                        if (reduce) lift.snapTo(0f)
                        else {
                            if (lift.value < .86f) lift.animateTo(.86f, SpMotion.easeOut(55))
                            lift.animateTo(0f, SpMotion.pressRelease(.002f))
                        }
                    }
                }
                is PressInteraction.Cancel -> if (contact === change.press) {
                    contact = null
                    motion?.cancel()
                    motion = launch {
                        if (reduce) lift.snapTo(0f) else lift.animateTo(0f, SpMotion.easeOut(90))
                    }
                }
                else -> Unit
            }
        }
    }
    return lift.asState()
}

/*
 * Silverphase Android port — ToolTickRuler and RulerParameterRow. GPLv3.
 * Ported from Silverphase v1.2.5 ToolTickRuler.swift / ToolRulerScale.swift /
 * RulerParameterRow.swift: moving ticks under a fixed orange pointer, 12dp tick spacing,
 * 40 intervals per range, no velocity projection on release, a trailing highlight on the
 * ticks the pointer just crossed, haptics per tick, double-tap restores the true default,
 * tap the number to type a value. Horizontal drags only; a vertical drag goes to the panel's
 * scroll (Compose's horizontal drag detector fails on vertical slop, like the iOS
 * gestureRecognizerShouldBegin direction check).
 */
package com.argentroom.app.silverphase

import com.argentroom.app.R
import com.argentroom.app.ui.PreciseNumberField
import com.argentroom.app.ui.selectedNumber
import com.argentroom.app.ui.unsignedZero
import com.argentroom.app.*
import com.argentroom.app.library.*
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The ruler itself. [value] is the committed value; while dragging the ruler shows its own
 * interaction value and reports it through [onPreview] (RulerParameterRow commits it live,
 * which is what the iOS row does when it has an interaction handler).
 */
@Composable
internal fun SpTickRuler(
    value: Double,
    lo: Double,
    hi: Double,
    anchor: Double,
    resolution: Double,
    step: Double?,
    enabled: Boolean,
    onPreview: (Double) -> Unit,
    onDragging: (Boolean) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val studioTouch = rememberSpHaptics()
    val density = LocalDensity.current
    val spacingPx = with(density) { SpRulerScale.SPACING_DP.dp.toPx() }
    val unitsPerTick = step ?: remember(lo, hi) { SpRulerScale.step(lo, hi) }
    val majorUnit = remember(unitsPerTick) { SpRulerScale.majorStep(unitsPerTick) }
    val mask = remember {
        Brush.horizontalGradient(
            0f to Color.Transparent, 0.18f to SpStyle.ink, 0.82f to SpStyle.ink, 1f to Color.Transparent,
        )
    }
    var interaction by remember { mutableStateOf<Double?>(null) }
    var overscroll by remember { mutableFloatStateOf(0f) }
    var highlightDir by remember { mutableFloatStateOf(0f) }
    val highlight = remember { Animatable(0f) }
    val settle = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // Observe the preference without restarting pointerInput (or ending a live edit).
    val quiet by rememberUpdatedState(LocalSpReduceMotion.current)
    androidx.compose.runtime.LaunchedEffect(quiet) {
        if (quiet) {
            overscroll = 0f
            settle.snapTo(0f)
            highlight.snapTo(0f)
        }
    }
    val currentValue by rememberUpdatedState(value)
    val currentPreview by rememberUpdatedState(onPreview)
    val currentDragging by rememberUpdatedState(onDragging)
    val currentReset by rememberUpdatedState(onReset)
    var dragStart by remember { mutableStateOf<Double?>(null) }
    var accumulated by remember { mutableFloatStateOf(0f) }
    var lastStep by remember { mutableStateOf<Int?>(null) }

    fun endInteraction() {
        val wasDragging = dragStart != null
        dragStart = null; interaction = null; overscroll = 0f; lastStep = null; accumulated = 0f
        if (wasDragging) currentDragging(false)
    }
    // A control that disappears mid-drag must end the continuous edit (iOS onDisappear).
    DisposableEffect(enabled, lo, hi, anchor, unitsPerTick, resolution, spacingPx) {
        onDispose { if (dragStart != null) endInteraction() }
    }

    val pressure = thumbPressure(dragStart != null)
    Canvas(
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .pointerInput(enabled, lo, hi, anchor, unitsPerTick, resolution, spacingPx) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragStart = currentValue
                        accumulated = 0f
                        lastStep = (currentValue / unitsPerTick).roundToInt()
                        currentDragging(true)
                        scope.launch { settle.snapTo(0f); highlight.snapTo(0f) }
                    },
                    onDragEnd = {
                        val last = interaction ?: currentValue
                        val target = SpRulerScale.quantized(last, lo, hi, resolution)
                        val from = last + overscroll - target
                        dragStart = null; interaction = null; overscroll = 0f; lastStep = null
                        // The final tick was normally delivered live. Finish the
                        // interaction, but do not send the same recipe change twice.
                        if (target != last) currentPreview(target)
                        currentDragging(false)
                        studioTouch.release()
                        // Precision release: no velocity projection, no overshoot (ToolTickRuler.swift:1-3).
                        if (!quiet) scope.launch {
                            settle.snapTo(from.toFloat())
                            settle.animateTo(0f, SpMotion.easeOut(140))
                            highlight.animateTo(0f, SpMotion.easeOut(180))
                        }
                    },
                    onDragCancel = { endInteraction(); scope.launch { highlight.snapTo(0f) } },
                ) { change, dx ->
                    change.consume()
                    val start = dragStart ?: return@detectHorizontalDragGestures
                    accumulated += dx
                    val proposed = start - accumulated / spacingPx * unitsPerTick
                    val clamped = SpRulerScale.quantized(proposed, lo, hi, resolution)
                    val prev = interaction ?: currentValue
                    if (!quiet && abs(clamped - prev) > 0.0001) {
                        highlightDir = if (clamped > prev) 1f else -1f
                        if (highlight.value < 1f) scope.launch { highlight.snapTo(1f) }
                    }
                    interaction = clamped
                    if (clamped != prev) currentPreview(clamped)
                    val excess = proposed - clamped
                    overscroll = if (quiet) 0f else (excess / (1 + abs(excess) / (unitsPerTick * 2)) * 0.2).toFloat()
                    val s = (clamped / unitsPerTick).roundToInt()
                    if (s != lastStep) {
                        val tick = kotlin.math.round(clamped / unitsPerTick) * unitsPerTick
                        val major = abs(clamped - anchor) < resolution / 2 ||
                            abs(tick / majorUnit - kotlin.math.round(tick / majorUnit)) < 1e-7
                        studioTouch.tick(major)
                        lastStep = s
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onDoubleTap = {
                    endInteraction()
                    currentReset()
                    studioTouch.release()
                })
            },
    ) {
        val shown = (interaction ?: value) + if (quiet) 0f else overscroll + settle.value
        val length = size.width
        val center = length / 2
        val half = (length / (2 * spacingPx) + 1) * unitsPerTick
        val baseAlpha = if (enabled) 1f else 0.35f
        val emphasis = if (quiet) 0f else highlight.value
        val direction = highlightDir
        SpRulerScale.forEachTick(shown - half, shown + half, lo, hi, unitsPerTick, anchor, majorUnit) { v, major ->
            val x = (center + (v - shown) / unitsPerTick * spacingPx).toFloat()
            val past = (center - x) * direction
            val prox = if (past >= 0) maxOf(0f, 1f - past / (spacingPx * 1.25f)) else 0f
            val hl = prox * prox * (3 - 2 * prox) * emphasis
            val baseH = (if (major) 20.dp else 12.dp).toPx()
            val baseW = (if (major) 1.8.dp else 1.2.dp).toPx()
            val h = baseH + (22.dp.toPx() - baseH) * hl
            val w = baseW + (3.dp.toPx() - baseW) * hl
            val tl = Offset(x - w / 2, size.height - h)
            val tickColor = SpStyle.primary.copy(alpha = (if (major) 0.6f else 0.3f) * (1 - hl) * baseAlpha)
            drawRoundRect(tickColor, tl, Size(w, h), CornerRadius(w / 2))
            if (hl > 0f) drawRoundRect(SpStyle.accent.copy(alpha = hl), tl, Size(w, h), CornerRadius(w / 2))
        }
        // Edge fade: 0 -> 18% -> 82% -> 100%, as the iOS LinearGradient mask.
        drawRect(mask, blendMode = BlendMode.DstIn)
        // This is a fixed index, not a travelling thumb. Keep the adjacent marks visible:
        // a single ink stroke over the scale; drag and accessibility bounds remain full size.
        val width = 2.dp.toPx()
        val bottom = size.height - width / 2
        val span = minOf(bottom, (26f + 2f * pressure.value.coerceIn(0f, 1f)).dp.toPx())
        drawLine(
            color = SpStyle.accent.copy(alpha = baseAlpha),
            start = Offset(center, bottom - span + width),
            end = Offset(center, bottom),
            strokeWidth = width, cap = StrokeCap.Round,
        )
    }
}

internal fun formatFixed(v: Double, digits: Int): String = String.format(java.util.Locale.US, "%.${digits}f", v).unsignedZero()

/** RulerParameterRow.swift: title + tappable number, then the 44dp ruler, 8dp after. */
@Composable
internal fun SpRulerRow(
    title: String,
    value: Double,
    lo: Double,
    hi: Double,
    defaultValue: Double,
    onValue: (Double) -> Unit,
    onReset: () -> Unit,
    onInteraction: (Boolean) -> Unit,
    fractionDigits: Int = 2,
    entryLo: Double = lo,
    entryHi: Double = hi,
    step: Double? = null,
    enabled: Boolean = true,
    @androidx.annotation.StringRes help: Int? = null,
    controlId: String? = null,
    dragStep: Double? = null,
    continuous: Boolean = false,
    primaryReadout: Boolean = false,
) {
    var helpOpen by androidx.compose.runtime.saveable.rememberSaveable(title) { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Double?>(null) }
    var entering by remember(enabled, title) { mutableStateOf(false) }
    val displayResolution = 10.0.pow(-fractionDigits)
    val resolution = if (continuous) 0.0 else displayResolution
    val shown = preview ?: value
    val entryLabel = stringResource(R.string.sp_enter_value, title)
    val resetLabel = stringResource(R.string.widget_value_pill_reset_default, title)
    // One formatting pass for the sighted and spoken value, not one per animation frame.
    val display = remember(shown, fractionDigits) { formatFixed(shown, fractionDigits) }
    // Draw a short mark on changed settings. It opens out during a drag or
    // numeric edit, then contracts on release and clears on a reset. Only
    // the focus state animates: the readout and the underlying value never lag.
    val reduce = LocalSpReduceMotion.current
    val markTarget = SpControlFeedback.mark(shown, defaultValue, displayResolution, preview != null || entering, enabled)
    val mark = animateFloatAsState(
        markTarget, if (reduce) SpMotion.snap() else SpMotion.easeOut(160), label = "rulerEditMark",
    )
    // The ruler's range always contains the default (ProcessControls.number).
    val rLo = minOf(lo, defaultValue); val rHi = maxOf(hi, defaultValue)
    Column(
        Modifier.fillMaxWidth().padding(bottom = 4.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
    ) {
        // Use separate 48dp Android targets. Expanded hit slop on two 44dp siblings overlaps.
        Row(Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize), verticalAlignment = Alignment.CenterVertically) {
            SpHelpLabel(title, help, helpOpen, { helpOpen = !helpOpen }, Modifier.weight(1f))
            Box(
                Modifier.widthIn(min = SpDesign.hitSize).heightIn(min = SpDesign.hitSize)
                    .spControlId(controlId?.let { it + "_value" })
                    .drawBehind {
                        val fraction = SpControlFeedback.fraction(markTarget, mark.value, reduce)
                        if (fraction > 0f) {
                            val w = size.width * fraction
                            val h = 2.dp.toPx()
                            val x = if (layoutDirection == LayoutDirection.Rtl) 0f else size.width - w
                            drawRoundRect(
                                SpStyle.accent, Offset(x, size.height - 6.dp.toPx()),
                                Size(w, h), CornerRadius(h / 2f),
                            )
                        }
                    }
                    .spPressable(enabled = enabled, pressedScale = 0.96f) {
                        onInteraction(false)
                        entering = true
                    }
                    .semantics { contentDescription = entryLabel },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    display, style = if (primaryReadout) SpDesign.primaryExposureValue else SpDesign.numericValue, textAlign = TextAlign.End,
                    color = if (markTarget > 0f) SpStyle.accent else SpStyle.primary,
                )
            }
        }
        SpTickRuler(
            value = value, lo = rLo, hi = rHi, anchor = defaultValue, resolution = resolution, step = dragStep ?: step,
            enabled = enabled,
            onPreview = { preview = it; onValue(it) },
            onDragging = { dragging -> if (!dragging) preview = null; onInteraction(dragging) },
            onReset = { preview = null; onReset() },
            // The whole strip takes the horizontal drag: no need to hit a tick.
            modifier = Modifier.fillMaxWidth().height(SpDesign.hitSize).spControlId(controlId)
                .semantics {
                    contentDescription = title
                    stateDescription = display
                    // Discrete rulers follow their marks; continuous ranges keep TalkBack's analog semantics.
                    val tick = step ?: SpRulerScale.step(rLo, rHi)
                    val steps = if (continuous) 0 else (((rHi - rLo) / tick).roundToInt() - 1).coerceIn(0, 1000)
                    progressBarRangeInfo = ProgressBarRangeInfo(shown.toFloat(), rLo.toFloat()..rHi.toFloat(), steps)
                    if (enabled) {
                        if (shown != defaultValue) {
                            customActions = listOf(CustomAccessibilityAction(resetLabel) {
                                preview = null
                                onReset()
                                true
                            })
                        }
                        setProgress { target ->
                            if (!target.isFinite()) return@setProgress false
                            onInteraction(true)
                            onValue(SpRulerScale.quantized(target.toDouble(), rLo, rHi, resolution))
                            onInteraction(false)
                            true
                        }
                    } else disabled()
                },
        )
        SpRulerHelp(helpOpen, help)
    }
    if (entering) {
        var entry by rememberSaveable(title, stateSaver = TextFieldValue.Saver) {
            // Don't silently round a continuous value just by opening and accepting the field.
            mutableStateOf(selectedNumber(if (continuous) value.toFloat().toString().toBigDecimal().toPlainString() else display))
        }
        val typed = SpRulerScale.parseEntry(entry.text, entryLo, entryHi)
        val commit: () -> Unit = {
            if (typed != null && entering) {
                entering = false
                onInteraction(false)
                onValue(typed)
            }
        }
        AlertDialog(
            onDismissRequest = { entering = false },
            title = { Text(entryLabel) },
            text = {
                Column {
                    PreciseNumberField(
                        entry, { entry = it }, negative = entryLo < 0.0,
                        invalid = typed == null && entry.text.isNotBlank(), onDone = commit,
                    )
                    Text(
                        stringResource(R.string.sp_range, trimNumber(entryLo), trimNumber(entryHi)), style = SpDesign.help,
                        color = if (typed == null) androidx.compose.material3.MaterialTheme.colorScheme.error else SpStyle.secondaryText,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = typed != null, onClick = commit) { Text(stringResource(R.string.sp_ok)) }
            },
            dismissButton = { TextButton({ entering = false }) { Text(stringResource(R.string.sp_cancel)) } },
        )
    }
}

internal fun trimNumber(v: Double): String =
    if (v == kotlin.math.floor(v) && abs(v) < 1e9) v.toLong().toString() else v.toString()


@Composable
private fun SpRulerHelp(open: Boolean, @androidx.annotation.StringRes help: Int?) {
    if (help == null) return
    androidx.compose.animation.AnimatedVisibility(
        open,
        enter = SpMotion.revealPanel(LocalSpReduceMotion.current),
        exit = SpMotion.hidePanel(LocalSpReduceMotion.current),
    ) {
        Text(stringResource(help), style = SpDesign.help, color = SpStyle.secondaryText, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    }
}

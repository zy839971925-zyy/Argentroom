// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.look

import com.argentroom.app.silverphase.rememberSpHaptics
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStaging
import com.argentroom.app.silverphase.rememberSpArrival
import com.argentroom.app.silverphase.spSeenBy
import java.text.NumberFormat
import kotlin.math.pow

/** Closest tabulated entry, not an interpolation across an unmeasured band. */
internal fun nearestCurvePoint(x: List<Float>, value: Float): Int {
    require(x.isNotEmpty() && value.isFinite())
    val at = x.binarySearch(value)
    if (at >= 0) return at
    val hi = -at - 1
    if (hi == 0) return 0
    if (hi == x.size) return x.lastIndex
    return if (value - x[hi-1] <= x[hi] - value) hi - 1 else hi
}

/** A signed *local* finite difference, not the stock's overall gamma. */
internal fun characteristicSlope(x: List<Float>, y: List<Float>, at: Int): Float? {
    if (at !in x.indices || x.size != y.size || x.size < 2 || !y[at].isFinite()) return null
    val a = (at - 1).coerceAtLeast(0)
    val b = (at + 1).coerceAtMost(x.lastIndex)
    val step = x[b] - x[a]
    if (!step.isFinite() || step <= 0f) return null
    return ((y[b] - y[a]) / step).takeIf { it.isFinite() }
}

/** Monochromatic transmission through the *unexposed negative base* only. */
internal fun baseThroughput(density: Float): Double? =
    density.takeIf { it.isFinite() && it >= 0f }?.let { 10.0.pow(-it.toDouble()) }

internal enum class PlotKind { SENSITIVITY, CHARACTERISTIC, SPECTRAL_DENSITY, BASE }

/**
 * Chart and value table share one selection; all three wavelength plots use
 * the very same cursor. The plot geometry is cached and selectors snap
 * directly to the data: a label can never overtake an animated marker.
 */
@Composable
internal fun CurvePlot(
    x: List<Float>,
    layers: List<List<Float>>,
    colours: List<Color>,
    labels: List<String>,
    xTitle: String,
    yTitle: String,
    description: String,
    cursor: MutableIntState,
    kind: PlotKind,
    inferredViolet: Boolean = false,
) {
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val rule = MaterialTheme.colorScheme.outlineVariant
    val readout = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.surface
    val studioTouch = rememberSpHaptics()
    val selected = cursor.intValue.coerceIn(x.indices)
    val wavelength = kind != PlotKind.CHARACTERISTIC
    val anchors = remember(inferredViolet) {
        if (inferredViolet) listOf(405, 410, 415, 420) else listOf(455, 525, 665)
    }
    val locale = LocalConfiguration.current.locales[0]
    val numeric = remember(locale) {
        NumberFormat.getNumberInstance(locale).apply {
            isGroupingUsed = false
            maximumFractionDigits = 3
        }
    }
    val percent = remember(locale) {
        NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 1 }
    }
    val fine = remember(locale) {
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 6 }
    }
    // Preserve the sign of weak dye tails; a nonzero value must not appear as zero.
    fun display(v: Float?) = when {
        v == null || !v.isFinite() -> "—"
        v == 0f -> numeric.format(0)
        kotlin.math.abs(v) < .000001f -> String.format(locale, "%.2e", v)
        kotlin.math.abs(v) < .01f -> fine.format(v.toDouble())
        else -> numeric.format(v.toDouble())
    }
    val lowest = x.first()
    val highest = x.last()
    val range = highest - lowest
    val mono = layers.size > 1 && layers.drop(1).all { it == layers.first() }
    val series = if (mono) listOf(layers.first()) else layers
    val names = if (mono) listOf(stringResource(R.string.curve_common)) else labels
    val inks = if (mono) listOf(readout) else colours
    val bounds = remember(series) {
        val ys = series.asSequence().flatten().filter { it.isFinite() }.toList()
        val bottom = ys.minOrNull() ?: 0f
        val top = ys.maxOrNull() ?: 1f
        val margin = maxOf(.02f, (top - bottom) * .05f)
        (bottom - margin)..(top + margin)
    }
    // At large text sizes don't make the base density compete with the
    // percent value or split a slope from its numeric reading.
    val stackReadings = LocalDensity.current.fontScale > 1.2f
    val slopePrefix = if (stackReadings) "\nΔD/Δlog E  " else "  ·  ΔD/Δlog E "
    val unit = if (wavelength) " nm" else ""
    val selectedLabel = display(x[selected]) + unit
    val readings = series.map { row ->
        val value = row[selected]
        val suffix = when (kind) {
            PlotKind.BASE -> baseThroughput(value)?.let { "  ·  " + percent.format(it) }.orEmpty()
            PlotKind.CHARACTERISTIC -> characteristicSlope(x, row, selected)?.let { slopePrefix + display(it) }.orEmpty()
            else -> ""
        }
        display(value) + suffix
    }
    val announce = selectedLabel + ", " + names.indices.joinToString(", ") { names[it] + " " + readings[it] }
    fun choose(index: Int): Boolean {
        if (index !in x.indices || index == cursor.intValue) return false
        cursor.intValue = index
        if (wavelength && anchors.any { x[index] == it.toFloat() }) studioTouch.tick(major = true)
        return true
    }

    var dragging by remember(kind) { mutableStateOf(false) }
    val reduce = LocalSpReduceMotion.current
    val radius = animateFloatAsState(
        if (dragging) 5f else 3.5f,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(115), label = "curvePointRadius",
    )
    val tag = "curve." + kind.name.lowercase()
    // The line is plotted from left to right the first time the chart is seen. Cursor, markers
    // and readings are exact from the first frame and never wait for it.
    val plotted = rememberSpArrival(spec = SpMotion.easeInOut(SpStaging.DRAW_IN_MS))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(xTitle, style = MaterialTheme.typography.labelMedium, color = axis)
            Text(
                selectedLabel, style = MaterialTheme.typography.titleSmall, color = readout,
                modifier = Modifier.testTag("$tag.x"),
            )
        }
        // Mirror the chart furniture. Canvas and pointer positions are
        // physical coordinates, so keep the numeric ticks attached to them.
        LocalLayoutDirection.current.let { direction ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val height = 174.dp
                Column(Modifier.height(height), verticalArrangement = Arrangement.SpaceBetween) {
                    Text(display(bounds.endInclusive), style = MaterialTheme.typography.labelSmall, color = axis)
                    Text(display(bounds.start), style = MaterialTheme.typography.labelSmall, color = axis)
                }
                Column(Modifier.weight(1f)) {
                    Box(
                        Modifier.fillMaxWidth().height(height).testTag(tag).spSeenBy(plotted)
                            .semantics {
                                contentDescription = description
                                stateDescription = announce
                                progressBarRangeInfo = ProgressBarRangeInfo(x[selected], lowest..highest, x.size - 2)
                                setProgress { v -> v.isFinite() && choose(nearestCurvePoint(x, v)) }
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) false
                                else when (event.key) {
                                    Key.DirectionLeft -> choose(cursor.intValue - 1)
                                    Key.DirectionRight -> choose(cursor.intValue + 1)
                                    else -> false
                                }
                            }.focusable()
                            .pointerInput(x, cursor, studioTouch) {
                                detectTapGestures { p ->
                                    if (size.width > 0) choose(nearestCurvePoint(x, lowest + p.x / size.width * range))
                                }
                            }
                            .pointerInput(x, cursor, studioTouch) {
                                fun seek(p: Offset) {
                                    if (size.width > 0) choose(nearestCurvePoint(x, lowest + p.x / size.width * range))
                                }
                                try {
                                    detectHorizontalDragGestures(
                                        onDragStart = { dragging = true; seek(it) },
                                        onDragEnd = { dragging = false },
                                        onDragCancel = { dragging = false },
                                    ) { change, _ -> seek(change.position) }
                                } finally {
                                    dragging = false
                                }
                            }
                            .drawWithCache {
                                val heightRange = bounds.endInclusive - bounds.start
                                fun px(i: Int) = size.width * ((x[i] - lowest) / range)
                                fun py(v: Float) = size.height * ((bounds.endInclusive - v) / heightRange)
                                val paths = series.map { row ->
                                    var connected = false
                                    Path().apply {
                                        row.forEachIndexed { i, y ->
                                            if (!y.isFinite()) connected = false
                                            else {
                                                if (connected) lineTo(px(i), py(y)) else moveTo(px(i), py(y))
                                                connected = true
                                            }
                                        }
                                    }
                                }
                                val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round)
                                val hair = 1.dp.toPx()
                                val inferredRange = if (inferredViolet) {
                                    val first = x.indexOf(405f)
                                    val last = x.indexOf(420f)
                                    if (first >= 1 && last >= first && last < x.lastIndex) {
                                        (px(first) + px(first - 1)) / 2 to (px(last) + px(last + 1)) / 2
                                    } else null
                                } else null
                                onDrawBehind {
                                    val at = cursor.intValue.coerceIn(x.indices)
                                    val line = px(at)
                                    clipRect {
                                        if (inferredRange != null) {
                                            val (start, end) = inferredRange
                                            drawRect(
                                                readout.copy(alpha = .16f), Offset(start, 0f),
                                                androidx.compose.ui.geometry.Size(end - start, size.height),
                                            )
                                        }
                                        for (k in 0..4) {
                                            val y = size.height * k / 4
                                            drawLine(rule.copy(alpha = .5f), Offset(0f,y), Offset(size.width,y), hair)
                                        }
                                        if (wavelength) {
                                            for (v in anchors) {
                                                val xx = px(nearestCurvePoint(x, v.toFloat()))
                                                drawLine(rule.copy(alpha = .38f), Offset(xx,0f), Offset(xx,size.height), hair)
                                            }
                                        }
                                        drawRect(
                                            readout.copy(alpha = .08f),
                                            Offset(line - 5*hair, 0f), Size(10*hair, size.height),
                                        )
                                        clipRect(right = size.width * plotted.progress.value) {
                                            paths.forEachIndexed { i, path -> drawPath(path, inks[i], style = stroke) }
                                        }
                                        drawLine(readout, Offset(line,0f), Offset(line,size.height), hair)
                                    }
                                    series.forEachIndexed { i, row ->
                                        val v = row[at]
                                        if (v.isFinite()) {
                                            val marker = Offset(line, py(v))
                                            drawCircle(background, (radius.value + 1.5f)*hair, marker)
                                            drawCircle(inks[i], radius.value*hair, marker)
                                        }
                                    }
                                }
                            },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val rtl = direction == LayoutDirection.Rtl
                        Text(display(if (rtl) highest else lowest), style = MaterialTheme.typography.labelSmall, color = axis)
                        Text(display(if (rtl) lowest else highest), style = MaterialTheme.typography.labelSmall, color = axis)
                    }
                }
            }
        }
        if (kind == PlotKind.SENSITIVITY || inferredViolet) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (nm in anchors) FilterChip(
                    selected = x[selected] == nm.toFloat(),
                    onClick = { choose(nearestCurvePoint(x, nm.toFloat())) },
                    label = { Text("$nm nm", style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("$tag.band.$nm"),
                )
            }
        }
        Text(yTitle, style = MaterialTheme.typography.labelMedium, color = axis)
        for (i in readings.indices) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).drawWithCache { onDrawBehind { drawCircle(inks[i]) } })
                FlowRow(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.weight(1f)) {
                    Text(names[i], style = MaterialTheme.typography.bodySmall, color = axis)
                    Text(readings[i], style = MaterialTheme.typography.labelLarge,
                        modifier = (if (stackReadings) Modifier.fillMaxWidth() else Modifier).testTag("$tag.value.$i"))
                }
            }
        }
    }
}

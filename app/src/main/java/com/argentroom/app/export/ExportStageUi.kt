/* Argentroom for Android — presentation of reported export stages with Codex-style glyph shimmer. GPLv3. */
package com.argentroom.app.export

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.ui.SpektraBrand
import java.text.BreakIterator
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.tan

/** Cycle duration (ms) for one luminous sweep across the export caption. */
internal const val CODEX_SHIMMER_CYCLE_MS = 1750L

/** Pure shimmer phase helper (0..1 monotonic wrap) for deterministic tests. */
internal fun codexShimmerPhase(elapsedNanos: Long, cycleMs: Long = CODEX_SHIMMER_CYCLE_MS): Float {
    if (elapsedNanos <= 0L || cycleMs <= 0L) return 0f
    val periodNanos = cycleMs * 1_000_000L
    val mod = elapsedNanos % periodNanos
    return (mod.toDouble() / periodNanos.toDouble()).toFloat().coerceIn(0f, 1f)
}

/** Called in local status slots only. A finished/new job must not dress the old one. */
@Composable
@StringRes
internal fun exportStageLabel(
    runId: Long?,
    stages: StateFlow<ActiveExportStage?> = ExportWorkRuntime.activeStage,
): Int {
    if (runId == null) return R.string.export_stage_unknown
    val stage = activeExportStageFor(runId, stages.collectAsStateWithLifecycle().value)
    return stage?.label(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ?: R.string.export_stage_unknown
}

// Full-width CJK and fixed Latin advances prevent the type carriage from drifting.
internal val ProofFace = FontFamily(Font(R.font.argent_proof, weight = FontWeight.Bold))

private fun characterEnds(value: String): List<Int> {
    val iterator = BreakIterator.getCharacterInstance().apply { setText(value) }
    return buildList {
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            add(end)
            end = iterator.next()
        }
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color = androidx.compose.ui.graphics.lerp(a, b, t)

/**
 * Reusable Codex-style angled glyph shimmer synced to a caller's active lifecycle.
 * Renders the wrapped text at full alpha into an offscreen mask and composites a
 * smooth 7-stop Gaussian highlight band with [BlendMode.SrcIn]. Zero per-frame list
 * allocations; respects RTL and stops cleanly when [active] becomes false.
 */
@Composable
internal fun Modifier.codexTextShimmer(
    active: Boolean,
    lightInk: Boolean,
    runKey: Any? = Unit,
    cycleMs: Long = CODEX_SHIMMER_CYCLE_MS,
): Modifier {
    val reduce = LocalSpReduceMotion.current
    val running = active && !reduce
    if (!running) return this
    val phase = key(runKey) {
        rememberInfiniteTransition(label = "codexShimmer").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = cycleMs.toInt().coerceAtLeast(1), easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "codexShimmerPhase",
        )
    }
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val base = if (lightInk) SpektraBrand.proofBaseDark else SpektraBrand.proofBaseLight
            val shoulder = if (lightInk) SpektraBrand.proofShoulderDark else SpektraBrand.proofShoulderLight
            val peak = if (lightInk) SpektraBrand.proofPeakDark else SpektraBrand.proofPeakLight
            val softShoulder = lerpColor(base, shoulder, 0.45f)
            val brightShoulder = lerpColor(shoulder, peak, 0.62f)
            val colorStops = listOf(base, softShoulder, shoulder, brightShoulder, peak, brightShoulder, shoulder, softShoulder, base)
            val halfSpan = (size.width * 0.34f).coerceIn(28.dp.toPx(), 108.dp.toPx())
            val slant = size.height * tan(Math.toRadians(18.0)).toFloat()
            val rtl = layoutDirection == LayoutDirection.Rtl
            val stops = Array(colorStops.size) { 0f to colorStops[it] }
            stops[0] = 0f to colorStops[0]
            stops[1] = 0.14f to colorStops[1]
            stops[2] = 0.28f to colorStops[2]
            stops[3] = 0.41f to colorStops[3]
            stops[4] = 0.50f to colorStops[4]
            stops[5] = 0.59f to colorStops[5]
            stops[6] = 0.72f to colorStops[6]
            stops[7] = 0.86f to colorStops[7]
            stops[8] = 1f to colorStops[8]
            onDrawWithContent {
                drawContent()
                val t = if (rtl) 1f - phase.value else phase.value
                val travelStart = -halfSpan - slant
                val travelEnd = size.width + halfSpan + slant
                val centerX = travelStart + (travelEnd - travelStart) * t
                drawRect(
                    brush = Brush.linearGradient(
                        colorStops = stops,
                        start = Offset(centerX - halfSpan, size.height),
                        end = Offset(centerX + halfSpan, 0f),
                    ),
                    blendMode = BlendMode.SrcIn,
                )
            }
        }
}

private fun exportProofStyle(style: TextStyle) = style.copy(
    fontFamily = ProofFace,
    fontWeight = FontWeight.Bold,
    letterSpacing = .046.em,
    fontFeatureSettings = "kern 0, liga 0",
)

/** Reserve real localized caption height once for the full-screen proof.
 * This does not add any hidden text/semantics or advance actual progress. */
@Composable
internal fun StableExportStageSignal(runId: Long, color: Color, style: TextStyle) {
    val labels = ExportStage.entries.map { stringResource(it.label) } + listOf(
        stringResource(R.string.export_stage_unknown),
        stringResource(R.string.export_stage_publish_legacy),
        stringResource(R.string.export_stage_cancelling),
    )
    val type = exportProofStyle(style).copy(textAlign = TextAlign.Center)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth.coerceAtLeast(1)
        val height = remember(labels, type, measurer, density, direction, width) {
            with(density) {
                labels.maxOf { caption ->
                    measurer.measure(caption, style = type,
                        constraints = Constraints(maxWidth = width)).size.height
                }.toDp() + 8.dp // Same vertical inset as ExportStageSignal.
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = height), contentAlignment = Alignment.Center) {
            ExportStageSignal(runId, color, style, textAlign = TextAlign.Center)
        }
    }
}

/**
 * Only the real job and stage reset the typewriter carriage. The Codex shimmer light
 * runs continuously across the entire export lifecycle and never resets when the stage
 * text updates or the progress meter ticks.
 */
@Composable
internal fun ExportStageSignal(
    runId: Long?,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
    stages: StateFlow<ActiveExportStage?> = ExportWorkRuntime.activeStage,
) {
    val label = exportStageLabel(runId, stages)
    val current = stringResource(label)
    val type = exportProofStyle(style)
    val base = modifier.spControlId("ar_export_real_stage").clearAndSetSemantics {
        text = AnnotatedString(current)
        liveRegion = LiveRegionMode.Polite
    }.padding(vertical = 4.dp)

    val shimmerActive = current.isNotEmpty() && !LocalSpReduceMotion.current &&
        runId != null && label != R.string.export_stage_cancelling
    if (!shimmerActive) {
        Text(current, base, color, style = type, textAlign = textAlign)
        return
    }

    val ends = remember(current) { characterEnds(current) }
    val count = ends.size
    val typeIn = label == R.string.export_stage_simulate || label == R.string.export_stage_decode ||
        label == R.string.export_stage_encode || label == R.string.export_stage_source
    val carriage = remember(runId, current) { Animatable(if (typeIn) 0f else 1f) }
    LaunchedEffect(carriage) {
        if (typeIn) carriage.animateTo(
            1f, tween((count * 84).coerceIn(220, 900), easing = LinearEasing),
        )
    }

    // Key shimmer clock solely on runId so stage transitions keep the light sweep continuous.
    val phase = key(runId) {
        rememberInfiniteTransition(label = "exportStageShimmer").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = CODEX_SHIMMER_CYCLE_MS.toInt(), easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "exportStageShimmerPhase",
        )
    }

    val layout = remember(current) { mutableStateOf<TextLayoutResult?>(null) }
    val lightInk = color.luminance() > .45f
    // Render glyphs at full alpha so SrcIn yields a crisp, luminous antialiased highlight mask.
    val maskColor = color.copy(alpha = 1f)
    Text(
        text = current,
        color = maskColor,
        style = type,
        textAlign = textAlign,
        onTextLayout = { layout.value = it },
        modifier = base
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val result = layout.value
                var lastEnd = -1
                var mask = Path()
                val baseInk = if (lightInk) SpektraBrand.proofBaseDark else SpektraBrand.proofBaseLight
                val shoulder = if (lightInk) SpektraBrand.proofShoulderDark else SpektraBrand.proofShoulderLight
                val peak = if (lightInk) SpektraBrand.proofPeakDark else SpektraBrand.proofPeakLight
                val softShoulder = lerpColor(baseInk, shoulder, 0.45f)
                val brightShoulder = lerpColor(shoulder, peak, 0.62f)
                val stops = arrayOf(
                    0f to baseInk,
                    0.14f to softShoulder,
                    0.28f to shoulder,
                    0.41f to brightShoulder,
                    0.50f to peak,
                    0.59f to brightShoulder,
                    0.72f to shoulder,
                    0.86f to softShoulder,
                    1f to baseInk,
                )
                val halfSpan = (size.width * 0.34f).coerceIn(28.dp.toPx(), 108.dp.toPx())
                val slant = size.height * tan(Math.toRadians(18.0)).toFloat()
                val rtl = layoutDirection == LayoutDirection.Rtl
                val caretWidth = 1.4.dp.toPx()
                onDrawWithContent {
                    val time = carriage.value
                    val index = ((time * count).toInt() + 1).coerceAtMost(count)
                    val end = ends.getOrNull(index - 1) ?: current.length
                    if (time < 1f && result != null) {
                        if (lastEnd != end) {
                            mask = result.getPathForRange(0, end)
                            lastEnd = end
                        }
                        clipPath(mask) { this@onDrawWithContent.drawContent() }
                        val caret = result.getCursorRect(end)
                        val x = caret.left.coerceIn(1f, (size.width - 1f).coerceAtLeast(1f))
                        drawLine(
                            peak,
                            Offset(x, caret.top + caret.height * .16f),
                            Offset(x, caret.bottom - caret.height * .12f),
                            caretWidth,
                            alpha = ((1f - time) * 8f).coerceIn(0f, 1f),
                        )
                    } else drawContent()

                    val t = if (rtl) 1f - phase.value else phase.value
                    val travelStart = -halfSpan - slant
                    val travelEnd = size.width + halfSpan + slant
                    val centerX = travelStart + (travelEnd - travelStart) * t
                    drawRect(
                        brush = Brush.linearGradient(
                            colorStops = stops,
                            start = Offset(centerX - halfSpan, size.height),
                            end = Offset(centerX + halfSpan, 0f),
                        ),
                        blendMode = BlendMode.SrcIn,
                    )
                }
            },
    )
}

/* Argentroom for Android — presentation of reported export stages. GPLv3. */
package com.argentroom.app.export

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.argentroom.app.ui.SpektraBrand
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.spControlId
import java.text.BreakIterator
import kotlinx.coroutines.flow.StateFlow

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

/** Only the real job and stage reset the carriage. The light keeps travelling
 * across unchanged text and never restarts when the progress meter ticks. */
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
    val type = style.copy(
        fontFamily = ProofFace, fontWeight = FontWeight.Bold,
        letterSpacing = .046.em, fontFeatureSettings = "kern 0, liga 0",
    )
    val base = modifier.spControlId("ar_export_real_stage").clearAndSetSemantics {
        text = AnnotatedString(current)
        liveRegion = LiveRegionMode.Polite
    }.padding(vertical = 4.dp)
    if (current.isEmpty() || LocalSpReduceMotion.current || runId == null ||
        label == R.string.export_stage_cancelling
    ) {
        Text(current, base, color, style = type, textAlign = textAlign)
        return
    }

    val ends = remember(current) { characterEnds(current) }
    val count = ends.size
    // A short stage must never delay the next message. Fast finalization
    // and the initial indeterminate state are immediately readable.
    val typeIn = label == R.string.export_stage_simulate || label == R.string.export_stage_decode ||
        label == R.string.export_stage_encode || label == R.string.export_stage_source
    val carriage = remember(runId, current) { Animatable(if (typeIn) 0f else 1f) }
    LaunchedEffect(carriage) {
        if (typeIn) carriage.animateTo(
            1f, tween((count * 92).coerceIn(240, 980), easing = LinearEasing),
        )
    }
    val phase = rememberInfiniteTransition(label = "proofLight").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2980, easing = LinearEasing)),
        label = "inkSweep",
    )
    val layout = remember(current) { mutableStateOf<TextLayoutResult?>(null) }
    val lightInk = color.luminance() > .45f
    val beam = if (lightInk) SpektraBrand.proofLight else SpektraBrand.proofShadow
    val baseInk = color.copy(alpha = color.alpha * if (lightInk) .77f else .94f)
    Text(
        text = current, color = baseInk, style = type, textAlign = textAlign,
        onTextLayout = { layout.value = it },
        modifier = base
            // SrcAtop is confined to the glyphs, including during the first
            // few key strikes. No translucent rectangle behind the caption.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val result = layout.value
                var lastEnd = -1
                var mask = Path()
                val radius = (size.width * .31f).coerceIn(22.dp.toPx(), 86.dp.toPx())
                val rtl = layoutDirection == LayoutDirection.Rtl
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
                            beam, Offset(x, caret.top + caret.height * .16f),
                            Offset(x, caret.bottom - caret.height * .12f), 1.25.dp.toPx(),
                            alpha = ((1f - time) * 8f).coerceIn(0f, 1f),
                        )
                    } else drawContent()
                    val t = if (rtl) 1f - phase.value else phase.value
                    val x = (size.width + 2 * radius) * t - radius
                    val clear = beam.copy(alpha = 0f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to clear, .26f to beam.copy(alpha = .3f), .5f to beam,
                            .74f to beam.copy(alpha = .3f), 1f to clear,
                            startX = x - radius, endX = x + radius,
                        ),
                        blendMode = BlendMode.SrcAtop,
                    )
                }
            },
    )
}

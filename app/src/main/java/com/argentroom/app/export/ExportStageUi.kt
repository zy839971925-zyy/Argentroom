/* Argentroom for Android — presentation of reported export stages. GPLv3. */
package com.argentroom.app.export

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.spControlId
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.R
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

/**
 * The rolling label is keyed to real stage events, not percentages or time.
 * An outgoing line is present only for the visual transition; TalkBack always
 * receives exactly the current text. Light travels once across confirmed stages.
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
    val reduced = LocalSpReduceMotion.current
    val pulse = label != R.string.export_stage_unknown && label != R.string.export_stage_cancelling
    val base = modifier.spControlId("ar_export_real_stage").clearAndSetSemantics {
        text = AnnotatedString(current)
        liveRegion = LiveRegionMode.Polite
    }

    if (reduced) {
        Text(current, base.padding(vertical = 4.dp), color, style = style, textAlign = textAlign)
        return
    }

    val sweep = remember(runId) { Animatable(1f) }
    LaunchedEffect(runId, label, pulse) {
        sweep.snapTo(if (pulse) 0f else 1f)
        if (pulse) sweep.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    // Draw state is read in the drawing phase: the light pass doesn't run text
    // layout, move a percentage, allocate a bitmap or trigger a render.
    val flash = Modifier.drawBehind {
        val t = sweep.value
        if (t > 0f && t < 1f) {
            val span = size.width * 0.35f
            val x = (size.width + span * 2f) * t - span
            val center = if (layoutDirection == LayoutDirection.Ltr) x else size.width - x
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, color.copy(alpha = .16f), Color.Transparent),
                    startX = center - span,
                    endX = center + span,
                ),
                cornerRadius = CornerRadius(6.dp.toPx()),
            )
        }
    }
    key(runId) {
        AnimatedContent(
            targetState = label,
            modifier = base.clipToBounds().then(flash),
            contentAlignment = if (textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart,
            transitionSpec = {
                if (targetState == R.string.export_stage_unknown || targetState == R.string.export_stage_cancelling) {
                    (EnterTransition.None togetherWith ExitTransition.None).using(null)
                } else {
                    (slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 2 } + fadeIn(tween(190)))
                        .togetherWith(slideOutVertically(tween(165)) { -it / 2 } + fadeOut(tween(130)))
                        .using(null)
                }
            },
            label = "exportStageRoll",
        ) { shown ->
            Text(
                stringResource(shown),
                Modifier.padding(vertical = 4.dp),
                color = color,
                textAlign = textAlign,
                style = style,
            )
        }
    }
}

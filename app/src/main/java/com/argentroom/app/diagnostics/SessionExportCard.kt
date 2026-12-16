/* Argentroom · inspect a single export without a second read of the photo. GPLv3. */
package com.argentroom.app.diagnostics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.R
import com.argentroom.app.export.EditorExportTrace.Route
import com.argentroom.app.export.ExportReading
import com.argentroom.app.export.ExportReading.Part
import com.argentroom.app.export.ExportRouteProof
import com.argentroom.app.export.ObservedRoutes
import com.argentroom.app.export.sessionExportTiming
import com.argentroom.app.silverphase.LocalSpReduceMotion
import java.text.NumberFormat
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun SessionExportCard(readings: StateFlow<ExportReading?> = sessionExportTiming.value) {
    val current by readings.collectAsStateWithLifecycle()
    val reading = current ?: return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.diag_photo_heading),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            if (reading is ExportReading.Saved) {
                SavedReading(reading)
            } else {
                val message = when (reading) {
                    ExportReading.Running -> R.string.diag_photo_running
                    ExportReading.Cancelled -> R.string.diag_photo_cancelled
                    ExportReading.Unconfirmed -> R.string.diag_photo_unconfirmed
                    ExportReading.SavedWithoutTiming -> R.string.diag_photo_untimed
                    else -> R.string.diag_photo_failed
                }
                Text(
                    stringResource(message),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

@Composable
private fun SavedReading(reading: ExportReading.Saved) {
    val route = when (reading.route) {
        Route.ENCODED_CACHE -> R.string.diag_photo_file
        Route.PAYLOAD_CACHE -> R.string.diag_photo_reuse
        Route.SCENE_LINEAR -> R.string.diag_photo_scene
        Route.RENDER -> R.string.diag_photo_new
        Route.PENDING -> return // an unfinished route cannot produce a timed reading
    }
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(R.string.diag_photo_title), style = MaterialTheme.typography.bodyMedium)
        Text(
            seconds(reading.toSaveMs),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Text(
        stringResource(reading.format.labelRes) + " · " + stringResource(route),
        style = MaterialTheme.typography.bodyMedium,
    )
    reading.output?.let { Line(stringResource(R.string.diag_photo_output), pixels(it)) }
    reading.consecutive?.let { pair ->
        val maximum = maxOf(pair.fastMs, pair.exactMs).toFloat()
        Text(stringResource(R.string.diag_pair_title), style = MaterialTheme.typography.titleSmall)
        Line("Fast", seconds(pair.fastMs), strongest = reading.proof?.fast == true)
        ShareOfSave(pair.fastMs / maximum, strongest = reading.proof?.fast == true)
        Line("Exact", seconds(pair.exactMs), strongest = reading.proof?.fast == false)
        ShareOfSave(pair.exactMs / maximum, strongest = reading.proof?.fast == false)
        Text(
            stringResource(R.string.diag_pair_note),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        stringResource(R.string.diag_photo_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // Expanding is local to this reading. Never cross-fade a stale duration onto the next export.
    var expanded by remember(reading) { mutableStateOf(false) }
    val reduce = LocalSpReduceMotion.current
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(stringResource(if (expanded) R.string.diag_photo_less else R.string.diag_photo_details))
    }
    AnimatedVisibility(
        visible = expanded,
        enter = if (reduce) EnterTransition.None else
            expandVertically(tween(190), expandFrom = Alignment.Top) + fadeIn(tween(160)),
        exit = if (reduce) ExitTransition.None else
            shrinkVertically(tween(160), shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (reading.joined) Text(stringResource(R.string.diag_photo_joined), style = MaterialTheme.typography.bodySmall)
            val longest = reading.steps.maxByOrNull { it.ms }
            for (step in reading.steps) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val label = when (step.part) {
                        Part.PREPARE -> R.string.diag_photo_prepare
                        Part.WAIT -> R.string.diag_photo_wait
                        Part.READ -> R.string.diag_photo_read
                        Part.RENDER -> R.string.diag_photo_render
                        Part.FINISH -> R.string.diag_photo_finish
                        Part.CACHE -> R.string.diag_photo_cache
                        Part.WRITE -> R.string.diag_photo_write
                    }
                    Line(stringResource(label), seconds(step.ms), strongest = step == longest)
                    ShareOfSave(step.ms.toFloat() / reading.toSaveMs, strongest = step == longest)
                }
            }
            HorizontalDivider()
            Line(stringResource(R.string.diag_photo_after), seconds(reading.afterSaveMs))
            reading.decoded?.let { Line(stringResource(R.string.diag_photo_decoded), pixels(it)) }
            reading.rendered?.let { Line(stringResource(R.string.diag_photo_rendered), pixels(it)) }
            if (reading.route == Route.RENDER && reading.proof != null) {
                RouteProof(reading.proof)
            }
            if (reading.route == Route.ENCODED_CACHE) {
                Text(stringResource(R.string.diag_photo_no_size), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun RouteProof(proof: ExportRouteProof) {
    HorizontalDivider()
    Line(
        stringResource(R.string.diag_route_edge),
        proof.longEdge?.let { isolate("$it px") } ?: stringResource(R.string.diag_route_uncapped),
    )
    val render = if (proof.fast) "Fast" else "Exact"
    val noise = if (proof.fastNoise) "Fast" else "Exact"
    Line(stringResource(R.string.diag_route_request), isolate("$render / $noise"))
    Line(stringResource(R.string.diag_route_gpu), stringResource(if (proof.gpu) R.string.sp_state_on else R.string.sp_state_off))
    val actual = proof.measured
    actual?.cpuFast?.let {
        Line(stringResource(R.string.diag_route_cpu), isolate("${it.exposure} / ${it.development} / ${it.grain}"))
    }
    actual?.gpuFilm?.let { UsageLine(stringResource(R.string.diag_route_film), it) }
    actual?.gpuHalation?.let { UsageLine(stringResource(R.string.diag_route_halo), it) }
    actual?.gpuDir?.let { UsageLine(stringResource(R.string.diag_route_dir), it) }
    Text(
        stringResource(if (actual == null) R.string.diag_route_unknown else R.string.diag_route_note),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun UsageLine(label: String, usage: ObservedRoutes.Usage) {
    val value = if (usage.attempts == 0L) stringResource(R.string.diag_route_idle)
                else isolate("${usage.engaged} / ${usage.attempts}")
    Line(label, value)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Line(label: String, value: String, strongest: Boolean = false) {
    val weight = if (strongest) FontWeight.SemiBold else FontWeight.Normal
    val style = MaterialTheme.typography.bodyMedium
    FlowRow(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, modifier = Modifier.padding(end = 8.dp), style = style, fontWeight = weight)
        Text(value, style = style, fontWeight = weight)
    }
}

/** Decorative bars: the accessible numbers are above, not announced as upload progress. */
@Composable
private fun ShareOfSave(fraction: Float, strongest: Boolean) {
    val colors = MaterialTheme.colorScheme
    val fill = if (strongest) colors.primary else colors.secondary
    Box(
        Modifier.fillMaxWidth().height(4.dp).drawBehind {
            val w = size.width * fraction
            val start = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
            val radius = CornerRadius(size.height / 2f)
            drawRoundRect(colors.surfaceContainerHighest, cornerRadius = radius)
            drawRoundRect(fill, Offset(start, 0f), Size(w, size.height), radius)
        },
    )
}

@Composable
private fun seconds(ms: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(locale) {
        NumberFormat.getNumberInstance(locale).apply {
            isGroupingUsed = false
            minimumFractionDigits = 3
            maximumFractionDigits = 3
        }
    }
    val label = number.format(maxOf(1L, ms) / 1000.0)
    return isolate(stringResource(R.string.diag_photo_seconds, if (ms == 0L) "< $label" else label))
}

@Composable
private fun pixels(size: ExportReading.Pixels) =
    isolate(stringResource(R.string.diag_photo_pixels, size.width, size.height))

@Composable
private fun isolate(value: String) =
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) "\u2066$value\u2069" else value

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.spSwapTransition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.export.ExportRuntimeState
import com.argentroom.app.export.ExportWorkRuntime
import com.argentroom.app.export.exportStageLabel
import com.argentroom.app.export.rememberExportPercentFormat
import com.argentroom.app.export.runningExportLabel
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.spChromeSurface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

internal val SpShotPhase.inProgress: Boolean
    get() = this == SpShotPhase.DEVELOPING || this == SpShotPhase.WAITING

@Stable
internal class CameraFeedback {
    var text by mutableStateOf<Int?>(null)
        private set
    var serial by mutableIntStateOf(0)
        private set

    fun say(message: Int) {
        text = message
        serial++
    }

    fun clear() { text = null }
}

/** Observe every item still on the roll. Looking only at the latest shot
 * misses a failed original as soon as the next shutter is pressed. */
internal class RollNotices(seed: List<SpCameraShot>) {
    private var previous = seed.associate { it.id to it.phase }

    fun read(shots: List<SpCameraShot>, reviewedId: Long? = null): Int? {
        var message: Int? = null
        var priority = 0
        for (shot in shots) {
            if (shot.phase.inProgress || previous[shot.id]?.inProgress == false) continue
            // This one shot already has a live status beside its photo. Keep
            // surfacing failures from older exposures and temporary recovery.
            if (shot.id == reviewedId && shot.phase != SpShotPhase.RETAIN_FAILED) continue
            val (level, label) = when {
                shot.phase == SpShotPhase.RETAIN_FAILED -> 4 to R.string.studio_camera_original_failed
                shot.phase == SpShotPhase.FAILED && shot.retainOnlyRaw -> 3 to R.string.camera_proof_raw_retained
                shot.phase == SpShotPhase.FAILED -> 3 to R.string.spcam_develop_failed
                shot.failed -> 2 to R.string.studio_camera_recipe_failed
                shot.phase == SpShotPhase.APP_ONLY -> 1 to R.string.studio_camera_saved_private
                else -> 1 to R.string.spcam_saved
            }
            if (level >= priority) {
                message = label
                priority = level
            }
        }
        previous = shots.associate { it.id to it.phase }
        return message
    }
}

@Composable
internal fun CameraFeedbackLayer(
    model: CameraFeedback, shots: List<SpCameraShot>, rotation: Float, reduce: Boolean, modifier: Modifier,
    reviewedId: Long? = null,
) {
    val roll = remember { RollNotices(shots) }
    LaunchedEffect(shots, reviewedId) { roll.read(shots, reviewedId)?.let(model::say) }
    LaunchedEffect(model.serial) {
        if (model.text != null) {
            delay(2400)
            model.clear()
        }
    }
    // Keep the outgoing label alive for the duration of its fade.
    var visibleText by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(model.text) { model.text?.let { visibleText = it } }
    AnimatedVisibility(
        visible = model.text != null,
        enter = fadeIn(tween(if (reduce) 0 else 130)),
        exit = fadeOut(tween(if (reduce) 0 else 160)),
        modifier = modifier,
    ) {
        val current = model.text ?: visibleText
        if (current != null) {
            Text(
                stringResource(current), style = SpDesign.noticeTitle, textAlign = TextAlign.Center,
                modifier = Modifier.rotate(rotation).spChromeSurface(radius = 20.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 18.dp, vertical = 12.dp).widthIn(max = 260.dp),
            )
        }
    }
}

/** Progress belongs only to the actual owning job, never to an unrelated
 * editor export running while the FIFO is waiting for the engine. */
@Composable
internal fun cameraProgress(active: SpCameraShot?): Float? {
    if (active?.phase != SpShotPhase.DEVELOPING || active.exportId == null) return null
    val runtime by ExportWorkRuntime.state.collectAsStateWithLifecycle()
    val job = runtime as? ExportRuntimeState.Running ?: return null
    if (job.runId != active.exportId) return null
    val value by ExportWorkRuntime.progress.collectAsStateWithLifecycle()
    return value.takeIf { it.isFinite() && it > 0f }?.coerceIn(0f, .99f)
}

@Composable
internal fun CameraStatus(
    drive: SpDriveState, pending: Int, active: SpCameraShot?, progress: Float?,
    sensor: SensorExposure?, filmEv: Float, dragging: Boolean, hints: Boolean,
    onResetSensor: (() -> Unit)?, onResetFilm: (() -> Unit)?, reviewHint: Boolean = false,
    sourceLabel: String? = null,
) {
    val percent = drive.processPercent
    val status = when {
        drive.phase == SpDrivePhase.FILING -> stringResource(R.string.camera_drive_filing)
        drive.busy && percent != null -> stringResource(R.string.camera_drive_processing, percent)
        drive.busy -> stringResource(R.string.camera_drive_exposing)
        pending >= CAMERA_QUEUE_LIMIT -> stringResource(R.string.camera_drive_queue_full)
        pending > 1 -> stringResource(R.string.camera_drive_queue_count, pending)
        active != null -> {
            val stage = stringResource(exportStageLabel(active.exportId))
            if (progress == null) stage else stringResource(
                R.string.export_stage_percent, stage, rememberExportPercentFormat().runningExportLabel(progress),
            )
        }
        pending > 0 -> stringResource(R.string.spcam_developing)
        reviewHint -> stringResource(R.string.camera_drive_inspect_hint)
        hints -> stringResource(R.string.camera_drive_camera_hint)
        else -> sourceLabel ?: stringResource(R.string.spcam_preview_raw)
    }
    val reduce = LocalSpReduceMotion.current
    val pillEnter = if (reduce) EnterTransition.None else fadeIn(SpMotion.easeOut(140)) + expandHorizontally(SpMotion.smooth028())
    val pillExit = if (reduce) ExitTransition.None else fadeOut(SpMotion.easeOut(100)) + shrinkHorizontally(SpMotion.smooth028())
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedContent(
            // Carry the old and new keys with their text. Percentages and zoom
            // update in place, but a change of stage still gets a transition.
            targetState = when {
                drive.busy -> drive.phase
                pending > 1 -> "queue"
                active != null -> exportStageLabel(active.exportId)
                pending > 0 -> "waiting"
                reviewHint || hints -> status
                else -> "format"
            } to status,
            contentKey = { it.first },
            modifier = Modifier.weight(1f, fill = false),
            transitionSpec = spSwapTransition(reduce),
            label = "cameraStatus",
        ) { currentStatus ->
            SpPill(currentStatus.second)
        }
        AnimatedVisibility(
            visible = sensor != null && sensor.index != 0,
            enter = pillEnter,
            exit = pillExit,
        ) {
            if (sensor != null) {
                SpPill(
                    stringResource(R.string.camera_drive_sensor_badge, formatSensorEv(sensor.ev)),
                    accent = true,
                    modifier = Modifier.widthIn(max = 124.dp),
                    description = stringResource(R.string.camera_drive_sensor_reset),
                    onClick = onResetSensor,
                )
            }
        }
        AnimatedVisibility(
            visible = filmEv != 0f && !dragging,
            enter = pillEnter,
            exit = pillExit,
        ) {
            SpPill(
                stringResource(R.string.spcam_ev_badge, formatEv(filmEv)),
                accent = true,
                modifier = Modifier.widthIn(max = 115.dp),
                description = stringResource(R.string.spcam_ev_reset),
                onClick = onResetFilm,
            )
        }
    }
}

/*
 * Argentroom for Android — time and feedback for one real shutter. GPL-3.0-or-later.
 */
package com.argentroom.app.camera

import android.media.MediaActionSound
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.argentroom.app.R
import kotlinx.coroutines.delay

/** A release timer belongs to one physical control session. A lens replacement, app pause or
 * user cancellation must never arm a replacement shutter, even if the file destination matches. */
internal class CameraShutterTimer<L : Any> {
    class Ticket<L : Any>(val lens: L, val destination: CameraSaveChoice, val deadline: Long)

    var ticket: Ticket<L>? by mutableStateOf(null)
        private set
    var remaining by mutableIntStateOf(0)
        private set

    fun arm(lens: L, destination: CameraSaveChoice, seconds: Int, now: Long) {
        require(seconds in 1..60)
        remaining = seconds
        ticket = Ticket(lens, destination, now + 1000L * seconds)
    }

    fun cancel() {
        ticket = null
        remaining = 0
    }

    /** Decisions are consumed once, before a callback can re-enter the shutter. */
    fun tick(expected: Ticket<L>, mounted: L?, canShoot: Boolean, now: Long): Tick {
        if (ticket !== expected) return Tick.Done
        if (!canShoot || expected.lens !== mounted) {
            cancel()
            return Tick.Done
        }
        val left = expected.deadline - now
        if (left <= 0) {
            cancel()
            return Tick.Fire(expected.destination)
        }
        remaining = ((left + 999L) / 1000L).toInt()
        return Tick.Wait((left - (remaining - 1) * 1000L).coerceIn(1L, 1000L))
    }

    sealed interface Tick {
        data object Done : Tick
        data class Wait(val millis: Long) : Tick
        data class Fire(val destination: CameraSaveChoice) : Tick
    }
}

@Composable
internal fun <L : Any> ObserveShutterTimer(
    timer: CameraShutterTimer<L>, lens: L?, canShoot: Boolean,
    onFire: (CameraSaveChoice) -> Unit,
) {
    val fire by rememberUpdatedState(onFire)
    val ticket = timer.ticket
    LaunchedEffect(ticket, canShoot, lens) {
        if (ticket == null) return@LaunchedEffect
        while (true) {
            when (val step = timer.tick(ticket, lens, canShoot, SystemClock.elapsedRealtime())) {
                CameraShutterTimer.Tick.Done -> return@LaunchedEffect
                is CameraShutterTimer.Tick.Fire -> { fire(step.destination); return@LaunchedEffect }
                is CameraShutterTimer.Tick.Wait -> delay(step.millis)
            }
        }
    }
}

/** Sound follows the exposure, not the touch. Original filing and gallery publication are
 * different events: a queued original is not proof the final print was saved. */
@Composable
internal fun ObserveCaptureFeedback(
    drive: SpDriveState, resumed: Boolean, reduceMotion: Boolean, latestInProgress: Boolean,
    feedback: CameraFeedback, onPause: () -> Unit,
): Long {
    val sound = remember {
        runCatching { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }.getOrNull()
    }
    DisposableEffect(sound) { onDispose { runCatching { sound?.release() } } }
    var since by remember { mutableLongStateOf(drive.serial) }
    val pause by rememberUpdatedState(onPause)
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        since = SpCameraIntake.state.value.serial
        pause()
    }
    val current = resumed && drive.serial > since
    LaunchedEffect(current, drive.serial, drive.started) {
        if (current && drive.started) runCatching { sound?.play(MediaActionSound.SHUTTER_CLICK) }
    }
    LaunchedEffect(current, drive.serial, drive.phase) {
        if (!current) return@LaunchedEffect
        when (drive.phase) {
            SpDrivePhase.FAILED -> feedback.say(cameraFailureLabel(drive.failure))
            SpDrivePhase.RETAINED -> if (drive.rawUnavailable) feedback.say(R.string.camera_raw_companion_kept)
            SpDrivePhase.QUEUED -> when {
                drive.rawUnavailable -> feedback.say(R.string.camera_raw_fallback_print)
                reduceMotion && latestInProgress -> feedback.say(R.string.camera_drive_contact)
                else -> Unit
            }
            else -> Unit
        }
    }
    return since
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import kotlin.math.max
import kotlin.math.roundToInt

/** All controls, including volume releases and the timer, share this gate.
 * The gate checks actual PreviewView streaming, not just a successful bind.
 * A developing shot may run alongside the next capture. Unbounded bursts
 * can otherwise exhaust private storage while a 12 MP export is waiting. */
internal const val CAMERA_QUEUE_LIMIT = 8

internal fun cameraCanExpose(
    streaming: Boolean,
    resumed: Boolean,
    bound: Boolean,
    issue: Boolean,
    capturing: Boolean,
    filmSelected: Boolean,
    pending: Int,
): Boolean = streaming && resumed && bound && !issue && !capturing && filmSelected &&
    pending in 0 until CAMERA_QUEUE_LIMIT

internal enum class SpDrivePhase { IDLE, ARMING, EXPOSING, FILING, QUEUED, RETAINED, FAILED }

/** Only an observed failure stage, never a guess at the physical camera. */
internal enum class CameraCaptureFailure { PREPARE, SESSION, REJECTED, WRITE, TIMEOUT, FILING }
internal fun CameraCaptureFailure?.canTryBasicConnection():Boolean =
    this==CameraCaptureFailure.REJECTED || this==CameraCaptureFailure.TIMEOUT

/** CameraX ERROR_CAMERA_CLOSED says nothing about actual RAW capability. Never recommend
 * weakening the output format just because that particular session was closed. */
internal fun CameraCaptureFailure?.retrySameCameraSession():Boolean = this==CameraCaptureFailure.SESSION

/** QUEUED means only "original written and journal accepted". The developer
 * owns the completely separate public-gallery success / failure notification. */
internal data class SpDriveState(
    val serial: Long = 0L,
    val phase: SpDrivePhase = SpDrivePhase.IDLE,
    val started: Boolean = false,
    val processPercent: Int? = null,
    val shotId: Long? = null,
    /** Explicit RAW request could not deliver a usable DNG. */
    val rawUnavailable: Boolean = false,
    val failure: CameraCaptureFailure? = null,
) {
    val busy: Boolean
        get() = phase == SpDrivePhase.ARMING || phase == SpDrivePhase.EXPOSING ||
            phase == SpDrivePhase.FILING

    fun issue(): SpDriveState? =
        if (busy) null else SpDriveState(serial + 1, SpDrivePhase.ARMING)

    fun started(token: Long): SpDriveState =
        if (serial != token || phase != SpDrivePhase.ARMING) this
        else copy(phase = SpDrivePhase.EXPOSING, started = true)

    fun processed(token: Long, value: Int): SpDriveState =
        if (serial != token || !busy || phase == SpDrivePhase.FILING || value !in 0..100) this
        else copy(processPercent = max(processPercent ?: 0, value))

    fun filing(token: Long): SpDriveState =
        if (serial != token || !busy) this else copy(phase = SpDrivePhase.FILING)

    fun retained(token: Long, rawUnavailable: Boolean = false): SpDriveState =
        if (serial == token && phase == SpDrivePhase.FILING) copy(phase = SpDrivePhase.RETAINED,rawUnavailable=rawUnavailable) else this

    fun finish(token: Long, id: Long?, failure:CameraCaptureFailure?=null,
        rawUnavailable:Boolean=false): SpDriveState =
        if (serial != token || !busy) this
        else if (id != null && id > 0L && phase == SpDrivePhase.FILING) {
            copy(phase = SpDrivePhase.QUEUED, shotId = id,rawUnavailable=rawUnavailable,
                failure=failure.takeIf{rawUnavailable})
        } else {
            copy(phase = SpDrivePhase.FAILED, failure=failure)
        }
}

internal enum class HardwareRelease { SYSTEM, HANDLED, SHOOT }

/** A key-up alone (e.g. after a dialog or lens switch) must never take
 * a picture. Ignore repeats, cancel chords and leave accessibility volume
 * controls to the system. Recreate the latch when readiness is lost. */
internal class CameraKeyLatch {
    private var key: Int? = null
    fun accept(
        code: Int, down: Boolean, repeating: Boolean, cancelled: Boolean, ready: Boolean,
    ): HardwareRelease {
        if (!ready) {
            key = null
            return HardwareRelease.SYSTEM
        }
        if (down) {
            if (repeating) return if (code == key) HardwareRelease.HANDLED else HardwareRelease.SYSTEM
            if (key != null && key != code) {
                key = null
                return HardwareRelease.SYSTEM
            }
            key = code
            return HardwareRelease.HANDLED
        }
        if (code != key) return HardwareRelease.SYSTEM
        key = null
        return if (cancelled) HardwareRelease.HANDLED else HardwareRelease.SHOOT
    }
}

/** Keep the level from vibrating repeatedly near one threshold. */
internal fun levelAligned(previous: Boolean, degrees: Float): Boolean =
    kotlin.math.abs(degrees) < if (previous) 2.5f else 1.5f

internal enum class ShotDelay(val seconds: Int) {
    NOW(0), THREE(3), TEN(10);

    fun next(): ShotDelay = entries[(ordinal + 1) % entries.size]
}

internal enum class FocusReading { SEARCHING, METERED, HELD, REJECTED, METER_ONLY, METER_ONLY_HELD }
internal fun FocusReading.heldPoint()=this==FocusReading.HELD||this==FocusReading.METER_ONLY_HELD
/** CameraX 1.7 can update AF regions without an AUTO lock. A supported
 * metering rectangle alone is not proof that a manual AF scan can run.
 * Unknown metadata preserves the ordinary request route. */
internal enum class FocusTriggerKind { UNKNOWN, AUTO, CONTINUOUS_ONLY, NO_MANUAL_SCAN }
internal fun focusTriggerFact(modes:IntArray?):FocusTriggerKind {
    val available=modes?.takeIf{it.isNotEmpty()}?:return FocusTriggerKind.UNKNOWN
    return when {
        android.hardware.camera2.CameraMetadata.CONTROL_AF_MODE_AUTO in available -> FocusTriggerKind.AUTO
        android.hardware.camera2.CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in available ||
            android.hardware.camera2.CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO in available -> FocusTriggerKind.CONTINUOUS_ONLY
        else -> FocusTriggerKind.NO_MANUAL_SCAN
    }
}
internal fun fixedFocusFact(minimum:Float?,modes:IntArray?):Boolean? {
    val distance=minimum?.takeIf{it.isFinite()&&it>=0f}?:return null
    val list=modes?.takeIf{it.isNotEmpty()}?:return null
    val active=list.any{it in 1..4} // CameraMetadata AUTO, MACRO, CONTINUOUS_VIDEO/PICTURE
    return when {distance==0f&&!active -> true; distance>0f&&active -> false;else -> null}
}
internal fun meterOutcome(hold:Boolean,accepted:Boolean,askedAf:Boolean):FocusReading =
    if(!accepted || askedAf)focusReading(hold,accepted)
    else if(hold)FocusReading.METER_ONLY_HELD else FocusReading.METER_ONLY

/** A disabled AF motor can report success. Never infer an AE or AWB lock
 * from FocusMeteringResult; "held" refers to the metering point only. */
internal fun focusReading(hold: Boolean, measured: Boolean): FocusReading = when {
    !measured -> FocusReading.REJECTED
    hold -> FocusReading.HELD
    else -> FocusReading.METERED
}

/** Integrate unrounded pixels through a gesture. Rounding on each callback
 * makes slow drags and high-refresh-rate touch packets disappear. */
internal class FilmDrag(initial: Float = 0f) {
    private var stops = initial
    private var live = false
    private var lastChange: Float? = null

    fun step(current: Float, delta: Float): Float {
        if (!delta.isFinite() || !current.isFinite()) return current
        if (!live) stops = current
        live = true
        stops = (stops + delta).coerceIn(SpCameraDevelop.EV_MIN, SpCameraDevelop.EV_MAX)
        return (stops * 10f).roundToInt() / 10f
    }

    /** A packet may move less than a tenth of a stop or arrive before
     * Compose paints the previous change. Emit only actual notch crossings. */
    fun notch(current: Float, delta: Float): Float? {
        val previous = lastChange ?: current
        val next = step(current, delta)
        lastChange = next
        return next.takeIf { it != previous }
    }

    fun release() {
        live = false
        lastChange = null
    }
}

/** View-space strain is cumulative too. Starting each pinch packet from
 * ZoomState loses distance when CameraX acknowledges commands a frame late. */
internal class LensPinch {
    private var target: Float? = null

    fun step(current: Float, factor: Float, low: Float, high: Float): Float {
        if (!current.isFinite() || !factor.isFinite() || factor <= 0f ||
            !low.isFinite() || !high.isFinite() || low <= 0f || low > high
        ) return current
        return (((target ?: current) * factor).coerceIn(low, high)).also { target = it }
    }

    fun release() { target = null }
}

/** Show the current shot even if earlier pending items complete out of order.
 * Detached or stale jobs must never replace the current viewfinder proof. */
internal fun spShowContact(
    event: SpDriveState, observedSince: Long, latestId: Long?, resumed: Boolean, reduceMotion: Boolean,
): Boolean = resumed && !reduceMotion && event.serial > observedSince &&
    event.phase == SpDrivePhase.QUEUED && event.shotId != null && latestId == event.shotId

/** Power-of-two sample before allocating pixels. Do not read a remosaic into
 * a preview-sized allocation and then resize it on the main thread. */
internal fun cameraThumbSample(width: Int, height: Int, edge: Int): Int? {
    if (width <= 0 || height <= 0 || edge !in 1..4096) return null
    var sample = 1
    while (max(width, height) / 2 / sample >= edge) sample *= 2
    return sample
}

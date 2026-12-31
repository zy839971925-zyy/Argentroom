// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.silverphase.rememberSpHaptics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun BoxScope.CameraFinder(
    landscape: Boolean, noLens: Boolean, issue: Boolean, streaming: Boolean,
    lens: CameraLens?, inputEnabled: Boolean, grid: GridMode, showLevel: Boolean,
    rotation: Float, reduce: Boolean, ev: Float, onEv: (Float) -> Unit,
    onDragging: (Boolean) -> Unit, onZoom: (Float, LensPinch) -> Unit,
    onBounds: (Rect) -> Unit, onRetry: () -> Unit,
    countdown: Int, onCancel: () -> Unit, curtain: Long?,
    square: Boolean = false, spotMeter: Boolean = false, instruments: @Composable BoxScope.() -> Unit = {},
    gestureOwner:Any? = null, onPinchEnd: (Boolean) -> Unit = {}, switching:Boolean = false,
    onInteraction:()->Unit={}, approximateLook:Boolean=false, assumedLook:Boolean=false, preview: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val studioTouch = rememberSpHaptics()
    var frame by remember { mutableStateOf(IntSize.Zero) }
    var dragging by remember { mutableStateOf(false) }
    // Route once per gesture. Never switch exposure domains while the
    // focus timer expires or CameraX acknowledges a compensation request.
    var sensorDrag by remember(lens) { mutableStateOf<Float?>(null) }
    val film = remember(lens) { FilmDrag() }
    var pinching by remember(gestureOwner ?: lens) { mutableStateOf(false) }
    val pinch = remember(gestureOwner ?: lens) { LensPinch() }
    fun setEv(value: Float) {
        val new = value.coerceIn(SpCameraDevelop.EV_MIN, SpCameraDevelop.EV_MAX)
        if (new == ev && !dragging) return
        if ((new * 10f).roundToInt() % 10 == 0) studioTouch.tick(major = true)
        onEv(new)
    }
    fun centre() = Offset(frame.width / 2f, frame.height / 2f)
    fun meter(p: Offset, hold: Boolean) {
        if (lens == null) return
        onInteraction()
        if (hold) studioTouch.select()
        lens.meter(p, hold)
    }
    val actions = if (inputEnabled && lens != null) listOf(
        CustomAccessibilityAction(stringResource(R.string.camera_drive_focus_center)) { meter(centre(), false); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_focus_hold)) { meter(centre(), true); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_focus_clear)) { onInteraction();lens.release();lens.clearFilmSpot();true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_film_down)) { setEv(ev - .5f); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_film_up)) { setEv(ev + .5f); true },
        CustomAccessibilityAction(stringResource(R.string.spcam_ev_reset)) { setEv(0f); true },
    ) else emptyList()
    val label = stringResource(when{
        assumedLook -> R.string.camera_live_look_assumed_accessibility
        approximateLook -> R.string.camera_live_look_accessibility
        else -> R.string.spcam_preview_raw
    })
    val value = stringResource(R.string.spcam_ev_badge, formatEv(ev))
    val reading = lens?.reading
    LaunchedEffect(lens, lens?.focusSequence, reading, sensorDrag != null) {
        if (sensorDrag != null) return@LaunchedEffect
        if (reading == FocusReading.SEARCHING) {
            delay(6000)
            lens.expireSearch()
        } else if (reading == FocusReading.METERED || reading == FocusReading.METER_ONLY || reading == FocusReading.REJECTED) {
            delay(if (reading == FocusReading.REJECTED) 1700 else 4000)
            lens.hideMeterIndicator()
        }
    }
    Box(
        Modifier
            .aspectRatio(gateAspect(landscape, square), matchHeightConstraintsFirst = landscape)
            .clip(RoundedCornerShape(2.dp))
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .onSizeChanged {
                if (frame != IntSize.Zero && frame != it) { lens?.release();lens?.clearFilmSpot() }
                frame = it
            }
            .semantics {
                if (streaming) {
                    contentDescription = label
                    stateDescription = value
                    customActions = actions
                }
            }
            .finderGestures(
                session = gestureOwner ?: lens,
                enabled = inputEnabled,
                onTap = {
                    onInteraction()
                    if (lens?.reading?.heldPoint()==true) lens.release() else meter(it, false)
                },
                onLongPress = { meter(it, true) },
                onDragStart = { down ->
                    onInteraction()
                    val p = lens?.point
                    val sensor = lens?.exposure
                    if (p != null && sensor != null && reading?.heldPoint()!=true) with(density) {
                        val margin = 30.dp.toPx()
                        val x = p.x.coerceIn(margin, maxOf(margin, frame.width - margin))
                        val y = p.y.coerceIn(margin, maxOf(margin, frame.height - margin))
                        val sun = x + if (x > frame.width - 56.dp.toPx() * 1.1f) -40.dp.toPx() else 40.dp.toPx()
                        if (frame.width >= 112.dp.toPx() && kotlin.math.abs(down.x - sun) <= 24.dp.toPx() &&
                            kotlin.math.abs(down.y - y) <= 46.dp.toPx()
                        ) {
                            sensorDrag = sensor.index.toFloat()
                            lens?.updateMeterDrag(true)
                            studioTouch.select()
                        }
                    }
                },
                onDrag = drag@{ dy ->
                    val cursor = sensorDrag
                    val hardware = lens?.exposure
                    if (cursor != null) {
                        if (hardware != null && lens != null) {
                            val next = (cursor - dy / with(density) { 90.dp.toPx() } / hardware.step)
                                .coerceIn(hardware.first.toFloat(), hardware.last.toFloat())
                            sensorDrag = next
                            if (next.roundToInt() != cursor.roundToInt()) lens.setExposure(next.roundToInt())
                        }
                        return@drag
                    }
                    if (!dragging) { dragging = true; onDragging(true) }
                    film.notch(ev, -dy / with(density) { 90.dp.toPx() })?.let { setEv(it) }
                },
                onGestureCancel = {
                    if (pinching) {
                        pinching = false
                        lens?.cancelPinchFrame()
                        onPinchEnd(true)
                    }
                },
                onDragEnd = {
                    if (dragging) { dragging = false; onDragging(false) }
                    sensorDrag = null
                    lens?.updateMeterDrag(false)
                    film.release()
                    if (pinching) {
                        pinching = false
                        onPinchEnd(false)
                        lens?.setZoomDragging(false)
                    }
                    pinch.release()
                },
                onZoom = {
                    pinching = true
                    lens?.setZoomDragging(true)
                    onZoom(it, pinch)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!noLens) preview()
        if (streaming && !noLens && !issue) {
            instruments()
            GridOverlay(grid)
            if (showLevel) LevelOverlay(rotation)
            FocusOverlay(
                lens?.point ?: if (dragging) centre() else if(spotMeter)lens?.filmSpotOffset() else null,
                reading ?: FocusReading.METERED, frame,
                lens?.focusSequence ?: 0, dragging, ev, rotation, reduce,
                sensorEv = if (!dragging && lens?.point != null) lens.exposure?.ev else null,
                adjustingSensor = sensorDrag != null,
            )
        }
        when {
            noLens -> SpCameraNotice(
                title = stringResource(R.string.spcam_title),
                body = stringResource(R.string.spcam_unavailable),
                action = stringResource(R.string.spcam_retry),
                onAction = onRetry,
            )
            issue -> SpCameraNotice(
                title = stringResource(R.string.spcam_title),
                body = stringResource(R.string.spcam_camera_error),
                action = stringResource(R.string.spcam_retry),
                onAction = onRetry,
            )
            switching -> FinderLensChange(reduce)
            !streaming -> Text(
                stringResource(R.string.spcam_opening),
                style = SpDesign.label, color = SpStyle.secondaryText,
                modifier = Modifier.rotate(rotation),
            )
            countdown > 0 -> CameraCountdown(countdown, rotation, onCancel)
        }
        if (curtain != null && !reduce) CaptureCurtain(curtain, Modifier.fillMaxSize())
    }
}

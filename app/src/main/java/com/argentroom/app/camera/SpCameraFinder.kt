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
    square: Boolean = false, preview: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val studioTouch = rememberSpHaptics()
    var frame by remember { mutableStateOf(IntSize.Zero) }
    var dragging by remember { mutableStateOf(false) }
    val film = remember(lens) { FilmDrag() }
    val pinch = remember(lens) { LensPinch() }
    fun setEv(value: Float) {
        val new = value.coerceIn(SpCameraDevelop.EV_MIN, SpCameraDevelop.EV_MAX)
        if (new == ev && !dragging) return
        if ((new * 10f).roundToInt() % 10 == 0) studioTouch.tick(major = true)
        onEv(new)
    }
    fun centre() = Offset(frame.width / 2f, frame.height / 2f)
    fun meter(p: Offset, hold: Boolean) {
        if (lens == null) return
        if (hold) studioTouch.select()
        lens.meter(p, hold)
    }
    val actions = if (inputEnabled && lens != null) listOf(
        CustomAccessibilityAction(stringResource(R.string.camera_drive_focus_center)) { meter(centre(), false); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_focus_hold)) { meter(centre(), true); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_focus_clear)) { lens.release(); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_film_down)) { setEv(ev - .5f); true },
        CustomAccessibilityAction(stringResource(R.string.camera_drive_film_up)) { setEv(ev + .5f); true },
        CustomAccessibilityAction(stringResource(R.string.spcam_ev_reset)) { setEv(0f); true },
    ) else emptyList()
    val label = stringResource(R.string.spcam_preview_raw)
    val value = stringResource(R.string.spcam_ev_badge, formatEv(ev))
    val reading = lens?.reading
    LaunchedEffect(lens, lens?.focusSequence, reading) {
        if (reading == FocusReading.SEARCHING) {
            delay(6000)
            lens.expireSearch()
        } else if (reading == FocusReading.METERED || reading == FocusReading.REJECTED) {
            delay(if (reading == FocusReading.REJECTED) 1700 else 4000)
            lens.release()
        }
    }
    Box(
        Modifier
            .aspectRatio(gateAspect(landscape, square), matchHeightConstraintsFirst = landscape)
            .clip(RoundedCornerShape(2.dp))
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .onSizeChanged {
                if (frame != IntSize.Zero && frame != it) lens?.release()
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
                session = lens,
                enabled = inputEnabled,
                onTap = {
                    if (lens?.reading == FocusReading.HELD) lens.release() else meter(it, false)
                },
                onLongPress = { meter(it, true) },
                onDrag = { dy ->
                    if (!dragging) { dragging = true; onDragging(true) }
                    film.notch(ev, -dy / with(density) { 90.dp.toPx() })?.let { setEv(it) }
                },
                onDragEnd = {
                    if (dragging) { dragging = false; onDragging(false) }
                    film.release()
                    pinch.release()
                    lens?.setZoomDragging(false)
                },
                onZoom = {
                    lens?.setZoomDragging(true)
                    onZoom(it, pinch)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!noLens) preview()
        if (streaming && !noLens && !issue) {
            GridOverlay(grid)
            if (showLevel) LevelOverlay(rotation)
            FocusOverlay(
                lens?.point ?: if (dragging) centre() else null,
                reading ?: FocusReading.METERED, frame,
                lens?.focusSequence ?: 0, dragging, ev, rotation, reduce,
            )
        }
        when {
            noLens -> SpCameraNotice(
                title = stringResource(R.string.spcam_title),
                body = stringResource(R.string.spcam_unavailable),
            )
            issue -> SpCameraNotice(
                title = stringResource(R.string.spcam_title),
                body = stringResource(R.string.spcam_camera_error),
                action = stringResource(R.string.spcam_retry),
                onAction = onRetry,
            )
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

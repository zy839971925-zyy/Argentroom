// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.silverphase.controlLens
import com.argentroom.app.silverphase.lensBounds
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.silverphase.spClickable
import kotlin.math.abs
import kotlin.math.log2
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Tap a mark or roll the ring with one thumb. The amber mark tracks the
 * requested ratio during a drag. Resting text always follows the device,
 * never a speculative capture value. Finger travel stays out of the finder.
 */
@Composable
internal fun CameraZoomRing(
    low: Float, high: Float, ratio: Float, enabled: Boolean, rotation: Float,
    reduceMotion: Boolean, onTick: () -> Unit, modifier: Modifier = Modifier,
    onZoom: (Float) -> Unit,
) {
    val track = remember(low, high) { SpZoomTrack.from(low, high) } ?: return
    if (!ratio.isFinite() || ratio !in low..high) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val sign = if (rtl) -1f else 1f
    val label = stringResource(R.string.camera_drive_zoom_roll)
    val current by rememberUpdatedState(ratio)
    val request by rememberUpdatedState(onZoom)
    val tactile by rememberUpdatedState(onTick)
    val active by rememberUpdatedState(enabled)
    var intent by remember(track) { mutableStateOf<Float?>(null) }
    val shown = intent ?: ratio
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val slots = (maxWidth / SpDesign.hitSize).toInt().coerceIn(1, 4)
        val marks = remember(track, slots) { track.shortcuts(slots) }
        val nearest = track.nearest(marks, shown)
        val target = marks.indexOf(nearest).toFloat()
        val position by animateFloatAsState(
            target, if (reduceMotion) tween(0) else SpMotion.easeOut(120), label = "lensIndex",
        )
        val open by animateFloatAsState(
            if (intent == null) 0f else 1f,
            if (reduceMotion) tween(0) else SpMotion.easeOut(110), label = "lensRing",
        )
        val width = minOf(maxWidth, SpDesign.hitSize * marks.size.coerceAtLeast(2))
        Box(
            Modifier.width(width).height(SpDesign.hitSize)
                .spChromeSurface(radius = 24.dp)
                .controlLens {
                    val offset = (position - (marks.size - 1) / 2f) * size.width / marks.size * sign
                    val w = (38f + 17f * open).dp.toPx()
                    lensBounds(center.x + offset * (1f - open), center.y, w, (38f + 4f * open).dp.toPx())
                }
                .semantics {
                    contentDescription = label
                    stateDescription = formatZoom(shown)
                    progressBarRangeInfo = ProgressBarRangeInfo(shown, low..high)
                    if (enabled) setProgress { next ->
                        if (!next.isFinite() || !active) return@setProgress false
                        val value = next.coerceIn(low, high)
                        if (value == current) return@setProgress false
                        request(value)
                        true
                    }
                }
                .pointerInput(track, enabled, rtl, rotation, width) {
                    if (!enabled) return@pointerInput
                    coroutineScope {
                        var gesture: SpZoomTrack.Gesture? = null
                        var frame: Job? = null
                        fun end(commit: Boolean) {
                            frame?.cancel()
                            frame = null
                            if (commit && active) gesture?.drain()?.let { request(it) }
                            gesture = null
                            intent = null
                        }
                        try {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    gesture = track.Gesture(current)
                                    intent = current
                                },
                                onDragEnd = { end(true) },
                                onDragCancel = { end(false) },
                            ) { change, dx ->
                                val turn = gesture ?: return@detectHorizontalDragGestures
                                change.consume()
                                intent = turn.move(dx * sign / density.density)
                                if (turn.tick && active) tactile()
                                if (frame?.isActive != true) {
                                    frame = launch {
                                        withFrameNanos { }
                                        if (gesture === turn && active) turn.drain()?.let { request(it) }
                                    }
                                }
                            }
                        } finally { end(false) }
                    }
                }
                .graphicsLayer { alpha = if (enabled) 1f else .48f },
            contentAlignment = Alignment.Center,
        ) {
            val amber = SpStyle.accent
            val silver = SpStyle.primary
            val step = log2(shown)
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2
                if (open > 0f) {
                    val pitch = 5.dp.toPx()
                    val phase = if (reduceMotion) 0f else step * 16f
                    for (i in phase.toInt() - 21..phase.toInt() + 21) {
                        val x = cx + (i - phase) * pitch * sign
                        val edge = (1f - abs(x - cx) / cx).coerceIn(0f, 1f)
                        if (edge <= .1f) continue
                        val length = (if (i % 4 == 0) 6.dp else 3.dp).toPx()
                        val top = 5.dp.toPx()
                        drawLine(silver, Offset(x, top), Offset(x, top + length), 1.dp.toPx(), alpha = edge * open)
                    }
                    drawLine(amber, Offset(cx, size.height - 4.dp.toPx()), Offset(cx, size.height - 10.dp.toPx()), 2.dp.toPx(), alpha = open)
                }
            }
            val style = SpDesign.label.copy(
                fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum",
                fontSize = (12f / (density.fontScale / 1.3f).coerceAtLeast(1f)).sp,
            )
            Row(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - open }) {
                for (mark in marks) {
                    val isCurrent = mark == nearest
                    Box(
                        Modifier.weight(1f).height(SpDesign.hitSize)
                            .spClickable(enabled = enabled) {
                                if (active) { request(mark); tactile() }
                            }
                            .semantics { selected = isCurrent; contentDescription = formatZoom(mark) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            formatZoom(if (isCurrent) ratio else mark),
                            style = style, color = if (isCurrent) amber else silver,
                            maxLines = 1, softWrap = false, modifier = Modifier.rotate(rotation),
                        )
                    }
                }
            }
            if (intent != null || open > 0f) {
                Text(
                    formatZoom(shown), style = style, color = amber, maxLines = 1,
                    modifier = Modifier.graphicsLayer { alpha = open }.rotate(rotation).clearAndSetSemantics {},
                )
            }
        }
    }
}

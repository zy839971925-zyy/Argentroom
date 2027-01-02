// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.silverphase.controlLens
import com.argentroom.app.silverphase.lensBounds
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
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
 * Tap a shortcut mark for an exact jump, or slide anywhere on the dial for
 * continuous zoom. The dial shows subtle ruler ticks even at rest so users can
 * tell continuous scrubbing is available, keeps each shortcut's own label intact,
 * and shows a live continuous readout while adjusting or off-shortcut.
 */
@Composable
internal fun CameraZoomRing(
    low: Float, high: Float, ratio: Float, enabled: Boolean, rotation: Float,
    reduceMotion: Boolean, onTick: () -> Unit, modifier: Modifier = Modifier,
    showLiveReadout: Boolean = true,
    pendingRatio:Float? = null,
    physicalAnchors:List<OpticAnchor> = emptyList(),
    pinned:CameraHardwareLens? = null,
    reportedModule:CameraHardwareLens? = null,
    onSelectOptic:(CameraHardwareLens)->Unit = {},
    onDragCancel: () -> Unit = {},
    onDraggingChange: (Boolean) -> Unit = {},
    onZoom: (Float) -> Unit,
) {
    val anchors=remember(physicalAnchors){uniqueOpticMarks(physicalAnchors)}
    val scale=physicalAnchors.firstOrNull{opticalModule(it.route)==opticalModule(pinned)}?.ratio ?: 1f
    // Hardware range is relative to the bound module; labels are relative to
    // the confirmed main-camera reference. Never send a 4.3× digital command
    // to a telephoto merely because that module itself is 4.3×.
    val track = remember(low, high,anchors,scale,pinned) {
        // Auto alone may scrub toward a real external optical mark not
        // reachable by CameraControl (e.g. a separate ultra-wide). Only the
        // gesture extends; actual sensor zoom commands remain bounded below.
        val gestureLow=if(pinned==null)minOf(low,anchors.minOfOrNull{it.ratio}?:low) else low
        val gestureHigh=if(pinned==null)maxOf(high,anchors.maxOfOrNull{it.ratio}?:high) else high
        SpZoomTrack.from(gestureLow,gestureHigh,anchors.map{it.ratio/scale},usableWithoutZoom=anchors.isNotEmpty())
    } ?: return
    if (!ratio.isFinite() || ratio !in low..high) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val sign = if (rtl) -1f else 1f
    val label = stringResource(R.string.camera_drive_zoom_roll)
    val current by rememberUpdatedState(ratio)
    val request by rememberUpdatedState(onZoom)
    val chooseOptic by rememberUpdatedState(onSelectOptic)
    val tactile by rememberUpdatedState(onTick)
    val active by rememberUpdatedState(enabled)
    val cancel by rememberUpdatedState(onDragCancel)
    val dragNotify by rememberUpdatedState(onDraggingChange)
    val pinnedKey=opticalModule(pinned)
    val currentTrack by rememberUpdatedState(track)
    val currentBounds by rememberUpdatedState(low..high)
    val currentAnchors by rememberUpdatedState(anchors)
    val currentDensity by rememberUpdatedState(density.density)
    // The parent keys this widget by the finder gesture owner, not each
    // temporary CameraX physical binding. Explicitly selecting another
    // pinned module, turning RTL on, or disabling input still cancels it.
    var intent by remember(pinnedKey) { mutableStateOf<Float?>(null) }
    val dragging = intent != null
    val awaiting = pendingRatio?.takeIf { it.isFinite() && it in low..high }
    // CameraX zoomState can lag (or lead an acknowledgement). A pending
    // target is labelled as a request, never as proof of a still or lens.
    val startingRatio by rememberUpdatedState(awaiting ?: ratio)
    val shown = intent?.coerceIn(track.low,track.high) ?: awaiting ?: ratio
    val requestLabel=stringResource(R.string.camera_zoom_target)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val slots = (maxWidth / SpDesign.hitSize).toInt().coerceIn(1, 4)
        val marks=remember(anchors,slots){visibleOpticMarks(anchors.map{it.ratio},slots)}
        val shownGlobal=shown*scale
        val knownModule=opticalModule(pinned?:reportedModule)
        val matched=anchors.firstOrNull{opticalModule(it.route)==knownModule}?.ratio
        val nearest = track.nearest(marks,shownGlobal)
        val exactMatch = marks.any { abs(log2(shownGlobal / it)) < 0.01f }
        val target = marks.indexOf(matched?.takeIf{it in marks}?:nearest).toFloat()
        val position by animateFloatAsState(
            target, if (reduceMotion) tween(0) else SpMotion.smooth028(), label = "lensIndex",
        )
        val open by animateFloatAsState(
            if (dragging) 1f else 0f,
            if (reduceMotion) tween(0) else SpMotion.smooth028(), label = "lensRing",
        )
        val width = minOf(maxWidth, SpDesign.hitSize * marks.size.coerceAtLeast(2))
        // Floating independent live readout when resting off-shortcut so shortcut buttons
        // always stay honest without expanding the optics row height or shifting the finder.
        AnimatedVisibility(
            visible = !dragging && (!exactMatch || awaiting!=null) && enabled && showLiveReadout,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-26).dp),
            enter = if (reduceMotion) fadeIn(tween(0)) else fadeIn(SpMotion.easeOut(120)) + scaleIn(SpMotion.smooth028(), initialScale = 0.92f),
            exit = if (reduceMotion) fadeOut(tween(0)) else fadeOut(SpMotion.easeOut(90)) + scaleOut(SpMotion.smooth028(), targetScale = 0.92f),
        ) {
            Text(
                if(awaiting!=null) "$requestLabel ${formatZoom(shownGlobal)}" else formatZoom(ratio*scale),
                style = SpDesign.badge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = SpStyle.accent,
                maxLines = 1,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(SpStyle.ink.copy(alpha = 0.72f))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
                    .rotate(rotation)
                    .clearAndSetSemantics {},
            )
        }
        Box(
            Modifier.width(width).height(SpDesign.hitSize)
                .spChromeSurface(radius = 24.dp)
                .controlLens {
                    val offset = (position - (marks.size - 1) / 2f) * size.width / marks.size * sign
                    val w = (38f + 22f * open).dp.toPx()
                    lensBounds(center.x + offset * (1f - open), center.y, w, (38f + 4f * open).dp.toPx())
                }
                .semantics {
                    contentDescription = label
                    stateDescription = if(dragging || awaiting!=null) "$requestLabel ${formatZoom(shownGlobal, dragging=dragging)}" else formatZoom(shownGlobal)
                    progressBarRangeInfo = ProgressBarRangeInfo(shownGlobal.coerceIn(low*scale,high*scale), (low*scale)..(high*scale))
                    if (enabled) setProgress { next ->
                        if (!next.isFinite() || !active) return@setProgress false
                        val value = (next/scale).coerceIn(low, high)
                        if (value == current) return@setProgress false
                        request(value)
                        true
                    }
                }
                // Range/anchor/width/rotation changes during a physical
                // handoff are data, not a new touch owner. Compose restarts
                // a pointerInput coroutine on each changed key, so consume
                // the latest range via rememberUpdatedState instead.
                .pointerInput(enabled, rtl, pinnedKey) {
                    if (!enabled) return@pointerInput
                    coroutineScope {
                        var gesture: StableZoomDrag? = null
                        var frame: Job? = null
                        fun end(commit: Boolean) {
                            frame?.cancel()
                            frame = null
                            val target=gesture?.target(currentTrack)
                            val range=currentBounds
                            val optical=if(commit&&active&&target!=null)
                                externalOpticAtRelease(currentAnchors,pinnedKey!=null,range.start,range.endInclusive,target)else null
                            if (commit && active && optical==null)
                                gesture?.drain(currentTrack,range.start,range.endInclusive)?.let(request)
                            val wasDragging = gesture != null || intent != null
                            gesture = null
                            intent = null
                            if (wasDragging && !commit) cancel()
                            if (wasDragging) dragNotify(false)
                            // Legacy local ranges only resolve external stops on release.
                            if(optical!=null)chooseOptic(optical.route)
                        }
                        try {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    // Begin from the displayed pending intent, if
                                    // one exists, rather than a delayed sensor readout.
                                    gesture = StableZoomDrag(currentTrack,startingRatio)
                                    intent = gesture?.target(currentTrack)
                                    dragNotify(true)
                                },
                                onDragEnd = { end(true) },
                                onDragCancel = { end(false) },
                            ) { change, dx ->
                                val turn = gesture ?: return@detectHorizontalDragGestures
                                change.consume()
                                intent = turn.move(currentTrack,dx * sign / currentDensity)
                                if (turn.tick && active) tactile()
                                if (frame?.isActive != true) {
                                    frame = launch {
                                        withFrameNanos { }
                                        if (gesture === turn && active) {
                                            val range=currentBounds
                                            turn.drain(currentTrack,range.start,range.endInclusive)?.let(request)
                                        }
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
            val step by animateFloatAsState(log2(shownGlobal),
                if(reduceMotion || dragging)tween(0) else tween(105),label="zoomRuler")
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2
                // Subtle resting ruler ticks hint at continuous horizontal scrubbing;
                // expand to full opacity during an active drag.
                val rulerAlpha = 0.24f + 0.76f * open
                val pitch = (4.5f + 1.5f * open).dp.toPx()
                val phase = if (reduceMotion) 0f else step * 16f
                for (i in phase.toInt() - 21..phase.toInt() + 21) {
                    val x = cx + (i - phase) * pitch * sign
                    val edge = (1f - abs(x - cx) / cx).coerceIn(0f, 1f)
                    if (edge <= .1f) continue
                    val length = (if (i % 4 == 0) (3.dp + 3.dp * open) else (1.5.dp + 1.5.dp * open)).toPx()
                    val top = 3.dp.toPx()
                    drawLine(silver, Offset(x, top), Offset(x, top + length), 1.dp.toPx(), alpha = edge * rulerAlpha)
                }
                val cursor=cx+(position-(marks.size-1)/2f)*size.width/marks.size*sign*(1f-open)
                val indexHeight = (3.dp + 3.dp * open).toPx()
                drawLine(
                    amber,
                    Offset(cursor, size.height - 3.dp.toPx()),
                    Offset(cursor, size.height - 3.dp.toPx() - indexHeight),
                    2.dp.toPx(),
                    alpha = 0.45f + 0.55f * open,
                )
            }
            val style = SpDesign.label.copy(
                fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum",
                fontSize = (12f / (density.fontScale / 1.3f).coerceAtLeast(1f)).sp,
            )
            Row(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - open }) {
                for (mark in marks) {
                    val isCurrent = if(anchors.isEmpty())exactMatch else matched==mark
                    val markLabel = formatZoom(opticMarkLabel(mark))
                    val weight by animateFloatAsState(if(isCurrent)1f else 0f,
                        if(reduceMotion)tween(0) else SpMotion.smooth028(),label="opticWeight")
                    Box(
                        Modifier.weight(1f).height(SpDesign.hitSize)
                            .spClickable(enabled = enabled) {
                                if (active) {
                                    val anchor=anchors.firstOrNull{it.ratio==mark}
                                    // In Auto, unity is a zoom target, not a request to
                                    // leave Auto and pin the only available sensor anew.
                                    if (pinned == null && mark == 1f) request(1f.coerceIn(low,high))
                                    else if(anchor!=null && opticalModule(pinned)!=opticalModule(anchor.route))
                                        onSelectOptic(anchor.route)
                                    else request(1f.coerceIn(low,high))
                                    tactile()
                                }
                            }
                            .semantics { selected = isCurrent; contentDescription = markLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            markLabel,
                            style = style, color = androidx.compose.ui.graphics.lerp(silver,amber,weight),
                            maxLines = 1, softWrap = false, modifier = Modifier.graphicsLayer {
                                scaleX=1f+.09f*weight
                                scaleY=scaleX
                            }.rotate(rotation),
                        )
                    }
                }
            }
            if (dragging || open > 0f) {
                Text(
                    if(shown !in low..high) "$requestLabel ${formatZoom(shownGlobal, dragging=true)}"
                    else formatZoom(shownGlobal, dragging = true), style = style, color = amber, maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        alpha=open
                        scaleX=.87f+.13f*open
                        scaleY=scaleX
                    }.rotate(rotation).clearAndSetSemantics {},
                )
            }
        }
    }
}

/*
 * Argentroom camera — viewfinder overlays (grid, level, focus square), notices and finder gestures. GPLv3.
 * Film modeling powered by spektrafilm.
 * Split out of SpCameraScreen.kt; see that file for the screen's design notes.
 */
package com.argentroom.app.camera

import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.settings.*
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.silverphase.spClickable
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
internal fun GridOverlay(mode: GridMode) {
    if (mode == GridMode.OFF) return
    Canvas(Modifier.fillMaxSize()) {
        // MobileCameraView.compositionGuides: thirds, or the golden section (3 - sqrt 5) / 2.
        val d = if (mode == GridMode.GOLDEN) ((3.0 - sqrt(5.0)) / 2.0).toFloat() else 1f / 3f
        for (pass in 0..1) {
            val color = if (pass == 0) SpStyle.ink.copy(alpha = 0.28f) else SpStyle.primary.copy(alpha = 0.35f)
            val w = if (pass == 0) 2.dp.toPx() else 1.dp.toPx()
            for (f in floatArrayOf(d, 1f - d)) {
                drawLine(color, Offset(size.width * f, 0f), Offset(size.width * f, size.height), strokeWidth = w)
                drawLine(color, Offset(0f, size.height * f), Offset(size.width, size.height * f), strokeWidth = w)
            }
        }
    }
}

@Composable
internal fun BoxScope.LevelOverlay(rotation: Float) {
    val ctx = LocalContext.current
    val studioTouch = rememberSpHaptics()
    var roll by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(ctx) {
        val sensors = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                // Too flat (facing up/down) to read a horizon: hide, as iOS does under 0.2 g.
                roll = if (hypot(x, y) > 0.2f * SensorManager.GRAVITY_EARTH) {
                    val r = Math.toDegrees(atan2(-x.toDouble(), y.toDouble())).toFloat()
                    kotlin.math.round(r * 2f) / 2f
                } else {
                    null
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) sensors?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sensors?.unregisterListener(listener) }
    }
    val r = roll ?: return
    val levelAngle = -Math.IEEEremainder(r.toDouble(), 90.0).toFloat()
    var wasAligned by remember { mutableStateOf(false) }
    val aligned = levelAligned(wasAligned, levelAngle)
    val reduce = LocalSpReduceMotion.current
    val displayAngle by animateFloatAsState(
        if (aligned) 0f else levelAngle,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(90),
        label = "levelAngle",
    )
    val barColor by animateColorAsState(
        if (aligned) SpStyle.accent else SpStyle.primary,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(110),
        label = "levelColor",
    )
    LaunchedEffect(aligned) {
        if (aligned && !wasAligned) studioTouch.select()
        wasAligned = aligned
    }
    Row(
        Modifier.align(Alignment.Center).rotate(rotation),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(18.dp, 2.dp).clip(CircleShape).background(SpStyle.primary.copy(alpha = 0.6f)))
        Box(
            Modifier
                .size(38.dp, 2.dp)
                .rotate(displayAngle)
                .clip(CircleShape)
                .background(barColor),
        )
        Box(Modifier.size(18.dp, 2.dp).clip(CircleShape).background(SpStyle.primary.copy(alpha = 0.6f)))
    }
}

// PreviewView supplies physical (left, top) pixels, independent of the
// interface language. These two overlays are children of a *centred* Box.
// Anchor to the physical top left before applying any absolute offset.
private fun Float.fitInside(length: Int, margin: Float): Float =
    if (length < 2f * margin) length * .5f else coerceIn(margin, length - margin)

/** Position the actual measured label, including its rotated footprint.
 * A fixed offset crops long translations and tall type near the corners. */
private fun Modifier.focusLabel(point: Offset, frame: IntSize, rotation: Float) = layout { measurable, constraints ->
    val text = measurable.measure(constraints)
    val r = Math.toRadians(rotation.toDouble())
    val c = abs(cos(r)).toFloat()
    val s = abs(sin(r)).toFloat()
    val halfW = .5f * (text.width * c + text.height * s)
    val halfH = .5f * (text.height * c + text.width * s)
    val pad = 2.dp.toPx()
    val arm = 37.dp.toPx() + halfH
    val x = point.x.fitInside(frame.width, halfW + pad)
    val below = point.y - arm < halfH + pad && point.y < frame.height * .5f
    val y = (point.y + if (below) arm else -arm).fitInside(frame.height, halfH + pad)
    layout(text.width, text.height) {
        text.place((x - text.width * .5f).roundToInt(), (y - text.height * .5f).roundToInt())
    }
}

/** Four separated brackets while seeking. A confirmed hold closes them.
 * The dark keyline keeps the amber readable against a bright subject. */
private fun Modifier.splitReticle(tint: () -> Color, closure: () -> Float) = drawWithCache {
    val hair = 1.5.dp.toPx().coerceAtLeast(1f)
    val inset = hair
    val openLeg = 12.dp.toPx().coerceAtMost(size.minDimension * .5f)
    val closedLeg = size.minDimension * .5f
    val marks = Path()
    val contrast = Stroke(width = hair * 2f)
    val index = Stroke(width = hair)
    onDrawBehind {
        // Do not recompose/relayout the viewfinder for the mechanical
        // closing brackets. Read the interruptible spring in the draw phase.
        val leg = openLeg + (closedLeg - openLeg) * closure().coerceIn(0f, 1f)
        marks.reset()
        for (i in 0..3) {
            val left = i == 0 || i == 3
            val top = i < 2
            val x = if (left) inset else size.width - inset
            val y = if (top) inset else size.height - inset
            marks.moveTo(if (left) leg else size.width - leg, y)
            marks.lineTo(x, y)
            marks.lineTo(x, if (top) leg else size.height - leg)
        }
        drawPath(marks, SpStyle.ink.copy(alpha = .54f), style = contrast)
        drawPath(marks, tint(), style = index)
    }
}

@Composable
internal fun BoxScope.FocusOverlay(
    point: Offset?,
    reading: FocusReading,
    frame: IntSize,
    tick: Int,
    dragging: Boolean,
    ev: Float,
    rotation: Float,
    reduceMotion: Boolean,
    sensorEv: Float? = null,
    adjustingSensor: Boolean = false,
) {
    val tap = point ?: return
    if (frame.width <= 0 || frame.height <= 0 || !tap.x.isFinite() || !tap.y.isFinite()) return
    val locked = reading.heldPoint()
    val density = LocalDensity.current
    // Clamp only the visible index, never CameraX's original metering point.
    val margin = with(density) { 30.dp.toPx() }
    val p = Offset(tap.x.fitInside(frame.width, margin), tap.y.fitInside(frame.height, margin))
    val room = min(min(p.x, frame.width - p.x), min(p.y, frame.height - p.y))
    val amplitude = (room / margin).coerceIn(1f, 1.25f)
    val pulse = remember { Animatable(1f) }
    var dim by remember { mutableStateOf(false) }
    LaunchedEffect(tick, reduceMotion) {
        dim = false
        if (reduceMotion) pulse.snapTo(1f)
        else {
            pulse.snapTo(1.25f)
            pulse.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 600f))
        }
        delay(2600)
        dim = true
    }
    val targetAlpha = if (dim && !dragging && !locked) .45f else 1f
    val alpha by animateFloatAsState(targetAlpha, if (reduceMotion) tween(0) else SpMotion.easeOut(200), label = "focusAlpha")
    val boxPx = with(density) { 56.dp.toPx() }
    // CameraX gives us physical view coordinates. Compose places the box
    // from the layout start; convert only the origin, never the AF target.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val x0 = (p.x - boxPx / 2f).roundToInt()
    val xStart = if (rtl) frame.width - boxPx.roundToInt() - x0 else x0
    val tint = when (reading) {
        FocusReading.REJECTED -> SpStyle.destructive
        FocusReading.SEARCHING -> SpStyle.primary
        else -> SpStyle.accent
    }
    val targetClosure = if (locked) 1f else 0f
    val closure = animateFloatAsState(targetClosure,
        if (reduceMotion) SpMotion.snap() else SpMotion.smooth028(.001f), label = "focusBrackets")
    val reticleTint = animateColorAsState(tint,
        if (reduceMotion) SpMotion.snap() else SpMotion.easeOut(125), label = "focusTint")
    Box(
        Modifier
            .align(Alignment.TopStart)
            .offset { IntOffset(xStart, (p.y - boxPx / 2f).roundToInt()) }
            .size(56.dp)
            .graphicsLayer {
                scaleX = if (reduceMotion) 1f else min(amplitude, pulse.value)
                scaleY = scaleX
                this.alpha = if (reduceMotion) targetAlpha else alpha
            }
            // Switching the preference mid-spring does not necessarily
            // restart animate*AsState when its target stays the same.
            // Read the real state immediately in reduced-motion mode.
            .splitReticle({ if (reduceMotion) tint else reticleTint.value },
                { if (reduceMotion) targetClosure else closure.value }),
    ) {
        if (!locked && frame.width >= 2f * boxPx) {
            // Use physical exposure when supported. Swing to the inside
            // of the gate near its right edge, even in an RTL interface.
            val atStart = (p.x > frame.width - boxPx * 1.1f) != rtl
            val travel = if (ev >= 0f) SpCameraDevelop.EV_MAX else -SpCameraDevelop.EV_MIN
            val offsetDp = (-((sensorEv ?: ev) / travel).coerceIn(-1f, 1f) * 22f).dp
            SpCamGlyphIcon(
                SpCamGlyph.SUN, SpStyle.accent,
                Modifier
                    .align(if (atStart) Alignment.CenterStart else Alignment.CenterEnd)
                    .offset { IntOffset(if (atStart) -18.dp.roundToPx() else 18.dp.roundToPx(), offsetDp.roundToPx()) }
                    .size(12.dp),
            )
        }
    }
    val badge = when {
        adjustingSensor && sensorEv != null -> stringResource(R.string.camera_drive_sensor_badge, formatSensorEv(sensorEv))
        dragging -> stringResource(R.string.spcam_ev_badge, formatEv(ev))
        reading==FocusReading.METER_ONLY_HELD -> stringResource(R.string.camera_focus_meter_only_held)
        reading==FocusReading.METER_ONLY -> stringResource(R.string.camera_focus_meter_only)
        locked -> stringResource(R.string.camera_drive_held)
        reading == FocusReading.REJECTED -> stringResource(R.string.camera_drive_focus_rejected)
        reading == FocusReading.SEARCHING -> stringResource(R.string.camera_drive_focus_pending)
        else -> null
    }
    if (badge != null) {
        // Localized status may be longer than one line at accessibility
        // sizes. Budget from the actual rotated finder, not a fixed 144dp
        // clip. During a quarter-turn transition the smaller axis is safe.
        val radians = Math.toRadians(rotation.toDouble())
        val axis = when {
            abs(cos(radians)) > .98 -> frame.width
            abs(sin(radians)) > .98 -> frame.height
            else -> min(frame.width, frame.height)
        }
        val badgeWidth = with(density) { (axis.toDp() - 8.dp).coerceIn(24.dp, 200.dp) }
        Row(
            Modifier
                // focusLabel places its child in physical image coordinates.
                .align(if (rtl) Alignment.TopEnd else Alignment.TopStart)
                .focusLabel(p, frame, rotation)
                .widthIn(max = badgeWidth)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .rotate(rotation)
                .clip(RoundedCornerShape(9.dp))
                .background(SpStyle.ink.copy(alpha = 0.75f))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (locked) {
                val meterGlyph = with(density) { 10.sp.toDp().coerceIn(10.dp, 22.dp) }
                SpCamGlyphIcon(SpCamGlyph.METERING, SpStyle.accent, Modifier.size(meterGlyph))
            }
            Text(
                badge, style = SpDesign.badge, color = tint, textAlign = TextAlign.Center,
                modifier = Modifier.padding(start = if (locked) 3.dp else 0.dp),
            )
        }
    }
}

@Composable
internal fun SpCameraNotice(title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 340.dp)
                .spChromeSurface(radius = 20.dp)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SpCamGlyphIcon(SpCamGlyph.FLIP, SpStyle.secondaryText, Modifier.size(28.dp))
            Text(title, style = SpDesign.panelTitle, textAlign = TextAlign.Center)
            Text(body, style = SpDesign.panelSummary, color = SpStyle.secondaryText, textAlign = TextAlign.Center)
            if (action != null) {
                Text(
                    action,
                    style = SpDesign.selectedValue.copy(fontSize = 14.sp),
                    color = SpStyle.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clip(CircleShape)
                        .background(SpStyle.accent)
                        .spClickable(role = Role.Button, onClick = onAction)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Gestures: tap = focus, long press = keep the metering point, vertical drag = film exposure, pinch = zoom
// ---------------------------------------------------------------------------------------------

@Composable
internal fun Modifier.finderGestures(
    session: Any?,
    enabled: Boolean,
    onTap: (Offset) -> Unit,
    onLongPress: (Offset) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onZoom: (Float) -> Unit,
    onDragStart: (Offset) -> Unit = {},
    onGestureCancel: () -> Unit = {},
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onLongPress)
    val beginDrag by rememberUpdatedState(onDragStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onDragEnd)
    val cancelGesture by rememberUpdatedState(onGestureCancel)
    val zoom by rememberUpdatedState(onZoom)
    return pointerInput(session, enabled) {
        if (!enabled) return@pointerInput
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // A parent can claim this down after our Main pass. Do not arm a tap
                // or the hold timer for that stream, even if a later up is unconsumed.
                if (down.isConsumed || awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) {
                    return@awaitEachGesture
                }
                val slop = viewConfiguration.touchSlop
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                val downAt = SystemClock.uptimeMillis()
                // 0 undecided, 1 exposure drag, 2 zoom, 3 ignored pan, 4 long-pressed
                var mode = 0
                var total = Offset.Zero
                var cleanRelease=false
                var lastSpan = 0f
                var first: PointerId? = null
                var second: PointerId? = null
                while (true) {
                    val remaining = longPressMs - (SystemClock.uptimeMillis() - downAt)
                    val event = if (mode == 0 && remaining > 0) {
                        withTimeoutOrNull(remaining) { awaitPointerEvent() }
                    } else if (mode == 0) {
                        null
                    } else {
                        awaitPointerEvent()
                    }
                    if (event == null) {
                        mode = 4
                        hold(down.position)
                        continue
                    }
                    // ACTION_CANCEL becomes consumed synthetic releases in Compose.
                    // A recognizer also loses ownership when another layer takes over.
                    if (event.changes.any { it.isConsumed }) break
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) {
                        cleanRelease=true
                        if (mode == 0) {
                            val up = awaitPointerEvent(PointerEventPass.Final).changes.singleOrNull()
                            if (up != null && up.id == down.id && up.changedToUp() &&
                                (up.position - down.position).getDistance() <= slop
                            ) tap(down.position)
                        }
                        break
                    }
                    if (pressed.size >= 2) {
                        if (mode == 1) end()
                        mode = 2
                        val a = pressed[0]
                        val b = pressed[1]
                        val span = (a.position - b.position).getDistance()
                        // A third finger replacing either partner changes geometry, not
                        // magnification. Rebase on the pair, not the pointer count.
                        val samePair = (first == a.id && second == b.id) || (first == b.id && second == a.id)
                        if (samePair && lastSpan > 0f && span.isFinite() && span > 0f && span != lastSpan) {
                            val factor = span / lastSpan
                            if (factor.isFinite() && factor > 0f) zoom(factor)
                        }
                        first = a.id
                        second = b.id
                        lastSpan = if (span.isFinite()) span else 0f
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    if (mode == 2) {
                        lastSpan = 0f
                        continue
                    }
                    val change = pressed.first()
                    if (change.id != down.id) break
                    val delta = change.positionChange()
                    total += delta
                    if (mode == 0 && total.getDistance() > slop) {
                        mode = if (abs(total.y) > abs(total.x)) 1 else 3
                        if (mode == 1) beginDrag(down.position)
                    }
                    if (mode == 1) {
                        drag(delta.y)
                        change.consume()
                    } else if (mode == 0 && awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) {
                        break
                    }
                }
                if(!cleanRelease)cancelGesture()
                end()
            }
        } finally {
            cancelGesture()
            // Release transient drag state if the view disappears mid-touch.
            end()
        }
    }
}

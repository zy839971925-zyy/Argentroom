// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.ui.glassPalette
import com.argentroom.app.ui.LiquidToolbarRow
import com.argentroom.app.ui.LiquidToolbar
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.silverphase.spClickable

/** Slots keep a single set of camera controls and one instance of PreviewView.
 * Use the *available* inset window, not the orientation of the sensor. In a
 * short window the stock strip floats just as in portrait. */
@Composable
internal fun CameraBench(
    modifier: Modifier,
    back: @Composable () -> Unit,
    tools: @Composable () -> Unit,
    status: @Composable () -> Unit,
    finder: @Composable BoxScope.(landscape: Boolean) -> Unit,
    optics: @Composable () -> Unit,
    strip: @Composable () -> Unit,
    latest: @Composable () -> Unit,
    shutter: @Composable () -> Unit,
    film: @Composable () -> Unit,
    index: Long = 0,
    square: Boolean = false,
    reduce: Boolean = false,
    filmEv: Float? = null,
    dragging: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val side = maxWidth >= 470.dp && maxWidth > maxHeight
        val typeScale = LocalDensity.current.fontScale
        val showIndex = maxHeight >= 300.dp
        val actionWidth = SpDesign.hitSize * 6
        val legendWidth = maxWidth - actionWidth - 40.dp
        val headerRoom = legendWidth >= 48.dp * typeScale
        val titleRoom = legendWidth >= 94.dp * typeScale
        if (side) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.width(68.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    back()
                    LiquidToolbar(Modifier.padding(vertical = 3.dp), vertical = true) { Column { tools() } }
                    if (showIndex) CameraEngraving(index, reduce, Modifier, wide = false)
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    status()
                    Hood(Modifier.weight(1f).fillMaxWidth(), true, square, finder, strip, filmEv, dragging, reduce)
                    optics()
                }
                Column(
                    Modifier.width(108.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    latest()
                    shutter()
                    film()
                }
            }
        } else {
            val short = maxHeight < 560.dp
            val narrow = maxWidth < 304.dp
            val scrollTools = maxWidth < actionWidth + (if (narrow) 8.dp else 32.dp)
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (narrow) 4.dp else 12.dp).padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    back()
                    if (headerRoom) {
                        CameraEngraving(
                            index, reduce, Modifier.weight(1f).padding(start = 8.dp, end = 4.dp),
                            wide = titleRoom,
                        )
                    } else Spacer(Modifier.weight(1f))
                    LiquidToolbarRow(
                        Modifier.padding(horizontal = if (narrow) 0.dp else 4.dp)
                            .then(if (scrollTools) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                        alignment = Alignment.CenterVertically,
                    ) { tools() }
                }
                status()
                Hood(Modifier.weight(1f).fillMaxWidth(), false, square, finder, strip, filmEv, dragging, reduce)
                optics()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (narrow) 4.dp else 12.dp)
                        .padding(top = 4.dp, bottom = if (short) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { latest() }
                    shutter()
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { film() }
                }
            }
        }
    }
}

/** The film drawer never takes space from PreviewView: opening it must not
 * change framing, trigger a stream resize, or move a held metering point. */
@Composable
private fun Hood(
    modifier: Modifier, landscape: Boolean, square: Boolean,
    finder: @Composable BoxScope.(Boolean) -> Unit, strip: @Composable () -> Unit,
    filmEv: Float?, dragging: Boolean, reduce: Boolean,
) {
    val plates = remember(landscape, square) { Modifier.foldHood(landscape, square) }
    Box(modifier.then(plates), contentAlignment = Alignment.Center) {
        if (filmEv != null && filmEv.isFinite()) FilmIndex(landscape, square, filmEv, dragging, reduce)
        Box(Modifier.fillMaxSize().padding(HOOD_RAIL), contentAlignment = Alignment.Center) {
            finder(landscape)
        }
        Box(Modifier.align(Alignment.BottomCenter).background(SpStyle.canvas.copy(alpha = .96f))) {
            strip()
        }
    }
}

/** Off → three seconds → ten seconds. The button is reachable by TalkBack
 * even when the window is too narrow to show a textual timer label. */
@Composable
internal fun CameraTimerButton(timer: ShotDelay, enabled: Boolean, rotation: Float, onClick: () -> Unit) {
    val off = timer == ShotDelay.NOW
    val reduce = LocalSpReduceMotion.current
    val label = if (off) stringResource(R.string.camera_drive_timer_off)
        else stringResource(R.string.camera_drive_timer_delay, timer.seconds)
    val palette = glassPalette()
    val color = if (!enabled) palette.ink.copy(alpha = .38f) else if (off) palette.ink else palette.accent
    Box(
        Modifier.size(SpDesign.hitSize).spClickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label }.rotate(rotation),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp)) {
            val w = 1.55.dp.toPx()
            drawCircle(color, size.width * .405f, style = Stroke(w))
            drawLine(color, Offset(size.width * .43f, 0f), Offset(size.width * .57f, 0f), w, StrokeCap.Round)
        }
        AnimatedContent(
            targetState = timer,
            transitionSpec = {
                if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (scaleIn(SpMotion.pop(), initialScale = 0.78f) + fadeIn(SpMotion.easeOut(120)))
                    .togetherWith(scaleOut(SpMotion.easeOut(90), targetScale = 0.80f) + fadeOut(SpMotion.easeOut(90)))
            },
            label = "timerButtonFace",
        ) { state ->
            if (state == ShotDelay.NOW) {
                Canvas(Modifier.size(22.dp)) {
                    val w = 1.55.dp.toPx()
                    drawLine(color, center, Offset(center.x, size.height * .25f), w, StrokeCap.Round)
                    drawLine(color, center, Offset(size.width * .68f, size.height * .6f), w, StrokeCap.Round)
                }
            } else {
                Text(state.seconds.toString(), style = SpDesign.badge, fontSize = 10.sp, color = color)
            }
        }
    }
}

@Composable
internal fun CameraCountdown(seconds: Int, rotation: Float, onClick: () -> Unit) {
    val label = stringResource(R.string.camera_drive_timer_cancel, seconds)
    val reduce = LocalSpReduceMotion.current
    Column(
        Modifier.rotate(rotation).spChromeSurface(radius = 18.dp)
            .spClickable(onClick = onClick)
            .semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            }
            .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AnimatedContent(
            targetState = seconds,
            transitionSpec = {
                if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (scaleIn(SpMotion.pop(), initialScale = 0.80f) + fadeIn(SpMotion.easeOut(120)))
                    .togetherWith(scaleOut(SpMotion.easeOut(90), targetScale = 0.86f) + fadeOut(SpMotion.easeOut(90)))
            },
            label = "countdownTick",
        ) { tick ->
            Text(
                tick.toString(), color = SpStyle.primary, fontSize = 36.sp,
                fontWeight = FontWeight.Light, lineHeight = 40.sp,
                style = SpDesign.label.copy(fontFeatureSettings = "tnum"),
            )
        }
        Text(stringResource(R.string.camera_drive_cancel), color = SpStyle.accent, style = SpDesign.label)
    }
}

/** Camera AE belongs with metering, but remains distinct from the film
 * exposure that is applied to the original by the native engine. */
@Composable
internal fun SensorSteps(sensor: SensorExposure, pending: Boolean, change: (Int) -> Unit) {
    HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
    Column(Modifier.widthIn(max = 282.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.camera_drive_sensor), style = SpDesign.sectionTitle, color = glassPalette().ink)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val down = stringResource(R.string.camera_drive_camera_step_down)
            val up = stringResource(R.string.camera_drive_camera_step_up)
            val reset = stringResource(R.string.camera_drive_sensor_reset)
            val value = stringResource(R.string.camera_drive_sensor_badge, formatSensorEv(sensor.ev))
            MeterKey(false, sensor.canDecrease && !pending, down) { change(sensor.index - 1) }
            Box(
                Modifier.weight(1f).spClickable(!pending && sensor.index != 0) { change(0) }
                    .semantics { contentDescription = reset }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(value, color = glassPalette().accent, style = SpDesign.label, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            MeterKey(true, sensor.canIncrease && !pending, up) { change(sensor.index + 1) }
        }
        Text(stringResource(R.string.camera_drive_sensor_info), color = glassPalette().ink.copy(alpha = .74f), style = SpDesign.help)
    }
}

internal fun formatSensorEv(ev: Float): String =
    java.lang.String.format(java.util.Locale.ROOT, "%+.2f", ev)

@Composable
private fun MeterKey(plus: Boolean, enabled: Boolean, description: String, click: () -> Unit) {
    Box(
        Modifier.size(SpDesign.hitSize).spClickable(enabled = enabled, onClick = click)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val tint = glassPalette().ink.copy(alpha = if (enabled) 1f else .38f)
        Canvas(Modifier.size(14.dp)) {
            val stroke = 1.8.dp.toPx()
            drawLine(tint, Offset(0f, center.y), Offset(size.width, center.y), stroke, StrokeCap.Round)
            if (plus) drawLine(tint, Offset(center.x, 0f), Offset(center.x, size.height), stroke, StrokeCap.Round)
        }
    }
}

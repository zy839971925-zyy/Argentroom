// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.ImageCapture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.spControlId

internal enum class CameraSection(val label: Int) {
    SHOOT(R.string.finder_tab_shoot), VIEW(R.string.finder_tab_view), EDGE(R.string.finder_tab_edge),
    DEVELOP(R.string.finder_tab_develop), SENSOR(R.string.finder_tab_sensor), SAVED(R.string.finder_tab_saved)
}

internal data class FinderPreferences(
    val front: Boolean, val raw: Boolean, val quick: Boolean, val flash: Int?, val timer: ShotDelay,
    val metering: SpCameraMetering, val grid: GridMode, val level: Boolean, val square: Boolean,
    val monitor: Boolean, val preview: Boolean, val assumeSdr: Boolean?,
) {
    fun forExperiment() = copy(raw=true, quick=false, flash=flash?.let { ImageCapture.FLASH_MODE_OFF })
}

@Composable
internal fun CameraSectionPicker(current: CameraSection, choose: (CameraSection) -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 520 || LocalDensity.current.fontScale > 1.35f
    val scroll = rememberScrollState()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CameraSection.entries.chunked(if(compact) 6 else 3).forEach { group ->
            Row(if(compact) Modifier.horizontalScroll(scroll) else Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (section in group) {
                    val active = section == current
                    Surface(onClick = { choose(section) }, shape = RoundedCornerShape(13.dp),
                        modifier = (if(compact) Modifier.widthIn(min=76.dp) else Modifier.weight(1f))
                            .heightIn(min=46.dp).spControlId("finder_section_"+section.name)
                            .semantics { selected = active },
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if(active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) {
                        Box(Modifier.padding(horizontal=6.dp, vertical=5.dp), contentAlignment=Alignment.Center) {
                            Text(stringResource(section.label), style=MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceStrip(title: Int, options: List<Pair<T,String>>, current: T, change: (T)->Unit) {
    Text(stringResource(title), style=MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for ((choice,label) in options) FilterChip(selected=current==choice,
            onClick={change(choice)},label={ Text(label) })
    }
}

@Composable
internal fun ShootingChoices(s: FinderPreferences, change: (FinderPreferences) -> Unit) {
    if (!s.front) ChoiceStrip(R.string.finder_source, listOf(
        "raw" to "RAW", "jpeg" to "JPEG", "quick" to stringResource(R.string.cam_quick)),
        if(s.quick) "quick" else if(s.raw) "raw" else "jpeg") { value ->
        change(s.copy(quick=value=="quick",raw=if(value=="quick")s.raw else value=="raw"))
    } else Text(stringResource(R.string.camera_front_jpeg_only), style=MaterialTheme.typography.bodyMedium)
    if (s.flash != null) ChoiceStrip(R.string.spcam_flash, listOf(
        ImageCapture.FLASH_MODE_OFF to stringResource(R.string.spcam_flash_off),
        ImageCapture.FLASH_MODE_AUTO to stringResource(R.string.spcam_flash_auto),
        ImageCapture.FLASH_MODE_ON to stringResource(R.string.spcam_flash_on)),s.flash) { change(s.copy(flash=it)) }
    ChoiceStrip(R.string.finder_delay, ShotDelay.entries.map {
        it to if(it == ShotDelay.NOW) stringResource(R.string.finder_now) else "${it.seconds} s"
    }, s.timer) { change(s.copy(timer=it)) }
    ChoiceStrip(R.string.spcam_metering,SpCameraMetering.entries.map { it to stringResource(it.labelRes) },
        s.metering) { change(s.copy(metering=it)) }
}

@Composable
internal fun FinderChoices(s: FinderPreferences, change: (FinderPreferences) -> Unit) {
    ChoiceStrip(R.string.spcam_composition, listOf(
        GridMode.OFF to stringResource(R.string.spcam_grid_off),
        GridMode.THIRDS to stringResource(R.string.spcam_grid_thirds),
        GridMode.GOLDEN to stringResource(R.string.spcam_grid_golden)),s.grid) { change(s.copy(grid=it)) }
    CaptureOutputSwitch(stringResource(R.string.spcam_level),s.level) { change(s.copy(level=it)) }
    CaptureOutputSwitch(stringResource(R.string.camera_drive_square_hint),s.square) { change(s.copy(square=it)) }
    CaptureOutputSwitch(stringResource(R.string.cam_meter_toggle),s.monitor) { change(s.copy(monitor=it)) }
    CaptureOutputSwitch(stringResource(R.string.camera_live_look_toggle),s.preview) { change(s.copy(preview=it)) }
    if (s.preview && s.assumeSdr != null) {
        CaptureOutputSwitch(stringResource(R.string.camera_live_look_assume_unknown),s.assumeSdr) { change(s.copy(assumeSdr=it)) }
        Text(stringResource(R.string.camera_live_look_assume_unknown_note),style=MaterialTheme.typography.bodySmall)
    }
}

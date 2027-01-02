// SPDX-License-Identifier: GPL-3.0-or-later
// Flash, metering, composition and explicit source-format menu controls.
@file:JvmName("SpCameraControlsKt")
@file:JvmMultifileClass

package com.argentroom.app.camera

import androidx.camera.core.ImageCapture
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.spClickable
import com.argentroom.app.silverphase.spPressable
import com.argentroom.app.ui.StudioDropdown
import com.argentroom.app.ui.StudioDropdownItem
import com.argentroom.app.ui.StudioMenuAnchor
import com.argentroom.app.ui.glassPalette
import kotlin.math.max

@Composable
internal fun FlashButton(mode: Int, enabled: Boolean, rotation: Float, onClick: () -> Unit) {
    val reduce = LocalSpReduceMotion.current
    val palette = glassPalette()
    val value = stringResource(
        when (mode) {
            ImageCapture.FLASH_MODE_ON -> R.string.spcam_flash_on
            ImageCapture.FLASH_MODE_AUTO -> R.string.spcam_flash_auto
            else -> R.string.spcam_flash_off
        },
    )
    val title = stringResource(R.string.spcam_flash)
    val selected = mode != ImageCapture.FLASH_MODE_OFF
    val color = when {
        !enabled -> palette.ink.copy(alpha = .38f)
        selected -> palette.accent
        else -> palette.ink.copy(alpha = 0.9f)
    }
    Box(
        Modifier
            .size(SpDesign.hitSize)
            .spClickable(enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = title
                stateDescription = value
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (scaleIn(SpMotion.pop(), initialScale = 0.82f) + fadeIn(SpMotion.easeOut(120)))
                    .togetherWith(scaleOut(SpMotion.easeOut(90), targetScale = 0.85f) + fadeOut(SpMotion.easeOut(90)))
            },
            label = "flashGlyph",
        ) { currentMode ->
            val glyph = when (currentMode) {
                ImageCapture.FLASH_MODE_ON -> SpCamGlyph.BOLT
                ImageCapture.FLASH_MODE_AUTO -> SpCamGlyph.BOLT_AUTO
                else -> SpCamGlyph.BOLT_SLASH
            }
            SpCamGlyphIcon(glyph, color, Modifier.size(SpDesign.glyphSize).rotate(rotation))
        }
    }
}

@Composable
internal fun MeteringMenu(
    value: SpCameraMetering, enabled: Boolean, rotation: Float,
    sensor: SensorExposure?, changing: Boolean, onSensor: (Int) -> Unit,
    recording:Boolean=false, recordedFilmMeter:CaptureDevelopExposure?=null,
    onChange: (SpCameraMetering) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(value.labelRes)
    StudioMenuAnchor(Modifier.semantics { stateDescription = label }) {
        SpCamButton(
            title = stringResource(R.string.spcam_metering), glyph = SpCamGlyph.METERING, enabled = enabled,
            rotation = rotation, selected = value != SpCameraMetering.OFF,
        ) { open = true }
        StudioDropdown(expanded = open, onDismissRequest = { open = false }) {
            Text(
                stringResource(R.string.spcam_metering),
                style = SpDesign.sectionTitle, color = glassPalette().ink,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if(recording) FilmMeterReadout(recordedFilmMeter)
            for (m in SpCameraMetering.entries) {
                StudioDropdownItem(
                    text = { Text(stringResource(m.labelRes), style = SpDesign.parameter, color = glassPalette().ink) },
                    leadingIcon = { CheckSlot(m == value) },
                    onClick = { onChange(m); open = false },
                )
            }
            Text(
                stringResource(R.string.spcam_metering_note),
                style = SpDesign.help, color = glassPalette().ink.copy(alpha = .74f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 260.dp),
            )
            if (sensor != null && enabled) SensorSteps(sensor, changing, onSensor)
        }
    }
}

@Composable
internal fun CompositionMenu(
    grid: GridMode,
    level: Boolean,
    enabled: Boolean,
    rotation: Float,
    onGrid: (GridMode) -> Unit,
    onLevel: (Boolean) -> Unit,
    /** "Prefer RAW capture", or null when the bound camera cannot capture RAW. */
    raw: Boolean? = null,
    onRaw: (Boolean) -> Unit = {},
    /** A live prediction, not a promise; the proof table shows the actual decode. */
    nativeFraming: Boolean = false,
    quick: Boolean = false,
    onQuick: (() -> Unit)? = null,
    monitor: Boolean = false,
    onMonitor: (() -> Unit)? = null,
    lenses: List<CameraHardwareLens> = emptyList(),
    selectedLens: CameraHardwareLens? = null,
    onLens: (CameraHardwareLens?) -> Unit = {},
    onArchive: (() -> Unit)? = null,
    frontJpegOnly: Boolean = false,
    liveLook:Boolean=false,
    onLiveLook:(()->Unit)?=null,
    unknownSdrAssumed:Boolean=false,
    onAssumeUnknownSdr:(()->Unit)?=null,
    nativeRawCandidate: Boolean = false,
) {
    var open by remember(enabled, raw != null) { mutableStateOf(false) }
    // Reset the subpage when opening a fresh menu, not during the closing animation.
    var finderPage by remember(enabled, raw != null) { mutableStateOf(false) }
    var previewHelp by remember { mutableStateOf(false) }
    if (previewHelp) androidx.compose.material3.AlertDialog(
        onDismissRequest = { previewHelp = false },
        title = { Text(stringResource(R.string.camera_live_look_toggle)) },
        text = { Text(stringResource(R.string.camera_live_look_note)) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { previewHelp = false }) {
            Text(stringResource(R.string.screen_close))
        } },
    )
    val aids = grid != GridMode.OFF || level || monitor || liveLook
    StudioMenuAnchor {
        if (raw == null) {
            SpCamButton(
                title = stringResource(R.string.spcam_composition), glyph = SpCamGlyph.GRID, enabled = enabled,
                rotation = rotation, selected = aids,
            ) { finderPage = false; open = true }
        } else {
            CameraOriginalGate(raw, nativeFraming, nativeRawCandidate, aids, enabled, rotation, quick) { finderPage = false; open = true }
        }
        StudioDropdown(expanded = open && enabled, onDismissRequest = { open = false }, pageKey = finderPage) {
            if (raw != null && !finderPage) Text(stringResource(R.string.finder_source), style=SpDesign.sectionTitle,
                color=glassPalette().ink,modifier=Modifier.padding(horizontal=16.dp,vertical=8.dp))
            if(frontJpegOnly)Text(stringResource(R.string.camera_front_jpeg_only),style=SpDesign.help,
                color=glassPalette().ink.copy(alpha=.74f),
                modifier=Modifier.padding(horizontal=16.dp,vertical=8.dp).widthIn(max=248.dp))
            if (raw != null && !finderPage) {
                // Choosing the active setting must not rebuild the capture session
                // (and potentially lose a manual focus or zoom).
                for (choice in listOf(true, false)) {
                    val checked = !quick && choice == raw
                    val label = if (choice) R.string.spcam_prefer_raw else R.string.camera_source_jpeg
                    StudioDropdownItem(
                        text = { Text(stringResource(label), style = SpDesign.parameter, color = glassPalette().ink) },
                        leadingIcon = { CheckSlot(checked) },
                        modifier = Modifier.semantics { selected = checked },
                        onClick = {
                            open = false
                            if (enabled && !checked) onRaw(choice)
                        },
                    )
                }
            }
            if (onQuick != null && !finderPage) {
                StudioDropdownItem(
                    text = { Text(stringResource(R.string.cam_quick), style = SpDesign.parameter, color = glassPalette().ink) },
                    leadingIcon = { CheckSlot(quick) },
                    modifier = Modifier.semantics { selected = quick },
                    onClick = { open = false; if (enabled && (!quick || raw == null)) onQuick() },
                )
            }
            if (raw != null && !finderPage) {
                HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
                StudioDropdownItem(
                    text = { Text(stringResource(R.string.finder_tab_view), style = SpDesign.parameter) },
                    leadingIcon = { SpGlyphIcon(SpGlyph.GRID, glassPalette().ink, Modifier.size(18.dp)) },
                    trailingIcon = { SpGlyphIcon(SpGlyph.CHEVRON_RIGHT, glassPalette().ink, Modifier.size(14.dp)) },
                    onClick = { finderPage = true },
                )
                if (onArchive != null) StudioDropdownItem(
                    text = { Text(stringResource(R.string.camera_archive_title), style = SpDesign.parameter) },
                    leadingIcon = { SpGlyphIcon(SpGlyph.PHOTO, glassPalette().ink, Modifier.size(18.dp)) },
                    onClick = { open = false; if (enabled) onArchive() },
                )
                return@StudioDropdown
            }
            if (finderPage) StudioDropdownItem(
                text = { Text(stringResource(R.string.finder_source), style = SpDesign.parameter) },
                leadingIcon = { SpGlyphIcon(SpGlyph.BACK, glassPalette().ink, Modifier.size(16.dp)) },
                onClick = { finderPage = false },
            )
            HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
            Text(stringResource(R.string.finder_tab_view),style=SpDesign.sectionTitle,color=glassPalette().ink,
                modifier=Modifier.padding(horizontal=16.dp,vertical=8.dp))
            if (onLiveLook != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StudioDropdownItem(
                        text = { Text(stringResource(R.string.camera_live_look_toggle), style = SpDesign.parameter, color = glassPalette().ink) },
                        leadingIcon = { CheckSlot(liveLook) },
                        modifier = Modifier.weight(1f).semantics { selected = liveLook },
                        onClick = { open = false; if (enabled) onLiveLook() },
                    )
                    androidx.compose.material3.IconButton(onClick = { open = false; previewHelp = true }) {
                        androidx.compose.material3.Icon(com.argentroom.app.ui.MaterialSymbols.Info,
                            contentDescription = stringResource(R.string.widget_help_badge_description, stringResource(R.string.camera_live_look_toggle)),
                            tint = glassPalette().ink, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (onAssumeUnknownSdr != null) {
                StudioDropdownItem(
                    text={Text(stringResource(R.string.camera_live_look_assume_unknown),style=SpDesign.parameter,color=glassPalette().ink)},
                    leadingIcon={CheckSlot(unknownSdrAssumed)},
                    modifier=Modifier.semantics{selected=unknownSdrAssumed},
                    onClick={open=false;if(enabled)onAssumeUnknownSdr()},
                )
                Text(stringResource(R.string.camera_live_look_assume_unknown_note),style=SpDesign.help,
                    color=glassPalette().ink.copy(alpha=.74f),
                    modifier=Modifier.padding(horizontal=16.dp,vertical=6.dp).widthIn(max=248.dp))
            }
            if (onMonitor != null) {
                StudioDropdownItem(
                    text = { Text(stringResource(R.string.cam_meter_toggle), style = SpDesign.parameter, color = glassPalette().ink) },
                    leadingIcon = { CheckSlot(monitor) },
                    modifier = Modifier.semantics { selected = monitor },
                    onClick = { open = false; if (enabled) onMonitor() },
                )
                HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
            }
            if (lenses.isNotEmpty()) {
                Text(stringResource(R.string.camera_lenses), style = SpDesign.help,
                    color = glassPalette().ink.copy(alpha = .74f),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                FinderLensOptions(lenses, selectedLens) { choice ->
                    open = false
                    if (enabled) onLens(choice)
                }
                HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
            }
            val options = listOf(
                GridMode.OFF to R.string.spcam_grid_off,
                GridMode.THIRDS to R.string.spcam_grid_thirds,
                GridMode.GOLDEN to R.string.spcam_grid_golden,
            )
            for ((mode, res) in options) {
                StudioDropdownItem(
                    text = { Text(stringResource(res), style = SpDesign.parameter, color = glassPalette().ink) },
                    leadingIcon = { CheckSlot(mode == grid) },
                    modifier = Modifier.semantics { selected = mode == grid },
                    onClick = { open = false; if (enabled && mode != grid) onGrid(mode) },
                )
            }
            HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
            StudioDropdownItem(
                text = { Text(stringResource(R.string.spcam_level), style = SpDesign.parameter, color = glassPalette().ink) },
                leadingIcon = { CheckSlot(level) },
                modifier = Modifier.semantics { selected = level },
                onClick = { open = false; if (enabled) onLevel(!level) },
            )
            if (raw == null && onArchive != null) {
                HorizontalDivider(color = glassPalette().ink.copy(alpha = .12f))
                StudioDropdownItem(
                    text = { Text(stringResource(R.string.camera_archive_title), style = SpDesign.parameter, color = glassPalette().ink) },
                    onClick = { open = false; if (enabled) onArchive() },
                )
            }
        }
    }
}

/** The format stamp replaces the grid glyph on RAW-capable cameras, never an
 * extra slot in the header. Keep a full-size, labelled button at large type. */
@Composable
private fun CameraOriginalGate(
    preferRaw: Boolean, nativeFraming: Boolean, nativeRawCandidate: Boolean, aids: Boolean, enabled: Boolean,
    rotation: Float, quick: Boolean, onClick: () -> Unit,
) {
    val title = stringResource(R.string.camera_source_title)
    val state = stringResource(
        when {
            quick -> R.string.cam_quick
            !preferRaw -> R.string.camera_source_jpeg
            nativeRawCandidate -> R.string.camera_native_raw_candidate
            nativeFraming -> R.string.spcam_prefer_raw
            else -> R.string.camera_source_fallback
        },
    )
    val palette = glassPalette()
    val color = when {
        !enabled -> palette.ink.copy(alpha = .38f)
        aids -> palette.accent
        else -> palette.ink.copy(alpha = .9f)
    }
    Box(
        modifier = Modifier.size(SpDesign.hitSize)
            .spPressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = title; stateDescription = state },
        contentAlignment = Alignment.Center,
    ) {
        if (LocalDensity.current.fontScale <= 1.35f) {
            val reduce = LocalSpReduceMotion.current
            AnimatedContent(
                targetState = when {
                    quick || !preferRaw -> stringResource(R.string.camera_badge_jpg)
                    nativeRawCandidate -> stringResource(R.string.camera_badge_raw) + "?"
                    nativeFraming -> stringResource(R.string.camera_badge_raw)
                    else -> stringResource(R.string.camera_badge_jpg)
                },
                transitionSpec = {
                    if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else (scaleIn(SpMotion.pop(), initialScale = 0.84f) + fadeIn(SpMotion.easeOut(120)))
                        .togetherWith(scaleOut(SpMotion.easeOut(90), targetScale = 0.86f) + fadeOut(SpMotion.easeOut(90)))
                },
                label = "rawBadge",
            ) { badge ->
                Text(
                    badge,
                    style = SpDesign.badge, color = color, maxLines = 1,
                    modifier = Modifier.rotate(rotation).clearAndSetSemantics { }
                        .border(1.dp, color.copy(alpha = color.alpha * .66f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        } else {
            SpCamGlyphIcon(SpCamGlyph.GRID, color, Modifier.size(SpDesign.glyphSize).rotate(rotation))
        }
    }
}


/** The prior shutter receipt, not an approximation from the current viewfinder. */
@Composable
internal fun FilmMeterReadout(measured:CaptureDevelopExposure?) {
    val actual=measured?.sceneMeterEv
    val label = when {
        measured!=null && actual!=null -> stringResource(R.string.camera_film_meter_last,
            stringResource(measured.mode.labelRes),formatEv(actual.toFloat()))
        measured?.mode==SpCameraMetering.OFF -> stringResource(R.string.camera_film_meter_off)
        else -> stringResource(R.string.camera_film_meter_after)
    }
    Text(label, style=SpDesign.help, modifier=Modifier.padding(horizontal=16.dp,vertical=6.dp))
}

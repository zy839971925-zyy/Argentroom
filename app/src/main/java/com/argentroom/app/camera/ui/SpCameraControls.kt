/*
 * Argentroom camera — finder and dock controls (glass buttons, menus, zoom chips, shutter, last shot, film strip). GPLv3.
 * Film modeling powered by spektrafilm.
 * Split out of SpCameraScreen.kt; see that file for the screen's design notes.
 */
package com.argentroom.app.camera

import com.argentroom.app.ui.glassPalette
import com.argentroom.app.ui.LiquidToolbar
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.settings.*
import androidx.camera.core.ImageCapture
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import com.argentroom.app.ui.StudioDropdown
import com.argentroom.app.ui.StudioMenuAnchor
import com.argentroom.app.ui.StudioDropdownItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.look.LcPreset
import com.argentroom.app.silverphase.LC_ART
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpCover
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.StockNoteButton
import com.argentroom.app.silverphase.StockNoteDialog
import com.argentroom.app.silverphase.SpStock
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.spBrowserSelectionAnimated
import com.argentroom.app.silverphase.spPressable
import com.argentroom.app.silverphase.spChromeSurface
import com.argentroom.app.silverphase.spClickable
import kotlin.math.max

// ---------------------------------------------------------------------------------------------
// Pieces
// ---------------------------------------------------------------------------------------------

@Composable
internal fun SpRoundGlass(content: @Composable BoxScope.() -> Unit) {
    LiquidToolbar(fallbackSurface = Modifier.spChromeSurface(radius = 24.dp), contentAlignment = Alignment.Center, content = content)
}

@Composable
internal fun SpCamButton(
    title: String,
    glyph: SpCamGlyph,
    enabled: Boolean,
    rotation: Float,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = glassPalette()
    val color = when {
        !enabled -> palette.ink.copy(alpha = .38f)
        selected -> palette.accent
        else -> palette.ink.copy(alpha = 0.9f)
    }
    Box(
        Modifier
            .size(SpDesign.hitSize)
            .spClickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        SpCamGlyphIcon(glyph, color, Modifier.size(SpDesign.glyphSize).rotate(rotation))
    }
}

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
                LensOptions(lenses, selectedLens) { choice ->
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

@Composable
internal fun CheckSlot(checked: Boolean) {
    Box(Modifier.size(14.dp)) {
        if (checked) SpGlyphIcon(SpGlyph.CHECK, glassPalette().accent, Modifier.size(14.dp))
    }
}

@Composable
internal fun SpPill(
    text: String, modifier: Modifier = Modifier,
    accent: Boolean = false, description: String? = null, onClick: (() -> Unit)? = null,
) {
    Text(
        text,
        style = SpDesign.caption,
        color = if (accent) SpStyle.accent else SpStyle.primary.copy(alpha = 0.85f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(CircleShape)
            .background(SpStyle.ink.copy(alpha = 0.35f))
            .then(if (onClick != null) Modifier.spClickable(onClick = onClick) else Modifier)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}

@Composable
internal fun Shutter(
    enabled: Boolean, busy: Boolean, countdown: Int, reduceMotion: Boolean, onClick: () -> Unit,
) {
    val title = if (countdown > 0) stringResource(R.string.camera_drive_timer_cancel, countdown)
        else stringResource(R.string.spcam_shutter)
    val input = remember { MutableInteractionSource() }
    val down by input.collectIsPressedAsState()
    // The same clickable owns the event. No interceptor, pointer delay
    // or render callback is introduced by the off-centre mechanical travel.
    val tactile = !reduceMotion && countdown == 0
    var point by remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(input, tactile) {
        point = Offset.Unspecified
        if (tactile) input.interactions.collect {
            if (it is PressInteraction.Press) point = it.pressPosition
        }
    }
    val travel by animateFloatAsState(
        when { reduceMotion -> 1f; down -> .925f; busy -> .97f; else -> 1f },
        if (reduceMotion) tween(0) else if (down) SpMotion.pressIn() else SpMotion.pressRelease(.001f),
        label = "driveTravel",
    )
    Box(
        Modifier
            .padding(horizontal = 12.dp)
            .size(84.dp)
            .clickable(interactionSource = input, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = title }
            .graphicsLayer { alpha = if (enabled || busy) 1f else 0.45f }
            .shutterBezel(busy || countdown > 0 || (reduceMotion && down)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(if (countdown > 0) 27.dp else 58.dp)
                .graphicsLayer {
                    scaleX = travel
                    scaleY = travel
                    val sink = ((1f - travel) / .075f).coerceIn(0f, 1f)
                    translationY = 1.6.dp.toPx() * sink
                    val press = point
                    if (tactile && press.isSpecified && press.x.isFinite() && press.y.isFinite()) {
                        val middle = 42.dp.toPx()
                        cameraDistance = 640.dp.toPx()
                        rotationX = 5f * sink * ((press.y - middle) / middle).coerceIn(-1f, 1f)
                        rotationY = -5f * sink * ((press.x - middle) / middle).coerceIn(-1f, 1f)
                    } else {
                        rotationX = 0f
                        rotationY = 0f
                    }
                }
                .clip(if (countdown > 0) RoundedCornerShape(6.dp) else CircleShape)
                .shutterFace(busy || countdown > 0),
        )
        if (busy && !reduceMotion) {
            ApertureIndex(Modifier.size(26.dp), SpStyle.ink, reduceMotion)
        }
    }
}

@Composable
internal fun LatestShot(
    shot: SpCameraShot?,
    hasPrevious: Boolean = false,
    waiting: Int,
    progress: Float?,
    rotation: Float,
    reduceMotion: Boolean,
    modifier: Modifier,
    onInspect: (() -> Unit)? = null,
    awaitingEditor:Boolean=false,
    onClick: () -> Unit,
) {
    val title = stringResource(R.string.spcam_latest)
    val archive = shot == null && hasPrevious
    val status = when {
        awaitingEditor->stringResource(R.string.camera_latest_edit_waiting)
        archive -> if (onInspect != null) {
            stringResource(R.string.camera_gallery_archive) + " · " + stringResource(R.string.camera_drive_inspect_hint)
        } else stringResource(R.string.camera_gallery_archive)
        shot != null -> stringResource(shot.reviewStatus())
        else -> null
    }
    val inspectLabel = if (onInspect != null) stringResource(R.string.camera_drive_inspect) else null
    val tapLabel = when{
        awaitingEditor->stringResource(R.string.camera_latest_edit_cancel)
        shot!=null||archive->stringResource(R.string.camera_latest_edit_original)
        else->null
    }
    Box(
        modifier
            .size(56.dp)
            .combinedClickable(
                enabled = shot != null || hasPrevious, role = Role.Button,
                onLongClickLabel = inspectLabel,
                onLongClick = onInspect,
                onClickLabel = tapLabel, onClick = onClick,
            )
            .semantics {
                contentDescription = title
                if (status != null) stateDescription = status
            },
        contentAlignment = Alignment.Center,
    ) {
        val image = shot?.developed ?: shot?.latent
        Crossfade(targetState = image, animationSpec = tween(if (reduceMotion) 0 else 420, easing = com.argentroom.app.silverphase.SpMotion.EaseOut), label = "latestShot") { img ->
            Box(
                Modifier
                    .size(48.dp)
                    .rotate(rotation)
                    .clip(CircleShape)
                    .background(SpStyle.primary.copy(alpha = 0.12f))
                    .border(1.dp, SpStyle.primary.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (img != null) {
                    Image(
                        img, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            // A shot still in the developer reads as a latent image.
                            alpha = if (shot?.phase?.inProgress == true) 0.55f else 1f
                        },
                    )
                } else {
                    // Do not reveal an earlier photograph unprompted on a fresh launch.
                    SpGlyphIcon(
                        if (archive) SpGlyph.FILM_STACK else SpGlyph.PHOTO,
                        if (archive) SpStyle.accent else SpStyle.primary.copy(alpha = 0.7f),
                        Modifier.size(SpDesign.glyphSize),
                    )
                }
            }
        }
        if (waiting > 0) {
            if (progress != null && progress > 0f) {
                CircularProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(56.dp),
                    color = SpStyle.accent,
                    strokeWidth = 2.dp,
                    trackColor = SpStyle.primary.copy(alpha = 0.15f),
                )
            } else if (reduceMotion) {
                Box(Modifier.size(56.dp).border(2.dp, SpStyle.accent, CircleShape))
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(56.dp),
                    color = SpStyle.accent,
                    strokeWidth = 2.dp,
                    trackColor = SpStyle.primary.copy(alpha = 0.15f),
                )
            }
            if (waiting > 1) {
                Text(
                    waiting.toString(),
                    style = SpDesign.badge,
                    color = SpStyle.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(SpStyle.accent)
                        .padding(top = 2.dp),
                )
            }
        } else if (shot?.failed == true) {
            Box(
                Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(SpStyle.destructive),
            )
        }
    }
}

@Composable
internal fun FilmButton(
    stock: SpStock?, open: Boolean, enabled: Boolean, rotation: Float,
    filmicLc: Boolean = false, onClick: () -> Unit,
) {
    val title = stringResource(R.string.spcam_choose_film)
    val name = stock?.name ?: stringResource(R.string.spcam_film_label)
    val face = if (filmicLc) LC_ART else stock?.coverAsset
    val caption = if (filmicLc) stringResource(R.string.camera_drive_lc) else name
    val chosen = if (filmicLc) caption + " · " + stringResource(R.string.camera_drive_lc_on) else caption
    Column(
        Modifier
            .widthIn(min = 64.dp, max = 104.dp)
            .clip(RoundedCornerShape(10.dp))
            .spPressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = title; stateDescription = chosen },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp, 44.dp), contentAlignment = Alignment.Center) {
            if (face != null) {
                CameraMemo(face, open, enabled, rotation)
            } else {
                SpGlyphIcon(SpGlyph.FILM, SpStyle.muted, Modifier.size(SpDesign.glyphSize).rotate(rotation))
            }
            if (filmicLc) {
                Text(
                    "LC", color = SpStyle.ink, fontWeight = FontWeight.Bold, fontSize = 9.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(4.dp))
                        .background(SpStyle.accent).padding(horizontal = 3.dp),
                )
            }
        }
        Text(
            caption, style = SpDesign.caption, color = SpStyle.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

internal val CameraCardLineStyle = androidx.compose.ui.text.style.LineHeightStyle(
    alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
    trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
)
internal val CameraCardTitle = SpDesign.cardTitle.copy(
    lineHeight = 14.sp, lineHeightStyle = CameraCardLineStyle,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
)
internal val CameraCardCaption = SpDesign.caption.copy(
    lineHeight = 12.sp, lineHeightStyle = CameraCardLineStyle,
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
)

/** Remember a *browsed* card, not the mounted emulsion. A removed favorite must
 * never accidentally resolve to the unrelated stock at its old numeric position. */
internal data class RollBankOrigin(val group:Int,val first:String,val next:String,val offset:Int) {
    companion object {
        val None=RollBankOrigin(0,"","",0)
        val Saver=androidx.compose.runtime.saveable.listSaver<RollBankOrigin,Any>(
            save={listOf(it.group,it.first,it.next,it.offset)},
            restore={RollBankOrigin(it[0] as Int,it[1] as String,it[2] as String,it[3] as Int)})
        fun capture(group:Int,list:LazyListState):RollBankOrigin {
            val visible=list.layoutInfo.visibleItemsInfo
            val start=list.firstVisibleItemIndex
            val first=visible.find{it.index==start}?.key as? String ?: return None
            return RollBankOrigin(group,first,visible.find{it.index==start+1}?.key as? String ?: "",
                list.firstVisibleItemScrollOffset)
        }
    }
}

@Composable
internal fun FilmStrip(
    films: List<SpStock>, selectedId: String, filmicLc: Boolean = false, enabled: Boolean = true,
    favorites: List<String> = emptyList(), recent: List<String> = emptyList(),
    onLook: (() -> Unit)? = null, onPick: (SpStock) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var starred by remember(ctx) { mutableStateOf(favorites) }
    androidx.compose.runtime.DisposableEffect(ctx) {
        val unsubscribe=com.argentroom.app.silverphase.SpMaterialMemory.watchFavorites(ctx) { starred=it }
        onDispose { unsubscribe() }
    }
    val toggleStar:(String)->Unit=remember(ctx) {{
        id -> com.argentroom.app.silverphase.SpMaterialMemory.toggleStoredFavorite(ctx,id); Unit
    }}
    var group by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(R.string.sp_filter_all) }
    var onlyStars by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val shownGroup = if (onlyStars) R.string.sp_filter_favorites else group
    var findRoll by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled) { if(!enabled)findRoll=false }
    val rail=rememberScrollState()
    val stockList=rememberLazyListState()
    var origin by androidx.compose.runtime.saveable.rememberSaveable(stateSaver=RollBankOrigin.Saver) {
        mutableStateOf(RollBankOrigin.None)
    }
    var pickedInSearch by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val groups = remember(films, starred, recent, onLook != null) {
        cameraRollBanks(films, starred, recent, onLook != null)
    }
    // A single always-visible star replaces the conditional off-screen tab.
    val tabs = remember(groups) {groups.keys.filter { it!=R.string.sp_filter_favorites }}
    val reduce = LocalSpReduceMotion.current
    val widths = remember(tabs) { mutableStateMapOf<Int, Int>() }
    var viewport by remember { mutableIntStateOf(0) }
    val gutter = with(LocalDensity.current) { 8.dp.roundToPx() }
    // A tap near an edge reveals only the missing part of the tab. Never
    // move the bank during a roll change, fling or finder gesture.
    LaunchedEffect(group, onlyStars, rail.maxValue, widths.toMap(), viewport) {
        if (onlyStars || group !in tabs || viewport <= 0 || widths.size != tabs.size || rail.maxValue !in 1 until Int.MAX_VALUE) {
            return@LaunchedEffect
        }
        val start = tabs.takeWhile { it != group }.sumOf { widths.getValue(it) }
        val span = (widths[group] ?: return@LaunchedEffect) + 2 * gutter
        val target = cameraTabOffset(rail.value, viewport, start, span)
        if (rail.value != target) {
            if (reduce) rail.scrollTo(target) else rail.animateScrollTo(target, SpMotion.easeOut(150))
        }
    }
    val studioTouch = rememberSpHaptics()
    val searching=findRoll && enabled
    com.argentroom.app.silverphase.SpSingleLivePane(searching,if(searching)1 else 0,reduce,
        distance=10.dp,contentModifier=Modifier.fillMaxWidth()) { showingSearch ->
        if (showingSearch) {
            CameraRollSearchPanel(films,if(filmicLc)LcPreset.CARD else selectedId,
                offerLook=onLook!=null && films.any{it.id==LcPreset.BASE && it.isPositive},
                favorites=starred,onlyStars=onlyStars,onFilter={onlyStars=!onlyStars},onStar=toggleStar,
                onDismiss={findRoll=false},onPick={pickedInSearch=it.id;onPick(it)},
                onLook=onLook?.let { pick -> {pickedInSearch=LcPreset.CARD;pick()} })
            return@SpSingleLivePane
        }
        Column {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
              Row(
                Modifier.weight(1f).onSizeChanged { viewport = it.width }.horizontalScroll(rail)
                    .padding(horizontal = 8.dp),
              ) {
                for (id in tabs) {
                    val active = id == shownGroup
                    val length = animateFloatAsState(
                        if (active) 1f else 0f,
                        if (reduce) SpMotion.snap() else SpMotion.easeOut(175),
                        label = "bankIndex",
                    )
                    val accent = if (enabled) SpStyle.accent else SpStyle.muted
                    Box(
                        Modifier.widthIn(min = SpDesign.hitSize).heightIn(min = SpDesign.hitSize)
                            .onSizeChanged { widths[id] = it.width }
                            .spPressable(enabled = enabled, role = Role.Tab) {
                                if (!active) {
                                    group = id
                                    origin=RollBankOrigin.None; pickedInSearch=null
                                    onlyStars = false
                                    studioTouch.select()
                                }
                            }
                            .semantics { selected = active }
                            .drawBehind {
                                val radius = 10.dp.toPx() * length.value
                                val y = size.height - 3.dp.toPx()
                                if (radius > 0f) drawLine(
                                    accent, Offset(center.x - radius, y), Offset(center.x + radius, y),
                                    2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                            }.padding(horizontal = 11.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(id), style = SpDesign.label,
                            color = if (active) accent else if (enabled) SpStyle.secondaryText else SpStyle.muted,
                        )
                    }
                }
              }
              FavoriteRollFilter(onlyStars, enabled) {
                  origin=RollBankOrigin.None; pickedInSearch=null
                  onlyStars = !onlyStars
                  studioTouch.select()
              }
              SpChromeButton(stringResource(R.string.camera_roll_search_title), SpGlyph.SEARCH,
                  enabled = enabled, tint = if (enabled) SpStyle.secondaryText else SpStyle.muted) {
                  origin=RollBankOrigin.capture(shownGroup,stockList); pickedInSearch=null
                  studioTouch.select(); findRoll = true
              }
            }
            val bank = groups[shownGroup] ?: CameraRollBank(if(onlyStars) emptyList() else films)
            if(onlyStars && bank.films.isEmpty() && bank.look<0) Text(
                stringResource(R.string.studio_no_favorites),style=SpDesign.help,color=SpStyle.secondaryText,
                modifier=Modifier.padding(horizontal=16.dp,vertical=12.dp),
            ) else FilmBank(
                bank.films, if (filmicLc) LcPreset.CARD else selectedId,
                enabled, bank.look, onLook, onPick, starred, toggleStar, shownGroup,
                state=stockList,origin=origin.takeIf{it.group==shownGroup},revealId=pickedInSearch,
            )
        }
    }
}

@Composable
internal fun FavoriteRollFilter(onlyStars:Boolean,enabled:Boolean,onClick:()->Unit) {
    SpChromeButton(stringResource(if(onlyStars) R.string.studio_show_all else R.string.studio_show_favorites),
        if(onlyStars) SpGlyph.STAR_FILL else SpGlyph.STAR,
        Modifier.testTag("camera.roll.filter.favorites").semantics {
            toggleableState=androidx.compose.ui.state.ToggleableState(onlyStars)
        },selected=onlyStars,enabled=enabled,onClick=onClick)
}

@Composable
internal fun FilmBank(
    films: List<SpStock>, selectedId: String, enabled: Boolean, lcIndex: Int,
    onLook: (() -> Unit)?, onPick: (SpStock) -> Unit,
    favorites:List<String> = emptyList(), onStar:((String)->Unit)?=null, bankKey:Any?=null,
    state:LazyListState=rememberLazyListState(),origin:RollBankOrigin?=null,revealId:String?=null,
) {
    // Make the stock identity legible (Velvia 100 vs 100F etc.). Let the
    // title wrap and give larger type more width instead of truncating the model.
    val cardWidth=104.dp * LocalDensity.current.fontScale.coerceIn(1f,1.64f)
    var noteId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    noteId?.let { id -> films.firstOrNull { it.id == id }?.let { StockNoteDialog(it) { noteId = null } } }
    val rows = remember(films, lcIndex) {
        buildList<SpStock?> {
            addAll(films)
            // A key for the UI only, never an invented spectral stock.
            if (lcIndex >= 0) add(lcIndex, null)
        }
    }
    LaunchedEffect(bankKey, rows.isEmpty()) {
        if(rows.isEmpty()) return@LaunchedEffect
        fun index(id:String?)=if(id.isNullOrEmpty()) -1 else rows.indexOfFirst { (it?.id ?: LcPreset.CARD)==id }
        val picked=index(revealId)
        val first=index(origin?.first)
        val neighbor=index(origin?.next)
        when {
            picked>=0 -> state.scrollToItem((picked-1).coerceAtLeast(0))
            first>=0 -> state.scrollToItem(first,origin?.offset ?: 0)
            neighbor>=0 -> state.scrollToItem(neighbor)
            else -> state.scrollToItem((index(selectedId)-1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().heightIn(min = SpDesign.cardHeight + 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        items(rows, key = { it?.id ?: LcPreset.CARD }) { stock ->
            val selected = (stock?.id ?: LcPreset.CARD) == selectedId
            val title = stock?.name ?: stringResource(R.string.camera_drive_lc)
            val label = stock?.name ?: stringResource(R.string.lab_filmic)
            val caption = if (stock == null) "Provia 100F · LC"
                else stock.speedLabel ?: if (stock.isExperimental) "Film Lab" else ""
            val note = if (stock == null) stringResource(R.string.lab_lc_recipe) else caption
            Row(Modifier.spBrowserSelectionAnimated(selected), verticalAlignment = Alignment.CenterVertically) {
              Column(
                Modifier
                    .width(cardWidth)
                    .heightIn(min = SpDesign.cardHeight)
                    .then(androidx.compose.ui.Modifier.testTag("camera.roll.${stock?.id ?: LcPreset.CARD}"))
                    .spPressable(enabled = enabled, role = Role.RadioButton) {
                        if (!selected) {
                            if (stock == null) onLook?.invoke() else onPick(stock)
                        }
                    }
                    .semantics {
                        contentDescription = label
                        this.selected = selected
                        if (note.isNotEmpty()) stateDescription = note
                    }
                    .padding(SpDesign.cardInset),
            ) {
                SpCover(
                    stock?.coverAsset ?: LC_ART, SpGlyph.FILM,
                    Modifier.fillMaxWidth().height(SpDesign.artworkHeight).clip(RoundedCornerShape(SpDesign.artworkRadius)),
                    reqWidth = 96.dp,
                )
                Text(
                    title, style = CameraCardTitle,
                    modifier = Modifier.padding(top = 4.dp).fillMaxWidth(),
                )
                Text(
                    caption, style = CameraCardCaption, color = SpStyle.secondaryText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                    modifier = Modifier.fillMaxWidth(),
                )
              }
              Column(horizontalAlignment=Alignment.CenterHorizontally) {
                if (onStar != null) {
                    val id=stock?.id ?: LcPreset.CARD
                    val favored=id in favorites
                    val action=stringResource(if(favored) R.string.sp_remove_favorite else R.string.sp_add_favorite)
                    SpChromeButton("$action · $label",if(favored)SpGlyph.STAR_FILL else SpGlyph.STAR,
                        Modifier.testTag("camera.roll.star.$id").semantics {
                            toggleableState=androidx.compose.ui.state.ToggleableState(favored)
                        },selected=favored,enabled=enabled,glyphSize=18.dp) { onStar(id) }
                }
                if (stock != null) StockNoteButton(stock) { noteId = stock.id }
              }
            }
        }
    }
}

@Composable
private fun LensOptions(
    lenses: List<CameraHardwareLens>,
    selectedLens: CameraHardwareLens?,
    onSelect: (CameraHardwareLens?) -> Unit,
) {
    for (choice in listOf<CameraHardwareLens?>(null) + lenses) {
        val label = when {
            choice == null -> stringResource(R.string.camera_lens_auto)
            choice.equivalentMm != null -> stringResource(R.string.camera_lens_mm,
                choice.equivalentMm, choice.physicalId ?: choice.logicalId)
            else -> stringResource(R.string.camera_lens_id, choice.physicalId ?: choice.logicalId)
        }
        StudioDropdownItem(
            text = {
                Column{
                    Text(label, style = SpDesign.parameter, color = glassPalette().ink)
                    if(choice!=null)Text(stringResource(when(choice.opticalRawSupport){
                        true->R.string.camera_lens_raw_advertised
                        false->R.string.camera_lens_no_raw
                        null->R.string.camera_lens_raw_unknown
                    }),style=SpDesign.help,color=glassPalette().ink.copy(alpha=.78f))
                }
            },
            leadingIcon = { CheckSlot(choice == selectedLens) },
            modifier = Modifier.semantics { selected = choice == selectedLens },
            onClick = { onSelect(choice) },
        )
    }
}

@Composable
internal fun CameraLensDial(
    lenses: List<CameraHardwareLens>,
    current: CameraHardwareLens?,
    enabled: Boolean,
    finder:FinderOpticLabel?=null,
    openNative: (() -> Unit)?=null,
    openSystem:(()->Unit)?=null,
    select: (CameraHardwareLens?) -> Unit,
) {
    var open by remember(enabled, current) { mutableStateOf(false) }
    val short = current?.equivalentMm?.let { "$it mm" } ?: current?.physicalId ?: current?.logicalId
        ?: stringResource(R.string.studio_auto)
    val live=finder?.let { liveFinderOpticText(it) }
    val description = listOfNotNull(stringResource(R.string.camera_lenses) + " · " + short,live).joinToString(" · ")
    StudioMenuAnchor {
        Box(
            Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp, max = 172.dp)
                .spClickable(enabled) { open = true }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Column {
                Text(stringResource(R.string.camera_lens_control,short),style=SpDesign.parameter,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=if(current!=null)SpStyle.accent else SpStyle.primary)
                if(live!=null)Text(live,style=SpDesign.label,maxLines=2,overflow=TextOverflow.Ellipsis,color=SpStyle.primary)
            }
        }
        StudioDropdown(expanded = enabled && open, onDismissRequest = { open = false }) {
            LensOptions(lenses, current) { choice ->
                open = false
                if (enabled) select(choice)
            }
            if(openSystem!=null)StudioDropdownItem(
                text={Text(stringResource(R.string.camera_system_title),style=SpDesign.parameter,color=glassPalette().ink)},
                onClick={open=false;if(enabled)openSystem()},
            )
            if(openNative!=null) StudioDropdownItem(
                text={Column{
                    Text(stringResource(R.string.camera_native_optics),style=SpDesign.parameter,color=glassPalette().ink)
                    Text(stringResource(R.string.camera_native_optics_menu_note),style=SpDesign.help,color=glassPalette().ink.copy(alpha=.78f))
                }},
                onClick={open=false;if(enabled)openNative()},
            )
        }
    }
}

@Composable
internal fun liveFinderOpticText(note:FinderOpticLabel):String {
        val module=listOfNotNull(note.id?.let{"#$it"},note.equivalent?.let{"≈$it mm"}).joinToString(" · ")
        return when(note.proof){
            FinderOpticProof.IDLE->stringResource(R.string.camera_optic_wait)
            FinderOpticProof.UNKNOWN->stringResource(R.string.camera_optic_unknown)
            FinderOpticProof.NOT_CONFIRMED->stringResource(R.string.camera_optic_not_confirmed)
            FinderOpticProof.CONFIRMED->stringResource(R.string.camera_optic_live,module)
            FinderOpticProof.LOGICAL_ACTIVE->stringResource(R.string.camera_optic_active,module)
        }
    }

/*
 * Silverphase Android port — the seven process stages and their bottom control. GPLv3.
 * MobileStage (SilverphaseApp.swift) and CompactProcessTabs / ProcessSegmentsHost
 * (CompactPhoneEditor.swift).
 *
 * iOS hosts custom labels inside a native toolbar UISegmentedControl whose glass lens UIKit
 * draws and tracks. Android has no such control, so this is the visual/gesture equivalent the
 * handoff calls for: seven equal segments in a 56dp glass capsule, an orange label on the
 * selected one, a lens that follows the finger across segments, select on lift, and a tap on
 * the already-selected segment re-sends it (the iOS repeatedTap path).
 */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.liquidControl
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.settings.*
import com.argentroom.app.ui.*
import com.argentroom.app.R

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** MobileStage, with the iOS raw ids kept for persistence. */
internal enum class SpStage(
    val id: String,
    @androidx.annotation.StringRes val titleRes: Int,
    @androidx.annotation.StringRes val shortRes: Int,
    val glyph: SpGlyph,
) {
    CAMERA("camera", R.string.sp_stage_camera, R.string.sp_stage_camera, SpGlyph.APERTURE),
    FILM("film", R.string.sp_stage_film, R.string.sp_stage_film, SpGlyph.FILM),
    DEVELOPMENT("development", R.string.sp_stage_development, R.string.studio_develop, SpGlyph.DROP),
    PRINT("print", R.string.sp_stage_print, R.string.sp_stage_print_short, SpGlyph.PRINT),
    OUTPUT("output", R.string.sp_stage_output, R.string.sp_stage_output, SpGlyph.SCANNER),
    GEOMETRY("geometry", R.string.sp_stage_geometry, R.string.studio_crop, SpGlyph.ASPECT),
    FILM_EDGE("filmEdge", R.string.sp_stage_film_edge, R.string.studio_edge, SpGlyph.DASHED);

    val title: String get() = spS(titleRes)

    val materialIcon get() = when (this) {
        CAMERA -> SpectraIcons.Input
        FILM -> SpectraIcons.StageFilm
        DEVELOPMENT -> SpectraIcons.StageLook
        PRINT -> SpectraIcons.StagePrint
        OUTPUT -> SpectraIcons.StageScan
        GEOMETRY -> SpectraIcons.Crop
        FILM_EDGE -> SpectraIcons.AspectRatio
    }
}

@Composable
internal fun SpProcessTabs(
    stage: SpStage?,
    enabled: Boolean,
    reduceMotion: Boolean,
    onSelect: (SpStage) -> Unit,
    modifier: Modifier = Modifier,
    /** Root bounds of each segment, for the panel morph's origin. */
    onSegmentOrigin: (SpStage, SpOrigin) -> Unit = { _, _ -> },
) {
    val studioTouch = rememberSpHaptics()
    val simple = LocalEditorWorkspace.current?.simple == true
    val stages = if (simple) simpleStages else SpStage.entries
    // Simple reorders and omits stages. Its segment index is NOT an enum ordinal.
    val selectedIndex = stage?.let { stages.indexOf(it).takeIf { index -> index >= 0 } }
    val glass = LocalStudioChrome.current.glass
    val colors = MaterialTheme.colorScheme
    val currentSelect by rememberUpdatedState(onSelect)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val textStyle = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    val labels = stages.map { spS(it.labelOnDesk(simple, short = true)) }
    val measurer = rememberTextMeasurer()
    val labelSizes = remember(labels, density, measurer) {
        labels.map { measurer.measure(it, textStyle, maxLines = 1).size }
    }
    val inline = with(density) { labelSizes.maxOf { it.height }.toDp() > 25.dp }
    val minWidth = with(density) { labelSizes.maxOf { it.width }.toDp() } + if (inline) 44.dp else 14.dp
    val scroll = rememberScrollState()
    val spring = remember(stages) { PageSpring() }
    // The segment under the finger while tracking (the moving lens), else null.
    var tracking by remember { mutableStateOf<Int?>(null) }
    // The continuous coordinate is read only in draw. Selecting a different film stage
    // (and invalidating its preview) remains strictly a release action.
    val contact = remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val follow = animateFloatAsState(
        if (enabled && glass && dragging && !reduceMotion) 1f else 0f,
        if (reduceMotion) SpMotion.snap() else SpMotion.easeOut(if (dragging) 70 else 120),
        label = "scrubFollow",
    )
    val hover = (spring.page ?: tracking).takeIf { enabled }
    val lensIndex = hover ?: selectedIndex
    // Keep the last lens position while closing. A new press positions it under the finger.
    var lastLens by remember { mutableIntStateOf(selectedIndex ?: 0) }
    LaunchedEffect(lensIndex) {
        if (lensIndex != null) lastLens = lensIndex
    }
    val lensPos = animateFloatAsState(
        (lensIndex ?: lastLens).toFloat(),
        // UIKit's lens follows the finger with no visible bounce; .smooth(0.28) is the closest curve.
        if (reduceMotion) SpMotion.snap() else SpMotion.smooth028(0.001f),
        label = "lens",
    )
    val lensScale = animateFloatAsState(
        // C05: with no stage open the lens shrinks away into its segment instead of vanishing
        // in one frame (it used to flash and pop when the panel collapsed).
        when { reduceMotion -> 1f; hover != null -> 1.06f; lensIndex == null -> 0.72f; else -> 1f },
        if (reduceMotion) SpMotion.snap() else SpMotion.smooth028(0.001f), label = "lensScale",
    )
    val lensVisible = lensIndex != null
    val lensAlpha = remember { Animatable(if (lensVisible) 1f else 0f) }
    LaunchedEffect(lensVisible, reduceMotion) {
        SpMotion.animateOpacity(lensAlpha, if (lensVisible) 1f else 0f, reduceMotion, 180)
    }
    BoxWithConstraints(
        modifier
            .fillMaxWidth().height(SpDesign.tabsHeight)
            .pullReadout(spring, labels, reduceMotion)
            .spChromeSurface(radius = 28.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f },
    ) {
        // Prefer the fixed, scrubbable rail. Never truncate labels or squeeze a target
        // below 48dp in split-screen or when the user has requested larger type.
        val scrollable = maxWidth / stages.size < maxOf(SpDesign.hitSize, minWidth)
        val segW = if (scrollable) maxOf(64.dp, minWidth) else maxWidth / stages.size
        val viewport = constraints.maxWidth
        if (scrollable) {
            LaunchedEffect(stage, viewport, segW, reduceMotion) {
                if (selectedIndex == null) return@LaunchedEffect
                val target = with(density) { (segW * (selectedIndex + .5f)).roundToPx() } - viewport / 2
                if (reduceMotion) scroll.scrollTo(target.coerceAtLeast(0))
                else scroll.animateScrollTo(target.coerceAtLeast(0), SpMotion.smooth028(.5f))
            }
        }
        val gestures = if (scrollable) Modifier.horizontalScroll(scroll) else Modifier
            .pointerInput(enabled, rtl, simple) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val gesture = SpRailGesture(size.width, size.height, stages.size, rtl)
                    try {
                        var event = currentEvent
                        while (true) {
                            val ch = event.changes.singleOrNull() ?: break
                            val idx = gesture.sample(
                                ch.position.x, ch.position.y, size.width, size.height,
                                singlePrimary = ch.id == down.id, consumed = ch.isConsumed,
                            ) ?: break
                            if (!ch.pressed) {
                                // Include the last position; a quick swipe may have no MOVE.
                                if (ch.previousPressed) {
                                    ch.consume()
                                    studioTouch.select()
                                    currentSelect(stages[idx])
                                }
                                break
                            }
                            tracking = idx
                            if (kotlin.math.abs(ch.position.x - down.position.x) > viewConfiguration.touchSlop) {
                                dragging = true
                            }
                            if (dragging) {
                                val logical = if (rtl) size.width - ch.position.x else ch.position.x
                                contact.floatValue = (logical * stages.size / size.width - .5f)
                                    .coerceIn(0f, stages.lastIndex.toFloat())
                            }
                            if (ch.positionChange().getDistanceSquared() > 0f) ch.consume()
                            event = awaitPointerEvent()
                        }
                    } finally {
                        // Pointer input is also cancelled on disable or a direction change.
                        tracking = null
                        dragging = false
                    }
                }
            }
        val pitch = with(density) { if (scrollable) segW.roundToPx().toFloat() else segW.toPx() }
        Box(
            Modifier.fillMaxSize().elasticPages(
                spring, stages.size, selectedIndex, enabled, pitch,
                scroll = { if (scrollable) scroll.value else 0 },
                choose = { currentSelect(stages[it]) },
            ).then(gestures),
        ) {
            Row(
                Modifier.fillMaxHeight().then(if (scrollable) Modifier else Modifier.fillMaxWidth())
                    .selectableGroup()
                    .studioLens(
                        segment = segW,
                        positionPx = {
                            val at = lensPos.value
                            pitch * (at + (contact.floatValue - at) * if (spring.page == null) follow.value else 0f)
                        },
                        opacity = { lensAlpha.value }, expansion = { lensScale.value },
                        tension = { if (reduceMotion) androidx.compose.ui.geometry.Offset.Zero else spring.tension() },
                    ),
            ) {
                for ((index, s) in stages.withIndex()) {
                    val press = remember { MutableInteractionSource() }
                    val focused by press.collectIsFocusedAsState()
                    val active = s == stage
                    val highlighted = lensIndex == index
                    val color = androidx.compose.animation.animateColorAsState(
                        when {
                            !glass -> if (highlighted) colors.onSecondaryContainer else colors.onSurfaceVariant
                            highlighted -> SpStyle.accent
                            else -> SpStyle.primary
                        },
                        if (reduceMotion) SpMotion.snap() else SpMotion.easeOut(180), label = "tabColor",
                    )
                    val pop = animateFloatAsState(
                        if (glass && highlighted && !reduceMotion) 1.08f else 1f,
                        if (reduceMotion) SpMotion.snap() else SpMotion.pop(0.001f), label = "tabPop",
                    )
                    val commit = { studioTouch.select(); currentSelect(s) }
                    val target = if (scrollable) {
                        Modifier.width(segW)
                            .selectable(
                                selected = active, enabled = enabled, role = Role.Tab,
                                interactionSource = press, indication = if (glass) null else LocalIndication.current,
                                onClick = commit,
                            )
                            .semantics { contentDescription = spS(s.labelOnDesk(simple)) }
                    } else {
                        // Wide rail uses one pointer gesture, so provide an explicit keyboard
                        // target and accessibility click rather than a second pointer recognizer.
                        Modifier.weight(1f)
                            .onKeyEvent { event ->
                                if (enabled && event.type == KeyEventType.KeyUp &&
                                    (event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.DirectionCenter)
                                ) {
                                    commit()
                                    true
                                } else false
                            }
                            .focusable(enabled, press)
                            .semantics {
                                contentDescription = spS(s.labelOnDesk(simple))
                                selected = active
                                role = Role.Tab
                                if (enabled) onClick { commit(); true } else disabled()
                            }
                    }
                    Box(
                        target.fillMaxHeight()
                            .spControlId(if (s == SpStage.GEOMETRY) "ar_composition_tab" else null)
                            .spOriginOf({ onSegmentOrigin(s, it) }, radiusPx = with(density) { 24.dp.toPx() })
                            .liquidControl(press, enabled)
                            .then(if (focused && !glass) Modifier.background(SpStyle.well, RoundedCornerShape(24.dp)) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        val icon: @Composable () -> Unit = {
                            if (glass) {
                                SpGlyphIcon(s.glyph, Modifier.size(20.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                                    color.value
                                }
                            } else Icon(s.materialIcon, null, Modifier.size(22.dp), tint = color.value)
                        }
                        val label: @Composable () -> Unit = {
                            BasicText(
                                labels[index], style = textStyle, color = ColorProducer { color.value },
                                modifier = Modifier.clearAndSetSemantics {}, maxLines = 1,
                            )
                        }
                        if (inline) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                icon()
                                label()
                            }
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                icon()
                                label()
                            }
                        }
                    }
                }
            }
        }
    }
}

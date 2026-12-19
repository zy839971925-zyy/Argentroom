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

import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.settings.*
import com.argentroom.app.ui.*
import com.argentroom.app.R

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.graphicsLayer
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
    val palette = glassPalette()
    val currentSelect by rememberUpdatedState(onSelect)
    val density = LocalDensity.current
    val textStyle = TextStyle(
        fontSize = if (simple) 12.sp else 11.5.sp,
        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, letterSpacing = 0.sp,
    )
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
    val hover = spring.page.takeIf { enabled }
    val lensIndex = hover ?: selectedIndex
    // Keep the last lens position while closing. A new press positions it under the finger.
    var lastLens by remember { mutableIntStateOf(selectedIndex ?: 0) }
    LaunchedEffect(lensIndex) {
        if (lensIndex != null) lastLens = lensIndex
    }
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
        val pitch = with(density) { if (scrollable) segW.roundToPx().toFloat() else segW.toPx() }
        val dock = rememberDockMotion(spring, pitch * (selectedIndex ?: lastLens), reduceMotion, pitch)
        val readScroll = { if (scrollable) scroll.value else 0 }
        val input = if (!enabled) Modifier else Modifier.dockInput(
            spring, stages.size, selectedIndex, pitch, scrollable, scroll = readScroll,
            repeatTap = true, choose = { currentSelect(stages[it]) },
        )
        val useBackdrop = glass && hasStudioDockSource()
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        Box(
            Modifier.fillMaxSize().then(input).elasticShell(dock),
        ) {
            Box(
                Modifier.matchParentSize().then(
                    if (useBackdrop) Modifier.studioDockBackdrop(
                        focusX = { span ->
                            (dock.left() + pitch * .5f - readScroll()).let { if (rtl) span - it else it }
                        },
                        pull = { dock.strain() },
                        segmentPx = pitch,
                        lift = { dock.lift() },
                        stretch = { dock.stretch() },
                    ) else Modifier.spChromeSurface(radius = 28.dp),
                ),
            )
            Row(
                Modifier.fillMaxHeight().then(gestures).then(if (scrollable) Modifier else Modifier.fillMaxWidth())
                    .selectableGroup()
                    .studioLens(
                        segment = segW, refract = !useBackdrop, stretch = { dock.stretch() },
                        positionPx = { if (reduceMotion) pitch * (lensIndex ?: lastLens) else dock.left() },
                        opacity = { lensAlpha.value }, expansion = {
                            if (!lensVisible) lensScale.value else 1f + .16f * dock.lift()
                        },
                        tension = { dock.strain() },
                    ),
            ) {
                for ((index, s) in stages.withIndex()) {
                    val focusSource = remember { MutableInteractionSource() }
                    val focused by focusSource.collectIsFocusedAsState()
                    val active = s == stage
                    val isSlotPressed = enabled && spring.pressedSlot == index
                    val slotPress by animateFloatAsState(
                        if (isSlotPressed && !reduceMotion) 1f else 0f,
                        if (reduceMotion) SpMotion.snap() else spring(dampingRatio = .72f, stiffness = 900f),
                        label = "tabSlotPress",
                    )
                    val highlighted = lensIndex == index
                    val follow = !reduceMotion && lensVisible
                    val color = if (follow) null else androidx.compose.animation.animateColorAsState(
                        when {
                            !glass -> if (highlighted) colors.onSecondaryContainer else colors.onSurfaceVariant
                            highlighted -> palette.accent
                            else -> palette.ink
                        },
                        if (reduceMotion) SpMotion.snap() else SpMotion.easeOut(105), label = "tabColor",
                    )
                    fun tabInk() = color?.value ?: lerp(
                        if (glass) palette.ink else colors.onSurfaceVariant,
                        if (glass) palette.accent else colors.onSecondaryContainer,
                        dock.coverage(index, pitch),
                    )
                    val commit = { studioTouch.select(); currentSelect(s) }
                    val target = if (scrollable) {
                        Modifier.width(segW)
                            .selectable(
                                selected = active, enabled = enabled, role = Role.Tab,
                                interactionSource = focusSource, indication = if (glass) null else LocalIndication.current,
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
                            .focusable(enabled, focusSource)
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
                            .then(if (focused && !glass) Modifier.background(SpStyle.well, RoundedCornerShape(24.dp)) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Strictly bind press feedback to the physically pressed slot, never to lens coverage.
                        val pressScale = Modifier.graphicsLayer {
                            val s = 1f - 0.055f * slotPress
                            scaleX = s
                            scaleY = s
                        }
                        val icon: @Composable () -> Unit = {
                            if (glass) {
                                SpGlyphIcon(s.glyph, Modifier.size(20.dp)) { tabInk() }
                            } else Icon(s.materialIcon, null, Modifier.size(22.dp), tint = tabInk())
                        }
                        val label: @Composable () -> Unit = {
                            BasicText(
                                labels[index], style = textStyle, color = ColorProducer { tabInk() },
                                modifier = Modifier.clearAndSetSemantics {}, maxLines = 1,
                            )
                        }
                        if (inline) {
                            Row(pressScale, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                icon()
                                label()
                            }
                        } else {
                            Column(pressScale, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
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

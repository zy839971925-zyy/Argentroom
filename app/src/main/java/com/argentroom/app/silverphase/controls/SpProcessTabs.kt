/*
 * Silverphase Android port — the seven process stages and their bottom control. GPLv3.
 * MobileStage (SilverphaseApp.swift) and CompactProcessTabs / ProcessSegmentsHost
 * (CompactPhoneEditor.swift).
 *
 * The compact process rail uses a local frosted surface with a high-contrast selection. It retains its independent scrubbing, repeated-tap and accessibility
 * contracts; the editor's native image surface is never sampled by the Compose optical layer.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.settings.*
import com.argentroom.app.ui.*
import com.argentroom.app.R

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.unit.Dp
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

private val processDockLabelStyle = SpDesign.dockLabel.copy(fontSize = 9.5.sp, lineHeight = 12.sp)
private val processGlyph = 28.dp

internal data class ProcessDockMetrics(val labels: List<String>, val height: Dp, val minimumWidth: Dp)

/** One measurement for the photo inset, morph origins and actual buttons, including font scaling. */
@Composable
internal fun rememberProcessDockMetrics(simple: Boolean): ProcessDockMetrics {
    val stages = if (simple) simpleStages else SpStage.entries
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val labels = stages.map { stringResource(it.labelOnDesk(simple, short = true)) }
    return remember(labels, density, measurer) {
        val sizes = labels.map { measurer.measure(it, processDockLabelStyle, maxLines = 1).size }
        with(density) {
            ProcessDockMetrics(
                labels,
                maxOf(58.dp, sizes.maxOf { it.height }.toDp() + processGlyph + SpDesign.dockGap + 10.dp),
                maxOf(SpDesign.hitSize, sizes.maxOf { it.width }.toDp() + 8.dp),
            )
        }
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
    metrics: ProcessDockMetrics = rememberProcessDockMetrics(LocalEditorWorkspace.current?.simple == true),
) {
    val studioTouch = rememberSpHaptics()
    val simple = LocalEditorWorkspace.current?.simple == true
    val stages = if (simple) simpleStages else SpStage.entries
    // Simple reorders and omits stages. Its segment index is NOT an enum ordinal.
    val selectedIndex = stage?.let { stages.indexOf(it).takeIf { index -> index >= 0 } }
    val colors = MaterialTheme.colorScheme
    val currentSelect by rememberUpdatedState(onSelect)
    val density = LocalDensity.current
    val (labels, railHeight, minWidth) = metrics
    val rim = remember(colors) {
        Brush.verticalGradient(listOf(colors.onSurface.copy(alpha = .22f), colors.onSurface.copy(alpha = .05f)))
    }
    val shape = RoundedCornerShape(percent = 50)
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
        when { reduceMotion -> 1f; lensIndex == null -> 0.72f; else -> 1f },
        if (reduceMotion) SpMotion.snap() else SpMotion.smooth028(0.001f), label = "lensScale",
    )
    val lensVisible = lensIndex != null
    val lensAlpha = remember { Animatable(if (lensVisible) 1f else 0f) }
    LaunchedEffect(lensVisible, reduceMotion) {
        SpMotion.animateOpacity(lensAlpha, if (lensVisible) 1f else 0f, reduceMotion, 180)
    }
    BoxWithConstraints(
        modifier
            .fillMaxWidth().height(railHeight)
            .pullReadout(spring, labels, reduceMotion)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f },
    ) {
        // Prefer the fixed, scrubbable rail. Never truncate labels or squeeze a target
        // below 48dp in split-screen or when the user has requested larger type.
        val scrollable = maxWidth / stages.size < minWidth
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
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        Box(
            Modifier.fillMaxSize().then(input),
        ) {
            Box(
                Modifier.matchParentSize().shadow(6.dp, shape).border(1.dp, rim, shape).clip(shape)
                    .studioFrostedDock(allowUnsampledTransparency = true),
            )
            Row(
                Modifier.fillMaxHeight().clip(shape).then(gestures)
                    .then(if (scrollable) Modifier else Modifier.fillMaxWidth()).selectableGroup()
                    .drawBehind {
                        val x = if (reduceMotion) pitch * (lensIndex ?: lastLens) else dock.left()
                        drawStudioIndicator(x, pitch, rtl, dock, colors.primaryContainer,
                            lensAlpha.value, lensScale.value.coerceAtMost(1f))
                    },
            ) {
                for ((index, s) in stages.withIndex()) {
                    val focusSource = remember { MutableInteractionSource() }
                    val focused by focusSource.collectIsFocusedAsState()
                    val active = s == stage
                    // Overflow taps belong to selectable until a scroll takes over.
                    val tapping = scrollable && focusSource.collectIsPressedAsState().value
                    val isSlotPressed = enabled && (spring.pressedSlot == index || (tapping && !spring.active))
                    val slotPress by animateFloatAsState(
                        if (isSlotPressed) 1f else 0f,
                        if (reduceMotion) SpMotion.snap() else SpMotion.dockPress<Float>(),
                        label = "tabSlotPress",
                    )
                    val highlighted = lensIndex == index
                    val follow = !reduceMotion && lensVisible
                    val color = if (follow) null else androidx.compose.animation.animateColorAsState(
                        when {
                            highlighted -> colors.onPrimaryContainer
                            else -> colors.onSurfaceVariant
                        },
                        if (reduceMotion) SpMotion.snap() else SpMotion.easeOut(105), label = "tabColor",
                    )
                    fun tabInk() = color?.value ?: lerp(
                        colors.onSurfaceVariant,
                        colors.onPrimaryContainer,
                        dock.coverage(index, pitch),
                    )
                    val commit = { studioTouch.select(); currentSelect(s) }
                    val target = if (scrollable) {
                        Modifier.width(segW)
                            .selectable(
                                selected = active, enabled = enabled, role = Role.Tab,
                                interactionSource = focusSource, indication = LocalIndication.current,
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
                            .spControlId(when (s) {
                                SpStage.GEOMETRY -> "ar_composition_tab"
                                SpStage.FILM_EDGE -> "ar_film_edge_tab"
                                else -> null
                            })
                            .spOriginOf({ onSegmentOrigin(s, it) }, radiusPx = with(density) { (railHeight * .5f).toPx() })
                            .then(if (focused) Modifier.background(colors.onSurface.copy(alpha = .08f), shape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Strictly bind press feedback to the physically pressed slot, never to lens coverage.
                        val pressScale = Modifier.graphicsLayer {
                            scaleX = if (reduceMotion) 1f else 1f - .032f * slotPress
                            scaleY = if (reduceMotion) 1f else 1f - .064f * slotPress
                            if (reduceMotion) alpha = 1f - .14f * slotPress
                        }
                        // Both tints follow the lens in draw. Reading coverage while composing
                        // the vector would invalidate the entire row for every spring frame.
                        val ink = ColorProducer { tabInk() }
                        Column(
                            pressScale, horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(SpDesign.dockGap),
                        ) {
                            Icon(rememberVectorPainter(s.materialIcon), ink, null, Modifier.size(processGlyph))
                            BasicText(
                                labels[index], style = processDockLabelStyle, color = ink,
                                modifier = Modifier.clearAndSetSemantics {}, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

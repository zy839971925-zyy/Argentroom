/* Argentroom for Android — compact, accessible text segments. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.glassPalette

/** Home dock geometry shared by its destinations and independent camera action.
 * The label grows with system font scaling; 26dp glyph + 2dp gap + 10dp padding.
 */
internal fun homeRailHeight(textHeight: Dp): Dp = maxOf(58.dp, textHeight + 38.dp)

/**
 * Used in the Library, Settings and the Film inspector. Allow the whole label to scroll into
 * view at large font scales.
 *
 * Touch ownership invariant:
 *  - Fixed rails (!overflow) own all pointer gestures exclusively via [dockInput]. Individual
 *    slots expose keyboard focus & accessibility semantics without competing pointer recognizers.
 *  - Per-slot press feedback is bound exclusively to [PageSpring.pressedSlot], never to animated
 *    lens coverage, so tapping Right while Left is selected can never bounce Left.
 */
@Composable
internal fun <T> SpOptionRail(
    options: List<Pair<T, String>>,
    current: T,
    modifier: Modifier = Modifier,
    labelStyle: TextStyle = SpDesign.parameter,
    enabled: Boolean = true,
    role: Role = Role.Tab,
    pageNavigation: Boolean = false,
    repeatSelection: Boolean = false,
    floatingDock: Boolean = false,
    /** Floating solid MD3 home bar: a compact indicator behind the glyph, not a refractive capsule. */
    homeNavigation: Boolean = false,
    controlId: (T) -> String? = { null },
    glyph: ((T) -> ImageVector)? = null,
    actionLabel: (T) -> String? = { null },
    onSelect: (T) -> Unit,
) {
    if (options.isEmpty()) return
    val reduce = LocalSpReduceMotion.current
    val chrome = LocalStudioChrome.current
    val colors = MaterialTheme.colorScheme
    val palette = glassPalette()
    val studioTouch = rememberSpHaptics()
    val currentSelect by rememberUpdatedState(onSelect)
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measurer = rememberTextMeasurer()
    val labelSizes = remember(options, density, measurer, labelStyle) {
        options.map { (_, label) -> measurer.measure(label, labelStyle, maxLines = 1).size }
    }
    val longest = labelSizes.maxOf { it.width }
    val minWidth = with(density) {
        maxOf(SpDesign.hitSize.roundToPx(), longest + 24.dp.roundToPx())
    }
    val snugWidth = with(density) {
        maxOf(SpDesign.hitSize.roundToPx(), longest + 8.dp.roundToPx())
    }
    val textHeight = with(density) { labelSizes.maxOf { it.height }.toDp() }
    val showGlyph = glyph != null && (homeNavigation || floatingDock && textHeight <= 24.dp)
    val railHeight = when {
        homeNavigation -> homeRailHeight(textHeight)
        showGlyph -> maxOf(56.dp, textHeight + 34.dp)
        floatingDock -> maxOf(52.dp, textHeight + 16.dp)
        else -> maxOf(SpDesign.hitSize, textHeight + 16.dp)
    }
    val scroll = rememberScrollState()
    val pill = RoundedCornerShape(percent = 50)
    val spring = remember(options.size, pageNavigation) { PageSpring() }
    val hasBackdrop = hasStudioDockSource()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewport = if (constraints.hasBoundedWidth) constraints.maxWidth else minWidth * options.size
        // Keep equal pitch for hit-testing and the optical lens; scroll longer rows.
        val slot = viewport / options.size
        val width = if (slot >= snugWidth) slot else maxOf(minWidth, slot)
        val segment = with(density) { width.toDp() }
        val selectedIndex = options.indexOfFirst { it.first == current }
        val target = width * selectedIndex.coerceAtLeast(0)
        val dock = rememberDockMotion(spring, target.toFloat(), reduce, width.toFloat())
        val left: () -> Float = if (reduce) {
            { (spring.page?.let { width * it } ?: target).toFloat() }
        } else dock.left
        val overflow = width * options.size > viewport
        val readScroll = { if (overflow) scroll.value else 0 }
        val input = if (!enabled || options.size < 2) Modifier else Modifier.dockInput(
            spring, options.size, selectedIndex.takeIf { it >= 0 }, width.toFloat(), overflow,
            scroll = readScroll, repeatTap = repeatSelection, pageNavigation = pageNavigation,
            choose = { currentSelect(options[it].first) },
        )
        val center = (target + (width - viewport) / 2).coerceAtLeast(0)
        LaunchedEffect(center, reduce, overflow, selectedIndex >= 0) {
            if (!overflow || selectedIndex < 0) return@LaunchedEffect
            if (reduce) scroll.scrollTo(center) else scroll.animateScrollTo(center, SpMotion.smooth028(.5f))
        }
        val useBackdrop = !homeNavigation && chrome.glass && floatingDock && hasBackdrop
        Box(
            Modifier.fillMaxWidth().height(railHeight)
                .then(if (!homeNavigation && (pageNavigation || overflow)) Modifier.pullReadout(spring, options.map { it.second }, reduce) else Modifier)
                .then(input)
                .then(if (homeNavigation) Modifier else Modifier.elasticShell(dock)),
        ) {
            Box(
                Modifier.matchParentSize().then(
                    if (homeNavigation) Modifier
                    else if (useBackdrop) Modifier.studioDockBackdrop(
                        focusX = { span ->
                            (left() + width * .5f - readScroll()).let {
                                if (rtl) span - it else it
                            }
                        },
                        pull = { dock.strain() },
                        segmentPx = width.toFloat(),
                        lift = { dock.lift() },
                        stretch = { dock.stretch() },
                    ) else if (chrome.glass) Modifier.spChromeSurface(shape = pill)
                    else Modifier.clip(pill).background(colors.surfaceContainerHigh),
                ),
            )
            Row(
                Modifier.fillMaxHeight()
                    .then(if (homeNavigation) Modifier.align(Alignment.Center) else Modifier)
                    .then(if (overflow) Modifier.clip(pill).horizontalScroll(scroll) else Modifier)
                    .selectableGroup().then(
                        if (homeNavigation) Modifier.drawBehind {
                            if (selectedIndex >= 0 || spring.page != null) {
                                val iw = (width.toFloat() - 8.dp.toPx()).coerceAtLeast(1f)
                                val ih = (size.height - 8.dp.toPx()).coerceAtLeast(1f)
                                val center = left() + width * .5f
                                val physical = if (rtl) size.width - center else center
                                drawRoundRect(
                                    colors.surfaceContainerHighest.copy(alpha = if (enabled) .78f else .45f),
                                    topLeft = Offset(physical - iw * .5f, 4.dp.toPx()),
                                    size = Size(iw, ih),
                                    cornerRadius = CornerRadius(ih * .5f),
                                )
                            }
                        } else Modifier.studioLens(
                            segment,
                            positionPx = left,
                            refract = !useBackdrop,
                            stretch = { dock.stretch() },
                            expansion = { 1f + .16f * dock.lift() },
                            tension = { dock.strain() },
                            opacity = {
                                when {
                                    selectedIndex < 0 && spring.page == null -> 0f
                                    !enabled -> .45f
                                    else -> 1f
                                }
                            },
                        ),
                    ),
            ) {
                options.forEachIndexed { index, (item, label) ->
                    val isSelected = item == current
                    val isPressed = enabled && spring.pressedSlot == index
                    val slotPress by animateFloatAsState(
                        if (isPressed && (!reduce || homeNavigation)) 1f else 0f,
                        if (reduce) SpMotion.snap() else spring(dampingRatio = .72f, stiffness = 900f),
                        label = "slotPress",
                    )
                    val description = actionLabel(item)
                    val focusSource = remember { MutableInteractionSource() }
                    val focused by focusSource.collectIsFocusedAsState()
                    val follow = !reduce && enabled && (selectedIndex >= 0 || spring.page != null)
                    val tint = if (follow) null else animateColorAsState(
                        when {
                            !enabled -> colors.onSurface.copy(alpha = .38f)
                            index != (spring.page ?: selectedIndex) -> colors.onSurfaceVariant
                            homeNavigation -> colors.primary
                            chrome.glass -> palette.accent
                            else -> colors.onSecondaryContainer
                        },
                        if (reduce) SpMotion.snap() else SpMotion.easeOut(105),
                        label = "optionTint",
                    )
                    val commit = {
                        if (!isSelected || repeatSelection) {
                            studioTouch.select()
                            currentSelect(item)
                        }
                    }
                    val slotSemantics = if (overflow) {
                        Modifier.selectable(
                            selected = isSelected,
                            enabled = enabled,
                            role = role,
                            interactionSource = focusSource,
                            indication = if (chrome.glass) null else LocalIndication.current,
                            onClick = commit,
                        ).then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
                    } else {
                        // Fixed rail uses one single-owner pointer gesture (dockInput). Expose
                        // keyboard & TalkBack actions directly without mounting a competing recognizer.
                        Modifier
                            .onKeyEvent { event ->
                                if (enabled && event.type == KeyEventType.KeyUp &&
                                    (event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.DirectionCenter)
                                ) {
                                    commit()
                                    true
                                } else false
                            }
                            .focusable(enabled, focusSource)
                            .semantics(mergeDescendants = true) {
                                if (description != null) contentDescription = description
                                selected = isSelected
                                this.role = role
                                if (enabled) onClick { commit(); true } else disabled()
                            }
                    }
                    Box(
                        Modifier.width(segment).fillMaxHeight().clip(pill)
                            .spControlId(controlId(item))
                            .then(slotSemantics)
                            .then(if (focused && !chrome.glass) Modifier.background(colors.onSurface.copy(alpha = .08f), pill) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        fun ink() = tint?.value ?: lerp(
                            if (chrome.glass && !homeNavigation) palette.ink else colors.onSurfaceVariant,
                            if (homeNavigation) colors.primary else if (chrome.glass) palette.accent else colors.onSecondaryContainer,
                            dock.coverage(index, width.toFloat()),
                        )
                        // Feedback is strictly owned by the physically pressed slot, never by lens coverage.
                        val pressScale = Modifier.graphicsLayer {
                            val s = if (reduce) 1f else 1f - 0.055f * slotPress
                            scaleX = s
                            scaleY = s
                            if (homeNavigation && reduce) alpha = 1f - .14f * slotPress
                        }
                        Column(
                            Modifier.then(pressScale),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (showGlyph) {
                                val painter = rememberVectorPainter(glyph(item))
                                Box(
                                    Modifier.height(if (homeNavigation) 26.dp else 20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Canvas(Modifier.size(if (homeNavigation) 26.dp else 20.dp)) {
                                        with(painter) { draw(size, colorFilter = ColorFilter.tint(ink())) }
                                    }
                                }
                                Spacer(Modifier.height(if (homeNavigation) 2.dp else 1.dp))
                            }
                            BasicText(
                                label,
                                style = labelStyle,
                                maxLines = 1,
                                color = ColorProducer {
                                    if (homeNavigation && showGlyph)
                                        if (follow) lerp(colors.onSurfaceVariant, colors.primary, dock.coverage(index, width.toFloat()))
                                        else if (isSelected) colors.primary else colors.onSurfaceVariant
                                    else ink()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

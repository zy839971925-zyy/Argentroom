/* Argentroom for Android — compact, accessible text segments. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.geometry.Offset
import com.argentroom.app.ui.liquidControl
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import com.argentroom.app.ui.glassPalette
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.argentroom.app.ui.LocalStudioChrome

/**
 * Used in the Library and the Film inspector. Allow the whole label to scroll into view at
 * large font scales. Read motion in placement and drawing, never in the containing screen.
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
    floatingDock: Boolean = false,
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
    val showGlyph = floatingDock && glyph != null && textHeight <= 24.dp
    val railHeight = when {
        showGlyph -> maxOf(56.dp, textHeight + 34.dp)
        floatingDock -> maxOf(52.dp, textHeight + 16.dp)
        else -> maxOf(SpDesign.hitSize, textHeight + 16.dp)
    }
    val scroll = rememberScrollState()
    val pill = RoundedCornerShape(percent = 50)
    val spring = remember(options, pageNavigation) { PageSpring() }
    val lift = animateFloatAsState(
        if (!reduce && spring.page != null) 1.06f else 1f,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(130), label = "heldPage",
    )
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewport = constraints.maxWidth
        // A few pixels of decorative padding should not send the last page
        // off screen at large type. Keep equal pitch for hit-testing and the
        // glass, never scale text or shrink a 48dp target. Longer rows scroll.
        val slot = viewport / options.size
        val width = if (pageNavigation && slot >= snugWidth) slot else maxOf(minWidth, slot)
        val segment = with(density) { width.toDp() }
        val selectedIndex = options.indexOfFirst { it.first == current }
        // A custom EV value is not the first preset. Leave every segment unselected
        // until the user explicitly chooses one, and do not pull the rail to the start.
        val target = width * selectedIndex.coerceAtLeast(0)
        val dock = if (chrome.glass && pageNavigation) rememberDockMotion(spring, target.toFloat(), reduce, width.toFloat()) else null
        val offset = if (dock == null) animateFloatAsState(
            (spring.page?.let { width * it } ?: target).toFloat(),
            if (reduce) SpMotion.snap() else SpMotion.smooth028(.5f), label = "optionPill",
        ) else null
        val left: () -> Float = if (reduce && dock != null) {
            { (spring.page?.let { width * it } ?: target).toFloat() }
        } else dock?.left ?: { offset?.value ?: target.toFloat() }
        val overflow = width * options.size > viewport
        val input = when {
            !enabled || !pageNavigation -> Modifier
            dock != null -> Modifier.glassDockInput(
                spring, options.size, selectedIndex, width.toFloat(), overflow,
                scroll = { scroll.value }, choose = { onSelect(options[it].first) },
            )
            else -> Modifier.elasticPages(
                spring, options.size, selectedIndex, true, width.toFloat(),
                scroll = { scroll.value }, choose = { onSelect(options[it].first) },
            )
        }
        val center = (target + (width - viewport) / 2).coerceAtLeast(0)
        LaunchedEffect(center, reduce, selectedIndex >= 0) {
            if (selectedIndex < 0) return@LaunchedEffect
            if (reduce) scroll.scrollTo(center) else scroll.animateScrollTo(center, SpMotion.smooth028(.5f))
        }
        Box(
            Modifier.fillMaxWidth().height(railHeight)
                .then(if (pageNavigation) Modifier.pullReadout(spring, options.map { it.second }, reduce) else Modifier)
                .then(input)
                .elasticShell(dock),
        ) {
            Box(
                Modifier.matchParentSize().then(
                    if (floatingDock && chrome.glass) Modifier.studioDockBackdrop(
                        focusX = { span ->
                            (left() + width * .5f - scroll.value).let {
                                if (rtl) span - it else it
                            }
                        },
                        pull = { dock?.strain?.invoke() ?: Offset.Zero },
                        segmentPx = width.toFloat(),
                        lift = { dock?.lift?.invoke() ?: 0f },
                        stretch = { dock?.stretch?.invoke() ?: 0f },
                    ) else if (chrome.glass) Modifier.spChromeSurface(shape = pill)
                    else Modifier.clip(pill).background(colors.surfaceContainer),
                ),
            )
            Row(
                Modifier.fillMaxHeight()
                    .then(if (overflow) Modifier.clip(pill).horizontalScroll(scroll) else Modifier)
                    .selectableGroup().studioLens(
                    segment, positionPx = left, stretch = { dock?.stretch?.invoke() ?: 0f },
                    expansion = { if (dock == null) lift.value else 1f + .195f * dock.lift() },
                    tension = { dock?.strain?.invoke() ?: Offset.Zero },
                    opacity = { when { selectedIndex < 0 -> 0f; !enabled -> .45f; else -> 1f } },
                ),
            ) {
                options.forEachIndexed { index, (item, label) ->
                    val selected = item == current
                    val description = actionLabel(item)
                    val press = remember { MutableInteractionSource() }
                    val follow = dock != null && !reduce && enabled && selectedIndex >= 0
                    val tint = if (follow) null else animateColorAsState(
                        when {
                            !enabled -> colors.onSurface.copy(alpha = .38f)
                            index != (spring.page ?: selectedIndex) -> colors.onSurfaceVariant
                            chrome.glass -> palette.accent
                            else -> colors.onSecondaryContainer
                        },
                        if (reduce) SpMotion.snap() else SpMotion.easeOut(105), label = "optionTint",
                    )
                    Box(
                        Modifier.width(segment).fillMaxHeight().clip(pill)
                            .spControlId(if (chrome.glass) controlId(item) else null)
                            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
                            .liquidControl(press, enabled)
                            .selectable(
                                selected = selected, enabled = enabled, role = role, interactionSource = press,
                                indication = if (chrome.glass) null else LocalIndication.current,
                                onClick = { if (!selected) { studioTouch.select(); onSelect(item) } },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        fun ink() = tint?.value ?: lerp(colors.onSurfaceVariant, palette.accent,
                            dock?.coverage(index, width.toFloat()) ?: 0f)
                        val pulse = if (!follow || dock == null) Modifier else Modifier.graphicsLayer {
                            val pressure = dock.lift() * dock.coverage(index, width.toFloat())
                            scaleX = 1f + (if (showGlyph) .12f else .055f) * pressure
                            scaleY = scaleX
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (showGlyph && glyph != null) {
                                val painter = rememberVectorPainter(glyph(item))
                                Canvas(Modifier.size(20.dp).then(pulse)) {
                                    with(painter) { draw(size, colorFilter = ColorFilter.tint(ink())) }
                                }
                                Spacer(Modifier.height(1.dp))
                            }
                            BasicText(
                                label, style = labelStyle, maxLines = 1, color = ColorProducer { ink() },
                                modifier = Modifier.spPressFeedback(press, enabled)
                                    .then(if (showGlyph) Modifier else pulse),
                            )
                        }
                    }
                }
            }
        }
    }
}

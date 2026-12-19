/* Argentroom for Android — compact, accessible text segments. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.geometry.Offset
import com.argentroom.app.ui.liquidControl
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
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
    onSelect: (T) -> Unit,
) {
    if (options.isEmpty()) return
    val reduce = LocalSpReduceMotion.current
    val chrome = LocalStudioChrome.current
    val colors = MaterialTheme.colorScheme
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
    val railHeight = with(density) {
        maxOf(SpDesign.hitSize, labelSizes.maxOf { it.height }.toDp() + 16.dp)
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
        val offset = animateIntAsState(
            spring.page?.let { width * it } ?: target,
            if (reduce) SpMotion.snap() else SpMotion.smooth028(1), label = "optionPill",
        )
        val center = (target + (width - viewport) / 2).coerceAtLeast(0)
        LaunchedEffect(center, reduce, selectedIndex >= 0) {
            if (selectedIndex < 0) return@LaunchedEffect
            if (reduce) scroll.scrollTo(center) else scroll.animateScrollTo(center, SpMotion.smooth028(.5f))
        }
        Box(
            Modifier.fillMaxWidth().height(railHeight)
                .then(if (pageNavigation) Modifier.pullReadout(spring, options.map { it.second }, reduce) else Modifier)
                .clip(pill)
                .then(
                    if (floatingDock && chrome.glass) Modifier.studioDockBackdrop(
                        focusX = { span ->
                            spring.read()?.at?.x ?: (offset.value + width * .5f - scroll.value).let {
                                if (rtl) span - it else it
                            }
                        },
                        pull = { if (reduce) Offset.Zero else spring.tension() },
                    ) else if (chrome.glass) Modifier.spChromeSurface(shape = pill)
                    else Modifier.background(colors.surfaceContainer),
                )
                .elasticPages(
                    spring, options.size, selectedIndex, enabled && pageNavigation, width.toFloat(),
                    scroll = { scroll.value }, choose = { onSelect(options[it].first) },
                )
                .horizontalScroll(scroll),
        ) {
            Row(
                Modifier.fillMaxHeight().selectableGroup().studioLens(
                    segment, positionPx = { offset.value.toFloat() },
                    expansion = { lift.value },
                    tension = { if (reduce) androidx.compose.ui.geometry.Offset.Zero else spring.tension() },
                    opacity = { when { selectedIndex < 0 -> 0f; !enabled -> .45f; else -> 1f } },
                ),
            ) {
                options.forEachIndexed { index, (item, label) ->
                    val selected = item == current
                    val press = remember { MutableInteractionSource() }
                    val tint = animateColorAsState(
                        when {
                            !enabled -> colors.onSurface.copy(alpha = .38f)
                            index != (spring.page ?: selectedIndex) -> colors.onSurfaceVariant
                            chrome.glass -> SpStyle.accent
                            else -> colors.onSecondaryContainer
                        },
                        if (reduce) SpMotion.snap() else SpMotion.easeOut(160), label = "optionTint",
                    )
                    Box(
                        Modifier.width(segment).fillMaxHeight().clip(pill)
                            .spControlId(if (chrome.glass) controlId(item) else null)
                            .liquidControl(press, enabled)
                            .selectable(
                                selected = selected, enabled = enabled, role = role, interactionSource = press,
                                indication = if (chrome.glass) null else LocalIndication.current,
                                onClick = { if (!selected) { studioTouch.select(); onSelect(item) } },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            label, style = labelStyle, color = ColorProducer { tint.value }, maxLines = 1,
                            modifier = Modifier.spPressFeedback(press, enabled),
                        )
                    }
                }
            }
        }
    }
}

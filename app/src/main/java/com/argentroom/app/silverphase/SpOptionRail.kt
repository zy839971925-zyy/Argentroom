/* Argentroom for Android — compact, accessible text segments. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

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
    onSelect: (T) -> Unit,
) {
    if (options.isEmpty()) return
    val reduce = LocalSpReduceMotion.current
    val view = LocalView.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val minWidth = remember(options, density, measurer, labelStyle) {
        options.maxOf { (_, label) -> measurer.measure(label, labelStyle, maxLines = 1).size.width } +
            with(density) { 20.dp.roundToPx() }
    }
    val scroll = rememberScrollState()
    val pill = RoundedCornerShape(24.dp)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewport = constraints.maxWidth
        val width = maxOf(minWidth, viewport / options.size)
        val segment = with(density) { width.toDp() }
        val selectedIndex = options.indexOfFirst { it.first == current }
        // A custom EV value is not the first preset. Leave every segment unselected
        // until the user explicitly chooses one, and do not pull the rail to the start.
        val target = width * selectedIndex.coerceAtLeast(0)
        val offset = animateIntAsState(
            target, if (reduce) SpMotion.snap() else SpMotion.smooth028(1), label = "optionPill",
        )
        val center = (target + (width - viewport) / 2).coerceAtLeast(0)
        LaunchedEffect(center, reduce, selectedIndex >= 0) {
            if (selectedIndex < 0) return@LaunchedEffect
            if (reduce) scroll.scrollTo(center) else scroll.animateScrollTo(center, SpMotion.smooth028(.5f))
        }
        Box(
            Modifier.fillMaxWidth().height(SpDesign.hitSize).clip(pill)
                .background(SpStyle.primary.copy(alpha = .055f)).horizontalScroll(scroll),
        ) {
            if (selectedIndex >= 0) {
                Box(
                    Modifier.offset { IntOffset(offset.value, 0) }
                        .width(segment).fillMaxHeight().padding(4.dp)
                        .background(SpStyle.accent.copy(alpha = if (enabled) .15f else .06f), pill),
                )
            }
            Row(Modifier.fillMaxHeight().selectableGroup()) {
                options.forEach { (item, label) ->
                    val selected = item == current
                    val press = remember { MutableInteractionSource() }
                    val tint = animateColorAsState(
                        if (!enabled) SpStyle.muted else if (selected) SpStyle.accent else SpStyle.secondary,
                        if (reduce) SpMotion.snap() else SpMotion.easeOut(160), label = "optionTint",
                    )
                    Box(
                        Modifier.width(segment).fillMaxHeight().clip(pill)
                            .selectable(
                                selected = selected, enabled = enabled, role = role, interactionSource = press, indication = null,
                                onClick = { if (!selected) { SpHaptics.select(view); onSelect(item) } },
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

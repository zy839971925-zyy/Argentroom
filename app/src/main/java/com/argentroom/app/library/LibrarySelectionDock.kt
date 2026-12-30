/* Argentroom · explicit, adaptive multi-selection actions. GPLv3. */
package com.argentroom.app.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import com.argentroom.app.silverphase.LocalSpReduceMotion
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.silverphase.spPressFeedback
import com.argentroom.app.ui.*

internal data class LibrarySelectionAction(
    val icon: ImageVector,
    val label: Int,
    val enabled: Boolean,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
)

/** Fit localized/scaled labels including their target and padding.
 * Keep a stable priority prefix; never hide actions in a horizontal scroll. */
internal fun libraryDockDirectCount(widths: List<Int>, moreWidth: Int, available: Int): Int {
    if (widths.sum() <= available) return widths.size
    var left = available - moreWidth
    var count = 0
    for (width in widths) {
        if (width > left) break
        left -= width
        count++
    }
    return count
}

// A single clock for the whole row. Visible order starts at the reading
// edge in either layout direction. No delayed click handlers or moving labels.
private val DockArrival = CubicBezierEasing(.18f, .78f, .25f, 1f)
private const val RiseMs = 175
private const val StepMs = 13
private const val LastStep = 5

internal fun dockGlyphPhase(elapsedMs: Float, slot: Int): Float {
    val lag = slot.coerceIn(0, LastStep) * StepMs
    return DockArrival.transform(((elapsedMs - lag) / RiseMs).coerceIn(0f, 1f))
}

/** The same dock for Gallery, Folder and Album. The visible More menu includes
 * every remaining action. Disabled state doesn't change a button's location. */
@Composable
internal fun LibraryActionPill(actions: List<LibrarySelectionAction>, modifier: Modifier = Modifier) {
    val still = LocalSpReduceMotion.current || LocalInspectionMode.current
    val duration = RiseMs + LastStep * StepMs
    val clock = remember { Animatable(if (still) duration.toFloat() else 0f) }
    LaunchedEffect(still) {
        if (still) clock.snapTo(duration.toFloat())
        else if (clock.value < duration) clock.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing))
    }
    fun glyph(slot: Int) = if (still) Modifier else Modifier.graphicsLayer {
        val remaining = 1f - dockGlyphPhase(clock.value, slot)
        translationY = 4.dp.toPx() * remaining
        alpha = 1f - .32f * remaining
        scaleX = 1f - .10f * remaining
        scaleY = scaleX
    }
    val density = LocalDensity.current
    val text = rememberTextMeasurer()
    val more = stringResource(R.string.editor_action_more)
    val labels = actions.map { stringResource(it.label) }
    val minimum = with(density) { 56.dp.roundToPx() }
    val padding = with(density) { 16.dp.roundToPx() }
    val widths = labels.map { label -> maxOf(minimum, text.measure(label,SpDesign.dockLabel,maxLines=1).size.width + padding) }
    val moreWidth = maxOf(minimum,text.measure(more,SpDesign.dockLabel,maxLines=1).size.width + padding)
    val shape = RoundedCornerShape(SpDesign.panelRadius)
    BoxWithConstraints(modifier.padding(horizontal = 12.dp).widthIn(max = 680.dp), contentAlignment = Alignment.Center) {
        val available = (constraints.maxWidth - with(density) { 8.dp.roundToPx() }).coerceAtLeast(1)
        val direct = libraryDockDirectCount(widths,moreWidth,available)
        val rowContent: @Composable RowScope.() -> Unit = {
            for (i in 0 until direct) {
                val a = actions[i]
                key(a.label) {
                    LibraryDockButton(a.icon,labels[i],a.enabled,a.destructive,a.label==R.string.tool_export_action,
                        Modifier.width(with(density) { widths[i].toDp() }),glyph(i),a.onClick)
                }
            }
            if (direct < actions.size) {
                // If rotation or font changes the overflow, dismiss the old
                // menu rather than retargeting actions under a user's finger.
                val overflowLabels = actions.drop(direct).map { it.label }
                var expanded by remember(overflowLabels) { mutableStateOf(false) }
                StudioMenuAnchor(Modifier.width(with(density) { minOf(moreWidth,available).toDp() })) {
                    LibraryDockButton(SpectraIcons.More,more,true,false,false,
                        Modifier.fillMaxWidth().spControlId("ar_library_selection_more"),glyph(direct)) { expanded = true }
                    StudioDropdown(expanded = expanded, onDismissRequest = { expanded = false }) {
                        for (i in direct..actions.lastIndex) {
                            val a = actions[i]
                            StudioDropdownItem(
                                text = { Text(labels[i],color=if(a.destructive&&a.enabled) MaterialTheme.colorScheme.error else Color.Unspecified) },
                                leadingIcon = { Icon(a.icon,null,tint=if(a.destructive&&a.enabled) MaterialTheme.colorScheme.error else LocalContentColor.current) },
                                enabled = a.enabled,
                                onClick = { expanded = false; a.onClick() },
                            )
                        }
                    }
                }
            }
        }
        if (LocalStudioChrome.current.glass) {
            LiquidToolbarRow(modifier = Modifier.spControlId("ar_library_selection_dock"),
                rowModifier = Modifier.padding(4.dp),
                alignment = Alignment.CenterVertically, content = rowContent)
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = shape, shadowElevation = 6.dp,
                modifier = Modifier.border(1.dp,MaterialTheme.colorScheme.outlineVariant.copy(alpha=.50f),shape)
                    .spControlId("ar_library_selection_dock")) {
                Row(Modifier.padding(4.dp),verticalAlignment = Alignment.CenterVertically,content = rowContent)
            }
        }
    }
}

@Composable
private fun LibraryDockButton(icon: ImageVector, label: String, enabled: Boolean,
    destructive: Boolean, accent: Boolean, modifier: Modifier, glyph: Modifier, onClick: () -> Unit,
) {
    val content: @Composable RowScope.() -> Unit = {
        // Commands share the main nav's optical baseline but do not pretend
        // to be selected destinations. Full glyph and label form one target.
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SpDesign.dockGap)) {
            val ink = when {
                !enabled -> LocalContentColor.current
                destructive -> MaterialTheme.colorScheme.error
                accent -> MaterialTheme.colorScheme.primary
                LocalStudioChrome.current.glass -> LocalContentColor.current
                else -> MaterialTheme.colorScheme.onSurface
            }
            Icon(icon,null,Modifier.size(SpDesign.dockGlyph).then(glyph),tint = ink)
            Text(label,style=SpDesign.dockLabel,color=ink,textAlign=TextAlign.Center)
        }
    }
    val target = modifier.heightIn(min = 56.dp)
    val insets = PaddingValues(horizontal=6.dp,vertical=6.dp)
    if (LocalStudioChrome.current.glass) {
        StudioButton(onClick,target,enabled,primary=false,contentPadding=insets,content=content)
    } else {
        val input=remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        TextButton(onClick=onClick,enabled=enabled,interactionSource=input,
            modifier=target.spPressFeedback(input,enabled,.965f),contentPadding=insets,content=content)
    }
}

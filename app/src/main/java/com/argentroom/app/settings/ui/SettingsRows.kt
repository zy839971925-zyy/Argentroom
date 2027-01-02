// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpRevealWhen
import com.argentroom.app.silverphase.spParagraphTransition
import com.argentroom.app.silverphase.spPressFeedback
import com.argentroom.app.silverphase.spStage
import com.argentroom.app.silverphase.spSwapTransition
import com.argentroom.app.ui.IntSlider
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.liquidControl
import com.argentroom.app.ui.MaterialSymbols

/**
 * One row of a [SettingsGroup]. A conditional row keeps its place in the list while hidden, so
 * showing or hiding it neither jumps nor resets the state of the rows after it.
 */
internal class GroupRow(val visible: Boolean, val conditional: Boolean, val content: @Composable () -> Unit)

internal class GroupRows {
    val rows = mutableListOf<GroupRow>()
    fun add(content: @Composable () -> Unit) { rows += GroupRow(true, false, content) }
    /** A row that opens and closes in place with [visible]. Never the first of its group. */
    fun reveal(visible: Boolean, content: @Composable () -> Unit) { rows += GroupRow(visible, true, content) }
}

internal inline fun groupRows(build: GroupRows.() -> Unit): List<GroupRow> = GroupRows().apply(build).rows

internal fun fixedRows(vararg rows: @Composable () -> Unit): List<GroupRow> = rows.map { GroupRow(true, false, it) }

/**
 * One M3 grouped (segmented) list: a heading, then [rows] in a shared rounded container
 * split by hairlines. [order] is the group's place in the page's opening cascade.
 */
@Composable
internal fun SettingsGroup(
    title: String,
    rows: List<GroupRow>,
    note: String? = null,
    order: Int = 0,
) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.settingsTarget(title, title)
            .spStage(order)
            .padding(start = 6.dp, top = 22.dp, bottom = 8.dp)
            .semantics { heading() },
    )
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(SpDesign.groupRadius),
        modifier = Modifier.spStage(order + 1)) {
        CompositionLocalProvider(LocalSettingsGroup provides title) {
        Column(Modifier.fillMaxWidth()) {
            rows.forEachIndexed { i, row ->
                if (row.conditional) SpRevealWhen(row.visible) {
                    GroupHairline()
                    row.content()
                } else {
                    if (i > 0) GroupHairline()
                    row.content()
                }
            }
        }
    }
    }
    if (note != null) {
        Text(
            note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
    }
}

@Composable
private fun GroupHairline() = androidx.compose.material3.HorizontalDivider(
    modifier = Modifier.padding(start = 52.dp, end = 16.dp),
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .42f),
)


/** Padding for a row whose body is a full control (slider, profile picker), not a label. */
@Composable
internal fun RowBody(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { content() }
}
/**
 * A tappable list row: title, optional supporting line, full-row 56dp+ target.
 *
 * [selected] marks the row whose page is open in the detail pane of the two-pane Settings
 * layout (M3 list-detail: the list shows which item the detail belongs to). It is a fill
 * change only, so the row does not move when the selection does.
 */
@Composable
internal fun NavRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    supportingLive: Boolean = false,
    selected: Boolean = false,
    searchTerms: List<String> = emptyList(),
    /** Leading Material Symbol (Pen board, Settings rows). */
    icon: ImageVector? = null,
    /** Trailing hint: chevron for a choice or sub-screen, open-in-new for a link. */
    trailing: ImageVector? = null,
    expanded: Boolean? = null,
) {
    val reduce = LocalSpReduceMotion.current
    val contact = remember { MutableInteractionSource() }
    val rowFill by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(150), label = "settingsSelection",
    )
    // The trailing hint leans the way it points while the row is held.
    val leanDistance = if (LocalLayoutDirection.current == LayoutDirection.Rtl) (-4).dp else 4.dp
    val held by contact.collectIsPressedAsState()
    val lean = animateFloatAsState(
        if (held && enabled) 1f else 0f,
        if (reduce) SpMotion.snap() else if (held) SpMotion.pressIn() else SpMotion.pressRelease(0.001f),
        label = "settingsLean",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .settingsTarget(title, terms = searchTerms)
            .background(rowFill)
            .clickable(interactionSource = contact, indication = LocalIndication.current,
                enabled = enabled, role = Role.Button, onClick = onClick)
            .spPressFeedback(contact, enabled, .985f)
            .semantics { if (selected) this.selected = true }
            .then(modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f),
        )
        if (supporting != null) {
            AnimatedContent(targetState = supporting, transitionSpec = spSwapTransition(reduce),
                modifier = if (supportingLive) Modifier.clearAndSetSemantics {
                    text = AnnotatedString(supporting)
                    liveRegion = LiveRegionMode.Polite
                } else Modifier, label = "settingsValue") { value ->
                Text(value, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        }
        if (trailing != null) {
            val turn = if (expanded == null) null else animateFloatAsState(
                if (expanded) 180f else 0f,
                if (reduce) SpMotion.snap() else SpMotion.smooth028(), label = "settingsDisclosure",
            )
            Icon(
                trailing,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp).size(20.dp).graphicsLayer {
                    if (turn != null) rotationZ = turn.value else translationX = lean.value * leanDistance.toPx()
                },
            )
        }
    }
}

/** The 22dp leading icon of a Settings row, 14dp before the text (M3 list item). */
@Composable
private fun RowIcon(icon: ImageVector?) {
    if (icon == null) return
    Icon(
        icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(end = 14.dp).size(22.dp),
    )
}

/**
 * A one-of-many setting: the row shows the current value; tapping opens a radio dialog
 * that applies the choice on tap and closes (M3 settings: no Save step for a single choice).
 */
@Composable
internal fun <T> ChoiceRow(
    title: String,
    selected: T,
    options: List<T>,
    display: (T) -> String,
    onSelect: (T) -> Unit,
    icon: ImageVector? = null,
    note: String? = null,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    NavRow(
        title = title,
        supporting = display(selected),
        searchTerms = options.map(display),
        enabled = enabled,
        onClick = { open = true },
        icon = icon,
        trailing = MaterialSymbols.ChevronRight,
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                    if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 12.dp))
                    options.forEach { option ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = option == selected,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(option); open = false },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == selected, onClick = null)
                            Text(
                                display(option),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 16.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.editor_cancel)) }
            },
        )
    }
}

/**
 * A labelled switch row. The whole row is the toggle (`Role.Switch`), so TalkBack sees one
 * node — "title, note, switch, on/off" — and the tap target is the full row, not the thumb.
 */
@Composable
internal fun SettingToggleRow(
    title: String,
    note: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val glass = LocalStudioChrome.current.glass
    val face = if (glass) {
        val press = remember { MutableInteractionSource() }
        Modifier.liquidControl(press).toggleable(
            value = checked, role = Role.Switch, interactionSource = press, indication = null,
            onValueChange = onCheckedChange,
        )
    } else {
        val press = remember { MutableInteractionSource() }
        Modifier.toggleable(value = checked, role = Role.Switch, interactionSource = press,
            indication = LocalIndication.current, onValueChange = onCheckedChange)
            .spPressFeedback(press, pressedScale = .985f)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .settingsTarget(title)
            .then(face)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            // Some notes describe the state the switch is in, so they turn over with it.
            AnimatedContent(targetState = note, transitionSpec = spParagraphTransition(LocalSpReduceMotion.current),
                label = "settingsNote") { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // The row owns the single accessible toggle. The thumb adds drag only.
        StudioSwitch(checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * An [IntSlider] for a stored setting: the thumb follows the finger, and the value is saved
 * once, when the drag (or typed value, or reset) is committed, instead of once per drag frame.
 * Each save is a DataStore write, so this keeps the settings write queue short and the
 * onStop flush on its fast path (MAD audit fix 1).
 */
@Composable
internal fun SavedOnReleaseSlider(
    label: String,
    value: Int,
    range: IntRange,
    onCommit: (Int) -> Unit,
    tooltip: String? = null,
) {
    // One draft state for the slider's lifetime, so every callback the slider holds (some
    // outlive recomposition) writes the draft that is on screen. It follows the saved value
    // when that changes from outside, for example the export sheet saving a new quality.
    val draft = remember { mutableIntStateOf(value) }
    LaunchedEffect(value) { draft.intValue = value }
    val saved by rememberUpdatedState(value)
    val commit by rememberUpdatedState(onCommit)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().settingsTarget(label)) { IntSlider(
        label = label,
        value = draft.intValue,
        range = range,
        onValueChange = { draft.intValue = it },
        tooltip = tooltip,
        onValueChangeFinished = { if (draft.intValue != saved) commit(draft.intValue) },
    ) }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.spControlId
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Local to this mounted Settings screen; never store a preference or index hidden controls. */
internal class DirectoryTarget(val group: String, val label: String, val terms: List<String>) {
    var layout: LayoutCoordinates? = null
}
internal class SettingsDirectory {
    val targets = mutableStateListOf<DirectoryTarget>()
    var viewport: LayoutCoordinates? = null
    var highlighted by mutableStateOf<DirectoryTarget?>(null)

    suspend fun reveal(target: DirectoryTarget, scroll: ScrollState, reduceMotion: Boolean) {
        val item = target.layout?.takeIf { it.isAttached } ?: return
        val view = viewport?.takeIf { it.isAttached } ?: return
        val y = (scroll.value + item.positionInRoot().y - view.positionInRoot().y).roundToInt().coerceIn(0, scroll.maxValue)
        if (reduceMotion) scroll.scrollTo(y) else scroll.animateScrollTo(y, SpMotion.easeOut(240))
        highlighted = target
        try { delay(1400) } finally { if (highlighted === target) highlighted = null }
    }
}

internal val LocalSettingsDirectory = staticCompositionLocalOf<SettingsDirectory?> { null }
internal val LocalSettingsGroup = staticCompositionLocalOf { "" }

@Composable
internal fun Modifier.settingsTarget(label: String, group: String = LocalSettingsGroup.current, terms: List<String> = emptyList()): Modifier {
    val index = LocalSettingsDirectory.current ?: return this
    val target = remember(index, group, label, terms) { DirectoryTarget(group, label, terms) }
    DisposableEffect(index, target) {
        index.targets.add(target)
        onDispose { index.targets.remove(target); target.layout = null }
    }
    val accent = MaterialTheme.colorScheme.primary
    return onGloballyPositioned { target.layout = it }.drawWithContent {
        drawContent()
        if (index.highlighted === target) {
            val w = 2.dp.toPx()
            drawRect(accent, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f, size.height * .16f),
                Size(w, size.height * .68f))
        }
    }
}

@Composable
internal fun SettingsDirectoryDialog(index: SettingsDirectory, onDismiss: () -> Unit, onChoose: (DirectoryTarget) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val rows = index.targets.filter {
        if (query.isBlank()) it.group == it.label else it.label.contains(query.trim(), ignoreCase = true) || it.terms.any { term -> term.contains(query.trim(), ignoreCase = true) }
    }.sortedBy { it.layout?.takeIf { l -> l.isAttached }?.positionInRoot()?.y ?: Float.MAX_VALUE }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.settings_directory)) },
        text = {
            Column {
                OutlinedTextField(query, { query = it.take(80) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().spControlId("ar_settings_directory_query"),
                    label = { Text(stringResource(R.string.settings_directory_query)) })
                Spacer(Modifier.height(8.dp))
                if (rows.isEmpty()) Text(stringResource(R.string.settings_directory_empty),
                    style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(rows) { target ->
                        Column(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable(role = Role.Button) { onChoose(target) }
                            .padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                            if (target.label != target.group) Text(target.group, style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                            Text(target.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.screen_close)) } })
}

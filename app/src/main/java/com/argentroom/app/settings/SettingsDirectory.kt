// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.settings

import androidx.compose.animation.core.Animatable
import com.argentroom.app.silverphase.LocalSpReduceMotion
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import com.argentroom.app.ui.MaterialSymbols
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.spControlId
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import java.text.Normalizer
import java.util.Locale

/** Local to this mounted Settings screen; never store a preference or index hidden controls. */
internal class DirectoryTarget(val id: Long, val group: String, val label: String, val terms: List<String>) {
    var layout: LayoutCoordinates? = null
    private val searchLabel = normalizeSettingsQuery(label)
    private val searchGroup = normalizeSettingsQuery(group)
    private val searchTerms = terms.map(::normalizeSettingsQuery)

    /** Rank an actionable visible title ahead of an alias or a contained
     * section. Each term can match a different field (e.g. "GPU device"). */
    fun relevance(query: String, words: List<String>): Int? {
        if (query.isEmpty()) return if (group == label) 0 else null
        if (!words.all { word -> searchLabel.contains(word) ||
                searchTerms.any { it.contains(word) } || searchGroup.contains(word) }) return null
        // A section qualifier is context, not the user's target control.
        // In "诊断 GPU", the GPU title under Diagnostics outranks a
        // generic error-log row that only lists GPU as a search alias.
        val qualified = words.filterNot { searchGroup.contains(it) }
        return when {
            searchLabel == query -> 0
            searchLabel.startsWith(query) -> 1
            words.all { searchLabel.contains(it) } ||
                qualified.isNotEmpty() && qualified.all { searchLabel.contains(it) } -> 2
            words.all { searchLabel.contains(it) || searchTerms.any { term -> term.contains(it) } } -> 3
            else -> 4
        }
    }
}

private val SETTINGS_QUERY_WHITESPACE = Regex("\\s+")
internal fun normalizeSettingsQuery(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT).trim()
        .split(SETTINGS_QUERY_WHITESPACE).joinToString(" ")
internal class SettingsDirectory {
    val targets = mutableStateListOf<DirectoryTarget>()
    private var nextId = 0L
    private var revealGeneration = 0L
    val focusInk = Animatable(0f)
    fun target(group: String, label: String, terms: List<String>) = DirectoryTarget(++nextId, group, label, terms)
    var viewport: LayoutCoordinates? = null
    var highlighted by mutableStateOf<DirectoryTarget?>(null)

    suspend fun reveal(target: DirectoryTarget, scroll: ScrollState, reduceMotion: Boolean) {
        val item = target.layout?.takeIf { it.isAttached } ?: return
        val view = viewport?.takeIf { it.isAttached } ?: return
        val token = ++revealGeneration
        // A second jump can itself be cancelled by a finger. Never leave the
        // previous result painted after its generation has been invalidated.
        highlighted = null
        val y = (scroll.value + item.positionInRoot().y - view.positionInRoot().y).roundToInt().coerceIn(0, scroll.maxValue)
        if (reduceMotion) scroll.scrollTo(y) else scroll.animateScrollTo(y, SpMotion.easeOut(240))
        if (token != revealGeneration) return
        highlighted = target
        try {
            focusInk.snapTo(if (reduceMotion) 1f else 0f)
            if (!reduceMotion) focusInk.animateTo(1f, SpMotion.easeOut(140))
            delay(980)
            if (!reduceMotion && token == revealGeneration) focusInk.animateTo(0f, SpMotion.easeOut(220))
        } finally {
            if (token == revealGeneration) highlighted = null
        }
    }
}

internal val LocalSettingsDirectory = staticCompositionLocalOf<SettingsDirectory?> { null }
/** The containing Settings destination owns the toolbar search control.
 * Standalone screens/previews retain their inline entry. One dialog per page. */
internal val LocalSettingsDirectoryOpen = staticCompositionLocalOf<MutableState<Boolean>?> { null }
internal val LocalSettingsGroup = staticCompositionLocalOf { "" }

@Composable
internal fun Modifier.settingsTarget(label: String, group: String = LocalSettingsGroup.current, terms: List<String> = emptyList()): Modifier {
    val index = LocalSettingsDirectory.current ?: return this
    val target = remember(index, group, label, terms) { index.target(group, label, terms) }
    DisposableEffect(index, target) {
        index.targets.add(target)
        onDispose { index.targets.remove(target); target.layout = null }
    }
    val accent = MaterialTheme.colorScheme.primary
    return onGloballyPositioned { target.layout = it }.drawWithContent {
        drawContent()
        if (index.highlighted === target) {
            // A subtle stock-index-like flash around the whole result is
            // visible even in wide windows; the 2dp edge is still distinct.
            drawRoundRect(accent.copy(alpha = .07f * index.focusInk.value),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(9.dp.toPx()))
            val w = 2.dp.toPx()
            drawRect(accent, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f, size.height * .16f),
                Size(w, size.height * .68f), alpha = index.focusInk.value)
        }
    }
}

@Composable
internal fun SettingsDirectoryDialog(index: SettingsDirectory, onDismiss: () -> Unit, onChoose: (DirectoryTarget) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val field = remember { FocusRequester() }
    val normalized = remember(query) { normalizeSettingsQuery(query) }
    val words = remember(normalized) { normalized.split(' ').filter(String::isNotBlank) }
    // Only the currently registered, available rows are eligible: never index
    // hidden or unsupported controls as if they had a usable location.
    val rows = index.targets.mapNotNull { target ->
        target.relevance(normalized, words)?.let { target to it }
    }.sortedWith(compareBy<Pair<DirectoryTarget, Int>> { it.second }.thenBy {
        it.first.layout?.takeIf { l -> l.isAttached }?.positionInRoot()?.y ?: Float.MAX_VALUE
    }.thenBy { it.first.id }).map { it.first }
    val reduceMotion = LocalSpReduceMotion.current
    val title = stringResource(R.string.settings_directory)
    val search = stringResource(R.string.settings_directory_query)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 520.dp)
                .semantics { paneTitle = title },
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(80) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (normalized.isNotEmpty()) rows.firstOrNull()?.let(onChoose)
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(field).spControlId("ar_settings_directory_query")
                        .semantics { contentDescription = search },
                    placeholder = { Text(search) },
                    leadingIcon = { IconButton(onClick = onDismiss) {
                        Icon(MaterialSymbols.ArrowBack, contentDescription = stringResource(R.string.screen_back))
                    } },
                    trailingIcon = if (query.isEmpty()) null else { {
                        IconButton(onClick = { query = ""; field.requestFocus() }) {
                            Icon(MaterialSymbols.Close, contentDescription = stringResource(R.string.library_search_clear))
                        }
                    } },
                )
                Spacer(Modifier.height(8.dp))
                if (rows.isEmpty()) Text(stringResource(R.string.settings_directory_empty),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp))
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(rows, key = { it.id }) { target ->
                        // Disappearing actions leave immediately. Only live results move;
                        // characters and TalkBack focus do not ride a second, outgoing copy.
                        val motion = if (reduceMotion) Modifier else Modifier.animateItem(
                            fadeInSpec = SpMotion.easeOut(100), placementSpec = SpMotion.smooth028(), fadeOutSpec = null,
                        )
                        Column(motion.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable(role = Role.Button) { onChoose(target) }
                            .padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                            if (target.label != target.group) Text(target.group, style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                            Text(target.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
}

/*
 * Argentroom for Android -- Settings as an M3 list-detail layout on wide windows. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.settings

import com.argentroom.app.R
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.ui.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics

/** The Settings rows that open a page of their own: the detail side of list-detail. */
internal enum class SettingsDetail { ABOUT, HOW_TO, DIAGNOSTICS }

/**
 * Whether Settings shows list and detail side by side: from the M3 expanded width class up,
 * the same breakpoint the editor uses for its side pane. Medium windows stay single-pane
 * because the detail pages (About, How to use) are long reading text that would be squeezed
 * under 480dp beside a 360dp list.
 */
internal fun settingsTwoPane(widthDp: Float): Boolean = listDetailTwoPane(widthDp)

/**
 * Settings, adapted to the window (#293, M3 canonical list-detail).
 *
 * Compact and medium: the single-pane Settings list, and its About / How to use /
 * Diagnostics rows push their own screens via [onOpenDetail].
 *
 * Expanded and wider: the material3-adaptive list-detail scaffold ([ListDetailPanes], #457),
 * the list in a fixed-width leading pane (360dp, 412dp from the large
 * class) and the selected page beside it, with the open row highlighted in the list. A task directory
 * appears until a detail destination is selected.
 * Back leaves Settings as a whole, because both panes are one destination.
 */
@Composable
internal fun SettingsDestination(
    onBack: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
    detailContent: @Composable (SettingsDetail, open: (SettingsDetail) -> Unit) -> Unit =
        { detail, open -> SettingsDetailContent(detail, open) },
    settings: @Composable (selected: SettingsDetail?, open: (SettingsDetail) -> Unit) -> Unit,
) {
    val searchOpen = rememberSaveable { mutableStateOf(false) }
    val searchAction: @Composable RowScope.() -> Unit = {
        IconButton(onClick = { searchOpen.value = true }, modifier = Modifier.spControlId("ar_settings_directory")) {
            Icon(MaterialSymbols.Search, contentDescription = stringResource(R.string.settings_directory))
        }
    }
    CompositionLocalProvider(LocalSettingsDirectoryOpen provides searchOpen) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val title = stringResource(R.string.editor_action_settings)
        // Read here: inside the pane lambdas the BoxWithConstraints receiver is not implicitly reachable.
        val windowWidthDp = maxWidth.value
        // Held across a fold/unfold so the wide layout comes back on the page it showed.
        var detail by rememberSaveable { mutableStateOf<SettingsDetail?>(null) }
        if (!settingsTwoPane(windowWidthDp)) {
            NavScaffold(title, onBack = onBack, actions = searchAction) { settings(null, onOpenDetail) }
        } else ListDetailPanes(
            listWidthDp = sidePaneWidthDp(windowWidthDp),
            list = { NavScaffold(title, onBack = onBack, actions = searchAction) { settings(detail) { detail = it } } },
            detail = {
                val selected = detail
                DetailPane(stringResource(selected?.titleRes ?: R.string.settings_detail_directory)) {
                    if (selected != null) detailContent(selected) { detail = it }
                    else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        listOf(SettingsDetail.HOW_TO, SettingsDetail.DIAGNOSTICS, SettingsDetail.ABOUT).forEach { page ->
                            TextButton(onClick = { detail = page }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(page.titleRes))
                            }
                        }
                    }
                }
            },
        )
    }
    }
}

/** Title of each detail page; the same strings its single-pane screen uses. */
internal val SettingsDetail.titleRes: Int
    get() = when (this) {
        SettingsDetail.ABOUT -> R.string.editor_action_about
        SettingsDetail.HOW_TO -> R.string.screen_howto_title
        SettingsDetail.DIAGNOSTICS -> R.string.editor_nav_diagnostics
    }

/** The body of a detail page, shared by the single-pane routes and the detail pane. */
@Composable
internal fun SettingsDetailContent(detail: SettingsDetail, onOpen: (SettingsDetail) -> Unit) {
    when (detail) {
        SettingsDetail.ABOUT -> AboutScreen(onOpenHowTo = { onOpen(SettingsDetail.HOW_TO) })
        // Header supplied by the surrounding bar, so the guide draws none.
        SettingsDetail.HOW_TO -> HowToUseScreen(onBack = null)
        SettingsDetail.DIAGNOSTICS -> DiagnosticsScreen()
    }
}

/**
 * The detail pane's frame: a small app bar with the page title and no Back arrow (the pane
 * is not a destination of its own; Back belongs to the list pane's bar).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailPane(title: String, content: @Composable () -> Unit) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title, modifier = Modifier.semantics { heading() }) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        ) { content() }
    }
}

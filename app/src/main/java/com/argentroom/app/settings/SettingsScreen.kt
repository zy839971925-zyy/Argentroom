// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.ui.DropdownGroup
import com.argentroom.app.ui.dynamicColorSupported
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.update.UpdateAction
import com.argentroom.app.update.UpdateUiState
import kotlinx.coroutines.launch

/**
 * The Settings UI. [state] is the saved settings; [onAction] reports an edit.
 * [filmGroups]/[printGroups] are the catalog-grouped profile options (may be empty
 * before the engine is ready); [onShowOnboarding] re-launches the welcome flow.
 *
 * Laid out as M3 grouped (segmented) lists: a short heading per group, rows in one
 * rounded container with 2dp gaps. Switches act at once; one-of-many choices open a
 * radio dialog and apply on tap. About, How to use and Diagnostics are rows here, so
 * the editor's overflow menu stays short.
 */
@Composable
internal fun SettingsScreen(
    state: SettingsUiState,
    onAction: (SettingsAction) -> Unit,
    filmGroups: List<DropdownGroup>,
    printGroups: List<DropdownGroup>,
    onShowOnboarding: () -> Unit,
    onReviewAccess: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenHowTo: () -> Unit = {},
    updateUi: UpdateUiState = UpdateUiState(),
    selectedDetail: SettingsDetail? = null,
    onUpdateAction: (UpdateAction) -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
    hasCamera: Boolean? = null,
    persistenceFailed: Boolean = false,
    retryPersistence: () -> Unit = {},
) {
    var history by remember { mutableStateOf(false) }
    if (history) com.argentroom.app.update.ReleaseHistory(updateUi.currentVersion) { history = false }
    val ctx = LocalContext.current
    val cameraAvailable = hasCamera ?: remember(ctx) {
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    val preparationLabels = mapOf(
        ExportPreparationMode.ON_EXPORT to stringResource(R.string.prepare_only_on_export),
        ExportPreparationMode.WHILE_CHARGING to stringResource(R.string.prepare_charging),
        ExportPreparationMode.WHEN_IDLE to stringResource(R.string.prepare_idle),
    )
    val themeLabels = ThemeMode.entries.associateWith { stringResource(it.labelRes) }
    val startScreenLabels = StartScreen.entries.associateWith { stringResource(it.labelRes) }

    val scope = rememberCoroutineScope()
    val reduceMotion = LocalSpReduceMotion.current
    val directory = remember { SettingsDirectory() }
    var storageOpen by rememberSaveable { mutableStateOf(false) }
    if (storageOpen) SettingsStorageDialog { storageOpen = false }
    val toolbarDirectory = LocalSettingsDirectoryOpen.current
    val localDirectory = rememberSaveable { mutableStateOf(false) }
    var directoryOpen by (toolbarDirectory ?: localDirectory)
    if (directoryOpen) SettingsDirectoryDialog(directory, { directoryOpen = false }) { target ->
        directoryOpen = false
        scope.launch { directory.reveal(target, scrollState, reduceMotion) }
    }
    val opensInBrowser = stringResource(R.string.screen_opens_in_browser)
    // Label only: each link row keeps its own click action (null action merges).
    val linkSemantics = Modifier.semantics { onClick(label = opensInBrowser, action = null) }

    CompositionLocalProvider(LocalSettingsDirectory provides directory) {
    Column(
        Modifier
            .fillMaxSize()
            .wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .onGloballyPositioned { directory.viewport = it }
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        if (persistenceFailed) NavRow(
            title = stringResource(R.string.settings_retry_save),
            supporting = stringResource(R.string.settings_not_persisted),
            supportingLive = true, onClick = retryPersistence,
        )
        if (toolbarDirectory == null) androidx.compose.material3.FilledTonalButton(
            onClick = { directoryOpen = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).spControlId("ar_settings_directory"),
        ) {
            Icon(MaterialSymbols.Search, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.settings_directory), modifier = Modifier.padding(start = 10.dp))
        }
        UpdateSettingsSection(updateUi, onUpdateAction, onHistory = { history = true })

        // Material Design is the sole exposed interface style; editing keeps a neutral dark surround.
        SettingsGroup(
            stringResource(R.string.screen_settings_appearance),
            order = 1,
            rows = groupRows {
                add {
                    ChoiceRow(
                        title = stringResource(R.string.screen_settings_theme),
                        icon = MaterialSymbols.Contrast,
                        selected = state.theme,
                        options = ThemeMode.entries.toList(),
                        display = { themeLabels.getValue(it) },
                        onSelect = { onAction(SettingsAction.SetTheme(it)) },
                    )
                }
                // Only offered where the platform can actually do it (API 31+).
                if (dynamicColorSupported) add {
                    SettingToggleRow(
                        title = stringResource(R.string.screen_settings_dynamic_color),
                        icon = MaterialSymbols.Palette,
                        note = stringResource(R.string.screen_settings_dynamic_color_note),
                        checked = state.dynamicColor,
                        onCheckedChange = { onAction(SettingsAction.SetDynamicColor(it)) },
                    )
                }
                // The camera alone owns immersive mode; no hidden toggle for the editor.
                // Per-app language lives in the system (Android 13+); this row only opens it.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && appLanguageChoiceAvailable(ctx)) add {
                    NavRow(
                        title = stringResource(R.string.screen_settings_language),
                        icon = MaterialSymbols.Translate,
                        trailing = MaterialSymbols.OpenInNew,
                        supporting = currentAppLanguageLabel(ctx),
                        onClick = { ctx.startActivity(appLanguageSettingsIntent(ctx)) },
                    )
                }
            },
        )

        // Launch behavior and camera/photo permissions are functional
        // settings, not display preferences. Reuse their existing routes.
        SettingsGroup(
            stringResource(R.string.settings_launch_access),
            order = 2,
            rows = groupRows {
                if (cameraAvailable) add {
                    ChoiceRow(
                        title = stringResource(R.string.screen_settings_start_screen),
                        icon = MaterialSymbols.CameraRoll,
                        selected = state.startScreen,
                        options = StartScreen.entries.toList(),
                        display = { startScreenLabels.getValue(it) },
                        onSelect = { onAction(SettingsAction.SetStartScreen(it)) },
                    )
                }
                add {
                    NavRow(
                        title = stringResource(R.string.studio_access),
                        icon = MaterialSymbols.PhotoLibrary, trailing = MaterialSymbols.ChevronRight,
                        onClick = onReviewAccess,
                    )
                }
            },
        )

        // A local preference can quiet a control, never override Android.
        // Keep the darkroom preference intact while motion is reduced.
        SettingsGroup(
            stringResource(R.string.studio_feedback),
            order = 3,
            rows = groupRows {
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.studio_reduce_transparency),
                        icon = MaterialSymbols.Contrast,
                        note = stringResource(R.string.studio_reduce_transparency_note),
                        checked = state.reduceTransparency,
                        onCheckedChange = { onAction(SettingsAction.SetReduceTransparency(it)) },
                    )
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.studio_pulses),
                        icon = MaterialSymbols.Tune,
                        note = stringResource(R.string.studio_pulses_note),
                        checked = state.hapticsEnabled,
                        onCheckedChange = { onAction(SettingsAction.SetHaptics(it)) },
                    )
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.studio_motion),
                        icon = MaterialSymbols.Pause,
                        note = stringResource(R.string.studio_motion_note),
                        checked = state.reduceMotion,
                        onCheckedChange = { onAction(SettingsAction.SetReduceMotion(it)) },
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add {
                    SettingToggleRow(
                        title = stringResource(R.string.export_darkroom_animation),
                        icon = MaterialSymbols.Image,
                        note = stringResource(
                            if (LocalSpReduceMotion.current || state.reduceMotion) R.string.studio_motion_paused
                            else R.string.export_darkroom_animation_note,
                        ),
                        checked = state.darkroomAnimation,
                        onCheckedChange = { onAction(SettingsAction.SetDarkroomAnimation(it)) },
                    )
                }
            },
        )

        ExportSettingsSection(state, onAction)
        RenderSettingsSection(state, onAction, filmGroups, printGroups)

        // --- 1.0.1: Performance (which GPU renders) ---
        var gpuExpanded by rememberSaveable { mutableStateOf(false) }
        SettingsGroup(
            stringResource(R.string.screen_settings_diagnostics_logs),
            order = 6,
            rows = groupRows {
                add {
                    NavRow(title = stringResource(R.string.settings_diag_row),
                        searchTerms = listOf(stringResource(R.string.settings_diag_row_note)),
                        icon = MaterialSymbols.BugReport, trailing = MaterialSymbols.ChevronRight,
                        onClick = onOpenDiagnostics, selected = selectedDetail == SettingsDetail.DIAGNOSTICS)
                }
                add {
                    val unavailable = stringResource(R.string.settings_gpu_unavailable)
                    val gpuLabel = stringResource(R.string.settings_gpu_device)
                    val cachedGpu by produceState<String?>(initialValue=null, key1=gpuExpanded, key2=unavailable) {
                        if (gpuExpanded && value==null) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            try {
                                com.argentroom.engine.SpektraEngine.gpuDeviceInfo()
                                    .substringBefore(';').trim().ifEmpty { unavailable }
                            } catch (_: LinkageError) { unavailable }
                              catch (_: RuntimeException) { unavailable }
                        }
                    }
                    val detail=cachedGpu.takeIf { gpuExpanded }
                    val disclosure = stringResource(if (gpuExpanded) R.string.widget_state_expanded else R.string.widget_state_collapsed)
                    NavRow(title = gpuLabel, icon = MaterialSymbols.Tune, trailing = MaterialSymbols.ExpandMore,
                        expanded = gpuExpanded, supporting = detail,
                        modifier = Modifier.semantics { stateDescription = disclosure },
                        onClick = { gpuExpanded = !gpuExpanded })
                }
            },
        )

        SettingsGroup(
            stringResource(R.string.cache_group), order = 7,
            rows = fixedRows({
                ChoiceRow(title = stringResource(R.string.prepare_title), icon = MaterialSymbols.Tune,
                    selected = state.exportPreparation, options = ExportPreparationMode.entries.toList(),
                    display = { preparationLabels.getValue(it) },
                    onSelect = { onAction(SettingsAction.SetExportPreparation(it)) })
            }, {
                NavRow(title = stringResource(R.string.cache_title), icon = MaterialSymbols.FolderOpen,
                    trailing = MaterialSymbols.ChevronRight, onClick = { storageOpen = true })
            }),
        )

        // --- Help & feedback, with About folded in ---
        SettingsGroup(
            stringResource(R.string.screen_settings_help_heading),
            order = 8,
            rows = fixedRows(
                {
                    NavRow(
                        title = stringResource(R.string.screen_how_to_use_app),
                        icon = MaterialSymbols.MenuBook,
                        trailing = MaterialSymbols.ChevronRight,
                        onClick = onOpenHowTo,
                        selected = selectedDetail == SettingsDetail.HOW_TO,
                    )
                },
                {
                    NavRow(
                        title = stringResource(R.string.screen_settings_show_onboarding),
                        icon = MaterialSymbols.Help,
                        onClick = onShowOnboarding,
                    )
                },
                {
                    NavRow(
                        title = stringResource(R.string.screen_report_issue),
                        icon = MaterialSymbols.BugReport,
                        trailing = MaterialSymbols.OpenInNew,
                        onClick = { Links.open(ctx, Links.NEW_ISSUE) },
                        modifier = linkSemantics,
                    )
                },
                {
                    NavRow(
                        title = stringResource(R.string.screen_settings_view_issues),
                        trailing = MaterialSymbols.OpenInNew,
                        onClick = { Links.open(ctx, Links.ISSUES) },
                        modifier = linkSemantics,
                    )
                },
                {
                    NavRow(
                        title = stringResource(R.string.screen_settings_source),
                        trailing = MaterialSymbols.OpenInNew,
                        onClick = { Links.open(ctx, Links.SOURCE) },
                        modifier = linkSemantics,
                    )
                },
                {
                    NavRow(
                        title = stringResource(R.string.screen_about_title),
                        icon = MaterialSymbols.Info,
                        trailing = MaterialSymbols.ChevronRight,
                        supporting = stringResource(
                            R.string.screen_about_version, appVersionName(ctx), appVersionCode(ctx),
                        ),
                        onClick = onOpenAbout,
                        selected = selectedDetail == SettingsDetail.ABOUT,
                    )
                },
            ),
        )
    }
    }
}

internal val SEGMENT_GAP = 2.dp
private val SEGMENT_OUTER = 16.dp
private val SEGMENT_INNER = 4.dp

/** Shape of row [index] of [count] in an M3 grouped list (Settings, Photo info). */
internal fun segmentShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) SEGMENT_OUTER else SEGMENT_INNER
    val bottom = if (index == count - 1) SEGMENT_OUTER else SEGMENT_INNER
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

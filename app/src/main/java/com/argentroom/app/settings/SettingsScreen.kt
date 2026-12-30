/*
 * Argentroom for Android — Settings screen. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * App-level settings persisted via AppSettings (SharedPreferences): default output
 * color space, preview resolution, default film/print profiles, export format +
 * quality, theme, a "Show onboarding again" action, a "Report an issue" entry (and a
 * "View issues" link), and rows for How to use, About and Diagnostics. Stateless over the persisted values:
 * it renders [SettingsUiState] and reports edits as [SettingsAction]s to
 * [SettingsViewModel], which writes them to AppSettings. Theme and dynamic colour
 * re-apply immediately (the activity reads them from the same state); the render
 * defaults (preview size, default profiles, output space) apply on the next launch.
 */
package com.argentroom.app.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import com.argentroom.app.silverphase.spPressFeedback
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.silverphase.spSwapTransition
import com.argentroom.app.silverphase.SpRevealWhen
import com.argentroom.app.silverphase.spParagraphTransition
import com.argentroom.app.silverphase.spStage
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.stateDescription
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpDesign
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.ui.*
import com.argentroom.app.update.*
import androidx.compose.ui.graphics.vector.ImageVector
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.argentroom.engine.ColorSpace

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
    val intentLabels = ColourIntent.defaults.associateWith { stringResource(it.title) }
    val preparationLabels = mapOf(
        ExportPreparationMode.ON_EXPORT to stringResource(R.string.prepare_only_on_export),
        ExportPreparationMode.WHILE_CHARGING to stringResource(R.string.prepare_charging),
        ExportPreparationMode.WHEN_IDLE to stringResource(R.string.prepare_idle),
    )
    val themeLabels = ThemeMode.entries.associateWith { stringResource(it.labelRes) }
    val startScreenLabels = StartScreen.entries.associateWith { stringResource(it.labelRes) }
    val formatLabels = ExportFormat.entries.associateWith { stringResource(it.labelRes) }

    val scope = rememberCoroutineScope()
    val reduceMotion = LocalSpReduceMotion.current
    val directory = remember { SettingsDirectory() }
    var storageOpen by rememberSaveable { mutableStateOf(false) }
    if (storageOpen) SettingsStorageDialog { storageOpen = false }
    var directoryOpen by rememberSaveable { mutableStateOf(false) }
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
        androidx.compose.material3.FilledTonalButton(
            onClick = { directoryOpen = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).spControlId("ar_settings_directory"),
        ) {
            Icon(MaterialSymbols.Search, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.settings_directory), modifier = Modifier.padding(start = 10.dp))
        }
        // The direct channel's first Settings group is visible even while networking is off.
        if (updateUi.enabled) SettingsGroup(
            stringResource(R.string.github_update_heading),
            groupRows {
                    add {
                        val stableLabel = stringResource(R.string.github_update_channel_stable)
                        val betaLabel = stringResource(R.string.github_update_channel_beta)
                        ChoiceRow(
                            title = stringResource(R.string.github_update_channel_title),
                            icon = MaterialSymbols.SystemUpdate,
                            selected = updateUi.channel,
                            options = ReleaseChannel.entries,
                            display = { if (it == ReleaseChannel.STABLE) stableLabel else betaLabel },
                            note = stringResource(R.string.github_update_channel_warning),
                            enabled = updateUi.channelSwitchEnabled,
                            onSelect = { onUpdateAction(UpdateAction.SetChannel(it)) },
                        )
                    }
                    add {
                        val detail = when (updateUi.status) {
                            UpdateStatus.IDLE -> updateUi.currentVersion?.let { stringResource(R.string.update_dialog_current, it) }
                            UpdateStatus.CHECKING -> stringResource(R.string.screen_settings_checking)
                            UpdateStatus.UP_TO_DATE -> stringResource(R.string.screen_settings_up_to_date, updateUi.currentVersion.orEmpty())
                            UpdateStatus.WAITING_FOR_STABLE -> stringResource(R.string.github_update_wait_for_newer)
                            UpdateStatus.FAILED -> stringResource(R.string.screen_settings_update_check_failed)
                            UpdateStatus.AVAILABLE -> stringResource(if (updateUi.ready) R.string.github_update_ready_tag
                                else R.string.screen_settings_update_available_tag, updateUi.latestTag.orEmpty())
                        }
                        val shownDetail = if (updateUi.stableFallback) {
                            stringResource(R.string.github_update_beta_unavailable, detail.orEmpty())
                        } else detail
                        NavRow(title = stringResource(R.string.screen_settings_check_updates),
                            supporting = shownDetail, supportingLive = true, icon = MaterialSymbols.SystemUpdate,
                            enabled = updateUi.status != UpdateStatus.CHECKING,
                            onClick = { onUpdateAction(UpdateAction.CheckNow) })
                    }
                    add {
                        NavRow(title = stringResource(R.string.update_history_title),
                            searchTerms = listOf(stringResource(R.string.update_history_offline)),
                            icon = MaterialSymbols.Info, onClick = { history = true })
                    }
                    add {
                        val labels = InstallerRoute.entries.associateWith { stringResource(installerRouteLabel(it)) }
                        ChoiceRow(title = stringResource(R.string.updater_installer),
                            selected = updateUi.installerRoute, options = InstallerRoute.entries,
                            display = labels::getValue, icon = MaterialSymbols.SystemUpdate,
                            note = stringResource(R.string.updater_installer_info),
                            enabled = updateUi.channelSwitchEnabled,
                            onSelect = { onUpdateAction(UpdateAction.SetInstallerRoute(it)) })
                    }
                    val directOffer=updateUi.status==UpdateStatus.AVAILABLE&&updateUi.canDownload
                    reveal(directOffer) {
                        DirectUpdateCard(updateUi,onUpdateAction)
                    }
                    reveal(!directOffer&&updateUi.latestTag!=null&&updateUi.status!=UpdateStatus.CHECKING) {
                        NavRow(title = stringResource(R.string.screen_settings_update_view),
                            icon = MaterialSymbols.Info, onClick = { onUpdateAction(UpdateAction.ShowOffer) })
                    }
                    add {
                        SettingToggleRow(title = stringResource(R.string.screen_settings_auto_update),
                            note = stringResource(R.string.github_update_privacy), icon = MaterialSymbols.SystemUpdate,
                            checked = updateUi.autoCheck, onCheckedChange = { onUpdateAction(UpdateAction.SetAutoCheck(it)) })
                    }
                    reveal(updateUi.autoCheck) {
                        SettingToggleRow(title = stringResource(R.string.github_update_auto_download),
                            note = stringResource(R.string.github_update_auto_download_note), icon = MaterialSymbols.Download,
                            checked = updateUi.autoDownload, onCheckedChange = { onUpdateAction(UpdateAction.SetAutoDownload(it)) })
                    }
            },
        )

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

        // --- Export (what people change most, so it comes before the render internals) ---
        SettingsGroup(
            stringResource(R.string.screen_settings_export),
            order = 4,
            rows = groupRows {
                add {
                    ChoiceRow(
                        title = stringResource(R.string.screen_settings_export_format),
                        icon = MaterialSymbols.IosShare,
                        selected = state.exportFormat,
                        options = ExportFormat.entries.toList(),
                        display = { formatLabels.getValue(it) },
                        onSelect = { onAction(SettingsAction.SetExportFormat(it)) },
                    )
                }
                add {
                    ChoiceRow(
                        title = stringResource(R.string.screen_settings_default_output_cs),
                        icon = MaterialSymbols.Monitor,
                        selected = state.outputColorSpace,
                        options = ColorSpace.entries.toList(),
                        display = { it.name },
                        onSelect = { onAction(SettingsAction.SetOutputColorSpace(it)) },
                    )
                }
                reveal(state.showsQuality) {
                    RowBody {
                        SavedOnReleaseSlider(
                            label = stringResource(R.string.screen_settings_jpeg_quality),
                            value = state.exportQuality,
                            range = 1..100,
                            onCommit = { onAction(SettingsAction.SetExportQuality(it)) },
                        )
                    }
                }
                add {
                    RowBody {
                        var expanded by remember { mutableStateOf(false) }
                        val reduce = LocalSpReduceMotion.current
                        val pulse = rememberSpHaptics()
                        val detail = stringResource(
                            if (expanded) R.string.widget_state_expanded else R.string.widget_state_collapsed,
                        )
                        val rotation = animateFloatAsState(
                            if (expanded) -90f else 90f,
                            animationSpec = if (reduce) SpMotion.snap() else SpMotion.easeOut(160),
                            label = "default-frame",
                        )
                        TextButton(
                            modifier = Modifier.fillMaxWidth().settingsTarget(stringResource(R.string.tool_export_border_heading)).semantics { stateDescription = detail },
                            onClick = { pulse.select(); expanded = !expanded },
                        ) {
                            Text(
                                stringResource(
                                    R.string.settings_default_export_frame,
                                    stringResource(state.exportBorder.labelRes),
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                MaterialSymbols.ChevronRight, contentDescription = null,
                                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation.value },
                            )
                        }
                        AnimatedVisibility(
                            visible = expanded,
                            enter = SpMotion.revealPanel(reduce),
                            exit = SpMotion.hidePanel(reduce),
                        ) {
                            SampleFrameControls(
                                spec = FrameSpec(state.exportBorder, state.exportFrame),
                                onChange = { onAction(SettingsAction.SetExportDefaultFrame(it)) },
                            )
                        }
                    }
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.settings_export_fast_noise),
                        icon = MaterialSymbols.Image,
                        note = stringResource(R.string.settings_export_fast_noise_note),
                        checked = state.fastExportNoise,
                        onCheckedChange = { onAction(SettingsAction.SetFastExportNoise(it)) },
                    )
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.settings_export_exact_route),
                        icon = MaterialSymbols.Image,
                        note = stringResource(R.string.settings_export_exact_route_note),
                        checked = state.exactExport,
                        onCheckedChange = { onAction(SettingsAction.SetExactExport(it)) },
                    )
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.screen_settings_keep_gps),
                        icon = MaterialSymbols.LocationOff,
                        note = stringResource(R.string.screen_settings_keep_gps_note),
                        checked = state.keepGps,
                        onCheckedChange = { onAction(SettingsAction.SetKeepGps(it)) },
                    )
                }
            },
        )

        // --- Render defaults ---
        SettingsGroup(
            stringResource(R.string.screen_settings_render_defaults),
            order = 5,
            rows = groupRows {
                add {
                    ChoiceRow(
                        title = stringResource(R.string.lab_default_intent),
                        icon = MaterialSymbols.Palette,
                        selected = state.colourIntent,
                        options = ColourIntent.defaults,
                        display = { intentLabels.getValue(it) },
                        onSelect = { onAction(SettingsAction.SetColourIntent(it)) },
                    )
                }
                if (filmGroups.isNotEmpty()) add {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().settingsTarget(stringResource(R.string.screen_settings_default_film))) { RowBody {
                        GroupedDropdown(
                            label = stringResource(R.string.screen_settings_default_film),
                            selectedId = state.defaultFilm.ifEmpty { filmGroups.firstOrNull()?.options?.firstOrNull()?.id ?: "" },
                            groups = filmGroups,
                            onSelect = { onAction(SettingsAction.SetDefaultFilm(it)) },
                        )
                    } }
                }
                if (printGroups.isNotEmpty()) add {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().settingsTarget(stringResource(R.string.screen_settings_default_print))) { RowBody {
                        GroupedDropdown(
                            label = stringResource(R.string.screen_settings_default_print),
                            selectedId = state.defaultPrint.ifEmpty { printGroups.firstOrNull()?.options?.firstOrNull()?.id ?: "" },
                            groups = printGroups,
                            onSelect = { onAction(SettingsAction.SetDefaultPrint(it)) },
                        )
                    } }
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.screen_settings_preview_auto),
                        icon = MaterialSymbols.AspectRatio,
                        note = stringResource(
                            if (state.previewAuto) R.string.screen_settings_preview_auto_note
                            else R.string.screen_settings_preview_auto_off_note,
                            state.autoEdges.previewEdge,
                        ),
                        checked = state.previewAuto,
                        onCheckedChange = { onAction(SettingsAction.SetPreviewAuto(it)) },
                    )
                }
                reveal(!state.previewAuto) {
                    RowBody {
                        SavedOnReleaseSlider(
                            label = stringResource(R.string.screen_settings_preview_max_size),
                            value = state.previewMaxSize,
                            range = 128..1024,
                            onCommit = { onAction(SettingsAction.SetPreviewMaxSize(it)) },
                            tooltip = stringResource(R.string.screen_settings_preview_max_size_tip),
                        )
                    }
                }
                add {
                    SettingToggleRow(
                        title = stringResource(R.string.screen_settings_draft_auto),
                        icon = MaterialSymbols.Tune,
                        note = stringResource(
                            if (state.draftAuto) R.string.screen_settings_draft_auto_note
                            else R.string.screen_settings_draft_auto_off_note,
                            state.autoEdges.draftEdge,
                        ),
                        checked = state.draftAuto,
                        onCheckedChange = { onAction(SettingsAction.SetDraftAuto(it)) },
                    )
                }
                reveal(!state.draftAuto) {
                    RowBody {
                        SavedOnReleaseSlider(
                            label = stringResource(R.string.screen_settings_draft_size),
                            value = state.draftMaxPx,
                            range = 128..512,
                            onCommit = { onAction(SettingsAction.SetDraftMaxPx(it)) },
                            tooltip = stringResource(R.string.screen_settings_draft_size_tip),
                        )
                    }
                }
            },
            note = stringResource(R.string.screen_settings_render_defaults_note),
        )

        // --- 1.0.1: Performance (which GPU renders) ---
        val gpuUnavailable = stringResource(R.string.settings_gpu_unavailable)
        val gpuLine by produceState(initialValue = "…", key1 = gpuUnavailable) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // This row is informational. Keep diagnostics and all other controls usable
                // if a device cannot link the native renderer; never infer an active GPU.
                try {
                    com.argentroom.engine.SpektraEngine.gpuDeviceInfo()
                        .substringBefore(';').trim().ifEmpty { gpuUnavailable }
                } catch (_: LinkageError) {
                    gpuUnavailable
                }
            }
        }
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
                    val title = stringResource(R.string.settings_gpu_device)
                    Column(Modifier.fillMaxWidth().settingsTarget(title).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyMedium)
                        Text(gpuLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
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

/**
 * One row of a [SettingsGroup]. A conditional row keeps its place in the list while hidden, so
 * showing or hiding it neither jumps nor resets the state of the rows after it.
 */
private class GroupRow(val visible: Boolean, val conditional: Boolean, val content: @Composable () -> Unit)

private class GroupRows {
    val rows = mutableListOf<GroupRow>()
    fun add(content: @Composable () -> Unit) { rows += GroupRow(true, false, content) }
    /** A row that opens and closes in place with [visible]. Never the first of its group. */
    fun reveal(visible: Boolean, content: @Composable () -> Unit) { rows += GroupRow(visible, true, content) }
}

private inline fun groupRows(build: GroupRows.() -> Unit): List<GroupRow> = GroupRows().apply(build).rows

private fun fixedRows(vararg rows: @Composable () -> Unit): List<GroupRow> = rows.map { GroupRow(true, false, it) }

/**
 * One M3 grouped (segmented) list: a heading, then [rows] in a shared rounded container
 * split by hairlines. [order] is the group's place in the page's opening cascade.
 */
@Composable
private fun SettingsGroup(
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

internal val SEGMENT_GAP = 2.dp
private val SEGMENT_OUTER = 16.dp
private val SEGMENT_INNER = 4.dp

/** Shape of row [index] of [count] in an M3 grouped list (Settings, Photo info). */
internal fun segmentShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) SEGMENT_OUTER else SEGMENT_INNER
    val bottom = if (index == count - 1) SEGMENT_OUTER else SEGMENT_INNER
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Padding for a row whose body is a full control (slider, profile picker), not a label. */
@Composable
private fun RowBody(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { content() }
}

/** The actual updater's primary action, not a shortcut through release
 * notes. Stacked buttons keep both paths reachable at maximum text scale. */
@Composable
private fun DirectUpdateCard(ui:UpdateUiState,onAction:(UpdateAction)->Unit){
    val colors=MaterialTheme.colorScheme
    Surface(color=colors.primaryContainer,contentColor=colors.onPrimaryContainer,
        shape=RoundedCornerShape(20.dp),modifier=Modifier.fillMaxWidth().padding(12.dp)
            .spControlId("ar_settings_update_card")){
        Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Surface(shape=RoundedCornerShape(13.dp),color=colors.surface.copy(alpha=.55f),
                    contentColor=colors.primary) {
                    androidx.compose.foundation.layout.Box(Modifier.size(42.dp),contentAlignment=Alignment.Center){
                        Icon(MaterialSymbols.SystemUpdate,contentDescription=null,modifier=Modifier.size(25.dp))
                    }
                }
                Text(stringResource(if (ui.ready) R.string.github_update_ready_tag else R.string.screen_settings_update_available_tag,
                    ui.latestTag.orEmpty()),
                    style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,
                    modifier=Modifier.weight(1f))
            }
            StudioButton(onClick={onAction(UpdateAction.DownloadNow)},
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).spControlId("ar_settings_direct_update")){
                Text(stringResource(R.string.update_now))
            }
            TextButton(onClick={onAction(UpdateAction.ShowOffer)},
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).spControlId("ar_settings_release_notes")){
                Text(stringResource(R.string.screen_settings_update_view))
            }
        }
    }
}

/**
 * A tappable list row: title, optional supporting line, full-row 56dp+ target.
 *
 * [selected] marks the row whose page is open in the detail pane of the two-pane Settings
 * layout (M3 list-detail: the list shows which item the detail belongs to). It is a fill
 * change only, so the row does not move when the selection does.
 */
@Composable
private fun NavRow(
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
            Icon(
                trailing,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp).size(20.dp).graphicsLayer {
                    translationX = lean.value * leanDistance.toPx()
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
private fun <T> ChoiceRow(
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
private fun SettingToggleRow(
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
private fun SavedOnReleaseSlider(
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

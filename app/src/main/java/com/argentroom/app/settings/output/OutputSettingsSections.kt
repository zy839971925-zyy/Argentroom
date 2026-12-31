// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.editor.SampleFrameControls
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.rememberSpHaptics
import com.argentroom.app.ui.DropdownGroup
import com.argentroom.app.ui.GroupedDropdown
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.engine.ColorSpace

/** Export preferences: final file format, frame, quality and metadata. */
@Composable
internal fun ExportSettingsSection(state: SettingsUiState, onAction: (SettingsAction) -> Unit) {
    val formatLabels = ExportFormat.entries.associateWith { stringResource(it.labelRes) }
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
}

@Composable
internal fun RenderSettingsSection(
    state: SettingsUiState,
    onAction: (SettingsAction) -> Unit,
    filmGroups: List<DropdownGroup>,
    printGroups: List<DropdownGroup>,
) {
    val intentLabels = ColourIntent.defaults.associateWith { stringResource(it.title) }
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
}

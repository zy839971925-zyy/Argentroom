// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.ui.StudioButton
import com.argentroom.app.update.InstallerRoute
import com.argentroom.app.update.ReleaseChannel
import com.argentroom.app.update.UpdateAction
import com.argentroom.app.update.UpdateStatus
import com.argentroom.app.update.UpdateUiState
import com.argentroom.app.update.installerRouteLabel

/** Update availability, channel, installer and explicit download all share the real updater state. */
@Composable
internal fun UpdateSettingsSection(
    updateUi: UpdateUiState,
    onUpdateAction: (UpdateAction) -> Unit,
    onHistory: () -> Unit,
) {
    // The direct channel's first Settings group is visible even while networking is off.
    if (updateUi.enabled) SettingsGroup(
        stringResource(R.string.github_update_heading),
        groupRows {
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
                val directOffer=updateUi.status==UpdateStatus.AVAILABLE&&updateUi.canDownload
                reveal(directOffer) {
                    DirectUpdateCard(updateUi,onUpdateAction)
                }
                reveal(!directOffer&&updateUi.latestTag!=null&&updateUi.status!=UpdateStatus.CHECKING) {
                    NavRow(title = stringResource(R.string.screen_settings_update_view),
                        icon = MaterialSymbols.Info, onClick = { onUpdateAction(UpdateAction.ShowOffer) })
                }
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
                    NavRow(title = stringResource(R.string.update_history_title),
                        searchTerms = listOf(stringResource(R.string.update_history_offline)),
                        icon = MaterialSymbols.Info, onClick = onHistory)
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

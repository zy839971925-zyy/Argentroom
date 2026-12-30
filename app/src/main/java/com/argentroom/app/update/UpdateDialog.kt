/*
 * Argentroom for Android — "What's new" / update dialog. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Shown when the photographer explicitly opens an offer from the Library notice or
 * Settings. Lists the release notes and offers Update
 * (download + system install confirmation), Later, and Skip this version.
 */
package com.argentroom.app.update

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.settings.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.ui.StudioButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

internal fun installerRouteLabel(route: InstallerRoute) = when (route) {
    InstallerRoute.SYSTEM_SESSION -> R.string.updater_builtin
    InstallerRoute.ANDROID_DEFAULT -> R.string.updater_preferred
    InstallerRoute.ALWAYS_ASK -> R.string.updater_always_ask
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun UpdateDialog(offer: UpdateOffer, onAction: (UpdateAction) -> Unit) {
    val stage = offer.stage
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    var picking by rememberSaveable(offer.info.latestTag) { mutableStateOf(false) }
    var launching by remember(stage) { mutableStateOf(false) }
    if (stage == UpdateStage.Installing) {
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        androidx.compose.runtime.LaunchedEffect(activity, owner) {
            if (activity != null) owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                UpdateInstaller.confirmations.collect { pending ->
                    if (pending != null) UpdateInstaller.presentConfirmation(activity, pending)
                }
            }
        }
    }
    val busy = stage == UpdateStage.Preparing || stage is UpdateStage.Downloading || stage is UpdateStage.Verifying
    AlertDialog(
        // While bytes are moving, an outside tap must not silently cancel the download.
        onDismissRequest = { if (!busy) onAction(UpdateAction.Later) },
        properties = DialogProperties(dismissOnClickOutside = !busy),
        title = {
            Text(
                stringResource(if(offer.showNotes)R.string.update_dialog_title else R.string.screen_settings_update_available_tag, offer.info.latestTag),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            val availableHeight=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
            Column(Modifier.heightIn(max=(availableHeight*.64f).coerceIn(144.dp,600.dp)).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.update_dialog_current, offer.info.currentVersion),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(MaterialSymbols.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(if (offer.info.latestTag == "v2.0.1") "V2.0 · v2.0.1" else offer.info.latestTag, style = MaterialTheme.typography.titleMedium.copy(
                                fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
                            val asset = offer.info.apk
                            Text(
                                if (asset != null && offer.info.isNewer) stringResource(R.string.github_update_size,
                                    android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, asset.sizeBytes))
                                else stringResource(R.string.github_update_official_source),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (offer.info.prerelease) Text(stringResource(R.string.github_update_beta_release_warning),
                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                if (AppUpdater.isNewer(offer.info.latestTag, offer.info.currentVersion))
                    Text(stringResource(R.string.github_update_wait_for_newer),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (offer.info.stableFallback) Text(stringResource(R.string.github_update_beta_unavailable, ""),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                if (offer.info.notesCached) Text(stringResource(R.string.github_update_notes_cached),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                if(offer.showNotes) ReleaseNotesView(
                    offer.info.notes, offer.info.notesAvailable,
                    Modifier.fillMaxWidth(),
                ) else TextButton(onClick={onAction(UpdateAction.ShowOffer)},
                    enabled=stage!=UpdateStage.Installing) {
                    Text(stringResource(R.string.screen_settings_update_view))
                }
                if (offer.canInstallInApp) {
                    val routeEnabled = !busy && stage != UpdateStage.Installing
                    TextButton(enabled = routeEnabled, onClick = { picking = !picking }, modifier = Modifier.testTag("update-installer-options")) {
                        Text(stringResource(R.string.updater_using, stringResource(installerRouteLabel(offer.installerRoute))))
                    }
                    if (picking) Column(Modifier.fillMaxWidth().selectableGroup()) {
                        Text(stringResource(R.string.updater_installer_info), style = MaterialTheme.typography.bodySmall)
                        InstallerRoute.entries.forEach { route ->
                            val selected = route == offer.installerRoute
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected, enabled = routeEnabled, role = Role.RadioButton,
                                onClick = { picking = false; onAction(UpdateAction.SetInstallerRoute(route)) }
                            ), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected, onClick = null)
                                Text(stringResource(installerRouteLabel(route)), modifier = Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
                // One stable panel for all stages; no exiting/entering copy
                // and no spring-size transition on every progress callback.
                StageLine(stage)
            }
        },
        confirmButton = {
            when {
                !offer.info.isNewer -> StudioButton(onClick = { onAction(UpdateAction.OpenReleasePage) }) {
                    Text(stringResource(R.string.update_open_release_page))
                }
                busy || stage == UpdateStage.Installing -> StudioButton(onClick = {}, enabled=false) {
                    Text(stringResource(R.string.update_now))
                }
                stage is UpdateStage.ExternalReady -> StudioButton(enabled = !launching, onClick = {
                    if (!launching) {
                        launching = true
                        val uri = android.net.Uri.parse(stage.uri)
                        val opened = runCatching {
                            require(activity != null && ExternalApkInstaller.canHandle(context, uri))
                            activity.startActivity(ExternalApkInstaller.intent(context, uri, stage.route,
                                context.getString(R.string.updater_pick)))
                        }.isSuccess
                        onAction(if (opened) UpdateAction.ExternalOpened else UpdateAction.ExternalUnavailable)
                    }
                }) {
                    Text(stringResource(if (stage.route == InstallerRoute.ALWAYS_ASK) R.string.updater_pick else R.string.updater_open))
                }
                stage == UpdateStage.NeedsPermission -> StudioButton(onClick = { onAction(UpdateAction.OpenInstallSettings) }) {
                    Text(stringResource(R.string.github_update_source_settings))
                }
                stage == UpdateStage.Ready -> StudioButton(onClick = { onAction(UpdateAction.Install) }) {
                    Text(stringResource(R.string.github_update_install))
                }
                stage is UpdateStage.Failed && stage.problem == UpdateProblem.METADATA_CONFLICT ->
                    StudioButton(onClick = { onAction(UpdateAction.CheckNow) }) {
                        Text(stringResource(R.string.update_try_again))
                    }
                stage is UpdateStage.Failed && (stage.problem == UpdateProblem.DOWNLOAD_FAILED ||
                    stage.problem == UpdateProblem.INSTALL_FAILED || stage.problem == UpdateProblem.NO_INSTALLER) ->
                    StudioButton(onClick = { onAction(UpdateAction.Install) }) {
                        Text(stringResource(R.string.update_try_again))
                    }
                stage is UpdateStage.Failed || !offer.canInstallInApp ->
                    StudioButton(onClick = { onAction(UpdateAction.OpenReleasePage) }) {
                        Text(stringResource(R.string.update_open_release_page))
                    }
                else -> StudioButton(onClick = { onAction(UpdateAction.Install) }) {
                    Text(stringResource(R.string.update_now))
                }
            }
        },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                if (stage == UpdateStage.NeedsPermission ||
                    stage is UpdateStage.Failed && stage.problem == UpdateProblem.INSTALL_FAILED) {
                    TextButton(onClick = { onAction(UpdateAction.OpenReleasePage) }) {
                        Text(stringResource(R.string.update_open_release_page))
                    }
                } else if (offer.info.isNewer && !busy && stage !is UpdateStage.Installing) {
                    TextButton(onClick = { onAction(UpdateAction.SkipVersion) }) {
                        Text(stringResource(R.string.update_skip_version))
                    }
                }
                TextButton(onClick = { onAction(UpdateAction.Later) }) {
                    Text(stringResource(if (busy) R.string.update_cancel else R.string.update_later))
                }
            }
        },
    )
}

@Composable
private fun StageLine(stage: UpdateStage) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Column(Modifier.fillMaxWidth().heightIn(min=100.dp).testTag("update-stage-panel"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when(stage) {
            is UpdateStage.Downloading -> LinearProgressIndicator(progress = { stage.fraction }, modifier=Modifier.fillMaxWidth())
            UpdateStage.Preparing,UpdateStage.Verifying -> LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
            else -> Spacer(Modifier.height(4.dp))
        }
        val status = when(stage) {
            UpdateStage.Offer -> R.string.update_direct_hint
            UpdateStage.Preparing -> R.string.update_preparing
            is UpdateStage.ExternalReady -> R.string.updater_verified_handoff
            UpdateStage.Ready -> R.string.github_update_ready
            UpdateStage.NeedsPermission -> R.string.github_update_allow_source_note
            is UpdateStage.Downloading -> R.string.update_downloading
            UpdateStage.Verifying -> R.string.update_verifying
            UpdateStage.Installing -> R.string.update_installing
            is UpdateStage.Failed -> when(stage.problem) {
                UpdateProblem.METADATA_CONFLICT -> R.string.update_failed_metadata_conflict
                UpdateProblem.DOWNLOAD_FAILED -> R.string.update_failed_download
                UpdateProblem.SIGNER_MISMATCH -> R.string.update_failed_signer
                UpdateProblem.VERIFY_FAILED -> R.string.update_failed_verify
                UpdateProblem.NO_INSTALLER -> R.string.updater_no_handler
                UpdateProblem.INSTALL_FAILED -> R.string.update_failed_install
            }
        }
        Text(if(stage is UpdateStage.Downloading)stringResource(status,(stage.fraction*100).toInt()) else stringResource(status),
            style=MaterialTheme.typography.bodySmall,modifier=if(stage is UpdateStage.Downloading) Modifier else live,minLines=2,
            color=if(stage is UpdateStage.Failed)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        // Reserve the byte/rate lines before transfer and through verification,
        // including at 2x text. Empty slots are not accessibility nodes.
        val ctx=androidx.compose.ui.platform.LocalContext.current
        val transfer=stage as? UpdateStage.Downloading
        val bytes=transfer?.takeIf{it.total>0}?.let { stringResource(R.string.update_download_bytes,
            android.text.format.Formatter.formatShortFileSize(ctx,it.received),
            android.text.format.Formatter.formatShortFileSize(ctx,it.total)) }
        val rate=transfer?.bytesPerSecond?.let { stringResource(R.string.update_download_rate,
            android.text.format.Formatter.formatShortFileSize(ctx,it)) }
        Text(bytes?:" ",modifier=if(bytes==null)Modifier.clearAndSetSemantics{}else Modifier,
            style=MaterialTheme.typography.bodySmall)
        Text(rate?:" ",modifier=if(rate==null)Modifier.clearAndSetSemantics{}else Modifier,
            style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun ReleaseNotesView(notes: String, available: Boolean, modifier: Modifier = Modifier) {
    val blocks = remember(notes) { ReleaseNotes.parse(notes) }
    if (blocks.isEmpty()) {
        Text(stringResource(if (available) R.string.update_no_notes else R.string.github_update_notes_unavailable),
            style = MaterialTheme.typography.bodyMedium, modifier = modifier)
        return
    }
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (block in blocks) {
            when (block) {
                is NoteBlock.Heading -> Text(
                    annotated(block.spans, codeBackground),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 6.dp).semantics { heading() },
                )
                is NoteBlock.Bullet -> Row(Modifier.padding(start = (block.level * 12).dp)) {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium)
                    Text(annotated(block.spans, codeBackground), style = MaterialTheme.typography.bodyMedium)
                }
                is NoteBlock.Paragraph ->
                    Text(annotated(block.spans, codeBackground), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun annotated(spans: List<NoteSpan>, codeBackground: androidx.compose.ui.graphics.Color): AnnotatedString =
    buildAnnotatedString {
        for (span in spans) {
            val style = SpanStyle(
                fontWeight = if (span.bold) FontWeight.SemiBold else null,
                fontFamily = if (span.code) FontFamily.Monospace else null,
                background = if (span.code) codeBackground else androidx.compose.ui.graphics.Color.Unspecified,
            )
            withStyle(style) { append(span.text) }
        }
    }

/** Non-modal, action-only notice on the Library; never interrupts a shoot or an edit. */
@Composable
internal fun UpdateLibraryNotice(tag: String, onAction: (UpdateAction) -> Unit, modifier: Modifier) {
    val a11y = androidx.compose.ui.platform.LocalAccessibilityManager.current
    androidx.compose.runtime.LaunchedEffect(tag) {
        val timeout = a11y?.calculateRecommendedTimeoutMillis(8_000, containsText = true, containsControls = true) ?: 8_000
        kotlinx.coroutines.delay(timeout)
        onAction(UpdateAction.NoticeShown)
    }
    val reduce = LocalSpReduceMotion.current
    val entrance = remember(tag, reduce) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(entrance) { if (!reduce) entrance.animateTo(1f, SpMotion.smooth030(.001f)) }
    androidx.compose.material3.Snackbar(
        modifier = modifier.graphicsLayer {
            alpha = entrance.value.coerceIn(0f, 1f)
            translationY = -10.dp.toPx() * (1f - entrance.value)
        },
        action = { TextButton(onClick = { onAction(UpdateAction.DownloadNow) }) {
            Text(stringResource(R.string.update_now))
        } },
        dismissAction = { TextButton(onClick = { onAction(UpdateAction.NoticeShown) }) {
            Text(stringResource(R.string.update_later))
        } },
    ) { Text(stringResource(R.string.screen_settings_update_available_tag, tag)) }
}

/** History is independent of network, channel selection, and download state.
 * Only compose the selected document, even after years of releases. */
@Composable
internal fun ReleaseHistory(current: String?, close: () -> Unit) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val tags by androidx.compose.runtime.produceState<List<String>?>(null, app, current) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.assets.list("").orEmpty().asSequence().filter { it.endsWith(".md") }
                .map { it.removeSuffix(".md") }.filter(AppUpdater::validTag)
                .filter { current == null || !AppUpdater.isNewer(current, it) }
                .sortedWith { a, b -> AppUpdater.compareVersions(b,a) ?: 0 }.toList()
        }
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val tag = selected ?: tags?.firstOrNull()
    var choosing by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest=close,
        title = {
            Column {
                Text(stringResource(R.string.update_history_title))
                if (tag != null) TextButton(onClick = { choosing = !choosing }) {
                    Text(if (choosing) tag else "$tag  ·  " + stringResource(R.string.update_history_select))
                }
            }
        },
        text = {
            androidx.compose.runtime.key(choosing, tag) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    when {
                        tags == null -> LinearProgressIndicator()
                        tag == null -> Text(stringResource(R.string.github_update_notes_unavailable))
                        choosing -> tags.orEmpty().forEach { version ->
                            TextButton(onClick={ selected=version; choosing=false }, modifier=Modifier.fillMaxWidth()) {
                                Text(version, fontWeight=if (version==tag) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                        else -> {
                            val document by androidx.compose.runtime.produceState<String?>(null, tag) {
                                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    AppUpdater.bundledNotes(app, tag).orEmpty()
                                }
                            }
                            if (document == null) LinearProgressIndicator()
                            else ReleaseNotesView(document.orEmpty(), document?.isNotBlank()==true)
                        }
                    }
                }
            }
        },
        confirmButton={TextButton(onClick=close){ Text(stringResource(android.R.string.ok)) }},
    )
}

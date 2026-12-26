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
import androidx.compose.animation.AnimatedContent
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
import com.argentroom.app.silverphase.spSwapTransition
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.ui.StudioButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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

@Composable
internal fun UpdateDialog(offer: UpdateOffer, onAction: (UpdateAction) -> Unit) {
    val stage = offer.stage
    if (stage == UpdateStage.Installing) {
        val activity = androidx.activity.compose.LocalActivity.current
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        androidx.compose.runtime.LaunchedEffect(activity, owner) {
            if (activity != null) owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                UpdateInstaller.confirmations.collect { pending ->
                    if (pending != null) UpdateInstaller.presentConfirmation(activity, pending)
                }
            }
        }
    }
    val busy = stage is UpdateStage.Downloading || stage is UpdateStage.Verifying
    AlertDialog(
        // While bytes are moving, an outside tap must not silently cancel the download.
        onDismissRequest = { if (!busy) onAction(UpdateAction.Later) },
        properties = DialogProperties(dismissOnClickOutside = !busy),
        title = {
            Text(
                stringResource(R.string.update_dialog_title, offer.info.latestTag),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                            Text(offer.info.latestTag, style = MaterialTheme.typography.titleMedium.copy(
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
                if (offer.info.notesCached) Text(stringResource(R.string.github_update_notes_cached),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                ReleaseNotesView(
                    offer.info.notes, offer.info.notesAvailable,
                    Modifier.heightIn(max = 280.dp).fillMaxWidth(),
                )
                val reduce = LocalSpReduceMotion.current
                AnimatedContent(
                    targetState = stage, contentKey = { it::class },
                    transitionSpec = spSwapTransition(reduce), label = "updateStage",
                ) { value -> StageLine(value) }
            }
        },
        confirmButton = {
            when {
                !offer.info.isNewer -> StudioButton(onClick = { onAction(UpdateAction.OpenReleasePage) }) {
                    Text(stringResource(R.string.update_open_release_page))
                }
                stage is UpdateStage.Downloading || stage is UpdateStage.Verifying -> Unit
                stage is UpdateStage.Installing -> Unit
                stage == UpdateStage.NeedsPermission -> StudioButton(onClick = { onAction(UpdateAction.OpenInstallSettings) }) {
                    Text(stringResource(R.string.github_update_source_settings))
                }
                stage == UpdateStage.Ready -> StudioButton(onClick = { onAction(UpdateAction.Install) }) {
                    Text(stringResource(R.string.github_update_install))
                }
                stage is UpdateStage.Failed && (stage.problem == UpdateProblem.DOWNLOAD_FAILED ||
                    stage.problem == UpdateProblem.INSTALL_FAILED) ->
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
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
    when (stage) {
        UpdateStage.Offer -> Unit
        UpdateStage.Ready -> Text(stringResource(R.string.github_update_ready), modifier = live)
        UpdateStage.NeedsPermission -> Text(stringResource(R.string.github_update_allow_source_note), modifier = live)
        is UpdateStage.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LinearProgressIndicator(progress = { stage.fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                stringResource(R.string.update_downloading, (stage.fraction * 100).toInt()),
                style = MaterialTheme.typography.bodySmall,
                modifier = live,
            )
            if (stage.total > 0) Text(
                stringResource(R.string.update_download_bytes,
                    android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, stage.received),
                    android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, stage.total)),
                style = MaterialTheme.typography.bodySmall,
            )
            stage.bytesPerSecond?.let { rate ->
                Text(stringResource(R.string.update_download_rate,
                    android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, rate)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
        UpdateStage.Verifying -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.update_verifying), style = MaterialTheme.typography.bodySmall, modifier = live)
        }
        UpdateStage.Installing ->
            Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodySmall, modifier = live)
        is UpdateStage.Failed -> Text(
            stringResource(
                when (stage.problem) {
                    UpdateProblem.DOWNLOAD_FAILED -> R.string.update_failed_download
                    UpdateProblem.SIGNER_MISMATCH -> R.string.update_failed_signer
                    UpdateProblem.VERIFY_FAILED -> R.string.update_failed_verify
                    UpdateProblem.INSTALL_FAILED -> R.string.update_failed_install
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = live,
        )
    }
}

@Composable
private fun ReleaseNotesView(notes: String, available: Boolean, modifier: Modifier = Modifier) {
    val blocks = remember(notes) { ReleaseNotes.parse(notes) }
    if (blocks.isEmpty()) {
        Text(stringResource(if (available) R.string.update_no_notes else R.string.github_update_notes_unavailable),
            style = MaterialTheme.typography.bodyMedium, modifier = modifier)
        return
    }
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    Column(
        modifier.verticalScroll(rememberScrollState()),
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
        action = { TextButton(onClick = { onAction(UpdateAction.ShowOffer) }) {
            Text(stringResource(R.string.screen_settings_update_view))
        } },
        dismissAction = { TextButton(onClick = { onAction(UpdateAction.NoticeShown) }) {
            Text(stringResource(R.string.update_later))
        } },
    ) { Text(stringResource(R.string.screen_settings_update_available_tag, tag)) }
}

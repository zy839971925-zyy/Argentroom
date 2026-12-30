/*
 * Argentroom for Android — the editor's Export and Share entry points. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Moved out of EditorScreen (#273): the sheet's Export run, the deferral of an Export
 * or Share tap while a preview render runs, and the export probe. Engine, preview-busy and the
 * source are read through their state holders, so the deferred run sees them live.
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import android.content.Context
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

internal enum class ExportTap { SAVE, SHARE }

/**
 * One intent, for one exact authorized source. Save opens options immediately and
 * supersedes any queued Share. Reopening a source cannot resurrect an old Share.
 */
@Composable
internal fun rememberExportTap(
    owner: ExportSourceIdentity,
    busy: State<Boolean>,
    awaitCancel: suspend (ExportTap) -> Boolean,
    onSourceUnavailable: () -> Unit = {},
    onReady: (ExportTap) -> Unit,
): (ExportTap) -> Unit {
    var pending by remember(owner) { mutableStateOf<ExportTap?>(null) }
    val ready by rememberUpdatedState(onReady)
    val waitForCancel by rememberUpdatedState(awaitCancel)
    val sourceUnavailable by rememberUpdatedState(onSourceUnavailable)
    fun submit(tap: ExportTap) {
        pending = null
        if (owner.authorizationRequired || !ExportSourceIdentityAuthority.isCurrentBinding(owner)) {
            sourceUnavailable()
            return
        }
        // Save opens options, not a render. Waiting here makes the toolbar appear dead
        // while a slow preview computes; only one-tap Share needs to wait for it.
        if (tap == ExportTap.SHARE && busy.value) pending = tap else ready(tap)
    }
    // Avoid a new read of preview state in the main editor when no tap waits.
    if (pending != null) {
        LaunchedEffect(owner, pending, busy.value) {
            val tap = pending ?: return@LaunchedEffect
            if (!busy.value) {
                submit(tap)
            } else {
                // Most previews finish in under this window. Longer ones get
                // an explicit, cancellable receipt. The host removes it when
                // this effect leaves (settled, replaced, rebound or disposed).
                delay(350)
                if (busy.value && pending == tap &&
                    ExportSourceIdentityAuthority.isCurrentBinding(owner) &&
                    waitForCancel(tap) && pending == tap
                ) pending = null
            }
        }
    }
    // A capturing local function reference compares equal across different owners
    // on the JVM. Clickable can then keep the callback for the photo we just left.
    // Give each binding its own lambda; late gestures still fail the exact-owner check.
    return remember(owner, busy) { { tap: ExportTap -> submit(tap) } }
}

/** Reviewing output options needs a live photo binding, but does not start rendering. */
@StringRes
internal fun editorExportOptionsBlock(
    identity: ExportSourceIdentity,
    uri: String?,
    sourceAllowed: Boolean,
    inFlight: Boolean,
): Int? = when {
    !sourceAllowed || identity.authorizationRequired ||
        identity.uri != uri || !ExportSourceIdentityAuthority.isCurrentBinding(identity) ->
        R.string.editor_status_source_access_required
    inFlight -> R.string.editor_status_export_running
    else -> null
}

/** Used at the actual output/Share boundary, including after a system permission callback. */
@StringRes
internal fun editorExportBlock(
    identity: ExportSourceIdentity,
    uri: String?,
    sourceAllowed: Boolean,
    engineReady: Boolean,
    inFlight: Boolean,
): Int? {
    val entry = editorExportOptionsBlock(identity, uri, sourceAllowed, inFlight)
    return when {
        entry == R.string.editor_status_source_access_required -> entry
        !engineReady -> R.string.editor_status_initializing
        else -> entry
    }
}

internal fun requestEditorExportSheet(
    vm: ExportViewModel,
    keepGpsAllowed: Boolean,
    lastUsedPreset: ExportPreset?,
    @StringRes blocked: Int?,
    announce: (Int) -> Unit,
) {
    if (vm.current.sheetOpen) return
    if (blocked != null) {
        announce(blocked)
        return
    }
    vm.respectLocationOptOut(keepGpsAllowed)
    vm.onAction(ExportAction.OpenWithPreset(lastUsedPreset))
}

internal class EditorExportActions(
    val launchEditorExport: (ExportPresetDocument) -> Unit,
    val requestExport: () -> Unit,
    val requestShare: () -> Unit,
)

@Composable
internal fun rememberEditorExportActions(
    dispatchers: AppDispatchers,
    exportVm: ExportViewModel,
    exportPresetVm: ExportPresetViewModel,
    ctx: Context,
    scope: CoroutineScope,
    state: ParamsState,
    engineState: State<SpektraEngine?>,
    previewBusyState: State<Boolean>,
    readExportPreviewBusy: () -> Boolean,
    sourceRenderAllowed: Boolean,
    sourceUriState: State<Uri?>,
    sourceNameState: State<String>,
    exportSourceIdentity: ExportSourceIdentity,
    snackbarHost: SnackbarHostState,
    legacyStoragePermission: ManagedActivityResultLauncher<String, Boolean>,
    mediaLocationPermissionMissing: () -> Boolean,
    currentSourceDecodeRequest: () -> SourceDecodeRequest,
    readExpectedSourceRevision:()->Pair<String,Long>?,
    checkpointEditorSession: () -> Boolean,
    onSettingsAction: (SettingsAction) -> Unit,
    statusState: MutableState<String>,
): EditorExportActions {
    val engine by engineState
    val previewBusy by previewBusyState
    val liveExportPreviewBusy by rememberUpdatedState(readExportPreviewBusy)
    val exportPreviewBusyState = remember {
        androidx.compose.runtime.derivedStateOf { liveExportPreviewBusy() }
    }
    val sourceUri by sourceUriState
    val sourceName by sourceNameState
    var status by statusState
    // What the sheet's Export button (and the pill's Share) runs: the same checks and the
    // same run either way. [rememberPreset] off for Share, which uses the last preset without
    // re-marking it (the preset list may not have loaded yet).
    fun launchEditorExport(exportPresets: ExportPresetDocument, rememberPreset: Boolean = true) {
        startEditorExport(
            dispatchers = dispatchers,
            exportVm = exportVm,
            exportPresetVm = exportPresetVm,
            ctx = ctx,
            scope = scope,
            state = state,
            engine = engine,
            previewBusy = readExportPreviewBusy(),
            sourceRenderAllowed = sourceRenderAllowed,
            sourceUri = sourceUri,
            sourceName = sourceName,
            exportSourceIdentity = exportSourceIdentity,
            exportPresets = exportPresets,
            snackbarHost = snackbarHost,
            legacyStoragePermission = legacyStoragePermission,
            mediaLocationPermissionMissing = mediaLocationPermissionMissing,
            currentSourceDecodeRequest = currentSourceDecodeRequest,
            readExpectedSourceRevision=readExpectedSourceRevision,
            checkpointEditorSession = checkpointEditorSession,
            onSettingsAction = onSettingsAction,
            setStatus = { status = it },
            rememberPreset = rememberPreset,
        )
    }
    fun announce(@StringRes reason: Int) {
        val message = ctx.getString(reason)
        status = message
        scope.showEditorMessage(snackbarHost, message)
    }
    fun exportBlock() = editorExportBlock(
        exportSourceIdentity, sourceUri?.toString(), sourceRenderAllowed,
        engine != null, exportVm.current.inFlight,
    )
    fun openExportSheetIfAllowed() {
        val blocked = editorExportOptionsBlock(
            exportSourceIdentity, sourceUri?.toString(), sourceRenderAllowed, exportVm.current.inFlight,
        )
        requestEditorExportSheet(
            exportVm, AppSettings.from(ctx).exportKeepGps,
            exportPresetVm.uiState.value.lastUsedPreset, blocked, ::announce,
        )
        Diag.i("export-entry options open=${exportVm.current.sheetOpen} " +
            "authorized=${blocked != R.string.editor_status_source_access_required} " +
            "engineReady=${engine != null} previewBusy=$previewBusy")
    }
    // The pill's Share half: send the file just saved if nothing changed since, otherwise
    // export with the last-used choices (no sheet) and share the result when it lands.
    fun shareExportIfAllowed() {
        if (exportVm.current.sheetOpen) return
        exportBlock()?.let { announce(it); return }
        // The queue calls Share only after the preview settles.
        if (readExportPreviewBusy()) return
        val presets = exportPresetVm.uiState.value
        val last = exportVm.savedShareOrRequestRender(
            AppSettings.from(ctx).exportKeepGps, presets.lastUsedPreset,
        )
        if (last != null) {
            if (!shareExportedFile(ctx, last.first, last.second)) {
                status = ctx.getString(R.string.editor_status_no_share_target)
            }
            return
        }
        launchEditorExport(presets, rememberPreset = false)
        // Nothing started (a permission or settings check stopped it): drop the request so a
        // later plain export does not open the share sheet.
        if (!exportVm.current.inFlight) exportVm.onAction(ExportAction.ShareHandled)
    }
    val submit = rememberExportTap(
        owner = exportSourceIdentity,
        busy = exportPreviewBusyState,
        onSourceUnavailable = {
            Diag.i("export-entry rejected stale or unauthorized source")
            announce(R.string.editor_status_source_access_required)
        },
        awaitCancel = { tap ->
            snackbarHost.showSnackbar(
                message = ctx.getString(
                    when (tap) {
                        ExportTap.SAVE -> R.string.editor_wait_export_options
                        ExportTap.SHARE -> R.string.editor_wait_share
                    },
                ),
                actionLabel = ctx.getString(R.string.editor_cancel),
                duration = SnackbarDuration.Indefinite,
            ) == SnackbarResult.ActionPerformed
        },
    ) { tap ->
        when (tap) {
            ExportTap.SAVE -> openExportSheetIfAllowed()
            ExportTap.SHARE -> shareExportIfAllowed()
        }
    }
    // A retained ViewModel must not own the old Activity's context or status.
    DisposableEffect(exportPresetVm, ctx, statusState) {
        val report: (String) -> Unit = {
            status = ctx.getString(R.string.editor_status_export_preset_failed, it)
        }
        exportPresetVm.onError = report
        onDispose {
            if (exportPresetVm.onError === report) exportPresetVm.onError = {}
        }
    }
    // Share reads the last-used preset without opening the sheet, so load the presets once.
    LaunchedEffect(exportPresetVm) { exportPresetVm.load() }
    val openForProbe by rememberUpdatedState({ openExportSheetIfAllowed() })
    LaunchedEffect(Unit) {
        if (!editorProbe.isArmed()) return@LaunchedEffect
        editorProbe.exportProbeRequests.collect { request ->
            openForProbe()
            editorProbe.publishExportProbeResult(
                request.sequence,
                exportVm.current.sheetOpen,
            )
        }
    }

    return EditorExportActions(
        launchEditorExport = { launchEditorExport(it) },
        requestExport = {
            Diag.i("export-entry save pressed")
            submit(ExportTap.SAVE)
        },
        requestShare = { submit(ExportTap.SHARE) },
    )
}

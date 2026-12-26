/*
 * Argentroom for Android — editor export result and sheet host. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.*
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.State
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The running export's full-screen mask, or a finished export's share sheet / "Saved" snackbar.
 * Split out of [EditorScreen] (#273).
 */
@Composable
internal fun EditorExportResult(
    runningId: Long?,
    displacedNotice: Long?,
    exportDone: Boolean,
    preview: Bitmap?,
    exportLastShare: Pair<String, String>?,
    exportVm: ExportViewModel,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState,
    setStatus: (String) -> Unit,
) {
    // --- full-screen export mask ---
    if (runningId != null) {
        // A held press must not transfer to a successor. A late accessibility action
        // still targets only the displayed id, even before the next recomposition.
        key(runningId) {
            ExportMask(
                runId = runningId,
                photo = preview,
                onCancel = {
                    if (ExportWorkRuntime.cancel(runningId)) {
                        setStatus(ctx.getString(R.string.editor_status_cancelling_export))
                    }
                },
            )
        }
    } else if (displacedNotice != null) {
        // The compact phone status shows preview state, not arbitrary messages.
        // Do not dismiss or delay another batch's only Stop action. This notice
        // never intercepts Back or keeps the editor locked during reconciliation.
        val batch by BatchExportTracker.state.collectAsStateWithLifecycle()
        var handled by rememberSaveable(displacedNotice) { mutableStateOf(false) }
        if (!handled && batch == null) LaunchedEffect(displacedNotice) {
            snackbarHost.showSnackbar(
                message = ctx.getString(R.string.editor_status_prev_export_reconciling),
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            handled = true
        }
    } else if (exportDone) {
        // The result, without covering the photo: the pill shows its check, and either
        // the share sheet opens (the run came from Share) or a Snackbar says where the
        // file went, with Open. Keyed on the file, and remembered across recreation, so a
        // rotation does not announce the same save twice.
        val result = exportLastShare
        var announced by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(result) {
            if (result == null || announced == result.first) return@LaunchedEffect
            val outcome = exportVm.claimResult(result, AppSettings.from(ctx).exportKeepGps)
            val (published, mime) = result
            when (outcome) {
                ExportHandoff.STALE -> return@LaunchedEffect
                ExportHandoff.LOCATION_CHANGED -> {
                    val message = ctx.getString(R.string.editor_saved_location_changed)
                    setStatus(message)
                    scope.showEditorMessage(snackbarHost, message)
                }
                ExportHandoff.SHARE -> {
                    if (!shareExportedFile(ctx, published, mime)) {
                        setStatus(ctx.getString(R.string.editor_status_no_share_target))
                    }
                }
                ExportHandoff.SAVED -> {
                    scope.showEditorMessage(
                        snackbarHost,
                        ctx.getString(R.string.editor_export_saved),
                        actionLabel = ctx.getString(R.string.editor_export_open),
                    ) {
                        if (!openExportedFile(ctx, published, mime)) {
                            setStatus(ctx.getString(R.string.editor_status_no_open_target))
                        }
                    }
                }
            }
            announced = result.first
        }
    }
}

/**
 * The export options sheet and the permission asks tied to it. A restartable composable of its
 * own that reads [exportUiState] itself, so sheet state never recomposes the editor (#270).
 * Split out of [EditorScreen] (#273).
 */
@Composable
internal fun EditorExportSheetHost(
    exportUiState: State<ExportUiState>,
    exportVm: ExportViewModel,
    exportPresetVm: ExportPresetViewModel,
    ctx: Context,
    state: ParamsState,
    preview: Bitmap?,
    engine: SpektraEngine?,
    sourceUri: Uri?,
    sourceKind: SourceKind,
    exportSourceIdentity: ExportSourceIdentity,
    confirmBlock: Int?,
    readConfirmBlock: () -> Int?,
    readPreviewBusy: () -> Boolean,
    legacyStoragePermission: ManagedActivityResultLauncher<String, Boolean>,
    batchPicker: ManagedActivityResultLauncher<Array<String>, List<Uri>>,
    pairPicker: ManagedActivityResultLauncher<Array<String>, Uri?>,
    requestMediaLocationIfMissing: () -> Unit,
    exportAskingNotificationsOnce: (() -> Unit) -> Unit,
    launchEditorExport: (ExportPresetDocument) -> Unit,
    setStatus: (String) -> Unit,
    embedded: Boolean = false,
) {
    val exportUi by exportUiState
    // Legacy storage (API <= 28) is asked when the export SHEET opens -- NOT when
    // the export starts. A system permission dialog takes focus, and on the
    // measured device losing /top-app costs 3.90x (§15.1). Notifications are
    // asked by the first Export tap instead (exportAskingNotificationsOnce).
    LaunchedEffect(exportUi.sheetOpen) {
        val showExportSheet = exportUi.sheetOpen
        if (showExportSheet &&
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                ctx,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                legacyStoragePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    // ACCESS_MEDIA_LOCATION is asked for at the same moment and for the same reason,
    // and again if "Include location (GPS)" is switched on inside the open sheet.
    LaunchedEffect(exportUi.sheetOpen, exportUi.keepGps) {
        if (exportVm.current.sheetOpen) {
            requestMediaLocationIfMissing()
        }
    }

    LaunchedEffect(exportUi.sheetOpen, embedded) {
        if (exportUi.sheetOpen) Diag.i("export-entry options surface composed embedded=$embedded")
    }

    // --- Lightroom-style export options sheet ---
    if (exportUi.sheetOpen || embedded) {
        val exportPresets by exportPresetVm.uiState.collectAsStateWithLifecycle()
        // The explicit toolbar action snapshots an already loaded preset before
        // opening. Late reads may update the chip list, not visible choices (GPS
        // included). Restored sheets and failed exports keep their own values.
        LaunchedEffect(exportPresetVm) { exportPresetVm.load() }
        val matchingPreset = exportPresets.presets.firstOrNull {
            it.matches(exportUi.options, exportUi.keepGps)
        }?.name
        val settings = AppSettings.from(ctx)
        val globalFrame = state.cameraOutputFrame ?: settings.exportFrameSpec
        val confirmation = rememberEditorExportConfirmation(
            owner = exportSourceIdentity,
            open = exportUi.sheetOpen,
            isOpen = { exportVm.current.sheetOpen },
            readBlock = readConfirmBlock,
            readPreviewBusy = readPreviewBusy,
            readSelection = {
                val form = exportVm.current
                val currentSettings = AppSettings.from(ctx)
                EditorExportSelection(
                    options = form.options.resolveFrameDefault(state.cameraOutputFrame ?: currentSettings.exportFrameSpec),
                    keepGps = form.keepGps,
                    colorSpace = state.outputColorSpace,
                    cctf = state.savingCctfEncoding,
                    fast = form.options.renderMode.fast(currentSettings.fastRender),
                    fastNoise = currentSettings.fastExportNoise,
                )
            },
            askPermission = exportAskingNotificationsOnce,
            start = { launchEditorExport(exportPresets) },
        )
        ExportSheet(
            presetNames = exportPresets.presets.map { it.name },
            selectedPreset = matchingPreset,
            onSelectPreset = { name ->
                exportPresets.presets.firstOrNull { it.name == name }?.let { p ->
                    exportVm.onAction(ExportAction.SetOptions(p.options))
                    exportVm.onAction(ExportAction.SetKeepGps(p.keepGps))
                }
            },
            onSavePreset = { name ->
                exportPresetVm.save(name, exportVm.current.options, exportVm.current.keepGps)
                setStatus(ctx.getString(R.string.editor_status_export_preset_saved, name))
            },
            onDeletePreset = { name -> exportPresetVm.delete(name) },
            options = exportUi.options,
            onOptionsChange = { options ->
                if (state.cameraOutputFrame != null && !options.useGlobalFrame) state.cameraOutputFrame = options.frameSpec
                exportVm.onAction(ExportAction.SetOptions(options))
            },
            colorSpace = state.outputColorSpace,
            onColorSpaceChange = { state.outputColorSpace = it },
            cctf = state.savingCctfEncoding,
            filmicLc = state.filmicLc,
            onCctfChange = { state.savingCctfEncoding = it },
            keepGps = exportUi.keepGps,
            onKeepGpsChange = { exportVm.onAction(ExportAction.SetKeepGps(it)) },
            onDismiss = { exportVm.onAction(ExportAction.CloseSheet) },
            previewBitmap = preview,
            engineFilmEdge = state.filmEdge.active,
            globalFrame = globalFrame,
            defaultFastRender = settings.fastRender,
            frameCaption = rememberFrameCaption(exportUi.options.resolveFrameDefault(globalFrame).frameSpec.captionLook, sourceUri, state.filmProfile),
            onBatchExport = if (!confirmation.pending && engine != null && batchSupports(exportUi.options)) {
                {
                    exportAskingNotificationsOnce {
                        requestBatchExport(exportVm, ctx, legacyStoragePermission, batchPicker, setStatus)
                    }
                }
            } else {
                null
            },
            onHalfFramePair = if (
                !confirmation.pending && engine != null && sourceUri != null && sourceKind != SourceKind.DEMO &&
                halfFramePairSupports(exportUi.options)
            ) {
                {
                    exportAskingNotificationsOnce {
                        requestHalfFramePair(exportVm, ctx, legacyStoragePermission, pairPicker, setStatus)
                    }
                }
            } else {
                null
            },
            onExport = confirmation.request,
            confirmUnavailableText = confirmBlock?.let { stringResource(it) },
            confirmNoticeText = confirmation.notice?.let { stringResource(it) },
            onCancelConfirmation = confirmation.cancel.takeIf { confirmation.pending },
            inSheet = !embedded,
        )
    }
}

private data class EditorExportSelection(
    val options: ExportOptions,
    val keepGps: Boolean,
    val colorSpace: com.argentroom.engine.ColorSpace,
    val cctf: Boolean,
    val fast: Boolean,
    val fastNoise: Boolean,
)

/*
 * Argentroom for Android — editor export action. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * What the export sheet's Export button does: permission and source checks, remembering the
 * choices as defaults, and submitting the render/encode/publish run. Moved verbatim out of
 * EditorScreen.kt (#273); the editor state it reads is passed in, and `status` writes go
 * through [setStatus].
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.export.*
import com.argentroom.app.export.EditorExportTrace.Step
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import android.content.Context
import android.graphics.BitmapFactory
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.compose.material3.SnackbarHostState
import androidx.core.content.ContextCompat
import com.argentroom.app.masks.hasSemantic
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.RenderKind
import com.argentroom.engine.SimResult
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun startEditorExport(
    dispatchers: AppDispatchers,
    exportVm: ExportViewModel,
    exportPresetVm: ExportPresetViewModel,
    ctx: Context,
    scope: CoroutineScope,
    state: ParamsState,
    engine: SpektraEngine?,
    sourceRenderAllowed: Boolean,
    sourceUri: Uri?,
    sourceName: String,
    exportSourceIdentity: ExportSourceIdentity,
    exportPresets: ExportPresetDocument,
    snackbarHost: SnackbarHostState,
    legacyStoragePermission: ManagedActivityResultLauncher<String, Boolean>,
    mediaLocationPermissionMissing: () -> Boolean,
    currentSourceDecodeRequest: () -> SourceDecodeRequest,
    checkpointEditorSession: () -> Boolean,
    onSettingsAction: (SettingsAction) -> Unit,
    setStatus: (String) -> Unit,
    rememberPreset: Boolean = true,
) {
    fun reject(reason: Int) {
        exportVm.onAction(ExportAction.CloseSheet)
        if (exportVm.current.shareWhenDone) exportVm.onAction(ExportAction.ShareHandled)
        val message = ctx.getString(reason)
        setStatus(message)
        scope.showEditorMessage(snackbarHost, message)
    }
    // A permission answer can arrive after the user leaves this photo. Revalidate
    // before reading options, marking a preset, or reserving an export slot.
    if (exportVm.current.inFlight) return // already has this editor's visible progress
    editorExportBlock(
        exportSourceIdentity, sourceUri?.toString(), sourceRenderAllowed,
        engine != null, ExportWorkRuntime.state.value is ExportRuntimeState.Running,
    )?.let { reject(it); return }
    val e = requireNotNull(engine) // established by the shared gate above
    val trace = EditorExportTrace(Diag::i) { SystemClock.elapsedRealtime() }
    val chosenOptions = exportVm.current.options
    val exportOptions = chosenOptions.resolveFrameDefault(AppSettings.from(ctx).exportFrameSpec)
    val exportKeepGps = exportVm.current.keepGps
    // The next sheet opens with this preset (or with none, if the choices
    // no longer match one).
    if (rememberPreset) {
        exportPresetVm.markUsed(
            exportPresets.presets.firstOrNull { it.matches(chosenOptions, exportKeepGps) }?.name,
        )
    }
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
        ContextCompat.checkSelfPermission(
            ctx,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        val launched = runCatching {
            legacyStoragePermission.launch(
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            )
        }.isSuccess
        if (launched) setStatus(ctx.getString(R.string.editor_status_grant_storage))
        else reject(R.string.editor_toast_storage_permission)
        return
    }
    if (mediaLocationPermissionMissing()) {
        // Not a block: the file can still be written, it just cannot
        // carry GPS. Say so once and proceed; readSourceExif falls back
        // to the redacted stream. No permission dialog here either — a
        // system dialog over the render is the focus-loss cost the
        // notification comment above measured (§15.1).
        scope.launch {
            snackbarHost.currentSnackbarData?.dismiss()
            snackbarHost.showSnackbar(
                ctx.getString(R.string.editor_snack_export_without_gps),
            )
        }
    }
    run {
        val outputDescriptor = runCatching {
            exportOptions.outputDescriptor(
                state.outputColorSpace,
                state.savingCctfEncoding,
                Build.VERSION.SDK_INT,
            ).also { ColorManagement.requireIccBytes(ctx, it) }
        }.getOrElse { failure ->
            Diag.w("export settings rejected: ${failure.message}")
            val message = ctx.getString(R.string.editor_msg_export_settings_unsupported)
            setStatus(message)
            // The snackbar host lives under the sheet, so close the sheet first or the
            // message would show behind it; the action reopens it to change the choice.
            exportVm.onAction(ExportAction.CloseSheet)
            if (exportVm.current.shareWhenDone) exportVm.onAction(ExportAction.ShareHandled)
            val offered = exportVm.current
            scope.showEditorMessage(
                snackbarHost,
                message,
                actionLabel = ctx.getString(R.string.editor_msg_change_settings),
            ) { exportVm.reviewExportChoices(exportSourceIdentity, offered) }
            return
        }
        exportVm.onAction(ExportAction.CloseSheet)
        // Remember the choices as the new Settings defaults, through the
        // settings ViewModel so an open Settings screen shows them at once.
        onSettingsAction(SettingsAction.SetExportFormat(exportOptions.format))
        onSettingsAction(SettingsAction.SetExportQuality(exportOptions.jpegQuality))
        onSettingsAction(SettingsAction.SetKeepGps(exportKeepGps))
        val fmt = outputDescriptor.format
        val exportFmt = fmt
        val baseName = exportBaseName(
            exportOptions.customName,
            System.currentTimeMillis(),
            ExportNameTokens(
                sourceName = sourceName,
                film = StockCatalog.displayName(ctx, state.filmProfile),
                print = StockCatalog.displayName(ctx, state.printProfile),
            ),
        )
        val longEdge = exportOptions.targetLongEdge()
        val engineFilmEdge = state.filmEdge.active
        val exportBorder = exportOptions.effectiveBorder(engineFilmEdge)
        val exportFrame = exportOptions.effectiveFrame(engineFilmEdge)
        // Read on the caller's thread with the rest of the editor state; the caption uses it.
        val frameStock = StockCatalog.displayName(ctx, state.filmProfile)
        val exportSharpen = exportOptions.effectiveSharpen()
        val keepGps = exportKeepGps
        // Keep real time for the foreground service only. Durations use the monotonic
        // editor clock, starting before permission/descriptor checks and initial dispatch.
        val exportStartMs = System.currentTimeMillis()
        Diag.i("export start format=${exportFmt.name} contract=${outputDescriptor.existingExportClass.id}")
        setStatus(ctx.getString(R.string.editor_status_rendering_full))
        val exportContext = ctx.applicationContext
        val renderParams = state.toParams().forAppExport(AppSettings.from(ctx), exportOptions.renderMode)
        val exportParams = if (outputDescriptor.engineColorSpace == null) renderParams
            else outputDescriptor.applyTo(renderParams)
        // 1.0.1: the look as the engine receives it, so a report can tell a missing effect
        // (e.g. no CineStill halo) from a parameter that never reached the engine.
        runCatching {
            DiagLog.log('I', 
                "export look film=${state.filmProfile} print=${state.printProfile} " +
                    "halation=${state.halationActive} headroomEv=${state.halationHeadroomEv} " +
                    "antihalation=${state.antihalationMode} formatMm=${state.filmFormatMm} " +
                    "boostEv=${exportParams.filmRender.halation.boostEv} scanFilm=${exportParams.io.scanFilm} " +
                    "edr=${exportParams.printRender.extendedDynamicRange} di=${exportParams.io.digitalIntermediate} " +
                    "gpuExport=${exportParams.settings.gpuExport} edge=$engineFilmEdge " +
                    "fastRender=${exportParams.settings.fastRender} " +
                    "fastNoise=${exportParams.settings.fastExportNoise} longEdge=${longEdge ?: 0}",
            )
        }
        val exportCctf = outputDescriptor.engineCctfEncoding ?: false
        val exportSaturation = state.saturation
        val exportVibrance = state.vibrance
        val exportFilmicLc = state.filmicLc
        val exportGamutCompress = state.gamutCompress
        // Skin masks are bound here, once, to the field found for this photo; the cache key below
        // names that field so an export with skin found never reuses one rendered without it.
        val exportSkin = SkinFields.current()
        val exportAdjustments = state.localAdjustments.toList()
            .withSkinField(exportParams.io, entry = exportSkin)
        val exportJpegQuality = exportOptions.jpegQuality
        val exportSourceUri = sourceUri
        val exportDecodeRequest = currentSourceDecodeRequest()
        // #179 cache identity. The decode identity is spelled out rather
        // than taken from exportDecodeRequest.toString(), which embeds a
        // Context whose toString differs between two identical exports.
        val exportDecodeIdentity = decodeIdentityOf(exportDecodeRequest)
        val exportGradeKey = ExportCacheKey.Grade(
            exportCctf, exportSaturation, exportVibrance,
            exportGamutCompress, state.localAdjustments.toList(),
            skinField = if (state.localAdjustments.any { it.mask.hasSemantic }) exportSkin?.fingerprint ?: "none" else null,
            filmicLc = exportFilmicLc,
        )
        val launched = ExportWorkRuntime.launch(
            context = exportContext,
            format = exportFmt,
            startedAtMillis = exportStartMs,
            sourceIdentity = exportSourceIdentity,
            trace = trace,
        ) { prepareRender ->
            var phSetup = 0L
            var phDecode = 0L
            var phExif = 0L
            var phSim = 0L
            var phGrade = 0L
            var phEnc = 0L
            var exportCacheKey: String? = null
            var exportPrerenderKey: String? = null
            var skippedPayloadKey: String? = null
            var servedFromCache = false
            var renderId = 0L
            val destinationCommit = ExportCommitLinearization()
            val onCommitted: (Uri?) -> Unit = { uri ->
                destinationCommit.markPublished(uri?.toString())
                trace.published()
                skippedPayloadKey?.let { RenderPayloads.reusePolicy.publishedWithoutStore(it) }
            }
            // Hold the handle on the worker. withContext may discard even a successful
            // return if Cancel was tapped while the provider was publishing (#162).
            suspend fun publish(write: suspend () -> Uri) = withContext(dispatchers.io) {
                val uri = write()
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    destinationCommit.rememberLegacyIndex(uri.toString())
                }
            }
            var previewCandidate: Bitmap? = null
            try {
                val bitmap =
                withContext(dispatchers.default) {
                    val exportJob = currentCoroutineContext().job
                    val isCancelled = { !exportJob.isActive }
                    // Full-res off-heap buffers (the OOM fix) — close input/result promptly.
                    // Retain the six legacy counters, and log the disjoint timeline separately:
                    // legacy decode includes cache work, and optional store used to be residual.
                    val tDecode0 = trace.elapsedMs()
                    phSetup = tDecode0
                    trace.enter(Step.IDENTITY)
                    ExportWorkRuntime.reportStage(ExportStage.SETUP)

                    // #179: a complete-key hit publishes the exact bytes a
                    // previous export produced, skipping decode, engine,
                    // grade and encode. Scene-linear TIFF bypasses the engine
                    // on a separate path and is not cached.
                    if (exportDecodeRequest.uri != exportSourceUri) throw ExportSourceChangedException()
                    val sourceDigest = if (exportFmt == ExportFormat.SCENE_LINEAR_TIFF) null
                    else exportSourceUri?.let { uri ->
                        withContext(dispatchers.io) {
                            SourceDigests.of(exportContext, uri, isCancelled)
                        }
                    }
                    // Do not try another photo or write under an earlier identity
                    // when a grant disappears or the provider changes mid-read.
                    fun recheckSource() {
                        val expected = sourceDigest ?: return
                        val uri = exportSourceUri ?: throw ExportSourceChangedException()
                        trace.enter(Step.IDENTITY)
                        requireSameExportSource(expected, SourceDigests.of(exportContext, uri, isCancelled))
                    }
                    val workingEdge = withContext(dispatchers.io) {
                        editorFastExportWorkingEdge(exportDecodeRequest, exportParams, exportFmt, longEdge)
                    }
                    val exportSource = sourceDigest?.let { (sha, bytes) ->
                        ExportCacheKey.Source(sha, bytes, workingEdge, exportDecodeIdentity)
                    }
                    val exportContract = ExportCaches.contractVersionOf(exportContext)
                    exportCacheKey = exportSource?.takeIf {
                        outputDescriptor.canReuseEncodedArtifact &&
                            !usesExternalShotExif(exportContext, exportSourceUri, outputDescriptor, exportFrame)
                    }?.let { source ->
                        fun artifactKey(params: com.argentroom.engine.SpektraParams) = ExportCacheKey.compute(
                            source,
                            params,
                            exportGradeKey,
                            outputDescriptor,
                            longEdge,
                            exportJpegQuality,
                            keepGps,
                            exportBorder,
                            exportContract,
                            exportSharpen,
                            exportFrame.look,
                        )
                        // Only the unmodified request may ever read or write caches.
                        val actual = artifactKey(exportParams)
                        trace.comparisonSeal = runCatching {
                            ExportPairSeal.capture(exportParams, actual, ::artifactKey)
                        }.getOrNull()
                        actual
                    }
                    // Pre-encode identity: the same payload serves every
                    // container, quality and resize of this edit, so it is keyed
                    // on the engine inputs alone (#179).
                    exportPrerenderKey = exportSource?.let {
                        RenderPayloads.key(
                            it,
                            exportParams,
                            outputDescriptor.engineColorSpace,
                            exportContract,
                        )
                    }
                    // Only the validated, finished container makes an in-flight float render
                    // unnecessary. On a miss, keep the join-and-reuse path for the same edit.
                    trace.enter(Step.ENCODED_LOOKUP)
                    val cached = exportCacheKey?.let {
                        ExportCaches.of(exportContext).get(it, isCancelled)
                    }
                    exportJob.ensureActive()
                    trace.enter(Step.FLIGHT)
                    trace.joined = RenderPayloads.flight.settle(exportPrerenderKey, encodedHit = cached != null)
                    if (trace.joined) Diag.i("export joined the in-flight pre-render")
                    if (cached != null) {
                        withContext(dispatchers.io) { recheckSource() }
                        trace.route = EditorExportTrace.Route.ENCODED_CACHE
                        trace.enter(Step.ENCODE_PUBLISH)
                        publish {
                            publishCachedExport(
                                exportContext,
                                cached,
                                "$baseName.${exportFmt.ext}",
                                outputDescriptor.format.mime,
                                isCancelled = isCancelled,
                                onCommitted = onCommitted,
                            )
                        }
                        trace.enter(Step.CLEANUP)
                        servedFromCache = true
                        phEnc = trace.elapsedMs() - tDecode0
                        Diag.i("export served from cache in ${phEnc} ms")
                        return@withContext null
                    }

                    // #179: the idle pre-render stores the ENGINE output, so a
                    // hit skips decode and simulate (~6 s on BASE, ~14.5 s on
                    // HEAVY) while the export still runs the real encoder — the
                    // published bytes come from the same code either way.
                    exportJob.ensureActive()
                    prepareRender()
                    exportJob.ensureActive()
                    trace.enter(Step.PAYLOAD_READ)
                    val restored = exportPrerenderKey?.let {
                        RenderPayloads.of(exportContext).get(it, isCancelled)
                    }
                    trace.route = when {
                        restored != null -> EditorExportTrace.Route.PAYLOAD_CACHE
                        exportFmt == ExportFormat.SCENE_LINEAR_TIFF -> EditorExportTrace.Route.SCENE_LINEAR
                        else -> EditorExportTrace.Route.RENDER
                    }
                    val image = if (restored != null) null else {
                        ExportWorkRuntime.reportStage(ExportStage.DECODE)
                        trace.enter(Step.DECODE)
                        suspend fun decode() = decodeSourceRequest(
                            exportDecodeRequest,
                            workingEdge,
                            dispatchers.io,
                            forceNativePhotoBuffer = workingEdge != EXPORT_MAX_EDGE_PX,
                        ).image
                        if (exportDecodeRequest.kind == SourceKind.PHOTO) {
                            // ImageDecoder/BitmapFactory and the native ingress reservation can
                            // refuse before the existing render-time reclaim path even starts.
                            // Retry only the same input at the same size, before any publication.
                            retryOnceAfterMemoryReclaim("export photo decode") { decode() }
                        } else decode()
                    }
                    if (image != null) {
                        trace.inputWidth = image.width
                        trace.inputHeight = image.height
                        if (exportFmt == ExportFormat.SCENE_LINEAR_TIFF) {
                            trace.outputWidth = image.width
                            trace.outputHeight = image.height
                        }
                    }
                    phDecode = trace.elapsedMs() - tDecode0
                    if (exportFmt == ExportFormat.SCENE_LINEAR_TIFF) {
                        // Export the decoded scene-linear INPUT (before the film
                        // engine) as a 32-bit float TIFF; the engine is skipped.
                        ExportWorkRuntime.reportStage(ExportStage.ENCODE)
                        trace.enter(Step.ENCODE_PUBLISH)
                        val tEnc0 = trace.elapsedMs()
                        try {
                            publish {
                                saveLinearInputAsTiff32f(
                                    exportContext,
                                    // Scene-linear exports the DECODE, never the
                                    // engine output, so they are never pre-rendered
                                    // and the image is always present here.
                                    requireNotNull(image) { "scene-linear needs a decode" },
                                    outputDescriptor,
                                    baseName,
                                    onCommitted = onCommitted,
                                )
                            }
                        } finally {
                            image?.close()
                        }
                        phEnc = trace.elapsedMs() - tEnc0
                        null  // no rendered bitmap to preview
                    } else {
                        // Read output EXIF only when needed. Always recheck the source.
                        // A full EXIF read of a ~25 MB RAW plus two thread-pool
                        // hops — its own phase, not silently between two others.
                        ExportWorkRuntime.reportStage(ExportStage.EXIF)
                        trace.enter(Step.METADATA)
                        val tExif0 = trace.elapsedMs()
                        val (srcExif, frameCaption) = try {
                            val exif = withContext(dispatchers.io) {
                                val tags = readExportSourceExif(
                                    exportContext, exportSourceUri, outputDescriptor, exportFrame, keepGps,
                                )
                                recheckSource()
                                trace.enter(Step.METADATA)
                                tags
                            }
                            phExif = trace.elapsedMs() - tExif0
                            exif to FrameCaptions.text(exportFrame.captionLook, exif.tags, frameStock)
                        } catch (failure: Throwable) {
                            // Cancellation at the dispatcher return happens before either
                            // simulate's input-finally or the result owner takes over.
                            image?.close()
                            restored?.close()
                            throw failure
                        }
                        // `simulate` is the engine plus JNI marshalling and the
                        // ~140 MB result allocation/wrap. #163's outer native
                        // timing now covers that whole boundary; this Kotlin phase
                        // additionally includes the input close below and dispatch
                        // bookkeeping, so a small positive gap remains expected.
                        if (restored == null) ExportWorkRuntime.reportStage(ExportStage.SIMULATE)
                        val tSim0 = trace.elapsedMs()
                        // Ultra HDR: the scene's highlight light, sampled while the
                        // decode is still open (SceneHighlightTap). Null otherwise.
                        var sceneTap: SceneLuma? = null
                        var observed: ObservedRoutes? = null
                        val res = restored ?: try {
                            trace.enter(Step.SIMULATE)
                            // #269: one reclaim-and-retry on memory exhaustion.
                            retryOnceAfterMemoryReclaim("export render") {
                                runCancellableNative(
                                    onLateResult = { late ->
                                        late.reportOutcome(AppRenderOutcome.CANCELLED)
                                        late.close()
                                    },
                                ) { cancellation ->
                                    e.simulate(
                                        requireNotNull(image) { "render needs a decode" },
                                        exportParams,
                                        RenderKind.EXPORT,
                                        cancellation,
                                    ).also { result ->
                                        // Native stage data is thread-local. Capture it here, before
                                        // dispatcher return; keep it with the export across restarts.
                                        runCatching {
                                            e.exportStageSummary(result.renderId)?.let { stages ->
                                                observed = ExportRouteDecoder.read(stages)
                                                DiagLog.log('I', "export engine id=${result.renderId} ms $stages")
                                            }
                                        }
                                    }
                                }
                            }.also { rendered ->
                                trace.enter(Step.HDR_TAP)
                                renderId = rendered.renderId
                                if (trace.route == EditorExportTrace.Route.RENDER) {
                                    val request = exportParams.settings
                                    trace.proof = ExportRouteProof(
                                        longEdge, request.fastRender, request.fastExportNoise,
                                        request.gpuExport, observed,
                                    )
                                }
                                sceneTap = image?.let { source ->
                                    runCatching {
                                        captureSceneTapForGainmap(
                                            ctx, source, exportParams, rendered.width,
                                            rendered.height, outputDescriptor,
                                        )
                                    }.onFailure {
                                        Diag.w("gain map scene tap failed: $it")
                                    }.getOrNull()
                                }
                            }
                        } finally {
                            image?.close()
                        }
                        // Own res across the optional cache write too: a cancelled IO
                        // dispatcher return must not leak the full-resolution native buffer.
                        try {
                            if (workingEdge != EXPORT_MAX_EDGE_PX) {
                                // Do not publish a silently undersized file if the decoder or
                                // native geometry disagrees with preflight. The normal writer
                                // below applies the requested cap and frame rounding.
                                check(maxOf(res.width, res.height) >= checkNotNull(longEdge)) {
                                    "sampled Fast render did not reach the selected long edge"
                                }
                            }
                            trace.renderWidth = res.width
                            trace.renderHeight = res.height
                            if (restored != null && outputDescriptor.metadata.hdrGainMap != null) {
                                trace.enter(Step.HDR_TAP)
                                sceneTap = restoredSceneTap(
                                    dispatchers,
                                    exportContext, ctx, exportPrerenderKey, exportDecodeRequest,
                                    exportParams, res, outputDescriptor,
                                )
                                // A missing stored scene tap may reopen the provider.
                                withContext(dispatchers.io) { recheckSource() }
                            }
                            phSim = trace.elapsedMs() - tSim0
                            if (restored != null) {
                                Diag.i("export used pre-rendered payload in $phSim ms")
                            } else {
                                // Grade mutates the result in-place. Store pristine bytes only
                                // where the re-export benefit justifies the foreground write.
                                exportPrerenderKey?.let { k ->
                                    if (res.colorSpace == outputDescriptor.engineColorSpace) {
                                        val skipStore = RenderPayloads.reusePolicy.skipFreshStore(
                                            exportParams.settings.fastRender, res.width, res.height,
                                        )
                                        if (skipStore) {
                                            skippedPayloadKey = k
                                            trace.skippedLargeFastStore = true
                                        } else {
                                            trace.enter(Step.PAYLOAD_STORE)
                                            withContext(dispatchers.io) {
                                                trace.payloadStored = RenderPayloads.storeExportRender(
                                                    exportContext, k, res, sceneTap, isCancelled,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            check(res.colorSpace == outputDescriptor.engineColorSpace) {
                                "Engine result color space disagrees with output contract"
                            }
                            ExportWorkRuntime.reportStage(ExportStage.GRADE)
                            trace.enter(Step.GRADE)
                            val tGrade0 = trace.elapsedMs()
                            val bitmapEncoder = when (outputDescriptor.encoder) {
                                OutputEncoder.ANDROID_BITMAP_PNG,
                                OutputEncoder.ANDROID_BITMAP_JPEG,
                                -> true
                                OutputEncoder.NATIVE_TIFF_UINT16,
                                OutputEncoder.NATIVE_TIFF_FLOAT32,
                                OutputEncoder.NATIVE_PNG16,
                                -> false
                                else -> error("Scene-linear encoder reached rendered branch")
                            }
                            val bmp = if (bitmapEncoder) {
                                val full = simResultToBitmapGradedForExport(
                                    res,
                                    exportCctf,
                                    exportSaturation,
                                    exportVibrance,
                                    exportGamutCompress,
                                    exportAdjustments,
                                    dispatchers.default,
                                    filmicLc = exportFilmicLc,
                                )
                                // Take ownership immediately. If downscaling or any
                                // pre-commit step throws, the outer failure path recycles it.
                                previewCandidate = full
                                res.finishPackedBitmap(outputDescriptor) { gainSource ->
                                    // Post-render downscale for Bitmap encoders only. Native
                                    // high-bit writers consume the float buffer without ever
                                    // materialising a full-resolution ARGB_8888 Bitmap.
                                    // With a border, the requested long edge is the
                                    // FINISHED image's, so a 2048 px export is still
                                    // 2048 px wide: shrink the photo to leave room.
                                    val photoEdge = longEdge?.let { edge ->
                                        FilmBorderGeometry.photoLongEdgeFor(
                                            exportFrame, full.width, full.height, edge, frameCaption,
                                        )
                                    }
                                    val sized = photoEdge?.let { edge ->
                                        scaleBitmapToLongEdge(full, edge).also { scaled ->
                                            if (scaled !== full) {
                                                previewCandidate = scaled
                                                runCatching { full.recycle() }
                                            }
                                        }
                                    } ?: full
                                    // Output sharpening, once, on the final-size
                                    // photo: after the resize (so it suits the size it
                                    // is seen at) and before the border (so the frame
                                    // edges stay clean). The gain map below is computed
                                    // from the float render, not these pixels.
                                    if (sized.isMutable) {
                                        sharpenBitmapInPlace(sized, exportSharpen)
                                    } else if (exportSharpen != OutputSharpen.NONE) {
                                        Diag.w("export bitmap immutable; output sharpening skipped")
                                    }
                                    // Film border around the photo (output grows).
                                    // Frame number is stable per source, so the
                                    // cache key's source hash already covers it.
                                    val borderLayout = FilmBorderGeometry.layout(
                                        exportFrame,
                                        sized.width,
                                        sized.height,
                                        FilmBorderGeometry.frameNumberFor(
                                            exportSource?.contentSha256,
                                        ),
                                        frameCaption,
                                    )
                                    val framed = borderLayout?.let { layout ->
                                        FilmBorderRenderer.render(sized, layout).also {
                                            previewCandidate = it
                                            runCatching { sized.recycle() }
                                        }
                                    } ?: sized
                                    // #140: derive the Ultra HDR gain map from the
                                    // render itself, here, while the engine's float
                                    // buffer is still alive — it holds the values
                                    // above SDR white that the 8-bit bitmap clamped
                                    // away, and they are the only honest HDR signal
                                    // this pipeline has.
                                    if (gainSource != null) {
                                        requireGainmapAttachment {
                                            attachRenderedGainmap(
                                                gainSource, framed, outputDescriptor, borderLayout, sceneTap,
                                            )
                                        }
                                    }
                                    framed
                                }
                            } else {
                                // Preserve WYSIWYG grading in the writer's float source while
                                // avoiding the additional ~4 bytes/pixel full-res Bitmap.
                                res.withExportGrade(
                                    exportCctf, exportSaturation, exportVibrance, exportGamutCompress,
                                    exportAdjustments, dispatchers.default,
                                    filmicLc = exportFilmicLc,
                                ) { Unit }
                                null
                            }
                            previewCandidate = bmp
                            // The writer consumes the final bitmap (including resize / frame)
                            // or the full high-bit result. A file-cache hit visits neither path.
                            trace.outputWidth = bmp?.width ?: res.width
                            trace.outputHeight = bmp?.height ?: res.height
                            phGrade = trace.elapsedMs() - tGrade0
                            if (bitmapEncoder) DiagLog.memory("export pre-encode")
                            ExportWorkRuntime.reportStage(ExportStage.ENCODE)
                            trace.enter(Step.ENCODE_PUBLISH)
                            val tEnc0 = trace.elapsedMs()
                            publish {
                                when (outputDescriptor.encoder) {
                                    OutputEncoder.NATIVE_TIFF_UINT16,
                                    OutputEncoder.NATIVE_TIFF_FLOAT32 -> saveSimResultAsTiff(
                                        exportContext,
                                        res,
                                        outputDescriptor,
                                        displayName = baseName,
                                        onCommitted = onCommitted,
                                        onStaged = { file, len, sha ->
                                            exportCacheKey?.let { k ->
                                                ExportCaches.of(exportContext)
                                                    .adopt(k, file, len, sha)
                                            }
                                        },
                                    )
                                    OutputEncoder.NATIVE_PNG16 -> saveSimResultAsPng16(
                                        exportContext,
                                        res,
                                        outputDescriptor,
                                        displayName = baseName,
                                        onCommitted = onCommitted,
                                        onStaged = { file, len, sha ->
                                            exportCacheKey?.let { k ->
                                                ExportCaches.of(exportContext)
                                                    .adopt(k, file, len, sha)
                                            }
                                        },
                                    )
                                    OutputEncoder.ANDROID_BITMAP_PNG,
                                    OutputEncoder.ANDROID_BITMAP_JPEG -> saveToGallery(
                                        exportContext,
                                        requireNotNull(bmp) {
                                            "Bitmap encoder missing graded bitmap"
                                        },
                                        outputDescriptor,
                                        exportJpegQuality,
                                        srcExif,
                                        displayName = baseName,
                                        onCommitted = onCommitted,
                                        onStaged = { file, len, sha ->
                                            exportCacheKey?.let { k ->
                                                ExportCaches.of(exportContext)
                                                    .adopt(k, file, len, sha)
                                            }
                                        },
                                    )
                                    else -> error("Scene-linear encoder reached rendered branch")
                                }
                            }
                            phEnc = trace.elapsedMs() - tEnc0
                            // Native high-bit exports deliberately retain no preview; the
                            // existing editor preview stays visible at bounded fit size.
                            bmp
                        } finally {
                            res.close()
                        }
                    }
                }
                trace.enter(Step.CLEANUP)
                // A framed export is not handed back as the editor preview: the preview
                // is the photo alone, and the Frame tab paints the frame around it, so
                // a framed bitmap there would come back with a second frame.
                val retainedBitmap = if (!exportFrame.isNone) {
                    runCatching { bitmap?.recycle() }
                    null
                } else runCatching {
                    bitmap?.let { full ->
                        scaleBitmapToLongEdge(full, 2_048).also { proxy ->
                            if (proxy !== full) full.recycle()
                        }
                    }
                }.getOrElse {
                    runCatching { bitmap?.recycle() }
                    null
                }
                // Keep cleanup authority pointed at the final proxy until the terminal
                // outcome object is successfully constructed and owns it.
                previewCandidate = retainedBitmap
                // A cache hit never asked the engine to render, so there is
                // no outcome to report and renderId is still its 0 sentinel.
                if (!servedFromCache) {
                    runCatching {
                        SimResult.reportOutcome(renderId, AppRenderOutcome.CONSUMED)
                    }
                }
                val totalMs = trace.elapsedMs()
                Diag.i(
                    "export done in $totalMs ms " +
                        (if (servedFromCache) "(cache hit)" else "(rendered)") +
                        " setup=$phSetup decode=$phDecode exif=$phExif simulate=$phSim " +
                        "grade=$phGrade encode=$phEnc",
                )
                val success = ExportTerminalOutcome.Success(
                    format = exportFmt,
                    renderId = renderId,
                    bitmap = retainedBitmap,
                    totalMs = totalMs,
                    publishedUri = destinationCommit.contentUri,
                    publishedMimeType = exportFmt.mime,
                    phases = ExportPhaseSnapshot(
                        setupMs = phSetup,
                        decodeMs = phDecode,
                        exifMs = phExif,
                        simulateMs = phSim,
                        gradeMs = phGrade,
                        encodeMs = phEnc,
                    ),
                )
                previewCandidate = null
                success
            } catch (failure: Throwable) {
                if (destinationCommit.isPublished) {
                    // Publication is the transaction's linearization point.
                    // Preview scaling, native telemetry, close/unwind, or outcome
                    // construction failures after it can never turn success into a
                    // retryable failure/duplicate export.
                    runCatching { previewCandidate?.recycle() }
                    runCatching {
                        SimResult.reportOutcome(renderId, AppRenderOutcome.CONSUMED)
                    }
                    ExportTerminalOutcome.Success(
                        format = exportFmt,
                        renderId = renderId,
                        bitmap = null,
                        totalMs = trace.elapsedMs(),
                        publishedUri = destinationCommit.contentUri,
                        publishedMimeType = exportFmt.mime,
                        phases = ExportPhaseSnapshot(
                            setupMs = phSetup,
                            decodeMs = phDecode,
                            exifMs = phExif,
                            simulateMs = phSim,
                            gradeMs = phGrade,
                            encodeMs = phEnc,
                        ),
                    )
                 } else {
                    runCatching { previewCandidate?.recycle() }
                    if (failure is CancellationException) {
                        SimResult.reportOutcome(renderId, AppRenderOutcome.CANCELLED)
                        ExportTerminalOutcome.Cancelled(
                            format = exportFmt,
                            renderId = renderId,
                            elapsedMs = trace.elapsedMs(),
                        )
                    } else {
                        SimResult.reportOutcome(renderId, AppRenderOutcome.FAILED)
                        ExportTerminalOutcome.Failure(
                            format = exportFmt,
                            renderId = renderId,
                            elapsedMs = trace.elapsedMs(),
                            cause = failure,
                        )
                    }
                 }
            }
        }
        if (launched == null) {
            reject(R.string.editor_status_export_running)
        } else {
            exportVm.onAction(ExportAction.Running(launched))
            checkpointEditorSession()
        }
    }
}

/** Inspect the actual original's header (not a UI thumbnail or a provider dimensions column). */
private fun editorFastExportWorkingEdge(
    request: SourceDecodeRequest,
    params: com.argentroom.engine.SpektraParams,
    format: ExportFormat,
    targetEdge: Int?,
): Int {
    if (targetEdge == null || request.kind != SourceKind.PHOTO || request.uri == null ||
        !params.settings.fastRender || (format != ExportFormat.JPEG && format != ExportFormat.PNG) ||
        params.io.upscaleFactor != 1f
    ) return EXPORT_MAX_EDGE_PX
    val uri = request.uri
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    request.context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outMimeType != "image/jpeg" || bounds.outWidth.toLong() * bounds.outHeight <= WHOLE_FRAME_PIXEL_LIMIT) {
        return EXPORT_MAX_EDGE_PX
    }
    val transform = readExifOrientation(request.context, uri).rotation.then(request.rotation)
    val swap = transform == SourceRotation.CW90 || transform == SourceRotation.CW270
    val straighten = clampStraighten(request.straightenDegrees)
    val workingEdge = fastExportSampledEdge(
        bounds.outWidth, bounds.outHeight, targetEdge, eligible = true, wholeFrameLimit = WHOLE_FRAME_PIXEL_LIMIT,
    ) { w, h ->
        val (orientedW, orientedH) = if (swap) h to w else w to h
        val (width, height) = straightenedSize(orientedW, orientedH, straighten)
        val io = params.io
        if (io.crop) {
            val box = engineCropBox(width, height, io.cropCenter, io.cropSize)
            maxOf(box.width, box.height)
        } else maxOf(width, height)
    }?.takeIf { it < EXPORT_MAX_EDGE_PX } ?: return EXPORT_MAX_EDGE_PX
    Diag.i("export working size sampled Fast originalEdge=${maxOf(bounds.outWidth, bounds.outHeight)} workingEdge=$workingEdge target=$targetEdge")
    return workingEdge
}

/**
 * The Ultra HDR scene tap for an export served from the idle pre-render, which has no decode of
 * its own. The pre-render stores the tap with its payload; when it has none (it ran while another
 * format was selected, or before the tap existed) the source is decoded once more just for the
 * tap, because without it the gain map is flat: the film render itself never exceeds SDR white.
 */
private suspend fun restoredSceneTap(
    dispatchers: AppDispatchers,
    exportContext: android.content.Context,
    ctx: android.content.Context,
    prerenderKey: String?,
    decodeRequest: SourceDecodeRequest,
    params: com.argentroom.engine.SpektraParams,
    rendered: com.argentroom.engine.SimResult,
    descriptor: OutputDescriptor,
): SceneLuma? {
    prerenderKey?.let { RenderPayloads.of(exportContext).getScene(it) }?.let {
        Diag.i("gain map scene tap restored with the pre-render")
        return it
    }
    return runCatching {
        decodeSourceRequest(decodeRequest, EXPORT_MAX_EDGE_PX, dispatchers.io).image.use { source ->
            captureSceneTapForGainmap(ctx, source, params, rendered.width, rendered.height, descriptor)
        }
    }.onSuccess {
        Diag.i("gain map scene tap re-decoded for the pre-render")
    }.onFailure {
        if (it is CancellationException) throw it
        Diag.w("gain map scene tap failed: $it")
    }.getOrNull()
}

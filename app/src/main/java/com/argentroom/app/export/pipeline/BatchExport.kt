/*
 * Argentroom for Android — batch export: render many photos in one run. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Two kinds of batch share this file: the editor's "Export more photos with this edit"
 * ([BatchEditSource.SharedLook], below) and the Library's export of selected photos, each with
 * its own saved edit ([BatchEditSource.OwnEdits], LibraryExport.kt).
 *
 * The editor exports one photo. A batch takes the editor's LOOK (every parameter except the
 * photo's own crop and masks, exactly what applying a preset carries — Presets.decodeLook)
 * and the current export options, and renders each picked photo with them, one at a time,
 * inside ExportWorkRuntime. Running inside that runtime is the point: it is single-flight
 * with the editor's own export (two full-resolution renders at once is the OOM this app
 * spent #268-#271 removing), it owns the foreground service, and its cancel stops a batch
 * the same way it stops one export.
 *
 * A batch is UNBOUND to the editor's source, so the editor never adopts its outcome or
 * pixels; progress and the result reach the UI through [BatchExportTracker] instead.
 *
 * One photo failing (an unreadable file, a revoked grant) does not stop the rest: it is
 * counted and the batch moves on. Cancellation stops it between or inside photos.
 *
 * Not cached (#179): the cache key is built around the editor's own source and decode
 * identity, and a batch is a one-off pass over many sources.
 */
package com.argentroom.app.export

import com.argentroom.app.*
import com.argentroom.app.camera.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.LinearImage
import com.argentroom.engine.RenderKind
import com.argentroom.engine.SimResult
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One photo picked for a batch. */
internal data class BatchExportSource(
    val uri: Uri,
    val name: String,
    val kind: SourceKind,
    /** CameraX's paired JPEG carries this shutter's metadata on older RAW pipelines. */
    val metadataUri: Uri = uri,
    /** Camera-only reservation, after final JPEG metadata but before publication. */
    val onPrepared: ((Long, String) -> Unit)? = null,
    val onReserved: (Uri) -> Unit = {},
    val onPublished: (Uri?) -> Unit = {},
    /** Shot-local metering, before render. The borrowed frame must not escape this call. */
    val onRawDecoded: ((ParamsState, LinearImage) -> Unit)? = null,
    /** Shutter-local exposure anchor, after any required RAW framing proof. */
    val onSourceDecoded:((ParamsState,LinearImage)->Unit)?=null,
    /** A camera print-only pixel ceiling. The retained original and editor are uncapped. */
    val cameraPixelLimit: Long? = null,
    /** Camera-only passive observations, never passed a writable pixel buffer. */
    val onRawPrecision:((com.argentroom.libraw.RawPrecisionDescriptor)->Unit)?=null,
    val onDecodedGeometry:((com.argentroom.app.camera.CaptureDecodedGeometry)->Unit)?=null,
    val onRenderGeometry:((com.argentroom.app.camera.CaptureRenderGeometry)->Unit)?=null,
    val onEncodedGeometry:((com.argentroom.app.camera.CaptureExtent)->Unit)?=null,
    /** Observe only the exact immutable camera parameters being rendered, not a second meter. */
    val onCaptureDevelopExposure:((com.argentroom.engine.CameraParams)->Unit)?=null,
    // An immutable selection of a canonical retained camera original, never a public print.
    val archiveOriginal: CameraOriginalEntry? = null,
    // A direct shutter's optional random receipt. Archive redevelopments
    // do not inherit it; join only the successfully published render.
    val cameraShotTrace: String? = null,
    /** Opt-in film meter. Observe the exact linear input and renderer parameters,
     * never alter them, never use a screen bitmap or request another exposure. */
    val onCaptureFilmMeter:((Double)->Unit)?=null,
)

/**
 * A private camera negative moves after development. Its temporary URI and retained URI
 * are never stable frame seeds. Match the editor's exact input digest (or its neutral
 * fallback) only for the two styles that use a generated number. Ordinary batches retain
 * their established numbering. Do not read a second full source for a fixed or unused mark.
 */
internal inline fun batchFrameNumber(
    app: Context,
    source: Uri,
    frame: FrameSpec,
    negativeSha: () -> String?,
): Int {
    val needsSeed = frame.style == FilmBorder.ROUGH_FILED ||
        (frame.style.isStrip && frame.look.frameNumber == null)
    val seed = if (needsSeed && SpCameraStorage.isCapture(app, source)) negativeSha() else source.toString()
    return FilmBorderGeometry.frameNumberFor(seed)
}

/** A batch photo's settings: the whole edit, the manual turn and the masks to grade with. */
internal class BatchPhotoEdit(
    val state: ParamsState,
    val rotation: SourceRotation,
    /** Geometric masks plus inactive legacy semantic records. */
    val adjustments: List<LocalAdjustment>,
)

/** Where each photo of a batch gets its settings from. */
internal sealed interface BatchEditSource {
    /** One look for every photo: the editor's "Export more photos with this edit". */
    class SharedLook(val look: JSONObject) : BatchEditSource

    /**
     * Every photo with its own saved edit, crop, turn and masks included, or the settings a
     * first open gives it when it has none: the Library's export of selected photos. Called on
     * the batch's coroutine, once per photo, right before that photo renders, so an edit saved
     * while the batch runs is the one exported.
     */
    class OwnEdits(val editFor: suspend (BatchExportSource) -> BatchPhotoEdit) : BatchEditSource
}

/** [look] as the photo's settings: no crop, no turn, only the look's legacy semantic records (inactive). */
internal fun sharedLookEdit(look: JSONObject): BatchPhotoEdit {
    val state = ParamsState()
    Presets.decodeLook(look, state)
    return BatchPhotoEdit(state, SourceRotation.NONE, Presets.decodeLegacySemanticMasks(look))
}

/**
 * The settings a photo opens with in the editor, as its restore builds them: the user's
 * defaults ([applyDefaults]) over a fresh state, then the photo's saved [recipe] over those,
 * and an installed profile in place of one [profiles] no longer has. Unit-tested.
 */
internal fun ownEditFor(
    recipe: RecipeDocument?,
    profiles: List<String>,
    applyDefaults: (ParamsState, List<String>) -> Unit,
): BatchPhotoEdit {
    val state = ParamsState()
    applyDefaults(state, profiles)
    if (recipe != null) Presets.decode(recipe.params, state)
    if (profiles.isNotEmpty()) {
        if (state.filmProfile !in profiles) state.filmProfile = profiles.first()
        if (state.printProfile !in profiles) state.printProfile = profiles.first()
    }
    return BatchPhotoEdit(
        state,
        SourceRotation.fromDegrees(recipe?.manualRotationDeg ?: 0),
        state.localAdjustments.toList(),
    )
}

/** Where a batch is, for the editor's status line and its final snackbar. */
internal data class BatchExportProgress(
    /** Captured on admission, never inferred from whichever job is running at tap time. */
    val runId: Long,
    val total: Int,
    val done: Int,
    val failed: Int,
    val current: String?,
    val finished: Boolean,
    val cancelled: Boolean = false,
    /** A half-frame pair export (HalfFramePair.kt): one picture made of two photos. */
    val pair: Boolean = false,
    val archiveRows: List<ArchiveDevelopRow>? = null,
) {
    /** 1-based position of the photo being rendered now. */
    val position: Int get() = (done + failed + 1).coerceAtMost(total)
}

/** Bound only after admission: a rejected request must not replace another job's controls. */
internal data class BatchExportStart(val total: Int, val first: String, val pair: Boolean = false,
    val archiveRows: List<ArchiveDevelopRow>? = null) {
    fun bind(runId: Long): BatchExportProgress =
        BatchExportProgress(runId, total, 0, 0, first, finished = false, pair = pair, archiveRows = archiveRows)
}

/** Process-wide progress of the one batch that can run at a time. */
internal object BatchExportTracker {
    private val mutable = MutableStateFlow<BatchExportProgress?>(null)
    val state: StateFlow<BatchExportProgress?> = mutable.asStateFlow()
    private val archiveResult = MutableStateFlow<BatchExportProgress?>(null)
    // Background development results survive subsequent ordinary camera
    // prints/exports until acknowledged in the Original Archive.
    val archiveState: StateFlow<BatchExportProgress?> = archiveResult.asStateFlow()

    /** The admitted worker is the only writer, from launch through publishFinished. */
    fun publish(progress: BatchExportProgress) {
        if (progress.archiveRows != null) archiveResult.value = progress
        mutable.value = progress
    }

    /** A delayed click may still cancel a later *photo* in this batch, never a later job. */
    fun cancel(shown: BatchExportProgress): Boolean {
        val active = mutable.value ?: return false
        if (shown.finished || active.finished || active.runId != shown.runId) return false
        // The runtime checks this exact id again under its own lock.
        return ExportWorkRuntime.cancel(shown.runId)
    }

    /** An old timeout cannot consume even an identical-looking result with a new id. */
    fun acknowledge(shown: BatchExportProgress): Boolean =
        shown.finished && mutable.compareAndSet(shown, null)

    /** Only the archive's explicit Done owns this result. Editor snackbars
     * may consume shared progress; they cannot consume these per-photo rows. */
    fun acknowledgeArchive(shown: BatchExportProgress): Boolean {
        if (!shown.finished || shown.archiveRows == null ||
            !archiveResult.compareAndSet(shown, null)) return false
        mutable.compareAndSet(shown, null)
        return true
    }

    /** The camera may finish decoding its thumbnail long after the export slot was released. */
    fun acknowledgeCamera(runId: Long): Boolean {
        val result = mutable.value ?: return false
        return result.runId == runId && result.total == 1 && !result.pair && acknowledge(result)
    }

    /** Covers cancellation before dispatch and setup failure. Never overwrite reported counts. */
    fun settleIfPending(runId: Long, outcome: ExportTerminalOutcome) {
        val shown = mutable.value ?: return
        if (shown.runId != runId || shown.finished || outcome is ExportTerminalOutcome.Success) return
        val cancelled = outcome is ExportTerminalOutcome.Cancelled
        val settled = shown.copy(
            current = null, finished = true, cancelled = cancelled,
            failed = if (cancelled) shown.failed else shown.total - shown.done,
            archiveRows = settleArchiveDevelopRows(shown.archiveRows,
                if (cancelled) ArchiveDevelopOutcome.NOT_RUN else ArchiveDevelopOutcome.FAILED),
        )
        if (mutable.compareAndSet(shown, settled) && shown.archiveRows != null)
            archiveResult.compareAndSet(shown, settled)
    }
}

/**
 * The batch kind of a picked document, or null when a batch cannot render it (video,
 * MotionCam RAW). Same routing as the editor's own open path (detectSourceKind).
 */
internal fun batchSourceKind(name: String, mimeType: String?): SourceKind? =
    when (detectSourceKind(name, mimeType)) {
        SourceFileKind.PHOTO -> SourceKind.PHOTO
        SourceFileKind.RAW -> SourceKind.RAW
        SourceFileKind.VIDEO, SourceFileKind.MCRAW, SourceFileKind.UNSUPPORTED -> null
    }

/** Resolve picked URIs into batch sources, dropping the ones a batch cannot render. */
internal fun resolveBatchSources(context: Context, uris: List<Uri>): List<BatchExportSource> =
    uris.distinct().mapNotNull { uri ->
        val (name, mime) = readSourceMetadata(context.contentResolver, uri)
        batchSourceKind(name, mime)?.let { BatchExportSource(uri, name, it) }
    }

/**
 * File name for photo [index] (0-based) of [total]. Same template and tokens as a single
 * export; when the template cannot tell the photos apart (no `{name}`), a 1-based,
 * zero-padded counter keeps every file distinct, e.g. `Trip_03`.
 */
internal fun batchExportBaseName(
    template: String,
    timestampMs: Long,
    tokens: ExportNameTokens,
    index: Int,
    total: Int,
): String {
    val base = exportBaseName(template, timestampMs, tokens)
    if (total <= 1 || template.contains("{name}", ignoreCase = true)) return base
    val width = total.toString().length.coerceAtLeast(2)
    return base + "_" + (index + 1).toString().padStart(width, '0')
}

/** Whether a batch can use [options] at all (scene-linear exports the decode, not an edit). */
internal fun batchSupports(options: ExportOptions): Boolean =
    options.format != ExportFormat.SCENE_LINEAR_TIFF

/**
 * Run a batch. Returns the runtime's terminal outcome: Success when at least one photo was
 * published (bitmap always null; the editor never adopts batch pixels), Failure when every
 * photo failed. [BatchExportTracker] carries the counts either way.
 */
internal suspend fun runBatchExport(
    context: Context,
    engine: SpektraEngine,
    sources: List<BatchExportSource>,
    edits: BatchEditSource,
    options: ExportOptions,
    keepGps: Boolean,
    startedAtMillis: Long,
    progress: BatchExportProgress,
    onDecodeFailure: ((Throwable) -> Unit)? = null,
    onImageDecoded: ((ParamsState, Float) -> Unit)? = null,
    fastNoiseOverride: Boolean? = null,
): ExportTerminalOutcome {
    require(batchSupports(options)) { "batch export does not support ${options.format}" }
    val total = sources.size
    check(progress.total == total && !progress.pair)
    val settings = AppSettings.from(context)
    val fastNoise = fastNoiseOverride ?: settings.fastExportNoise
    val fastRender = options.renderMode.fast(settings.fastRender)
    val resolvedOptions = options.resolveFrameDefault(settings.exportFrameSpec)
    var done = 0
    var failed = 0
    var lastPublished: Uri? = null
    var finished = false
    val archiveRows = progress.archiveRows?.toMutableList()
    require(archiveRows == null || archiveRows.size == total)
    fun markArchive(index: Int, outcome: ArchiveDevelopOutcome) {
        archiveRows?.let { it[index] = it[index].copy(outcome = outcome) }
    }
    try {
        for ((index, source) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            BatchExportTracker.publish(progress.copy(done = done, failed = failed, current = source.name,
                archiveRows = archiveRows?.toList()))
            ExportWorkRuntime.reportBatchPhoto(index, total)
            ExportWorkRuntime.reportStage(ExportStage.SETUP)
            // Set by the writer once the file is in the gallery, so a photo that was published
            // still counts when cancellation (or a later step) wins the race back from IO.
            var committed = false
            try {
                lastPublished = exportBatchPhoto(
                    context, engine, source, edits, resolvedOptions, keepGps, index, total, fastNoise, fastRender,
                    onDecodeFailure, onImageDecoded,
                ) { uri ->
                    committed = true
                    lastPublished = uri
                    markArchive(index, ArchiveDevelopOutcome.PUBLISHED)
                    // A public provider commit already won. Bookkeeping failure
                    // cannot convert it into a second publication or a retry.
                    runCatching { source.onPublished(uri) }
                        .onFailure { Diag.w("camera print receipt completion failed: ${it.javaClass.simpleName}") }
                }
                done++
            } catch (cancel: CancellationException) {
                if (!committed) throw cancel
                done++
                // Cancellation cannot undo a provider commit. Stop before the next image,
                // but do not misreport a fully published batch as cancelled on its final frame.
                if (index != sources.lastIndex) throw cancel
            } catch (failure: Throwable) {
                if (committed) done++ else {
                    // Some lower-level IO/ledger APIs surface cancelled reads
                    // as ordinary failures. The archive must not label them
                    // as failed developments if cancellation already won.
                    if (archiveRows != null) currentCoroutineContext().ensureActive()
                    failed++
                    markArchive(index, (failure as? ArchiveDevelopException)?.outcome ?: ArchiveDevelopOutcome.FAILED)
                }
                Diag.w("batch export: photo ${index + 1} of $total failed: ${failure.javaClass.simpleName}")
            } finally {
                // Between photos, hand back the GPU buffers a full-resolution render holds, as
                // the runtime does after a single export (#269).
                releaseGpuAfterFullResRender("batch export")
            }
        }
        finished = true
        BatchExportTracker.publish(progress.copy(done = done, failed = failed, current = null, finished = true,
            archiveRows = archiveRows?.toList()))
    } finally {
        if (!finished) {
            BatchExportTracker.publish(
                progress.copy(done = done, failed = failed, current = null, finished = true, cancelled = true,
                    archiveRows = settleArchiveDevelopRows(archiveRows, ArchiveDevelopOutcome.NOT_RUN)),
            )
        }
    }
    val elapsed = System.currentTimeMillis() - startedAtMillis
    Diag.i("batch export done: $done of $total published, $failed failed, in $elapsed ms")
    return if (done == 0 && total > 0) {
        ExportTerminalOutcome.Failure(
            format = options.format,
            renderId = 0L,
            elapsedMs = elapsed,
            cause = IllegalStateException("batch export: all $failed photos failed"),
        )
    } else {
        ExportTerminalOutcome.Success(
            format = options.format,
            renderId = 0L,
            bitmap = null,
            totalMs = elapsed,
            phases = ExportPhaseSnapshot(0L, 0L, 0L, 0L, 0L, 0L),
            publishedUri = lastPublished?.toString().shareableGalleryUri(),
            publishedMimeType = options.format.mime,
        )
    }
}

/**
 * Render and publish one photo. Mirrors the editor's export block (EditorScreen) step for
 * step — decode, simulate, grade, size, sharpen, border, gain map, encode — minus its cache
 * and preview hand-off, so a batch photo is the same file the editor would have written.
 */
private suspend fun exportBatchPhoto(
    context: Context,
    engine: SpektraEngine,
    source: BatchExportSource,
    edits: BatchEditSource,
    options: ExportOptions,
    keepGps: Boolean,
    index: Int,
    total: Int,
    fastNoise: Boolean,
    fastRender: Boolean,
    onDecodeFailure: ((Throwable) -> Unit)?,
    onImageDecoded: ((ParamsState, Float) -> Unit)?,
    onCommitted: (Uri?) -> Unit,
): Uri {
    val evidenceId = ExportEdgeEvidence.newTraceId()
    val diagnosticProbeRequest = ExportEncodedProbe.requestFor(options.format)
    val imageStartedNs = System.nanoTime()
    val app = context.applicationContext
    val io = ProcessDispatchers.io
    val owner = currentCoroutineContext()[kotlinx.coroutines.Job]
    val originalDigest = source.archiveOriginal?.let { original ->
        // No fallback to a public developed JPEG, even for a missing or damaged RAW.
        require(archiveDevelopSupports(options.format) && edits is BatchEditSource.OwnEdits &&
            source.uri == original.uri && source.metadataUri == original.uri &&
            source.kind == (if (original.raw) SourceKind.RAW else SourceKind.PHOTO))
        withContext(io) { archiveDevelopDigest(app, original) { owner?.isActive != false } }
    }
    // A fresh state per photo: the shared look (with this photo's own, absent, crop and shape
    // masks), or this photo's own whole edit.
    val edit = when (edits) {
        is BatchEditSource.SharedLook -> sharedLookEdit(edits.look)
        is BatchEditSource.OwnEdits -> edits.editFor(source)
    }
    val state = edit.state
    if (state.filmEdge.spatial) {
        state.filmEdgeCapture = withContext(io) { FilmEdgeCapture.read(app, source.metadataUri) }
    }
    val descriptor = options.outputDescriptor(
        state.outputColorSpace,
        state.savingCctfEncoding,
        Build.VERSION.SDK_INT,
    ).also { ColorManagement.requireIccBytes(app, it) }
    val cctf = descriptor.engineCctfEncoding ?: false
    val longEdge = options.targetLongEdge()
    val border = if (source.archiveOriginal != null) archiveDevelopFrame(options, state)
        else (if (options.useGlobalFrame && state.cameraOutputFrame != null)
            options.resolveFrameDefault(requireNotNull(state.cameraOutputFrame)) else options)
            .effectiveFrame(engineFilmEdge = state.filmEdge.active)
    val archivePrint = source.archiveOriginal?.let {
        CameraPrintPublication(app, source.uri, archiveDevelopVersionRecipe(state, border),
            edit.rotation.degrees, isCurrent = { owner?.isActive != false })
    }
    val encodedPrepared: ((Long, String) -> Unit)? = if (archivePrint != null)
        { bytes, digest -> archivePrint.prepared(bytes, digest, checkNotNull(originalDigest)) }
        else source.onPrepared
    val reserved: (Uri) -> Unit = if (archivePrint != null) archivePrint::reserved else source.onReserved
    val committed: (Uri?) -> Unit = { row ->
        // The exact gallery commit owns the counted success even if sealing
        // the recoverable version receipt later fails.
        onCommitted(row)
        archivePrint?.published(row)
    }
    val sharpen = options.effectiveSharpen()
    val baseName = batchExportBaseName(
        options.customName,
        System.currentTimeMillis(),
        ExportNameTokens(
            sourceName = source.name,
            film = StockCatalog.displayName(app, state.filmProfile),
            print = StockCatalog.displayName(app, state.printProfile),
        ),
        index,
        total,
    )
    val request = SourceDecodeRequest(
        context = app,
        uri = source.uri,
        kind = source.kind,
        authorizationRequired = false,
        rawWhiteBalance = state.rawWhiteBalance,
        rawTemperature = state.rawTemperature,
        rawTint = state.rawTint,
        // EXIF orientation is applied by the decode itself; a manual turn comes only with the
        // photo's own edit (a shared look's turn belongs to the photo it was set on).
        rotation = edit.rotation,
        creativeTemp = state.creativeWbTemp,
        creativeTint = state.creativeWbTint,
        balanceToFilmStock = state.balanceToFilmStock,
        filmProfile = state.filmProfile,
        rawHotPixels = state.rawHotPixels,
        rawChromaNoise = state.rawChromaNoise,
        straightenDegrees = state.straightenDegrees,
        jpegBaseOnly = state.cameraJpegBaseOnly,
        cameraJpegPixelLimit = source.cameraPixelLimit.takeIf { source.kind == SourceKind.PHOTO },
        cameraJpegSquare = source.cameraPixelLimit != null && state.crop,
        cameraJpegGateRatio = if (state.filmEdge.active && !state.filmEdge.preserveComposition)
            com.argentroom.app.camera.cameraFilmGateRatio(state.filmEdge.format) else null,
        onRawPrecision=source.onRawPrecision,
    )
    ExportWorkRuntime.reportStage(ExportStage.EXIF)
    val (srcExif, frameNumber) = withContext(io) {
        val scope = this
        val exif = readExportSourceExif(app, source.metadataUri, descriptor, border, keepGps)
        exif to batchFrameNumber(app, source.uri, border) {
            // The decoded image may be a DNG; never use the companion JPEG's digest.
            originalDigest?.first ?: SourceDigests.of(app, source.uri) { !scope.isActive }?.first
        }
    }
    val frameCaption = FrameCaptions.text(border.captionLook, srcExif.tags, StockCatalog.displayName(app, state.filmProfile))
    ExportWorkRuntime.reportStage(ExportStage.DECODE)
    val decodeStartedNs = System.nanoTime()
    val image = try {
        decodeSourceRequest(request, EXPORT_MAX_EDGE_PX, io).image
    } catch (failure: Throwable) {
        if (failure !is CancellationException) onDecodeFailure?.invoke(failure)
        throw failure
    }
    val decodeDoneNs = System.nanoTime()
    var sceneTap: SceneLuma? = null
    // All active geometric adjustments remain; retired semantic records are inert.
    val adjustments = edit.adjustments
    val res = try {
        onImageDecoded?.invoke(state, image.width.toFloat() / image.height)
        if (source.kind == SourceKind.RAW) try {
            source.onRawDecoded?.invoke(state, image)
        } catch (mismatch: com.argentroom.app.camera.CameraRawFramingMismatch) {
            onDecodeFailure?.invoke(mismatch)
            throw mismatch
        }
        source.onSourceDecoded?.invoke(state,image)
        val renderParams = state.toParams().forAppExport(fastNoise, fastRender)
        val params = if (descriptor.engineColorSpace == null) renderParams
            else descriptor.applyTo(renderParams)
        source.onDecodedGeometry?.let{observe->runCatching{
            val box=beforeFrameBox(image,params)
            observe(com.argentroom.app.camera.CaptureDecodedGeometry(
                com.argentroom.app.camera.CaptureExtent(image.width,image.height),
                com.argentroom.app.camera.CaptureExtent(box.width,box.height)))
        }}
        source.onCaptureDevelopExposure?.let{observe->runCatching{observe(params.camera)}}
        ExportWorkRuntime.reportStage(ExportStage.SIMULATE)
        runCancellableNative(
            onLateResult = { late ->
                late.reportOutcome(AppRenderOutcome.CANCELLED)
                late.close()
            },
        ) { cancellation ->
            if(params.camera.autoExposure) source.onCaptureFilmMeter?.let { report ->
                try {
                    // The native meter is the render's own pre-crop operation. A locked
                    // matrix/point already has the exact EV; do not recompute it.
                    val ev = if(params.camera.autoExposureLocked) params.camera.autoExposureLockEv.toDouble()
                        else engine.meterExposureEv(image, params, cancellation)
                    if(ev.isFinite()) report(ev)
                } catch(cancel:CancellationException) { throw cancel }
                  catch(_:Exception) { /* telemetry unavailable; preserve the real print */ }
                  catch(_:OutOfMemoryError) { /* optional measurement must not veto capture */ }
            }
            engine.simulate(image, params, RenderKind.EXPORT, cancellation).also { result ->
                // The camera print follows this batch route, not EditorExportAction.
                // Read the render-local snapshot before this native worker is released.
                runCatching {
                    DiagLog.log('I', "export-route trace=$evidenceId render=${result.renderId} kind=batch " +
                        "source=${source.kind.name} input=${image.width}x${image.height} " +
                        "render=${result.width}x${result.height} format=${descriptor.format.name} " +
                        "encoder=${descriptor.encoder.name} gpuRequested=${params.settings.gpuExport} " +
                        "fast=${params.settings.fastRender} fastNoise=${params.settings.fastExportNoise}")
                    engine.exportStageSummary(result.renderId)?.let { stages ->
                        DiagLog.log('I', "export-batch-engine trace=$evidenceId render=${result.renderId} ms $stages")
                    } ?: DiagLog.log('I', "export-batch-engine trace=$evidenceId render=${result.renderId} stages=unavailable")
                    ExportEdgeEvidence.logDecoded(evidenceId,result.renderId,image)
                }
            }
        }.also { rendered ->
            sceneTap = runCatching {
                captureSceneTapForGainmap(context, image, params, rendered.width, rendered.height, descriptor)
            }.getOrNull()
        }
    } finally {
        image.close()
    }
    val simulateDoneNs = System.nanoTime()
    var encodeStartedNs = simulateDoneNs
    ExportWorkRuntime.reportStage(ExportStage.GRADE)
    var bitmap: Bitmap? = null
    try {
        check(res.colorSpace == descriptor.engineColorSpace) {
            "Engine result color space disagrees with output contract"
        }
        val published = when (descriptor.encoder) {
            OutputEncoder.ANDROID_BITMAP_PNG,
            OutputEncoder.ANDROID_BITMAP_JPEG,
            -> {
                val full = simResultToBitmapGradedForExport(
                    res, cctf, state.saturation, state.vibrance, state.gamutCompress, adjustments,
                    ProcessDispatchers.default,
                    filmicLc = state.filmicLc, evidenceId = evidenceId,
                )
                bitmap = full
                var diagnosticPhotoRect: BorderRect? = null
                val prepared = res.finishPackedBitmap(descriptor) { gainSource ->
                    val renderedWidth = full.width
                    val renderedHeight = full.height
                    val photoEdge = longEdge?.let { edge ->
                        FilmBorderGeometry.photoLongEdgeFor(border, full.width, full.height, edge, frameCaption)
                    }
                    val cameraEdge = source.cameraPixelLimit?.let { cap ->
                        val (w, h) = com.argentroom.app.camera.cameraPrintDimensions(full.width, full.height, cap)
                        maxOf(w, h)
                    }
                    val targetEdge = listOfNotNull(photoEdge, cameraEdge).minOrNull()
                    val sized = targetEdge?.let { edge ->
                        val (w, h) = scaledDimensions(full.width, full.height, edge)
                        val (cw, ch) = com.argentroom.app.camera.cameraPrintDimensions(w, h, source.cameraPixelLimit)
                        (if (cw == full.width && ch == full.height) full
                        else Bitmap.createScaledBitmap(full, cw, ch, true)).also { scaled ->
                            if (scaled !== full) {
                                bitmap = scaled
                                runCatching { full.recycle() }
                            }
                        }
                    } ?: full
                    if (sized.isMutable) sharpenBitmapInPlace(sized, sharpen)
                    ExportEdgeEvidence.logBitmap(evidenceId,res.renderId, ExportEdgeEvidence.Stage.PHOTO, sized)
                    val layout = FilmBorderGeometry.layout(
                        border,
                        sized.width,
                        sized.height,
                        frameNumber,
                        frameCaption,
                    )
                    diagnosticPhotoRect = layout?.image
                    val photoWidth = sized.width
                    val photoHeight = sized.height
                    val framed = layout?.let { l ->
                        FilmBorderRenderer.render(sized, l).also {
                            bitmap = it
                            runCatching { sized.recycle() }
                        }
                    } ?: sized
                    if (source.onPrepared != null) Diag.i(
                        "camera print dimensions rendered=${renderedWidth}x${renderedHeight} " +
                            "photo=${photoWidth}x${photoHeight} canvas=${framed.width}x${framed.height} cap=${source.cameraPixelLimit}",
                    )
                    source.onRenderGeometry?.let{observe->runCatching{
                        observe(com.argentroom.app.camera.CaptureRenderGeometry(
                            com.argentroom.app.camera.CaptureExtent(renderedWidth,renderedHeight),
                            com.argentroom.app.camera.CaptureExtent(photoWidth,photoHeight),
                            com.argentroom.app.camera.CaptureExtent(framed.width,framed.height)))
                    }}
                    if (gainSource != null) {
                        requireGainmapAttachment {
                            attachRenderedGainmap(gainSource, framed, descriptor, layout, sceneTap)
                        }
                    }
                    ExportEdgeEvidence.logBitmap(evidenceId,res.renderId, ExportEdgeEvidence.Stage.FINAL_BITMAP, framed)
                    framed
                }
                ExportWorkRuntime.reportStage(ExportStage.ENCODE)
                encodeStartedNs = System.nanoTime()
                withContext(io) {
                    savePreparedToGallery(
                        app, prepared, descriptor, options.jpegQuality, srcExif,
                        displayName = baseName, onCommitted = committed, onPrepared = encodedPrepared,
                        onReserved = reserved,onEncodedGeometry=source.onEncodedGeometry,
                        diagnosticRenderId = res.renderId, diagnosticTraceId = evidenceId,
                        diagnosticPhotoRect = diagnosticPhotoRect,
                        diagnosticProbeRequest = diagnosticProbeRequest,
                    )
                }
            }
            OutputEncoder.NATIVE_TIFF_UINT16,
            OutputEncoder.NATIVE_TIFF_FLOAT32,
            OutputEncoder.NATIVE_PNG16,
            -> {
                res.withExportGrade(
                    cctf, state.saturation, state.vibrance, state.gamutCompress,
                    adjustments, ProcessDispatchers.default,
                    filmicLc = state.filmicLc, evidenceId = evidenceId,
                ) { Unit }
                ExportWorkRuntime.reportStage(ExportStage.ENCODE)
                encodeStartedNs = System.nanoTime()
                withContext(io) {
                    if (descriptor.encoder == OutputEncoder.NATIVE_PNG16) {
                        saveSimResultAsPng16(app, res, descriptor, displayName = baseName, onCommitted = onCommitted)
                    } else {
                        saveSimResultAsTiff(app, res, descriptor, displayName = baseName, onCommitted = onCommitted)
                    }
                }
            }
            else -> error("batch export cannot encode ${descriptor.encoder}")
        }
        val publishedNs = System.nanoTime()
        runCatching {
            fun elapsed(a: Long,b: Long) = (b-a)/1_000_000L
            // Link only this actual successful camera publication. Failed
            // RAW attempts, unrelated editor exports and archived repeats
            // never receive a false shot→render association.
            if(source.archiveOriginal==null) validCaptureTrace(source.cameraShotTrace)?.let{shot->
                DiagLog.log('I',"export-camera-publication trace=$evidenceId render=${res.renderId} shot=$shot published=true")
            }
            // Final trace event, after the optional shot association.
            DiagLog.log('I', "export-batch-timeline trace=$evidenceId render=${res.renderId} " +
                "setupMs=${elapsed(imageStartedNs,decodeStartedNs)} decodeMs=${elapsed(decodeStartedNs,decodeDoneNs)} " +
                "simulateAndTapMs=${elapsed(decodeDoneNs,simulateDoneNs)} gradeAndFrameMs=${elapsed(simulateDoneNs,encodeStartedNs)} " +
                "encodePublishMs=${elapsed(encodeStartedNs,publishedNs)} totalMs=${elapsed(imageStartedNs,publishedNs)}")
        }
        SimResult.reportOutcome(res.renderId, AppRenderOutcome.CONSUMED)
        return published
    } catch (failure: Throwable) {
        SimResult.reportOutcome(
            res.renderId,
            if (failure is CancellationException) AppRenderOutcome.CANCELLED else AppRenderOutcome.FAILED,
        )
        throw failure
    } finally {
        bitmap?.let { runCatching { it.recycle() } }
        res.close()
    }
}

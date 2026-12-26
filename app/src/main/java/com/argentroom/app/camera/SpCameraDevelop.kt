/*
 * Argentroom camera ("拍摄直出") — developing a shot through the real engine. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Silverphase iOS develops every camera shot with the native engine and saves the print to
 * Photos (MobileCameraView.takePhoto -> develop -> savePhoto). Here a shot is developed by the
 * SAME code the Library's "export selected photos" uses: [runBatchExport] with a one-photo
 * [BatchEditSource.OwnEdits], inside [ExportWorkRuntime]. That buys everything the export path
 * already guarantees, for free and without a second render pipeline:
 *  - single-flight with any editor/Library export (two full-resolution renders at once is the
 *    OOM #268-#271 removed), the foreground service, GPU release between renders;
 *  - decode with EXIF orientation applied, the engine simulate, grade, border, encode, EXIF copy
 *    (orientation reset to normal) and the MediaStore publish into the app's export album.
 *
 * The edit is "a first open of this photo" (the user's default film, paper, colour space —
 * [ownEditFor] with [AppSettings.applyDefaultsTo]) with the camera's choices on top: the film
 * stock (paper follows it exactly as the editor's film change does, SilverPrint), positive
 * films scanned directly (as the Silverphase editor's setFilm), the engine's auto-exposure
 * metering method and the exposure compensation dragged in the viewfinder. The same edit is
 * saved as the original's recipe, so opening the original in the editor continues from the look
 * that was developed.
 *
 * RAW (C05, Silverphase MobileCameraCapture.captureFormat): on a back camera that can deliver
 * RAW+JPEG, a shot taken at 1x zoom develops from its DNG as a RAW source (scene-linear, like
 * the iOS Bayer/ProRAW path) instead of the camera's processed JPEG, whose sharpening, tone
 * curve and saturation the film model would otherwise simulate a second time. Zoomed shots use
 * the JPEG (a DNG is always the full, uncropped sensor, as iOS refuses Bayer when zoomed), and a
 * DNG that cannot be developed at full size falls back to its JPEG in the same develop.
 *
 * The film format is 24 mm on the short side at the capture's aspect (Silverphase
 * ProcessContract's default `_filmSide: short, _sideLengthMM: 24`), so grain and halation scale
 * as on a 135 frame: 32 mm long edge for a 4:3 shot.
 *
 * One worker drains the queue in order, waiting while another export owns the runtime.
 * Captured files with queued requests survive a process restart.
 */
package com.argentroom.app.camera

import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.export.BatchEditSource
import com.argentroom.app.export.BatchExportSource
import com.argentroom.app.export.BatchExportTracker
import com.argentroom.app.export.BatchPhotoEdit
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.render.EngineHolder
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportOptions
import com.argentroom.app.export.ExportRuntimeState
import com.argentroom.app.export.ExportSize
import com.argentroom.app.export.ExportTerminalOutcome
import com.argentroom.app.export.ExportWorkRuntime
import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.look.RecipeWorkRuntime
import com.argentroom.app.look.Recipes
import com.argentroom.app.look.SilverPrint
import com.argentroom.app.source.SourceKind
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.appContainer
import com.argentroom.app.export.ownEditFor
import com.argentroom.app.export.runBatchExport
import com.argentroom.app.silverphase.SpCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * The engine's auto-exposure metering for a shot (AUTO_EXPOSURE_METHODS ids), or [OFF] to keep
 * the input exposure. Silverphase's camera offers the same idea (MobileMeteringMode); the ids
 * here are the Android engine's own, so nothing is translated on the way in.
 */
internal enum class SpCameraMetering(val method: String?, val labelRes: Int) {
    CENTER_WEIGHTED("center_weighted", R.string.spcam_metering_center_weighted),
    BALANCED("balanced", R.string.sp_balanced),
    PROTECT_SHADOWS("protect_shadows", R.string.sp_protect_shadows),
    MATRIX("matrix", R.string.spcam_metering_matrix),
    HIGHLIGHT_WEIGHTED("highlight_weighted", R.string.spcam_metering_highlight),
    AVERAGE("average", R.string.spcam_metering_average),
    OFF(null, R.string.spcam_metering_off),
    ;

    companion object {
        fun parse(name: String?): SpCameraMetering = entries.firstOrNull { it.name == name } ?: CENTER_WEIGHTED
    }
}

/** What the camera hands the engine with a shot. */
@Immutable
internal data class SpCameraRecipe(
    val filmId: String,
    val metering: SpCameraMetering,
    /** Film exposure compensation in stops, applied by the engine (-4..4, as Silverphase). */
    val exposureEv: Float,
    /** Optional centre crop of the developed print. The retained sensor file stays whole. */
    val square: Boolean = false,
    /** Fixed at exposure, never retroactively picked up from another shot. */
    val filmicLc: Boolean = false,
    val checkRawMeter: Boolean = false,
    val shotSettings: CameraShotSettings? = null,
)

internal enum class SpShotPhase { WAITING, DEVELOPING, DONE, FAILED, APP_ONLY, RETAIN_FAILED }

/** One shot of this session, newest last in [SpCameraDevelop.shots]. */
@Immutable
internal data class SpCameraShot(
    val id: Long,
    /**
     * The untouched capture being developed (content:// via SpCameraFileProvider): the DNG for
     * a RAW shot, else the camera JPEG. What the editor opens.
     */
    val original: Uri,
    val name: String,
    val filmName: String,
    val phase: SpShotPhase,
    /** A sampled, oriented frame from the captured JPEG, not a screen grab. */
    val latent: ImageBitmap?,
    /** A small decode of the developed print once it is in the gallery. */
    val developed: ImageBitmap?,
    /** The developed print's MediaStore row, when the platform reported it. */
    val resultUri: Uri?,
    val failed: Boolean = false,
    /** Distinguishes this shot from an unrelated editor or batch export. */
    val exportId: Long? = null,
    /** Small, process-local check for a user-requested crop from the published JPEG. */
    val printIdentity: CameraPrintIdentity? = null,
    /** True when JPEG failed/timed out and only the DNG was privately salvaged (not developed). */
    val retainOnlyRaw: Boolean = false,
)

/** One immutable choice of stock, paper and defaults for both the print and its sidecar.
 * A RAW failure happens before the decoded-frame callback. Its JPEG fallback therefore
 * uses the same choice but gets its own actual dimensions, not a second Settings read.
 * Only this one develop job owns the mutable edit; it never points at the live editor. */
internal class CameraRawFramingMismatch : IllegalStateException("RAW does not match advertised sensor field of view")

internal class CameraDevelopPlan(private val edit: BatchPhotoEdit, private val square: Boolean) {
    private var rawFraming = CameraRawFraming()
    fun selectSource(framing: CameraRawFraming, aspect: Float?) {
        rawFraming = framing
        applyCameraFilmFormat(edit.state, aspect, square, framing)
    }
    val source = BatchEditSource.OwnEdits { edit }

    fun decoded(state: ParamsState, aspect: Float) {
        check(state === edit.state)
        applyCameraFilmFormat(state, aspect, square, rawFraming)
    }

    fun recipeJson(): String = Presets.toJsonString(edit.state)
}

/** Keep publication and recipe failures distinct: never suggest printing a second copy just
 * because a print was committed but its editor state could not be attached to this negative. */
internal fun SpCameraShot.published(
    publishedUri: Uri?, thumbnail: ImageBitmap?, recipeOriginal: Uri?,
): SpCameraShot = copy(
    phase = SpShotPhase.DONE, developed = thumbnail, resultUri = publishedUri,
    failed = recipeOriginal != original,
)

internal object SpCameraDevelop {
    /** Exposure-compensation range the viewfinder drag allows (MobileCameraRecipe). */
    const val EV_MIN = -4f
    const val EV_MAX = 4f
    private const val MAX_KEPT = 24
    private const val THUMB_EDGE = 384

    private class Pending(
        val id: Long,
        val app: Context,
        val capture: SpCameraCaptureFiles,
        val recipe: SpCameraRecipe,
        var useDng: Boolean,
        val appOnly: Boolean,
        var preserveBackupDng: Boolean = false,
        var recipeOriginal: Uri? = null,
        var printIntent: CameraPrintLedger.Pending? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + ProcessDispatchers.default)
    private val contactLane = ProcessDispatchers.io.limitedParallelism(1)
    private val receiptLane = ProcessDispatchers.io.limitedParallelism(1)
    private val queue = Channel<Pending>(Channel.UNLIMITED)
    private val ids = AtomicLong(0L)
    private val recoveryStarted = AtomicBoolean(false)
    private val lock = Any()
    private var workerStarted = false
    private val mutable = MutableStateFlow<List<SpCameraShot>>(emptyList())

    /** This process's shots, oldest first; the camera's thumbnail shows the last one. */
    val shots: StateFlow<List<SpCameraShot>> = mutable.asStateFlow()

    /** Called by the serial intake lane, never from a UI callback. Persist
     * the recipe before optional preview work. A missing journal can still
     * leave a readable original, but is never a successful submission. */
    fun submit(
        context: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe,
        useDng: Boolean, appOnly: Boolean = false,
    ): Long? {
        val app = context.applicationContext
        try {
            capture.enqueue(
                SpCameraCaptureFiles.Request(
                    recipe.filmId, recipe.metering.name, recipe.exposureEv, useDng, appOnly,
                    square = recipe.square, filmicLc = recipe.filmicLc, checkRawMeter = recipe.checkRawMeter,
                    shotSettings = recipe.shotSettings,
                ),
            )
        } catch (failure: Exception) {
            val retained = runCatching { capture.keepOriginal(useDng, retainBackupDng = true) }.getOrNull() ?: throw failure
            val phase = if (appOnly) SpShotPhase.APP_ONLY else SpShotPhase.FAILED
            addShot(app, retained, recipe, phase, failed = true)
            Diag.w("camera journal failed: ${failure.javaClass.simpleName}")
            return null
        }
        // Open the sidecar before the worker can move/delete it, but do
        // NOT wait for EXIF, JPEG decode or GL upload to unlock the shutter.
        val sidecar = runCatching { capture.jpeg.inputStream() }.getOrNull()
        val id = try {
            enqueue(app, capture, recipe, useDng, appOnly)
        } catch (failure: Throwable) {
            runCatching { sidecar?.close() }
            throw failure
        }
        if (sidecar != null) {
            val job = scope.launch(contactLane) {
                if (mutable.value.lastOrNull()?.id != id) return@launch
                val bitmap = cameraContactFrame(sidecar) ?: return@launch
                val shot = mutable.value.lastOrNull()
                if (shot?.id == id && shot.phase != SpShotPhase.RETAIN_FAILED) {
                    val image = bitmap.asImageBitmap()
                    setShot(id) { it.copy(latent = image) }
                } else bitmap.recycle()
            }
            // Covers completion, cancellation before starting, and stale jobs.
            job.invokeOnCompletion { runCatching { sidecar.close() } }
        }
        return id
    }

    /**
     * Privately retain a completed DNG when JPEG failed or timed out. Never auto-publish
     * an uncropped DNG as a developed print; the user can reopen it directly in the editor.
     */
    fun retainRawOnly(context: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe): Long? {
        val app = context.applicationContext
        val retained = runCatching { capture.retainDngOnly() }
            .onFailure { Diag.w("camera retainRawOnly failed: ${it.javaClass.simpleName}") }
            .getOrNull() ?: return null
        Diag.w("camera JPEG missing; retained DNG privately (${retained.name})")
        return addShot(app, retained, recipe, SpShotPhase.FAILED, failed = true, retainOnlyRaw = true)
    }

    /** Salvage a valid file arriving after timeout/failure into private storage without publishing. */
    fun retainLateOriginal(
        context: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe, isDng: Boolean,
    ) {
        val app = context.applicationContext
        val retained = runCatching {
            capture.retainCompleted(isDng)
        }.onFailure {
            Diag.w("camera late retain failed: ${it.javaClass.simpleName}")
        }.getOrNull() ?: return
        Diag.w("camera salvaged late ${if (isDng) "DNG" else "JPEG"} privately (${retained.name})")
        // Both callbacks run on the same serial intake lane. The first one
        // owns the notice. The second file is still available in private storage.
        val stem = retained.nameWithoutExtension
        if (shots.value.none { it.name.substringBeforeLast('.') == stem }) {
            addShot(app, retained, recipe, SpShotPhase.FAILED, failed = true, retainOnlyRaw = isDng)
        }
    }

    /** Restore only work from the prior process. A running job may already have published. */
    fun recover(context: Context, priorProcessCutoffMs: Long) {
        if (!recoveryStarted.compareAndSet(false, true)) return
        val app = context.applicationContext
        for (capture in SpCameraStorage.previousCaptures(app, priorProcessCutoffMs)) {
            runCatching {
                val queued = capture.readQueued()
                val interrupted = capture.readInterrupted()
                when {
                    interrupted != null -> {
                        val original = capture.retainAvailablePrivate() ?: return@runCatching
                        addShot(app, original, interrupted.recipe(), phase = SpShotPhase.FAILED)
                    }
                    queued != null && capture.jpeg.length() > 0L -> {
                        if (!queued.useDng && capture.dng.length() > 0L) capture.retainCompleted(true)
                        enqueue(app, capture, queued.recipe(), useDng = queued.useDng, appOnly = queued.appOnly)
                    }
                    queued != null && capture.dng.length() > 0L -> {
                        val original = capture.retainDngOnly()
                        addShot(app, original, queued.recipe(), phase = SpShotPhase.FAILED, failed = true, retainOnlyRaw = true)
                    }
                    capture.dng.length() > 0L || capture.jpeg.length() > 0L -> {
                        // Orphan file from a crash before journal commit: retain privately without
                        // guessing user consent to publish to the public gallery.
                        capture.retainAvailablePrivate()
                    }
                    else -> capture.discard()
                }
            }.onFailure { Diag.w("camera recovery failed: ${it.javaClass.simpleName}") }
        }
    }

    private fun SpCameraCaptureFiles.Request.recipe(): SpCameraRecipe =
        SpCameraRecipe(film, SpCameraMetering.parse(metering), exposureEv, square, filmicLc, checkRawMeter, shotSettings)

    private fun enqueue(
        app: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe,
        useDng: Boolean, appOnly: Boolean,
    ): Long {
        val raw = useDng && capture.dng.length() > 0L
        val file = if (raw) capture.dng else capture.jpeg
        val id = addShot(app, file, recipe, SpShotPhase.WAITING)
        ensureWorker()
        queue.trySend(Pending(id, app, capture, recipe, raw, appOnly)).getOrThrow()
        return id
    }

    private fun addShot(
        app: Context, file: File, recipe: SpCameraRecipe, phase: SpShotPhase,
        failed: Boolean = phase == SpShotPhase.FAILED,
        retainOnlyRaw: Boolean = false,
    ): Long {
        val id = ids.incrementAndGet()
        val shot = SpCameraShot(
            id = id,
            original = SpCameraStorage.uriFor(app, file),
            name = file.name,
            filmName = (if (recipe.filmicLc) "LC · " else "") + filmName(app, recipe.filmId),
            phase = phase,
            latent = null,
            developed = null,
            resultUri = null,
            failed = failed,
            retainOnlyRaw = retainOnlyRaw,
        )
        // Only the most recent shot is displayed. Keep prior results and
        // URIs for status / navigation without a roll of duplicate bitmaps.
        mutable.update { list ->
            val earlier = list.takeLast(MAX_KEPT - 1).map {
                if (it.latent == null && it.developed == null) it else it.copy(latent = null, developed = null)
            }
            earlier + shot
        }
        return id
    }

    fun filmName(context: Context, filmId: String): String =
        SpCatalog.stock(context, filmId)?.name ?: StockCatalog.displayName(context, filmId)

    private fun ensureWorker(): Unit = synchronized(lock) {
        if (workerStarted) return@synchronized
        workerStarted = true
        scope.launch {
            for (pending in queue) {
                try {
                    developOne(pending)
                } catch (failure: Throwable) {
                    // A cancelled child operation must not kill a live roll.
                    currentCoroutineContext().ensureActive()
                    Diag.w("camera develop interrupted: ${failure.javaClass.simpleName}")
                    pending.preserveBackupDng = true
                    val retained = keepOriginal(pending)
                    val phase = if (retained != null) SpShotPhase.FAILED else SpShotPhase.RETAIN_FAILED
                    setShot(pending.id) { it.copy(phase = phase, failed = true) }
                }
            }
        }
        Unit
    }

    private fun setShot(id: Long, change: (SpCameraShot) -> SpCameraShot) {
        mutable.update { list ->
            list.map { shot ->
                if (shot.id != id) shot
                else if (list.lastOrNull()?.id == id) change(shot)
                else change(shot).copy(latent = null, developed = null)
            }
        }
    }

    private suspend fun developOne(p: Pending) {
        if (keepShotPrivate(Build.VERSION.SDK_INT, p.app.canPublishCameraShot(), p.appOnly)) {
            keepPhotoInApp(p)
            return
        }
        val (runId, outcome) = runInExportRuntime(p)
        try {
            finishDevelop(p, outcome)
        } finally {
            // Keeping the original and loading a thumbnail can outlast this job.
            // Never consume a one-photo Library result or a pair that followed it.
            BatchExportTracker.acknowledgeCamera(runId)
        }
    }

    private suspend fun finishDevelop(p: Pending, outcome: ExportTerminalOutcome) {
        if (outcome !is ExportTerminalOutcome.Success && p.useDng) p.preserveBackupDng = true
        val retained = keepOriginal(p)
        val published = (outcome as? ExportTerminalOutcome.Success)?.publishedUri?.let(Uri::parse)
        val intent = p.printIntent
        if (intent != null && outcome is ExportTerminalOutcome.Success) {
            // A row hint alone can require review but cannot select a negative.
            // Never block the shutter, renderer, thumbnail or publisher for a seal.
            val app = p.app
            val matched = retained?.takeIf { it == p.recipeOriginal }
            scope.launch(receiptLane) {
                val ledger = CameraPrintLedger(app)
                if (published != null) ledger.notePublication(intent, published)
                if (matched != null) ledger.seal(intent, matched) { isActive }
            }
        }
        if (retained == null) {
            setShot(p.id) { it.copy(phase = SpShotPhase.RETAIN_FAILED, failed = true) }
        } else when (outcome) {
            is ExportTerminalOutcome.Success -> {
                val thumb = published?.takeIf { mutable.value.lastOrNull()?.id == p.id }?.let {
                    withContext(ProcessDispatchers.io) { decodeThumb(p.app, it) }
                }
                val proof = intent?.let { CameraPrintIdentity(it.printBytes, it.printDigest) }
                setShot(p.id) { it.published(published, thumb, p.recipeOriginal).copy(printIdentity = proof) }
                Diag.i("camera develop done in ${outcome.totalMs} ms")
            }
            is ExportTerminalOutcome.Failure -> {
                Diag.w("camera develop failed: ${outcome.cause.javaClass.simpleName}")
                setShot(p.id) { it.copy(phase = SpShotPhase.FAILED, failed = true) }
            }
            is ExportTerminalOutcome.Cancelled -> {
                // Cancelled from the Library/editor progress card: the original is kept and can
                // still be opened and exported from the editor.
                setShot(p.id) { it.copy(phase = SpShotPhase.FAILED, failed = true) }
            }
        }
    }

    /**
     * API 24–28 fallback. Keep the same original, crop and recipe as a normal capture but do
     * not launch an export service or attempt a public write. Keep the private queue marker
     * until the recipe is written, so a restart cannot reinterpret a private shot as public.
     */
    private suspend fun keepPhotoInApp(p: Pending) {
        val app = p.app
        val io = ProcessDispatchers.io
        val planned = p.capture.original(p.useDng)
        val recipeSaved = runCatching {
            val settings = AppSettings.from(app)
            settings.awaitLoaded()
            val key = checkNotNull(Recipes.keyFor(SpCameraStorage.uriFor(app, planned)))
            val profiles = withContext(io) { EngineHolder.get(app).listProfiles() }
            val aspect = withContext(io) { captureAspect(app, SpCameraStorage.uriFor(app, p.capture.jpeg)) }
            val state = cameraEdit(app, p.recipe, profiles, settings, aspect).state
            // For a private original the user can still open the same crop. The actual
            // decoded aspect is unknown here, use the same-shutter JPEG approximation.
            if (p.useDng) applyCameraFilmFormat(state, aspect, p.recipe.square,
                p.recipe.shotSettings?.rawFraming ?: CameraRawFraming())
            val json = Presets.toJsonString(state)
            check(RecipeWorkRuntime.submit { app.appContainer.recipes.saveJson(key, json, planned.name) }.await())
        }.onFailure {
            if (it is CancellationException) throw it
            Diag.w("camera private recipe failed: ${it.javaClass.simpleName}")
        }.isSuccess
        val retained = runCatching { withContext(io) { p.capture.keepOriginal(p.useDng) } }.getOrElse {
            if (it is CancellationException) throw it
            // Keep the staged URI and the journal for recovery, and report the failure.
            Diag.w("camera private retention failed: ${it.javaClass.simpleName}")
            setShot(p.id) { shot -> shot.copy(phase = SpShotPhase.RETAIN_FAILED, failed = true) }
            return
        }
        val uri = SpCameraStorage.uriFor(app, retained)
        setShot(p.id) {
            it.copy(
                original = uri, name = retained.name, phase = SpShotPhase.APP_ONLY,
                failed = !recipeSaved || retained != planned,
            )
        }
    }

    /** Return the actual retained source, not the requested mode or a success flag.
     * The capture journal can recover a JPEG after a planned DNG was lost. */
    private suspend fun keepOriginal(p: Pending): Uri? =
        withContext(ProcessDispatchers.io) {
            runCatching {
                val file = p.capture.keepOriginal(p.useDng, retainBackupDng = p.preserveBackupDng)
                val uri = SpCameraStorage.uriFor(p.app, file)
                setShot(p.id) { it.copy(original = uri, name = file.name) }
                uri
            }.onFailure { Diag.w("camera could not keep original: ${it.javaClass.simpleName}") }.getOrNull()
        }

    private data class DevelopResult(val runId: Long, val outcome: ExportTerminalOutcome)

    /**
     * Run one develop as an [ExportWorkRuntime] job, waiting while another export holds the
     * runtime. Returns the job's terminal outcome; never throws for a render failure.
     */
    private suspend fun runInExportRuntime(p: Pending): DevelopResult {
        val app = p.app
        val settings = AppSettings.from(app)
        settings.awaitLoaded()
        // New jobs carry their immutable shutter settings. Old v2/v3 journals retain
        // their previous semantics but use one consistent fallback revision here.
        val shotSettings = p.recipe.shotSettings ?: settings.cameraShotSettings()
        val options = ExportOptions(
            format = ExportFormat.JPEG,
            jpegQuality = shotSettings.quality,
            size = ExportSize.FULL,
            customLongEdge = 0,
            // e.g. Argentroom_20261115_124401_382_Kodak_Portra_400 (ExportOptions.exportBaseName).
            customName = "{name}_{film}",
            border = shotSettings.frame.style,
            frame = shotSettings.frame.look,
            renderMode = if (shotSettings.fastRender) ExportRenderMode.FAST else ExportRenderMode.EXACT,
        )
        val keepGps = shotSettings.keepGps && settings.exportKeepGps
        while (true) {
            val started = System.currentTimeMillis()
            val result = CompletableDeferred<ExportTerminalOutcome>()
            val runId = ExportWorkRuntime.launchBatch(
                app, options.format, started, BatchExportStart(1, p.capture.original(p.useDng).name),
            ) { progress ->
                try {
                    withContext(ProcessDispatchers.io) { p.capture.start() }
                    developWork(app, p, settings, shotSettings, options, keepGps && settings.exportKeepGps, started, progress).also { result.complete(it) }
                } catch (failure: Throwable) {
                    result.completeExceptionally(failure)
                    throw failure
                }
            }
            if (runId == null) {
                // Another export (the editor's, a Library batch) is rendering: wait for it.
                ExportWorkRuntime.state.first { it !is ExportRuntimeState.Running }
                continue
            }
            // Ours is the run now (a wait for an editor export stays WAITING).
            setShot(p.id) { it.copy(phase = SpShotPhase.DEVELOPING, exportId = runId) }
            ExportWorkRuntime.state.first { it !is ExportRuntimeState.Running || it.runId != runId }
            val claimed = ExportWorkRuntime.claimFinished(runId)
            if (claimed is ExportTerminalOutcome.Success) claimed.bitmap?.recycle()
            val terminal = if (result.isCompleted) {
                // Completed: await() returns (or throws) immediately.
                try {
                    result.await()
                } catch (failure: CancellationException) {
                    ExportTerminalOutcome.Cancelled(options.format, 0L, System.currentTimeMillis() - started)
                } catch (failure: Throwable) {
                    ExportTerminalOutcome.Failure(options.format, 0L, System.currentTimeMillis() - started, failure)
                }
            } else {
                // Cancelled before the work began.
                claimed ?: ExportTerminalOutcome.Cancelled(options.format, 0L, System.currentTimeMillis() - started)
            }
            return DevelopResult(runId, terminal)
        }
    }

    private suspend fun developWork(
        app: Context,
        p: Pending,
        settings: AppSettings,
        shotSettings: CameraShotSettings,
        options: ExportOptions,
        keepGps: Boolean,
        started: Long,
        progress: BatchExportProgress,
    ): ExportTerminalOutcome {
        val io = ProcessDispatchers.io
        val engine = withContext(io) { EngineHolder.get(app) }
        val profiles = withContext(io) { runCatching { engine.listProfiles() }.getOrDefault(emptyList()) }
        val jpeg = SpCameraStorage.uriFor(app, p.capture.jpeg)
        // Use the JPEG header if the develop is interrupted before a full decode. The
        // successfully decoded image supplies the actual frame dimensions.
        val aspect = withContext(io) { captureAspect(app, jpeg) }
        val plan = CameraDevelopPlan(cameraEdit(app, p.recipe.copy(shotSettings = shotSettings), profiles, settings, aspect), p.recipe.square)
        fun prepared(length: Long, sha: String) {
            // Resolve after any DNG → JPEG fallback. A bookkeeping error must not turn a
            // completed render into a failed save or make a later retry publish it twice.
            p.printIntent = runCatching {
                val original = SpCameraStorage.uriFor(app, p.capture.original(p.useDng))
                CameraPrintLedger(app).prepare(original, plan.recipeJson(), length, sha)
            }.onFailure { Diag.w("camera receipt preparation failed: ${it.javaClass.simpleName}") }.getOrNull()
        }
        suspend fun develop(source: BatchExportSource, onDecodeFailure: ((Throwable) -> Unit)? = null): ExportTerminalOutcome {
            // JPEG already contains the camera's zoom crop; applying it a second time
            // on fallback would select a different photograph.
            plan.selectSource(if (source.kind == SourceKind.RAW) shotSettings.rawFraming else CameraRawFraming(), aspect)
            return runBatchExport(
                app, engine, listOf(source.copy(onPrepared = ::prepared,
                    cameraPixelLimit = shotSettings.pixelLimit.pixels)), plan.source, options, keepGps, started,
                progress = progress, onDecodeFailure = onDecodeFailure, onImageDecoded = plan::decoded,
                fastNoiseOverride = shotSettings.fastNoise,
            )
        }
        suspend fun developJpeg() = develop(BatchExportSource(jpeg, p.capture.jpeg.name, SourceKind.PHOTO))

        val outcome = if (p.useDng) {
            val raw = SpCameraStorage.uriFor(app, p.capture.dng)
            var decodeFailure: Throwable? = null
            val source = BatchExportSource(
                raw, p.capture.dng.name, SourceKind.RAW, metadataUri = jpeg,
                onRawDecoded = { state, image ->
                    val framing = shotSettings.rawFraming
                    if (framing.zoom > 1f) {
                        val focal = runCatching {
                            androidx.exifinterface.media.ExifInterface(p.capture.dng)
                                .getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH, Double.NaN)
                                .toFloat().takeIf { it.isFinite() && it > 0f }
                        }.getOrNull()
                        if (!framing.matchesFullFrame(image.width, image.height) || !framing.matchesFocalLength(focal)) {
                            // The actual DNG disagrees with the advertised full sensor.
                            // A framed JPEG plus untouched DNG is safer than a double crop.
                            throw CameraRawFramingMismatch()
                        }
                    }
                    // Same-shutter JPEG describes only the zoom crop. The OnePlus
                    // full-frame meter comparison is not a valid comparison at 2×.
                    if (p.recipe.checkRawMeter && framing.zoom == 1f) checkCameraRawMeter(state, image, p.capture.jpeg) {
                        engine.meterExposureEv(image, it)
                    }
                },
            )
            val rawOutcome = develop(source) {
                decodeFailure = it
            }
            if (rawOutcome is ExportTerminalOutcome.Failure && decodeFailure != null) {
                // Do NOT delete the DNG: decode failure can be OOM or memory-budget refusal
                // rather than file corruption. Keep the DNG privately as a backup while
                // binding this developed print's original/recipe/ledger to the JPEG.
                Diag.w("camera RAW decode failed (${decodeFailure.javaClass.simpleName}); developing JPEG and retaining DNG backup")
                p.useDng = false
                p.preserveBackupDng = true
                setShot(p.id) { it.copy(original = jpeg, name = p.capture.jpeg.name) }
                developJpeg()
            } else {
                rawOutcome
            }
        } else {
            developJpeg()
        }
        // The editor opens the retained original. Its recipe has the same frame and look.
        runCatching {
            val file = p.capture.original(p.useDng)
            val original = SpCameraStorage.uriFor(app, file)
            val key = checkNotNull(Recipes.keyFor(original))
            val json = plan.recipeJson()
            check(RecipeWorkRuntime.submit { app.appContainer.recipes.saveJson(key, json, file.name) }.await())
            p.recipeOriginal = original
        }.onFailure { if (it is CancellationException) throw it else Diag.w("camera recipe save failed: ${it.javaClass.simpleName}") }
        return outcome
    }

    /** A first open's settings with the camera's choices on top (see the file comment). */
    internal fun cameraEdit(
        context: Context,
        recipe: SpCameraRecipe,
        profiles: List<String>,
        settings: AppSettings,
        /** The capture's width / height (either orientation), or null when unknown (4:3). */
        captureAspect: Float? = null,
    ): BatchPhotoEdit {
        val edit = ownEditFor(null, profiles) { state, installed ->
            val snapshot = recipe.shotSettings
            if (snapshot == null) settings.applyDefaultsTo(state, installed) else {
                snapshot.applyDefaults(state, installed)
                // Hardware route and preview edge are runtime policy, not photographic choices.
                state.previewMaxSize = settings.effectivePreviewMaxSize()
                state.gpuEngine = settings.gpuEngine
                state.gpuExport = settings.gpuExportEngine
                state.fastRender = true
            }
        }
        val s = edit.state
        applyCameraFilmFormat(s, captureAspect, recipe.square)
        val film = recipe.filmId
        if (film.isNotBlank() && profiles.isNotEmpty()) {
            check(film in profiles) { "film profile $film is not installed" }
        }
        val oldFilm = s.filmProfile
        if (film.isNotBlank() && film != oldFilm) {
            s.filmProfile = film
            val oldPrint = s.printProfile
            val newPrint = SilverPrint.printAfterFilmChange(
                oldFilm = oldFilm, newFilm = film, print = oldPrint,
                lastColourPrint = s.lastColourPrint, available = profiles,
                targetPrint = SpCatalog.stock(context, film)?.targetPrint,
            )
            s.lastColourPrint = SilverPrint.colourPrintToRemember(
                newFilm = film, oldPrint = oldPrint, newPrint = newPrint, remembered = s.lastColourPrint,
            )
            if (newPrint != oldPrint) s.printProfile = newPrint
        }
        // Silverphase: a positive (slide) film is scanned directly, never printed.
        s.scanFilm = SpCatalog.stock(context, film)?.isPositive == true || film == com.argentroom.app.look.NEW_PHOTO_DEFAULT_FILM
        val method = recipe.metering.method
        s.autoExposure = method != null
        if (method != null) s.autoExposureMethod = method
        s.exposureCompensationEv = recipe.exposureEv.coerceIn(EV_MIN, EV_MAX)
        applyCameraDisplayLook(s, recipe.filmicLc)
        // Both fallback decodes use the admitted shot's same choices, including the
        // generated edge seed. The recipe's output frame is separate from engine pixels.
        recipe.shotSettings?.let { snapshot ->
            s.cameraOutputFrame = snapshot.frame
            snapshot.outputPreset?.applyTo(s)
        }
        return edit
    }

    /** Width / height of an encoded capture, from its header; null when unreadable. */
    private fun captureAspect(context: Context, uri: Uri): Float? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else null
    }.getOrNull()

    /** Upright decode of a gallery item bounded to [edge] (1..1600 px). Null when unreadable. */
    internal fun decodeThumb(context: Context, uri: Uri, edge: Int = THUMB_EDGE): ImageBitmap? = runCatching {
        require(edge in 1..1600)
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        if (longEdge <= 0) return@runCatching null
        var sample = 1
        while (longEdge.toLong() / (sample * 2L) >= edge) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        // The export writes orientation NORMAL (pixels are already upright), so no EXIF turn.
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }?.let { bmp ->
            val scale = edge.toFloat() / maxOf(bmp.width, bmp.height)
            val out = if (scale < 1f) {
                Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
                    .also { if (it !== bmp) bmp.recycle() }
            } else bmp
            out.prepareToDraw()
            out.asImageBitmap()
        }
    }.getOrNull()
}

/** Short side of a camera shot's film frame in mm: a 135 frame's 24 mm (Silverphase default). */
internal const val CAMERA_FILM_SHORT_SIDE_MM = 24f

/**
 * film_format_mm (the long edge) for a camera shot of [aspect] (width / height, either
 * orientation): 24 mm x the aspect, as Silverphase ProcessContract derives it for
 * `_filmSide: short`, kept inside the engine's operational range. 4:3 -> 32 mm, 3:2 -> 36 mm,
 * 16:9 -> 42.7 mm. A non-finite or non-positive aspect is treated as 4:3.
 */
internal fun cameraFilmFormatMm(aspect: Float): Float {
    val a = if (aspect.isFinite() && aspect > 0f) maxOf(aspect, 1f / aspect) else 4f / 3f
    return (CAMERA_FILM_SHORT_SIDE_MM * a)
        .coerceIn(4f, 200f)
        .coerceIn(OperationalParamLimits.FILM_FORMAT_MM.start, OperationalParamLimits.FILM_FORMAT_MM.endInclusive)
}

/** LC is offered for encoded sRGB only. Keep that choice in the pending
 * frame even if the default changes while the roll is being processed.
 * Never mutate the global output setting, an existing edit or the sensor file. */
internal fun applyCameraDisplayLook(state: ParamsState, enabled: Boolean) {
    if (!enabled) return
    state.outputColorSpace = com.argentroom.engine.ColorSpace.SRGB
    state.savingCctfEncoding = true
    state.filmicLc = true
}

/** Set [state]'s film format for a camera shot of [aspect] (null: unknown, taken as 4:3). */
internal fun applyCameraFilmFormat(state: ParamsState, aspect: Float?, square: Boolean = false,
    framing: CameraRawFraming = CameraRawFraming()) {
    // Grain/halation scale is a property of the whole film gate, not the mask over it.
    // Re-evaluate at decode: a DNG and its fallback JPEG may not have the same aspect.
    val a = aspect?.takeIf { it.isFinite() && it > 0f } ?: (4f / 3f)
    state.filmFormatMm = cameraFilmFormatMm(a)
    // The engine crops scene-linear RGB before exposing the film. Keep this geometry
    // in the editable camera recipe, never alter the sensor DNG or crop a JPEG twice.
    val extent = framing.extent(a, square)
    state.crop = framing.zoom > 1f || (square && minOf(a, 1f / a) < 1f)
    if (state.crop) {
        state.cropCenter = .5f to .5f
        state.cropSize = extent
    }
}

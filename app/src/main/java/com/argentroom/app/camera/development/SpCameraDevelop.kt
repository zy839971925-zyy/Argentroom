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
 * RAW (C05, Silverphase MobileCameraCapture.captureFormat): when the camera
 * genuinely provides a DNG, develop scene-linear RAW rather than the already
 * processed JPEG. Confirmed full-sensor digital zoom is cropped in linear
 * data; a dedicated maximum-resolution capture follows its own verified mode.
 * A DNG that cannot be developed safely can use its actual paired JPEG, retaining
 * the original DNG separately. Never label a fallback as RAW.
 *
 * The film format is 24 mm on the short side at the capture's aspect (Silverphase
 * ProcessContract's default `_filmSide: short, _sideLengthMM: 24`), so grain and halation scale
 * as on a 135 frame: 32 mm long edge for a 4:3 shot.
 *
 * One worker drains the queue in order, waiting while another export owns the runtime.
 * Captured files with queued requests survive a process restart.
 */
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.syncMaximumRawDirectory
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
    ADAPTIVE_MATRIX("adaptive_matrix",R.string.meter_adaptive_matrix),
    SPOT_POINT("spot_point",R.string.meter_point),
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
    /** Bounded upright proof of the actual same-shutter JPEG, current shot only. */
    val captureProof: ImageBitmap? = null,
    val dedicatedRawOnly: Boolean = false,
    /** Actual decoded scene-linear RAW proof, not the vendor JPEG. */
    val captureProofIsRaw: Boolean = false,
    val captureReport:CameraCaptureReport?=null,
    val meterUnavailable:Boolean=false,
    /** Explicit RAW intent could not be satisfied; only its private JPEG is available. */
    val rawUnavailable:Boolean=false,
    /** Source and initial recipe are already durable; the encoded print
     * can still be publishing. This is not a claim the public row exists. */
    val editorReady:Boolean=false,
    /** Actual decode rejection, only for this unprinted, retained RAW. */
    val rawRejection:CaptureRawRejection?=null,
)

/** One immutable choice of stock, paper and defaults for both the print and its sidecar.
 * A RAW failure happens before the decoded-frame callback. Its JPEG fallback therefore
 * uses the same choice but gets its own actual dimensions, not a second Settings read.
 * Only this one develop job owns the mutable edit; it never points at the live editor. */
internal class CameraMeterUnavailable:IllegalStateException("scene point could not be measured")

/** The measurement is optional for an ordinary exposure. Preserve real
 * anchors unchanged; a missing/unreliable matrix or point may use the
 * ordinary center-weighted development mode, not a fabricated point EV.
 * Strict experimental shutters keep their separate explicit contract. */
internal fun applyCameraMeasuredMeter(
    state:ParamsState,method:String,anchor:ExposureMeterAnchor?,strict:Boolean,
):Boolean {
    require(method=="adaptive_matrix"||method=="spot_point")
    if(anchor?.method==method){
        state.meteringAnchor=anchor
        state.autoExposureMethod=method
        state.autoExposure=true
        return true
    }
    if(strict)throw CameraMeterUnavailable()
    state.meteringAnchor=null
    state.autoExposureMethod="center_weighted"
    state.autoExposure=true
    return false
}


internal class CameraRawFramingMismatch(reason: String = "RAW does not match advertised sensor field of view") : IllegalStateException(reason)

internal class CameraDevelopPlan(private val edit: BatchPhotoEdit, private val square: Boolean) {
    private var rawFraming = CameraRawFraming()
    private var decodedAspect:Float?=null
    private var rawGeometryConfirmed=false
    private var rawGeometryRejected=false
    fun selectSource(framing: CameraRawFraming, aspect: Float?, jpegBaseOnly: Boolean = false) {
        decodedAspect=null
        rawGeometryConfirmed=false
        rawGeometryRejected=false
        rawFraming = framing
        edit.state.cameraJpegBaseOnly = jpegBaseOnly
        // Both RAW and JPEG importers already output scene-linear ProPhoto.
        edit.state.inputCctfDecoding = false
        applyCameraFilmFormat(edit.state, aspect, square, framing)
    }
    val source = BatchEditSource.OwnEdits { edit }

    fun decoded(state: ParamsState, aspect: Float) {
        check(state === edit.state)
        decodedAspect=aspect
        applyCameraFilmFormat(state, aspect, square, rawFraming)
    }

    /** Only the real full decode passed the native framing gate. Its exact
     * geometry stays valid even if a later render or publish fails. */
    fun confirmRawGeometry(){rawGeometryConfirmed=true}
    fun rejectRawGeometry(){rawGeometryRejected=true}
    fun recoverUnconfirmedRaw(file:File,fallbackAspect:Float?){
        if(rawGeometryConfirmed)return
        applyPrivateRawFrame(edit.state,privateRawFrame(file,rawFraming,decodedAspect,
            allowRequestedCrop=!rawGeometryRejected),fallbackAspect,square)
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
        var captureReport:CameraCaptureReport?=null,
        var meterFallback:Boolean=false,
        val dedicatedRawOnly: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + ProcessDispatchers.default)
    private val contactLane = ProcessDispatchers.io.limitedParallelism(1)
    private val archiveContactLane=ProcessDispatchers.io.limitedParallelism(1)
    private val archiveContactBusy=AtomicBoolean(false)
    private val queue = Channel<Pending>(Channel.UNLIMITED)
    private val ids = AtomicLong(0L)
    private val recoveryStarted = AtomicBoolean(false)
    private val lock = Any()
    private var workerStarted = false
    private val mutable = MutableStateFlow<List<SpCameraShot>>(emptyList())

    /** This process's shots, oldest first; the camera's thumbnail shows the last one. */
    val shots: StateFlow<List<SpCameraShot>> = mutable.asStateFlow()

    internal fun shutterRequest(recipe: SpCameraRecipe, useDng: Boolean, appOnly: Boolean,
        dedicatedRawOnly: Boolean = false): SpCameraCaptureFiles.Request =
        SpCameraCaptureFiles.Request(recipe.filmId, recipe.metering.name, recipe.exposureEv, useDng, appOnly,
            square = recipe.square, filmicLc = recipe.filmicLc, checkRawMeter = recipe.checkRawMeter,
            shotSettings = recipe.shotSettings, dedicatedRawOnly = dedicatedRawOnly)

    /** Called by the serial intake lane, never from a UI callback. Persist
     * the recipe before optional preview work. A missing journal can still
     * leave a readable original, but is never a successful submission. */
    fun submit(
        context: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe,
        useDng: Boolean, appOnly: Boolean = false,
        dedicatedRawOnly: Boolean = false,
    ): Long? {
        val app = context.applicationContext
        try {
            capture.enqueue(
                shutterRequest(recipe, useDng, appOnly, dedicatedRawOnly),
            )
        } catch (failure: Exception) {
            val retained = runCatching { capture.keepOriginal(useDng, retainBackupDng = true) }.getOrNull() ?: throw failure
            val strict = recipe.shotSettings.requiresRawOriginal(dedicatedRawOnly)
            val raw = retained.extension.equals("dng",ignoreCase=true)
            val phase = if (appOnly && !strict) SpShotPhase.APP_ONLY else SpShotPhase.FAILED
            addShot(app,retained,recipe,phase,failed=true,retainOnlyRaw=strict&&raw,rawUnavailable=strict&&!raw)
            Diag.w("camera journal failed: ${failure.javaClass.simpleName}")
            return null
        }
        // Open the sidecar before the worker can move/delete it, but do
        // NOT wait for EXIF, JPEG decode or GL upload to unlock the shutter.
        val sidecar = runCatching { capture.jpeg.inputStream() }.getOrNull()
        val id = try {
            enqueue(app, capture, recipe, useDng, appOnly, dedicatedRawOnly)
        } catch (failure: Throwable) {
            runCatching { sidecar?.close() }
            throw failure
        }
        if (id == null) {
            // The durable queue refused a missing explicit RAW source. There is
            // no develop job or contact-frame work, only a private recovery.
            runCatching { sidecar?.close() }
            return null
        }
        if (sidecar != null) {
            val job = scope.launch(contactLane) {
                if (mutable.value.lastOrNull()?.id != id) return@launch
                val bitmap = cameraContactFrame(sidecar) ?: return@launch
                val accepted = publishLatestCameraBitmap(mutable, id, bitmap) { shot, image ->
                    shot.takeUnless { it.phase == SpShotPhase.RETAIN_FAILED }?.copy(latent = image)
                }
                if (accepted) {
                    val memory = android.app.ActivityManager.MemoryInfo()
                    val manager = app.getSystemService(android.app.ActivityManager::class.java)
                    manager?.getMemoryInfo(memory)
                    if (manager != null && !memory.lowMemory &&
                        memory.availMem - memory.threshold >= 128L * 1024 * 1024 &&
                        mutable.value.lastOrNull()?.let { it.id == id && !it.captureProofIsRaw &&
                            it.phase != SpShotPhase.RETAIN_FAILED } == true) {
                        val proof = cameraContactFrame(sidecar, edge = 1440)
                        if (proof != null) {
                            publishLatestCameraBitmap(mutable, id, proof) { shot, image ->
                                shot.takeUnless { it.captureProofIsRaw || it.phase == SpShotPhase.RETAIN_FAILED }
                                    ?.copy(captureProof = image)
                            }
                        }
                    }
                }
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

    /** RAW was requested but only the companion was saved. Keep it for
     * deliberate later editing, without silently publishing a JPEG print. */
    fun retainJpegOnly(context: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe): Long? {
        val app=context.applicationContext
        val file=runCatching { capture.retainCompleted(false) }
            .onFailure { Diag.w("camera companion retain failed: ${it.javaClass.simpleName}") }
            .getOrNull() ?: return null
        Diag.w("camera RAW unavailable; unprinted JPEG companion retained")
        return addShot(app,file,recipe,SpShotPhase.FAILED,failed=true,rawUnavailable=true)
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
        val previous = shots.value.lastOrNull { it.name.substringBeforeLast('.') == stem }
        if (previous == null) {
            addShot(app, retained, recipe, SpShotPhase.FAILED, failed = true, retainOnlyRaw = isDng,
                rawUnavailable = !isDng && recipe.shotSettings.requiresRawOriginal())
        } else if (isDng && previous.phase == SpShotPhase.FAILED && previous.rawUnavailable) {
            // A late genuine RAW may replace the failed shot's editor target,
            // never its publication status. The retained JPEG stays private.
            val uri = SpCameraStorage.uriFor(app,retained)
            setShot(previous.id) { it.copy(original=uri,name=retained.name,retainOnlyRaw=true,rawUnavailable=false) }
        }
    }

    /** Restore only work from the prior process. A running job may already have published. */
    fun recover(context: Context, priorProcessCutoffMs: Long) {
        if (!recoveryStarted.compareAndSet(false, true)) return
        val app = context.applicationContext
        val legacy=SpCameraStorage.previousCaptures(app, priorProcessCutoffMs)
        val fresh=if(android.os.Build.VERSION.SDK_INT>=26)
            runCatching{com.argentroom.app.camera.freshraw.FreshPairRecovery.discover(SpCameraStorage.directory(app),priorProcessCutoffMs)}.getOrDefault(emptyList())
        else emptyList()
        for (capture in (legacy+fresh).distinctBy{it.dng.absolutePath}) {
            if(SpCameraStorage.isProcessCapture(capture))continue
            fun recoveryCandidate(reason:StagedRecoveryReason){
                runCatching{CameraStagedRecoveryRuntime.catalog.recordPriorFailure(app,capture,priorProcessCutoffMs,reason)}
                    .onFailure{Diag.w("camera recovery catalog unavailable: ${it.javaClass.simpleName}")}
            }
            runCatching {
                // A previous process may have finished the maximum DNG before
                // the no-replace link to its ordinary staging filename.
                // Receipt recovery itself never grants permission to publish.
                if (capture.hasMaximumRawStaging() && !capture.recoverMaximumRaw(::syncMaximumRawDirectory)) {
                    Diag.w("unverified maximum RAW staging kept privately")
                    recoveryCandidate(StagedRecoveryReason.MAXIMUM_UNVERIFIED)
                    return@runCatching
                }
                if(capture.hasFreshPairStaging()&&
                    !com.argentroom.app.camera.freshraw.FreshPairRecovery.recoverSafe(capture)){
                    Diag.w("unverified fresh RAW pair kept privately")
                    recoveryCandidate(StagedRecoveryReason.FRESH_PAIR_UNVERIFIED)
                    return@runCatching
                }
                val queued = capture.readQueued()
                val interrupted = capture.readInterrupted()
                when {
                    interrupted != null -> {
                        val strict = interrupted.shotSettings.requiresRawOriginal(interrupted.dedicatedRawOnly)
                        val original = capture.retainAvailablePrivate(preferRaw = interrupted.useDng || strict)
                            ?: return@runCatching
                        val raw = original.extension.equals("dng", ignoreCase = true)
                        addShot(app, original, interrupted.recipe(), phase = SpShotPhase.FAILED,
                            retainOnlyRaw = strict && raw,rawUnavailable = strict && !raw)
                    }
                    // The old implementation recomputed "raw" from file
                    // length inside enqueue, accidentally publishing the JPEG
                    // if a queued explicit DNG disappeared before restart.
                    queued != null && !cameraQueuedSourceAllowed(queued.useDng,queued.shotSettings,
                        queued.dedicatedRawOnly,capture.hasStagedDng()) ->
                        retainStrictRawWithoutPrint(app,capture,queued.recipe())
                    queued != null && queued.dedicatedRawOnly && capture.hasStagedDng() ->
                        enqueue(app, capture, queued.recipe(), useDng = true,
                            appOnly = queued.appOnly, dedicatedRawOnly = true)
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
                        val admission = capture.readShutter()
                        val strict = admission != null && admission.shotSettings.requiresRawOriginal(admission.dedicatedRawOnly)
                        val original = capture.retainAvailablePrivate(preferRaw = admission?.useDng == true || strict)
                        if (admission != null && original != null) {
                            val raw = original.extension.equals("dng", ignoreCase = true)
                            addShot(app, original, admission.recipe(), phase = SpShotPhase.FAILED,
                                retainOnlyRaw = strict && raw, rawUnavailable = strict && !raw)
                        }
                    }
                    else -> if(!capture.hasFreshPairStaging())capture.discard()
                }
            }.onFailure {
                Diag.w("camera recovery failed: ${it.javaClass.simpleName}")
                recoveryCandidate(StagedRecoveryReason.RETENTION_FAILED)
            }
        }
    }

    private fun SpCameraCaptureFiles.Request.recipe(): SpCameraRecipe =
        SpCameraRecipe(film, SpCameraMetering.parse(metering), exposureEv, square, filmicLc, checkRawMeter, shotSettings)

    /** No publication is retried for a missing RAW. Existing retained RAW
     * and JPEG companions are both preserved, with the original shutter
     * recipe still available when the photographer deliberately opens them. */
    private fun retainStrictRawWithoutPrint(app:Context,capture:SpCameraCaptureFiles,recipe:SpCameraRecipe) {
        val original=capture.retainAvailablePrivate(preferRaw=true)
        if(original!=null){
            val raw=original.extension.equals("dng",ignoreCase=true)
            addShot(app,original,recipe,SpShotPhase.FAILED,retainOnlyRaw=raw,rawUnavailable=!raw)
        }
        Diag.w("camera RAW queue missing or inconsistent source; no automatic print")
    }

    private fun enqueue(
        app: Context, capture: SpCameraCaptureFiles, recipe: SpCameraRecipe,
        useDng: Boolean, appOnly: Boolean, dedicatedRawOnly: Boolean = false,
    ): Long? {
        val stagedDng = capture.hasStagedDng()
        if (!cameraQueuedSourceAllowed(useDng,recipe.shotSettings,dedicatedRawOnly,stagedDng)) {
            retainStrictRawWithoutPrint(app,capture,recipe)
            return null
        }
        val raw = useDng && stagedDng
        val file = if (raw) capture.dng else capture.jpeg
        val id = addShot(app, file, recipe, SpShotPhase.WAITING, dedicatedRawOnly = dedicatedRawOnly)
        ensureWorker()
        queue.trySend(Pending(id, app, capture, recipe, raw, appOnly, dedicatedRawOnly = dedicatedRawOnly)).getOrThrow()
        return id
    }

    private fun addShot(
        app: Context, file: File, recipe: SpCameraRecipe, phase: SpShotPhase,
        failed: Boolean = phase == SpShotPhase.FAILED,
        retainOnlyRaw: Boolean = false,
        dedicatedRawOnly: Boolean = false,
        rawUnavailable: Boolean = false,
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
            dedicatedRawOnly = dedicatedRawOnly,
            rawUnavailable = rawUnavailable,
        )
        // Keep every active journal even if a previous process left more
        // than a normal burst; finished history remains compact.
        mutable.update { list -> compactCameraRoll(list + shot) }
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
        mutable.update { list -> compactCameraRoll(list.map { shot ->
            if (shot.id != id) shot else change(shot)
        }) }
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
            // Provider commit already sealed synchronously. An idempotent retry
            // also covers the legacy post-index URI, never another publication.
            withContext(ProcessDispatchers.io) {
                val ledger = CameraPrintLedger(p.app)
                retained?.takeIf { it == p.recipeOriginal }?.let { ledger.seal(intent, it) }
                if (published != null) ledger.notePublication(intent, published)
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
                setShot(p.id) { it.published(published,thumb,p.recipeOriginal).copy(printIdentity=proof,captureReport=p.captureReport,meterUnavailable=p.meterFallback) }
                // Optional archive contact image uses only pixels that
                // this same shot already owns. It cannot delay the shutter,
                // rendering, publication, or the release of the next capture.
                if(intent!=null&&retained==intent.original&&published!=null)
                    runCatching{scheduleArchiveContact(p,intent)}.onFailure{
                        Diag.w("archive contact scheduling skipped: ${it.javaClass.simpleName}")
                    }
                Diag.i("camera develop done in ${outcome.totalMs} ms")
            }
            is ExportTerminalOutcome.Failure -> {
                Diag.w("camera develop failed: ${outcome.cause.javaClass.simpleName}")
                setShot(p.id) { it.copy(phase = SpShotPhase.FAILED, failed = true,
                    meterUnavailable=outcome.cause is CameraMeterUnavailable) }
            }
            is ExportTerminalOutcome.Cancelled -> {
                // Cancelled from the Library/editor progress card: the original is kept and can
                // still be opened and exported from the editor.
                setShot(p.id) { it.copy(phase = SpShotPhase.FAILED, failed = true) }
            }
        }
    }

    private fun scheduleArchiveContact(p:Pending,receipt:CameraPrintLedger.Pending){
        val shot=mutable.value.lastOrNull()?.takeIf{it.id==p.id&&it.original==receipt.original}?:return
        val existing=existingArchiveContact(shot)?:return
        val info=android.app.ActivityManager.MemoryInfo()
        val manager=p.app.getSystemService(android.app.ActivityManager::class.java)?:return
        manager.getMemoryInfo(info)
        if(info.lowMemory||info.availMem-info.threshold<32L*1024*1024||!archiveContactBusy.compareAndSet(false,true))return
        try{
            val job=scope.launch(archiveContactLane){
                try{
                    val cc=currentCoroutineContext()
                    CameraArchiveContactStore.write(p.app,receipt,existing){cc.ensureActive()}
                }catch(cancelled:CancellationException){throw cancelled}
                catch(failure:Throwable){Diag.w("archive contact skipped: ${failure.javaClass.simpleName}")}
            }
            job.invokeOnCompletion{archiveContactBusy.set(false)}
        }catch(failure:Throwable){archiveContactBusy.set(false);throw failure}
    }

    /**
     * API 24–28 fallback. Keep the same original, crop and recipe as a normal capture but do
     * not launch an export service or attempt a public write. Keep the private queue marker
     * until the recipe is written, so a restart cannot reinterpret a private shot as public.
     */
    private suspend fun keepPhotoInApp(p: Pending) {
        val app=p.app
        val io=ProcessDispatchers.io
        // The archive name is not the source identity. Preserve the actual
        // completed bytes first, while the running journal is still present.
        val retained=runCatching{
            withContext(io){
                p.capture.retainCompleted(p.useDng)?:p.capture.retainCompleted(!p.useDng)
                ?:throw java.io.IOException("private capture has no source")
            }
        }.getOrElse{
            if(it is CancellationException)throw it
            Diag.w("camera private retention failed: ${retentionErrorCode(it)} trace=${validCaptureTrace(p.recipe.shotSettings?.shutterEvidence?.trace)} stage=retain_completed")
            setShot(p.id){shot->shot.copy(phase=SpShotPhase.RETAIN_FAILED,failed=true)}
            return
        }
        val uri=SpCameraStorage.uriFor(app,retained)
        val recipeSaved=runCatching{
            val settings=AppSettings.from(app)
            settings.awaitLoaded()
            val json=withContext(io){
                val profiles=privateCameraProfiles(app)
                check(p.recipe.filmId in profiles)
                Presets.toJsonString(unprintedCameraEdit(app,retained,p.recipe,profiles,settings))
            }
            check(RecipeWorkRuntime.submit{saveInitialCameraRecipe(app,uri,json)}.await())
            // Delayed cleanup must follow the actual bound original/recipe.
            // If installing the initial recipe fails, keep the running
            // journal for private recovery rather than losing its intent.
            withContext(io){check(p.capture.keepOriginal(p.useDng)==retained)}
        }.onFailure{
            if(it is CancellationException)throw it
            Diag.w("camera private recipe or cleanup failed: ${it.javaClass.simpleName}")
        }.isSuccess
        val missingRaw=p.recipe.shotSettings.requiresRawOriginal(p.dedicatedRawOnly)&&
            !retained.extension.equals("dng",ignoreCase=true)
        setShot(p.id){
            it.copy(original=uri,name=retained.name,
                phase=if(missingRaw)SpShotPhase.FAILED else SpShotPhase.APP_ONLY,
                failed=!recipeSaved||missingRaw,rawUnavailable=missingRaw,retainOnlyRaw=it.retainOnlyRaw&&!missingRaw)
        }
    }

    /** Return the actual retained source, not the requested mode or a success flag.
     * The capture journal can recover a JPEG after a planned DNG was lost. */
    private suspend fun keepOriginal(p: Pending): Uri? =
        withContext(ProcessDispatchers.io) {
            runCatching {
                val file = p.capture.keepOriginal(p.useDng, retainBackupDng = p.preserveBackupDng)
                val uri = SpCameraStorage.uriFor(p.app, file)
                val missingRaw=p.recipe.shotSettings.requiresRawOriginal(p.dedicatedRawOnly)&&
                    !file.extension.equals("dng",ignoreCase=true)
                setShot(p.id) { it.copy(original=uri,name=file.name,rawUnavailable=missingRaw,
                    retainOnlyRaw=it.retainOnlyRaw&&!missingRaw) }
                uri
            }.onFailure {
                if(it is CancellationException)throw it
                Diag.w("camera could not keep original: ${retentionErrorCode(it)} trace=${validCaptureTrace(p.recipe.shotSettings?.shutterEvidence?.trace)} stage=keep_original")
            }.getOrNull()
        }

    // Expose kernel errno when present without dumping directory names, URIs or EXIF.
    private fun retentionErrorCode(error:Throwable):String {
        var cause:Throwable?=error
        repeat(8){
            if(cause is android.system.ErrnoException)return "${error.javaClass.simpleName}:errno=${(cause as android.system.ErrnoException).errno}"
            cause=cause?.cause ?: return error.javaClass.simpleName
        }
        return error.javaClass.simpleName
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
        val aspect = withContext(io) {
            if (p.dedicatedRawOnly) dedicatedRawAspect(app,p.capture,shotSettings.rawFraming)
            else captureAspect(app,jpeg)
        }
        val plan = CameraDevelopPlan(cameraEdit(app, p.recipe.copy(shotSettings = shotSettings), profiles, settings, aspect), p.recipe.square)
        val developJob = currentCoroutineContext()[kotlinx.coroutines.Job]
        val ledger = CameraPrintLedger(app)
        fun prepared(facts:CameraAttemptFacts,length:Long,sha:String) {
            // The real encoder/EXIF pass is complete, so no later stage needs
            // the staging source. Retain it BEFORE a public row is reserved.
            // The running journal remains until terminal cleanup: a killed
            // process still owns the same immutable original.
            val file = checkNotNull(p.capture.retainCompleted(p.useDng)) { "camera original could not be retained before publication" }
            val original = SpCameraStorage.uriFor(app, file)
            val json = plan.recipeJson()
            check(saveInitialCameraRecipe(app, original, json)) { "camera initial recipe could not be saved" }
            p.recipeOriginal = original
            val report=facts.report(shotSettings,file)
            report?.let { r->r.choice?.trace?.let { trace->
                // A file header cannot prove which physical device encoded the shutter.
                // Only independently paired sensor-result evidence may name the still route.
                runCatching {
                    val n=r.nativeCapture;val pr=r.rawPrecision
                    fun dim(s:CaptureExtent?)=s?.let{"${it.width}x${it.height}"}?:"?"
                    Diag.i("camera trace=$trace developed input=${r.input} fallback=${r.fallback} bytes=${file.length()} " +
                        "decoder=${pr?.route} layout=${pr?.layout} packing=${pr?.packing} bits=${pr?.effectiveBits} " +
                        "decoded=${dim(r.decode.decoded)} crop=${dim(r.decode.linearCrop)} output=${dim(r.encoded)} " +
                        "stillDevice=${diagnosticOpticId(n?.cameraId)} stillChild=${diagnosticOpticId(n?.physicalId)} " +
                        "sameFrame=${n?.timestampNs?.let{it>0}==true} rawStream=${dim(n?.raw)}")
                }
            }}
            p.printIntent = checkNotNull(ledger.prepare(original,json,length,sha,
                cameraCapture=true,captureReport=report,isCurrent={developJob?.isActive!=false})) {
                "camera print receipt could not be prepared"
            }
            p.captureReport=report
            // The actual decoded geometry, original and recipe have all
            // been committed before the public row is reserved. No later
            // print stage needs staging pixels. Opening the original now
            // must not wait for an unrelated provider write/thumbnail.
            setShot(p.id){it.copy(original=original,name=file.name,editorReady=true)}
        }
        fun reserved(row: Uri) {
            // A failing reservation must stop before the pending row receives
            // bytes. The regular export transaction deletes that pending row.
            ledger.reserve(checkNotNull(p.printIntent), row)
        }
        fun published(row: Uri?) {
            val record = checkNotNull(p.printIntent)
            // This is the provider-confirmed publication point. No cancellable
            // dispatcher hop is allowed before the durable receipt seal.
            ledger.seal(record, record.original)
            if (row != null) ledger.notePublication(record, row)
        }
        var fallback=if(!p.useDng&&shotSettings.shutterEvidence?.let{it.requestedRaw&&!it.quickJpeg}==true)
            CaptureFallback.RAW_PAIR_UNAVAILABLE else CaptureFallback.NONE
        suspend fun develop(source: BatchExportSource, onDecodeFailure: ((Throwable) -> Unit)? = null): ExportTerminalOutcome {
            // A late callback from a failed RAW attempt holds only its own
            // observation. The JPEG fallback gets a fresh independent record.
            val facts=CameraAttemptFacts(if(source.kind==SourceKind.RAW)CaptureActualInput.DNG else CaptureActualInput.JPEG,fallback)
            p.meterFallback=false
            // JPEG already contains the camera's zoom crop; applying it a second time
            // on fallback would select a different photograph.
            plan.selectSource(if (source.kind == SourceKind.RAW) shotSettings.rawFraming else CameraRawFraming(), aspect,
                jpegBaseOnly = source.kind == SourceKind.PHOTO && shotSettings.outputPreset?.reconstructJpegHdr != true)
            return runBatchExport(
                app, engine, listOf(source.copy(onPrepared={length,sha->prepared(facts,length,sha)},
                    onReserved=::reserved,onPublished=::published,
                    cameraPixelLimit=shotSettings.pixelLimit.pixels,
                    onRawPrecision={facts.precision=CaptureRawPrecision.from(it)},
                    onDecodedGeometry={facts.decoded=it},
                    onRenderGeometry={facts.rendered=it},
                    onEncodedGeometry={facts.encoded=it},
                    onCaptureDevelopExposure=facts::observeDevelopExposure,
                    onCaptureFilmMeter=if (shotSettings.recordFilmMeter) facts::observeFilmMeter else null,
                    cameraShotTrace=validCaptureTrace(shotSettings.shutterEvidence?.trace),
                    onSourceDecoded={state,image->
                        // Compute the same, source-local decision once on the
                        // actual input after framing proof, before film render.
                        when(p.recipe.metering){
                            SpCameraMetering.ADAPTIVE_MATRIX->{
                                developJob?.ensureActive()
                                val anchor=try {
                                    val ev=engine.meterExposureEv(image,state.toParams().let{params->
                                        params.copy(camera=params.camera.copy(autoExposure=true,autoExposureMethod="adaptive_matrix",
                                            autoExposureLocked=false,autoExposureLockEv=0f))
                                    }).toFloat()
                                    ExposureMeterAnchor("adaptive_matrix",ev)
                                }catch(cancel:CancellationException){throw cancel}
                                catch(failure:Exception){
                                    Diag.w("camera matrix measurement unavailable: ${failure.javaClass.simpleName}")
                                    null
                                }
                                developJob?.ensureActive()
                                p.meterFallback=!applyCameraMeasuredMeter(state,"adaptive_matrix",anchor,shotSettings.requiresStrictMeter(p.dedicatedRawOnly))
                            }
                            SpCameraMetering.SPOT_POINT->{
                                val anchor=try {
                                    shotSettings.filmSpot?.let{point->
                                        val box=if(state.crop)engineCropBox(image.width,image.height,state.cropCenter,state.cropSize)
                                            else CropBox(0,0,image.width,image.height)
                                        centeredFinderRegion(MeteringRegion(box.x0,box.y0,box.width,box.height),point.aspect)?.let{gate->
                                            measureLinearPoint(image,gate,point.x,point.y,0){developJob?.ensureActive()}
                                        }
                                    }
                                }catch(cancel:CancellationException){throw cancel}
                                catch(failure:Exception){
                                    Diag.w("camera point measurement unavailable: ${failure.javaClass.simpleName}")
                                    null
                                }
                                developJob?.ensureActive()
                                p.meterFallback=!applyCameraMeasuredMeter(state,"spot_point",anchor,shotSettings.requiresStrictMeter(p.dedicatedRawOnly))
                            }
                            else->Unit
                        }
                    })), plan.source, options, keepGps, started,
                progress = progress, onDecodeFailure = onDecodeFailure, onImageDecoded = plan::decoded,
                fastNoiseOverride = shotSettings.fastNoise,
            )
        }
        suspend fun developJpeg() = develop(BatchExportSource(jpeg, p.capture.jpeg.name, SourceKind.PHOTO))

        val outcome = if (p.useDng) {
            val raw = SpCameraStorage.uriFor(app, p.capture.dng)
            var decodeFailure: Throwable? = null
            val source = BatchExportSource(
                raw, p.capture.dng.name, SourceKind.RAW,
                metadataUri = if (p.dedicatedRawOnly) raw else jpeg,
                onRawDecoded = { state, image ->
                    val framing = shotSettings.rawFraming
                    val metadata = CameraDngMetadata.read(p.capture.dng)
                    if (!p.dedicatedRawOnly && captureOrientationsConflict(aspect, image.width, image.height)) {
                        if (metadata.malformed || !framing.provesUprightOrientation(metadata.orientation,image.width,image.height)) {
                            Diag.w("camera DNG/JPEG orientation mismatch; retaining DNG")
                            plan.rejectRawGeometry()
                            throw CameraRawFramingMismatch("unproven DNG orientation")
                        }
                        Diag.i("camera DNG orientation confirmed by shutter and full native geometry")
                    }
                    if (!framing.validatesCapturedRaw(image.width,image.height,metadata,p.dedicatedRawOnly) {
                            sameShotRawCropMatches(image,p.capture.jpeg,framing) { developJob?.ensureActive() }
                        }) {
                        plan.rejectRawGeometry()
                        throw CameraRawFramingMismatch("unproven DNG focal length or full sensor geometry")
                    }
                    plan.confirmRawGeometry()
                    if ((p.dedicatedRawOnly || framing.zoom > 1f) && mutable.value.lastOrNull()?.id == p.id) {
                        // A deep in-sensor JPEG crop may really be soft even at
                        // 1440px. Use the successfully decoded scene-linear RAW
                        // and exactly the same crop as development instead.
                        // Leave ordinary 1x JPEG contact proofs unchanged for
                        // comparing vendor capture exposure with development.
                        // Optional proof failure must not abort the photograph.
                        runCatching {
                            val memory = android.app.ActivityManager.MemoryInfo()
                            val manager = app.getSystemService(android.app.ActivityManager::class.java)
                            manager?.getMemoryInfo(memory)
                            if (manager != null && !memory.lowMemory &&
                                memory.availMem-memory.threshold >= 128L*1024*1024) {
                                val extent = framing.extent(image.width.toFloat()/image.height,p.recipe.square)
                                val box = engineCropBox(image.width,image.height,.5f to .5f,extent)
                                // A large RAW may need millions of source reads.
                                // Leave its development untouched, but stop this
                                // obsolete optional proof at the next row.
                                val bitmap = sampledDisplayRegionBitmap(image,box,1440) {
                                    if (mutable.value.lastOrNull()?.id != p.id) throw ObsoleteCameraProof()
                                }
                                bitmap.prepareToDraw()
                                publishLatestCameraBitmap(mutable,p.id,bitmap) { shot, proof ->
                                    shot.takeUnless { it.phase == SpShotPhase.RETAIN_FAILED }?.copy(
                                        latent = if (p.dedicatedRawOnly) proof else shot.latent ?: proof,
                                        captureProof = proof, captureProofIsRaw = true,
                                    )
                                }
                            }
                        }.onFailure { if (it !is ObsoleteCameraProof) Diag.w("RAW original proof skipped: ${it.javaClass.simpleName}") }
                    }
                    // Same-shutter JPEG describes only the zoom crop. The OnePlus
                    // full-frame meter comparison is not a valid comparison at 2×.
                    if (!p.dedicatedRawOnly && p.recipe.checkRawMeter && framing.zoom == 1f) checkCameraRawMeter(state, image, p.capture.jpeg) {
                        engine.meterExposureEv(image, it)
                    }
                },
            )
            val rawOutcome = develop(source) {
                decodeFailure = it
            }
            if (rawOutcome is ExportTerminalOutcome.Failure && decodeFailure != null) {
                // Do NOT delete the DNG: decode failure can be OOM or memory-budget refusal
                // rather than file corruption. The exact typed reason is useful even for
                // dedicated sensor captures that have no companion JPEG at all.
                val rejection=CaptureRawRejection.from(requireNotNull(decodeFailure))
                fallback=rejection.legacyFallback
                p.preserveBackupDng = true
                if (shotSettings.requiresRawOriginal(p.dedicatedRawOnly)) {
                    // New RAW shutters never publish a vendor JPEG without
                    // consent. The genuine DNG remains the editable original.
                    Diag.w("camera RAW rejected (${decodeFailure.javaClass.simpleName}); original preserved, no JPEG print")
                    setShot(p.id) { it.copy(retainOnlyRaw=true,rawRejection=rejection) }
                    rawOutcome
                } else {
                    // A new ordinary RAW-preferred shot, or a legacy queue
                    // without a strict RAW promise, can use its actual paired
                    // JPEG. The retained DNG is not relabelled or discarded.
                    Diag.w("RAW unavailable (${decodeFailure.javaClass.simpleName}); developing actual paired JPEG")
                    p.useDng = false
                    setShot(p.id) { it.copy(
                        original = jpeg, name = p.capture.jpeg.name,
                        captureProof = if (it.captureProofIsRaw) null else it.captureProof,
                        captureProofIsRaw = false,
                        latent = if (it.captureProofIsRaw && it.latent === it.captureProof) null else it.latent,
                    ) }
                    developJpeg()
                }
            } else {
                rawOutcome
            }
        } else {
            developJpeg()
        }
        // A cancelled/failed preparation may never have reached the encoder.
        // Keep a recovery recipe with its original, without overwriting a
        // working edit if the user has already opened the finalized print.
        if (p.recipeOriginal == null) runCatching {
            withContext(io) {
                // If native decode never established a valid RAW frame, do
                // not turn a requested 2×/3.4× into a permanent second crop.
                // A confirmed decode retains its exact geometry and meter.
                val source=p.capture.retainCompleted(p.useDng)?:return@withContext
                if(p.useDng)plan.recoverUnconfirmedRaw(source,aspect)
                val original=SpCameraStorage.uriFor(app,source)
                check(saveInitialCameraRecipe(app, original, plan.recipeJson()))
                p.recipeOriginal = original
            }
        }.onFailure { if (it is CancellationException) throw it else Diag.w("camera recipe save failed: ${it.javaClass.simpleName}") }
        return outcome
    }

    /** Capture keys are unique and known before retention. Never allow a
     * delayed queue/recovery to replace a user's current or cleared edit. */
    internal fun saveInitialCameraRecipe(app: Context, original: Uri, json: String): Boolean {
        if (!SpCameraStorage.canBindCameraRecipe(app,original)) return false
        val key = Recipes.keyFor(original) ?: return false
        return Recipes.withOperationGate(key) {
            if(!SpCameraStorage.canBindCameraRecipe(app,original))return@withOperationGate false
            when {
                Recipes.exists(app, key) -> Recipes.peek(app, key) != null
                Recipes.wasCleared(app, key) -> true
                else -> Recipes.saveJson(app, key, json, original.lastPathSegment.orEmpty())
            }
        }
    }

    /** Recover a capture snapshot for a retained original which never reached
     * development (late RAW, interrupted callback, or a JPEG fallback's RAW
     * sibling). Never overwrite a real edit/reset or assume a doubtful RAW
     * crop. A normal published print already has its exact recipe/receipt. */
    internal fun restoreShutterVersion(app: Context, original: Uri): Boolean {
        val request = SpCameraStorage.retainedShutter(app, original) ?: return false
        if(request.shotSettings==null)return false
        val key = Recipes.keyFor(original) ?: return false
        if (Recipes.exists(app, key) || Recipes.wasCleared(app, key)) return true
        val profiles = privateCameraProfiles(app)
        if (request.film !in profiles) return false
        val settings = AppSettings.from(app)
        val file=File(SpCameraStorage.directory(app),checkNotNull(original.lastPathSegment))
        val state=unprintedCameraEdit(app,file,request.recipe(),profiles,settings)
        return saveInitialCameraRecipe(app, original, Presets.toJsonString(state))
    }

    private fun privateCameraProfiles(app:Context):List<String> =
        app.assets.list("spektra/profiles").orEmpty()
            .filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.sorted()

    /** The ordinary private-shot writer and the missing-recipe reopen use
     * exactly the same input. Header-only; never make a second RAW render. */
    private fun unprintedCameraEdit(app:Context,file:File,recipe:SpCameraRecipe,
        profiles:List<String>,settings:AppSettings):ParamsState {
        val raw=file.extension.equals("dng",ignoreCase=true)
        val recovered=if(raw)privateRawFrame(file,recipe.shotSettings?.rawFraming?:CameraRawFraming())else null
        val aspect = recovered?.actualAspect ?: captureAspect(app,SpCameraStorage.uriFor(app,file))
        val state=cameraEdit(app,recipe,profiles,settings,aspect).state
        if(recovered!=null)applyPrivateRawFrame(state,recovered,aspect,recipe.square)
        else applyCameraFilmFormat(state,aspect,recipe.square)
        state.cameraJpegBaseOnly=!raw&&recipe.shotSettings?.outputPreset?.reconstructJpegHdr!=true
        state.inputCctfDecoding=false
        return state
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
        // A spot request is measured from the real decoded shutter before
        // it may become an active recipe anchor. Private undev'd negatives
        // do not pretend a source measurement took place.
        if (method != null) s.autoExposureMethod = if(method=="spot_point")"center_weighted" else method
        s.meteringAnchor=null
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
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val rotation = readExifOrientation(context, uri).rotation.degrees
            val aspect = bounds.outWidth.toFloat() / bounds.outHeight
            if (rotation == 90 || rotation == 270) 1f / aspect else aspect
        } else null
    }.getOrNull()

    /** Dedicated camera mode has no JPEG header. The adapter verified the
     * exact RAW_SENSOR size and wrote its shutter orientation into the DNG.
     * This provides a private-shot initial geometry without decoding a
     * 50 MP frame; a normal develop still uses the actual LibRaw dimensions. */
    private fun dedicatedRawAspect(app: Context, capture: SpCameraCaptureFiles, framing: CameraRawFraming?): Float? {
        val uri = SpCameraStorage.uriFor(app,capture.dng)
        val size = framing?.fullSizes?.singleOrNull()
            ?: return captureAspect(app,uri)
        val turn = readExifOrientation(app,uri).rotation.degrees
        val aspect = size.first.toFloat()/size.second
        return if (turn == 90 || turn == 270) 1f/aspect else aspect
    }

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
    if (state.crop || square) {
        // An explicit square at an already-square source is a full gate.
        // Do not retain the previous non-square frame's dormant extent.
        state.cropCenter = .5f to .5f
        state.cropSize = extent
    }
}

/** Recovery is intentionally conservative. A free/explicit square crop
 * needs the original upright aspect too, not a guessed embedded-preview size.
 * An inactive crop cannot carry the rejected tiny requested crop into a
 * future editor action. No successful or user-edited recipe uses this path. */
internal fun applyPrivateRawFrame(state:ParamsState,recovered:PrivateRawFrame,fallbackAspect:Float?,square:Boolean){
    val aspect=recovered.actualAspect?:fallbackAspect
    applyCameraFilmFormat(state,aspect,square&&recovered.actualAspect!=null,recovered.framing)
    if(!state.crop&&!(square&&recovered.actualAspect!=null)){
        // Same inactive sentinel as the existing Clear crop action.
        state.cropCenter=.5f to .5f
        state.cropSize=.1f to .1f
    }
}

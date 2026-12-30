// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.syncMaximumRawDirectory
import android.app.ActivityManager
import android.content.Context
import android.hardware.camera2.CameraManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.lifecycle.Observer
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.camera.maxraw.MaxRawCapture
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.NativeRawMode
import com.argentroom.app.camera.maxraw.NativeRawReceipt
import com.argentroom.app.camera.maxraw.NativeExposureIntent
import com.argentroom.app.camera.maxraw.nativeExposureAllowsDevelop
import com.argentroom.app.camera.maxraw.NormalRawCamera
import com.argentroom.app.camera.night.NightBurstPlan
import com.argentroom.app.camera.night.NightBurstJournal
import com.argentroom.app.camera.night.NightBurstFusion
import com.argentroom.app.camera.night.NightBurstVault
import com.argentroom.libraw.RawDecoder
import com.argentroom.libraw.RawDecodeCancellation
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.render.JvmMemoryReservation
import com.argentroom.app.render.AppMemoryBudget
import com.argentroom.engine.MemoryBudgetStage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** CameraX and the dedicated Camera2 sessions may never own the
 * device at the same time. All lifecycle authority is process-wide and stays
 * held until the actual Camera2 close/write completion callback. */
internal object MaxRawRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableNotice = MutableStateFlow<Pair<Long, String>?>(null)
    val notice = mutableNotice.asStateFlow()
    // A normal result must never be shown as MAX. UI integration is opt-in.
    private val mutableNormalNotice = MutableStateFlow<Pair<Long, String>?>(null)
    val normalNotice = mutableNormalNotice.asStateFlow()
    private val mutableNormalActive=MutableStateFlow(false)
    val normalActive=mutableNormalActive.asStateFlow()
    private val mutableNightActive=MutableStateFlow(false)
    val nightActive=mutableNightActive.asStateFlow()
    private val mutableNightFusing=MutableStateFlow(false)
    val nightFusing=mutableNightFusing.asStateFlow()
    private val mutableReceipt = MutableStateFlow<NativeRawReceipt?>(null)
    val receipt = mutableReceipt.asStateFlow()
    private var noticeSequence = 0L

    private class Flight {
        val cancelled = AtomicBoolean(false)
        var handle: MaxRawCapture.Handle? = null
        var fusion:RawDecodeCancellation?=null
    }
    private var current: Flight? = null

    // Main-thread only. A cancelled owner remains busy until the adapter
    // confirms hardware and file writer release.
    fun cancel() {
        current?.let {
            it.cancelled.set(true)
            it.handle?.cancel();it.fusion?.cancel()
        }
    }

    /** Experimental entry only. The caller must restore the original logical
     * zoom on rebind. Refusal never issues a hidden second exposure. */
    fun startNormal(
        context: Context, camera: Camera, mode: NativeRawMode.Normal, recipe: SpCameraRecipe,
        appOnly: Boolean, flashOff: Boolean, exposureIntent: NativeExposureIntent?, developing: Int, nightFrames:Int=0,
    ): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 28 || !flashOff || exposureIntent == null || developing != 0) return false
        val lens = mode.lens
        if(nightFrames!=0&&(nightFrames!=3||exposureIntent.index!=0||lens.size.pixels>20_000_000L||
                lens.size.width%2!=0||lens.size.height%2!=0))return false
        val snapshot = recipe.shotSettings ?: return false
        val evidence = snapshot.shutterEvidence ?: return false
        if (!evidence.requestedRaw || evidence.quickJpeg || evidence.confirmedZoom != mode.confirmedZoom ||
            evidence.requestedZoom?.let { kotlin.math.abs(it - mode.confirmedZoom) <= .0001f } != true) return false
        val framing = CameraRawFraming(mode.digitalCrop, listOf(lens.size.width to lens.size.height),
            lens.focalMm, strictFocalMatch = true,expectedOrientation=mode.exif)
        val route = if(nightFrames==0)CapturePlanRoute.NATIVE_RAW else CapturePlanRoute.NIGHT_BURST_RAW
        val frozen = recipe.copy(shotSettings = snapshot.copy(rawFraming = framing,
            shutterEvidence = evidence.copy(plan = route, requestedMaximum = null, previewFocalMm = if(mode.previewTimestamp == null) evidence.previewFocalMm else lens.focalMm, strictRaw = true)))
        return startDedicated(context, camera, lens.cameraId, lens.physicalId, lens.focalMm,
            lens.size, mode.exif, frozen, appOnly, mode, exposureIntent,nightFrames)
    }

    fun start(
        context: Context, camera: Camera, logicalId: String, physicalId: String?,
        focalMm: Float, size: RawSize, exifOrientation: Int, recipe: SpCameraRecipe,
        appOnly: Boolean, exposureIntent: NativeExposureIntent?,
    ) = exposureIntent?.let { startDedicated(context, camera, logicalId, physicalId, focalMm, size, exifOrientation,
        recipe, appOnly, NativeRawMode.Maximum, it) } ?: false

    private fun startDedicated(
        context: Context, camera: Camera, logicalId: String, physicalId: String?,
        focalMm: Float, size: RawSize, exifOrientation: Int, recipe: SpCameraRecipe,
        appOnly: Boolean, mode: NativeRawMode, exposureIntent: NativeExposureIntent,nightFrames:Int=0,
    ): Boolean {
        val notices = if (mode is NativeRawMode.Normal) mutableNormalNotice else mutableNotice
        if (current != null || !size.valid || focalMm <= 0f || !focalMm.isFinite()) return false
        val snapshot = recipe.shotSettings ?: return false
        if (exposureIntent.index != 0 && snapshot.shutterEvidence?.requestedSensorExposure?.equivalent(exposureIntent) != true)
            return false
        val app = context.applicationContext
        // Refuse non-representable controls BEFORE releasing CameraX. This
        // leaves the original ordinary-camera route available without an
        // extra shutter or a spurious close/open.
        if (exposureIntent.index != 0) {
            val manager = app.getSystemService(CameraManager::class.java) ?: return false
            if (MaxRawCapture.exposurePlan(manager,logicalId,physicalId,mode,exposureIntent) == null) return false
        }
        // Freeze once for BOTH the private admission and successful queue.
        val frozen = recipe.copy(shotSettings = snapshot.forShutter(kotlin.random.Random.nextInt(1,1_000_000)),
            checkRawMeter = false)
        val owner = Flight()
        val reviewToken=CameraReviewAttempts.arm()
        current = owner
        mutableReceipt.value = null
        mutableNormalActive.value = mode is NativeRawMode.Normal
        mutableNightActive.value=nightFrames>0;mutableNightFusing.value=false
        mutableBusy.value = true // Compose disposes its CameraX use cases.
        scope.launch {
            var reservation: JvmMemoryReservation? = null
            var target: SpCameraCaptureFiles? = null
            var submitted = false
            var journal:NightBurstJournal?=null
            try {
                // This is an actual CameraX camera-state observation, NOT the
                // return from unbind. Keeping ownership while waiting also
                // blocks another resumed camera screen from reopening first.
                val warning = launch {
                    delay(5_000)
                    notices.value = ++noticeSequence to "waiting_close"
                }
                val closed = try {
                    withTimeoutOrNull(8_000) { waitForClosed(camera); true } == true
                } finally { warning.cancel() }
                // No independent camera has been opened yet: ordinary
                // CameraX may safely manage its own closing/rebinding state.
                if (!closed) {
                    notices.value = ++noticeSequence to "close_timeout"
                    return@launch
                }
                if (owner.cancelled.get()) return@launch
                val manager = app.getSystemService(CameraManager::class.java) ?: error("no_camera_manager")
                val reserveBytes = when (mode) {
                    is NativeRawMode.Normal -> {
                        val candidates = withContext(ProcessDispatchers.io) {
                            NormalRawCamera.probe(manager, logicalId, physicalId)
                        }
                        if (mode.lens !in candidates) {
                            notices.value = ++noticeSequence to "normal_lens_unverified"
                            return@launch
                        }
                        size.reserveBytes
                    }
                    NativeRawMode.Maximum -> {
                        val catalog = MaxRawCapture.probeForLens(manager,logicalId,physicalId)
                        if (size !in catalog.choices) {
                            notices.value = ++noticeSequence to (catalog.reason ?: "max_mode_unavailable")
                            return@launch
                        }
                        catalog.reserveBytes(size)
                    }
                }
                val capture = withContext(ProcessDispatchers.io) {
                    val memory = app.getSystemService(ActivityManager::class.java) ?: error("memory_unknown")
                    val info = ActivityManager.MemoryInfo().also(memory::getMemoryInfo)
                    // The raw buffers are admitted in the same process budget;
                    // keep a separate system margin for HAL allocations and the
                    // eventual developer, rather than relying on free disk alone.
                    if (info.lowMemory || info.availMem - info.threshold - 512L*1024*1024 < reserveBytes)
                        error("memory")
                    AppMemoryBudget.configure(app)
                    reservation = JvmMemoryReservation.acquire(reserveBytes, MemoryBudgetStage.DECODE)
                    SpCameraStorage.newCapture(app).also {
                        if (it.dng.parentFile?.usableSpace?.let { free -> free >= size.diskBytes } != true)
                            error("storage")
                        it.recordShutter(SpCameraDevelop.shutterRequest(frozen, useDng = true, appOnly = appOnly,
                            dedicatedRawOnly = true), ::syncMaximumRawDirectory)
                        if(nightFrames>0){
                            val plan=NightBurstPlan(nightFrames,size.width,size.height,physicalId,focalMm,exifOrientation,logicalId)
                            if(it.dng.parentFile!!.usableSpace<plan.diskBytes)error("storage")
                            journal=NightBurstVault.production.create(app,plan,it)
                        }
                    }
                }
                target = capture
                CameraReviewAttempts.bind(reviewToken,capture.dng.name)
                if (owner.cancelled.get()) return@launch
                val claimedPublisher=if(nightFrames==0)withContext(ProcessDispatchers.io){
                    checkNotNull(capture.claimedWriter())
                }else null
                val result = suspendCancellableCoroutine<MaxRawCapture.Outcome?> { continuation ->
                    owner.handle = MaxRawCapture.start(manager, MaxRawCapture.Request(
                        cameraId = logicalId, size = size, destination = journal?.frame(0) ?: capture.dng.absoluteFile,
                        exifOrientation = exifOrientation, reservedBytes = reservation?.bytes ?: 0,
                        confirmedZoom = 1f, expectedFocalMm = focalMm, expectedActiveId = physicalId, mode = mode,
                        exposureIntent = exposureIntent,night=journal,publishOwned=claimedPublisher,
                    ), onStalled = { reason ->
                        notices.value = ++noticeSequence to reason
                    }, onFinished = { outcome ->
                        if (continuation.isActive) continuation.resume(outcome)
                    })
                    if (owner.handle == null) continuation.resume(null)
                    else if (owner.cancelled.get()) owner.handle?.cancel()
                }
                // The adapter callback is the mandatory close/write fence.
                // Release capturing memory BEFORE a queued full RAW develop.
                reservation?.close(); reservation = null
                if(nightFrames>0){
                    val group=checkNotNull(journal)
                    if(result?.nightComplete!=true||owner.cancelled.get()){
                        val retained = withContext(ProcessDispatchers.io) {
                            (0 until nightFrames).count { group.frame(it).isFile }
                        }
                        Diag.w("night stopped saved=$retained reason=${result?.reason}")
                        notices.value=++noticeSequence to if(retained>0)"night_originals_retained" else "night_no_frame"
                        return@launch
                    }
                    // The actual camera and its writer are closed; the
                    // processor has a separate cancellation/budget owner.
                    // Never publish a reference frame or JPEG if fusion fails.
                    mutableNightFusing.value=true
                    val token=RawDecoder.newCancellation()
                    owner.fusion=token
                    try{
                        val fusionStart=android.os.SystemClock.elapsedRealtime()
                        val merged=withContext(ProcessDispatchers.io){
                            NightBurstFusion.fuse(app,group,reference=nightFrames/2,cancellation=token)
                        }
                        if(owner.cancelled.get())return@launch
                        withContext(ProcessDispatchers.io){
                            val receipt=merged.receipt
                            Diag.i("night fusion filter=shadow_v1 frames=$nightFrames support=${receipt.supportedCells} "+
                                "cells=${receipt.totalCells} shifts=${receipt.shiftCells} elapsedMs=${android.os.SystemClock.elapsedRealtime()-fusionStart}")
                            NightBurstVault.production.stageVerifiedDerivative(capture,group,merged){owner.cancelled.get()||token.isCancellationRequested}
                        }
                        if(owner.cancelled.get())return@launch
                        // A multi-frame DNG has its own group receipt; no
                        // single HAL frame is fabricated as its sensor result.
                        submitted=withContext(ProcessDispatchers.io){
                            SpCameraDevelop.submit(app,capture,frozen,useDng=true,appOnly=appOnly,dedicatedRawOnly=true)!=null
                        }
                        notices.value=++noticeSequence to if(submitted)"night_saved" else "night_originals_retained"
                    }catch(failure:Throwable){
                        Diag.w("night RAW fusion stopped: ${failure.javaClass.simpleName}")
                        notices.value=++noticeSequence to "night_originals_retained"
                    }finally{owner.fusion=null;token.close()}
                    return@launch
                }
                if (result?.saved != null && result.saved == capture.dng.absoluteFile && capture.dng.length() > 0L) {
                    mutableReceipt.value = result.receipt
                    val verifiedFacts=result.receipt?.let(CameraNativeEvidence::from)
                    val captured=frozen.copy(shotSettings=frozen.shotSettings?.copy(nativeCapture=verifiedFacts))
                    if (!nativeExposureAllowsDevelop(exposureIntent,result.receipt?.sensorExposure,result.reason)) {
                        // Only a private shutter admission exists at this point;
                        // do not enqueue a public develop, even after a crash.
                        withContext(ProcessDispatchers.io) { val kept=capture.retainDngOnly();CameraReviewAttempts.retain(reviewToken,SpCameraStorage.uriFor(app,kept)) }
                        notices.value = ++noticeSequence to "exposure_unconfirmed_retained"
                        return@launch
                    }
                    if (mode is NativeRawMode.Normal && owner.cancelled.get()) {
                        // The writer won the race. Keep the exact source privately.
                        withContext(ProcessDispatchers.io) { val kept=capture.retainDngOnly();CameraReviewAttempts.retain(reviewToken,SpCameraStorage.uriFor(app,kept)) }
                        notices.value = ++noticeSequence to "retained"
                        return@launch
                    }
                    submitted = withContext(ProcessDispatchers.io) {
                        SpCameraDevelop.submit(app, capture, captured, useDng = true, appOnly = appOnly,
                            dedicatedRawOnly = true) != null
                    }
                    notices.value = ++noticeSequence to if (submitted) "saved" else "retained"
                } else {
                    // An adapter error can follow a completed private write.
                    // Recover only using its sealed receipt; don't publish a
                    // partially staged capture or rely on the callback process.
                    if (capture.hasMaximumRawStaging()) {
                        withContext(ProcessDispatchers.io) {
                            if (capture.recoverMaximumRaw(::syncMaximumRawDirectory) && capture.dng.isFile) {
                                val kept=capture.retainDngOnly();CameraReviewAttempts.retain(reviewToken,SpCameraStorage.uriFor(app,kept))
                            }
                        }
                    }
                    notices.value = ++noticeSequence to (result?.reason ?: "not_started")
                }
            } catch (failure: Throwable) {
                Diag.w("dedicated RAW capture stopped: ${failure.javaClass.simpleName}")
                val reason = failure.message?.takeIf { it in setOf("memory","memory_unknown","storage","no_camera_manager") }
                notices.value = ++noticeSequence to (reason ?: if(nightFrames>0)"night_originals_retained" else "stopped")
            } finally {
                runCatching { reservation?.close() }
                // The target may already have a committed DNG even if the
                // photo journal failed. Do not discard it or any .part file.
                try {
                    if (!submitted) target?.let { capture ->
                        withContext(ProcessDispatchers.io) {
                            runCatching {
                                val verified = !capture.hasMaximumRawStaging() || capture.recoverMaximumRaw(::syncMaximumRawDirectory)
                                if (verified && capture.dng.isFile && capture.dng.length() > 0L) {
                                    val kept=capture.retainDngOnly();CameraReviewAttempts.retain(reviewToken,SpCameraStorage.uriFor(app,kept))
                                } else if(verified && capture.original(true).isFile&&capture.original(true).length()>0)
                                    CameraReviewAttempts.retain(reviewToken,SpCameraStorage.uriFor(app,capture.original(true)))
                            }
                        }
                    }
                    if (!submitted) target?.let { withContext(ProcessDispatchers.io) { it.discardUncapturedShutter() } }
                } finally {
                    if (current === owner) {
                        current = null
                        mutableNormalActive.value=false;mutableNightActive.value=false;mutableNightFusing.value=false
                        mutableBusy.value = false
                    }
                }
            }
        }
        return true
    }

    private suspend fun waitForClosed(camera: Camera) = suspendCancellableCoroutine<Unit> { continuation ->
        val states = camera.cameraInfo.cameraState
        lateinit var observer: Observer<CameraState>
        observer = Observer { state ->
            if (state?.type == CameraState.Type.CLOSED && continuation.isActive) {
                states.removeObserver(observer)
                continuation.resume(Unit)
            }
        }
        states.observeForever(observer)
        continuation.invokeOnCancellation {
            android.os.Handler(android.os.Looper.getMainLooper()).post { states.removeObserver(observer) }
        }
    }
}

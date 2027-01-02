// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.app.ActivityManager
import com.argentroom.app.render.AppMemoryBudget
import com.argentroom.app.render.JvmMemoryReservation
import com.argentroom.engine.MemoryBudgetStage
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import androidx.camera.core.ExperimentalGetImage
import com.argentroom.app.camera.freshraw.FreshCameraXRawProof
import com.argentroom.app.camera.freshraw.FreshPairIntake
import com.argentroom.app.camera.freshraw.FreshPairRecovery
import com.argentroom.app.camera.maxraw.syncMaximumRawDirectory
import androidx.annotation.MainThread
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.camera.SpCameraCaptureResult.Input
import com.argentroom.app.camera.SpCameraCaptureResult.SavedImage
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.editor.ExifOrientation
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.library.OpenPlaceholder
import com.argentroom.app.library.placeholderTransform
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun cameraXCaptureFailure(error:Int):CameraCaptureFailure?=when(error){
    ImageCapture.ERROR_CAMERA_CLOSED,ImageCapture.ERROR_INVALID_CAMERA->CameraCaptureFailure.SESSION
    ImageCapture.ERROR_CAPTURE_FAILED->CameraCaptureFailure.REJECTED
    ImageCapture.ERROR_FILE_IO->CameraCaptureFailure.WRITE
    else->null
}

/**
 * A bounded file intake, independent of the composition and of the slower
 * developing worker. CameraX binds/captures on Main. JPEG/RAW callbacks, the
 * deadline and the one durable queue marker share a serial IO dispatcher.
 * A save that already started must survive leaving the viewfinder. No view,
 * activity, permission launcher or compose callback lives in a file callback.
 */
internal object SpCameraIntake {
    private val lane = ProcessDispatchers.io.limitedParallelism(1)
    private val worker = CoroutineScope(SupervisorJob() + lane)
    private val deadlines=CoroutineScope(SupervisorJob()+Dispatchers.Default)
    internal data class FreshRequest(val proof:FreshCameraXRawProof,val session:CameraCaptureSession,val afterFrame:Long,val reserveBytes:Long)
    private val mutable = MutableStateFlow(SpDriveState())
    val state = mutable.asStateFlow()

    @MainThread
    fun take(
        context: Context,
        capture: ImageCapture,
        recipe: SpCameraRecipe,
        front: Boolean,
        useRawDevelop: Boolean,
        appOnly: Boolean,
        shutterRotation: Int = capture.targetRotation,
        freshRequest:FreshRequest?=null,
        finderTrace:String?=null,
        stillActive: () -> Boolean,
    ): Boolean {
        val app = context.applicationContext
        if(freshRequest!=null&&(android.os.Build.VERSION.SDK_INT<26||front||!useRawDevelop||
                capture.outputFormat!=ImageCapture.OUTPUT_FORMAT_RAW_JPEG||
                recipe.shotSettings?.shutterEvidence?.let{it.strictRaw&&it.requestedRaw&&!it.quickJpeg&&it.plan==CapturePlanRoute.FRESH_CAMERA_X}!=true))
            return false
        // The roll can advance before the next UI frame after a fast handoff.
        if (SpCameraDevelop.shots.value.count { it.phase.inProgress } >= CAMERA_QUEUE_LIMIT) return false
        val settings = recipe.shotSettings ?: AppSettings.from(app).cameraShotSettings().withOutputPreset(null)
        val previous = mutable.value
        val request = previous.issue() ?: return false
        if (!mutable.compareAndSet(previous, request)) return false
        val reviewToken=CameraReviewAttempts.arm()
        val trace=newCaptureTrace()
        val shutterRecipe = recipe.copy(shotSettings =
            settings.forShutter(kotlin.random.Random.nextInt(1, 1000000)).copy(
                shutterEvidence=settings.shutterEvidence?.copy(trace=trace)))
        val time = System.currentTimeMillis()
        val raw = capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG
        val token = request.serial
        if(finderTrace!=null)runCatching {
            val receipt=settings.shutterEvidence
            Diag.i("camera shot=$token trace=$trace request $finderTrace plan=${receipt?.plan?.wire} targetZoom=${receipt?.requestedZoom} confirmedZoom=${receipt?.confirmedZoom} " +
                "bound=${if(raw)"RAW_JPEG" else "JPEG"} developRaw=$useRawDevelop")
        }
        worker.launch {
            var reservation:JvmMemoryReservation?=null
            try {
                if(freshRequest!=null){
                    val am=checkNotNull(app.getSystemService(ActivityManager::class.java))
                    val info=ActivityManager.MemoryInfo().also(am::getMemoryInfo)
                    check(!info.lowMemory&&info.availMem-info.threshold-512L*1024*1024>=freshRequest.reserveBytes){"fresh RAW memory"}
                    AppMemoryBudget.configure(app)
                    reservation=JvmMemoryReservation.acquire(freshRequest.reserveBytes,MemoryBudgetStage.DECODE)
                }
                val files = SpCameraStorage.newCapture(app, time)
                CameraReviewAttempts.bind(reviewToken,files.dng.name)
                if(freshRequest!=null)check(files.dng.parentFile?.usableSpace?.let{it>=freshRequest.reserveBytes+64L*1024*1024}==true){"fresh RAW storage"}
                // A private shutter snapshot is not permission to publish. The
                // public queue is still created only after completed callbacks.
                val admission=SpCameraDevelop.shutterRequest(shutterRecipe, raw && useRawDevelop, appOnly)
                if (freshRequest != null) files.recordShutter(admission, ::syncMaximumRawDirectory)
                else runCatching { files.recordOrdinaryShutter(admission) }.onFailure {
                    // CameraX can still expose/write the claimed private paths.
                    // Missing optional recovery receipt is not a RAW capability
                    // failure; no incomplete source is granted publication.
                    Diag.w("ordinary shutter receipt unavailable: ${it.javaClass.simpleName} trace=$trace plan=${settings.shutterEvidence?.plan?.wire}")
                }
                val intake=freshRequest?.let{checkNotNull(FreshPairRecovery.forAdmittedCapture(files))}
                val handler = Save(app, token, files, shutterRecipe, raw, useRawDevelop, appOnly,reservation,intake)
                withContext(Dispatchers.Main.immediate) {
                    // Preparation may have overlapped a permission/lifecycle change.
                    if (!stillActive()) {
                        mutable.update { it.finish(token, null,CameraCaptureFailure.SESSION) }
                        reservation?.close()
                        worker.launch { files.discardUncapturedShutter() }
                        return@withContext
                    }
                    // Apply the actual admitted shutter orientation synchronously
                    // before CameraX snapshots it for both RAW and JPEG.
                    capture.targetRotation = shutterRotation
                    if(freshRequest==null)handler.start(capture, front)
                    else handler.startFresh(capture,freshRequest)
                }
            } catch (failure: Throwable) {
                runCatching{reservation?.close()}
                Diag.w("camera request failed: ${failure.javaClass.simpleName}")
                mutable.update { it.finish(token, null,CameraCaptureFailure.PREPARE) }
            }
        }
        return true
    }

    private class Save(
        private val app: Context,
        private val token: Long,
        private val target: SpCameraCaptureFiles,
        private var recipe: SpCameraRecipe,
        private val raw: Boolean,
        private val useRawDevelop: Boolean,
        private val privateShot: Boolean,
        private val reservation:JvmMemoryReservation?=null,
        private val freshIntake:FreshPairIntake?=null,
    ) : ImageCapture.OnImageSavedCallback {
        private val pair = SpCameraCaptureResult(expectsDng = raw, useDng = raw && useRawDevelop,
            requireRaw = recipe.shotSettings.requiresRawOriginal())
        private var timeout: Job? = null
        // Callback-lane only. A companion may still succeed, in which case
        // the observed partial error is not the result of the whole shutter.
        private var observedFailure:CameraCaptureFailure?=null

        @MainThread
        fun start(capture: ImageCapture, front: Boolean) {
            val metadata = ImageCapture.Metadata().apply { isReversedHorizontal = front }
            fun options(file: File) = ImageCapture.OutputFileOptions.Builder(file).setMetadata(metadata).build()
            val jpeg = options(target.jpeg)
            val dng = if (raw) options(target.dng) else null
            timeout = worker.launch {
                delay(CAPTURE_CALLBACK_TIMEOUT_MS)
                finish(pair.timeout(), observedFailure?:CameraCaptureFailure.TIMEOUT)
            }
            try {
                val executor = lane.asExecutor()
                if (dng == null) capture.takePicture(jpeg, executor, this)
                else capture.takePicture(dng, jpeg, executor, this)
            } catch (failure: Throwable) {
                Diag.w("camera start failed: ${failure.javaClass.simpleName}")
                worker.launch { finish(pair.timeout(),CameraCaptureFailure.REJECTED) }
            }
        }

        @androidx.annotation.OptIn(markerClass=[ExperimentalGetImage::class])
        @MainThread
        fun startFresh(capture:ImageCapture,request:FreshRequest){
            val intake=freshIntake
            val shutter=if(intake!=null)request.proof.arm(request.session,afterFrame=request.afterFrame)else null
            if(intake==null||shutter==null){
                worker.launch{target.discardUncapturedShutter();finish(Input.FAILED,CameraCaptureFailure.PREPARE)}
                return
            }
            val stopped=java.util.concurrent.atomic.AtomicBoolean(false)
            fun process(event:FreshPairIntake.Event){
                when(event){
                    is FreshPairIntake.Event.Terminal->{
                        // Actual same-frame metadata, never active-preview or
                        // selected physical optics mislabeled as the RAW sensor.
                        event.rawFacts?.let{facts->
                            val focal=facts.focalMm
                            if(focal!=null){
                                val native=runCatching{CameraNativeEvidence(CaptureExtent(facts.width,facts.height),
                                    facts.logicalCameraId,facts.calibrationPhysicalId,facts.sensorTimestamp,focal,
                                    facts.pixelMode,false,facts.exifOrientation,facts.actualSensorExposure)}.getOrNull()
                                if(native!=null)recipe=recipe.copy(shotSettings=recipe.shotSettings?.copy(nativeCapture=native))
                            }
                        }
                        finish(event.input)
                    }
                    is FreshPairIntake.Event.LateOriginal->if(event.source.isFile&&event.source.length()>0L)
                        SpCameraDevelop.retainLateOriginal(app,target,recipe,event.kind==SavedImage.DNG)
                }
            }
            timeout=deadlines.launch{
                delay(CAPTURE_CALLBACK_TIMEOUT_MS)
                stopped.set(true);request.proof.cancel(shutter)
                worker.launch{observedFailure=observedFailure?:CameraCaptureFailure.TIMEOUT;intake.timeout()?.let(::process)}
            }
            val accepted=runCatching{intake.start(request.proof,capture,shutter,lane.asExecutor(),
                cancelled=stopped::get,event={event->worker.launch{process(event)}},started=::onCaptureStarted,
                progress=::onCaptureProcessProgressed,observe={ facts->
                    Diag.i("camera shot=$token trace=${recipe.shotSettings?.shutterEvidence?.trace} fresh $facts")
                })}.getOrDefault(false)
            if(!accepted){
                stopped.set(true);request.proof.cancel(shutter)
                worker.launch{observedFailure=observedFailure?:CameraCaptureFailure.PREPARE;intake.timeout()?.let(::process)}
            }
        }

        override fun onCaptureStarted() {
            mutable.update { it.started(token) }
        }

        override fun onCaptureProcessProgressed(progress: Int) {
            mutable.update { it.processed(token, progress) }
        }

        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
            val (format, file) = when (outputFileResults.imageFormat) {
                ImageFormat.JPEG -> SavedImage.JPEG to target.jpeg
                ImageFormat.RAW_SENSOR -> SavedImage.DNG to target.dng
                else -> return
            }
            if(format==SavedImage.DNG)Diag.i("camera shot=$token trace=${recipe.shotSettings?.shutterEvidence?.trace} savedDngBytes=${file.length()} stillPhysical=${if(freshIntake==null)"unknown(CameraX-file)" else "see-paired-sensor-receipt"}")
            if (format == SavedImage.JPEG && file.length() > 0L) {
                logSavedJpegBounds(file, raw)
            }
            val prior = pair.input
            if (prior != null) {
                when {
                    (prior == Input.FAILED || (prior == Input.RETAIN_RAW_ONLY && format == SavedImage.JPEG) ||
                        (prior == Input.RETAIN_JPEG_ONLY && format == SavedImage.DNG)) && file.length() > 0L -> {
                        // A valid original arrived after timeout/failure: salvage privately
                        // instead of deleting the user's only surviving file, never double-publishing.
                        SpCameraDevelop.retainLateOriginal(app, target, recipe, format == SavedImage.DNG)
                    }
                    prior == Input.JPEG && format == SavedImage.DNG -> {
                        if (raw) {
                            // The JPEG already owns the single develop job. Keep a late
                            // native original without adding a duplicate shot to the roll.
                            runCatching { target.retainCompleted(true) }
                                .onFailure { Diag.w("camera late RAW still staged") }
                        }
                    }
                    prior == Input.FAILED -> file.delete()
                }
                return
            }
            if(file.length()<=0L)observedFailure=CameraCaptureFailure.WRITE
            finish(if (file.length() > 0L) pair.saved(format) else pair.error())
        }

        override fun onError(exception: ImageCaptureException) {
            Diag.w("camera shot=$token trace=${recipe.shotSettings?.shutterEvidence?.trace} capture error ${exception.imageCaptureError}: ${exception.javaClass.simpleName}")
            if(pair.input==null)observedFailure=cameraXCaptureFailure(exception.imageCaptureError)?:observedFailure
            // A rejected request has no independent second format to wait for.
            // A per-file I/O failure can still have a successful companion.
            finish(when (exception.imageCaptureError) {
                ImageCapture.ERROR_INVALID_CAMERA, ImageCapture.ERROR_CAMERA_CLOSED -> pair.timeout()
                else -> pair.error()
            })
        }

        private fun finish(input: Input?,failure:CameraCaptureFailure?=observedFailure) {
            if (input == null) return
            timeout?.cancel()
            // Same-lane writers and their ImageProxy lifetime complete before
            // a terminal event. Do not hold capture buffers against develop.
            runCatching{reservation?.close()}
            var id: Long? = null
            var terminalFailure=failure
            try {
                when (input) {
                    Input.FAILED -> {
                        // CameraX may already have written bytes before its callback.
                        // A late callback or next-process recovery owns those files.
                        return
                    }
                    Input.RETAIN_RAW_ONLY -> {
                        mutable.update { it.filing(token) }
                        if (SpCameraDevelop.retainRawOnly(app, target, recipe) != null) {
                            mutable.update { it.retained(token) }
                        }
                        return
                    }
                    Input.RETAIN_JPEG_ONLY -> {
                        mutable.update { it.filing(token) }
                        if (SpCameraDevelop.retainJpegOnly(app,target,recipe)!=null)
                            mutable.update { it.retained(token,rawUnavailable=true) }
                        return
                    }
                    Input.JPEG -> {
                        mutable.update { it.filing(token) }
                        // Never discard an actual sensor original merely because the
                        // companion JPEG was chosen for this print.
                        if (pair.awaitingDng) target.deferDng()
                        else if (target.dng.length() > 0L) target.retainCompleted(true)
                        id = SpCameraDevelop.submit(app, target, recipe, useDng = false, appOnly = privateShot)
                    }
                    Input.RAW -> {
                        mutable.update { it.filing(token) }
                        id = SpCameraDevelop.submit(app, target, recipe, useDng = true, appOnly = privateShot)
                    }
                }
                // A failed recipe journal with a retained original is
                // reported by the roll. Don't overwrite it with "not taken".
                if (id == null) {
                    val keptRaw=target.original(true).let{it.isFile&&it.length()>0L}
                    mutable.update { it.retained(token,rawUnavailable=recipe.shotSettings.requiresRawOriginal()&&!keptRaw) }
                }
            } catch (failure: Throwable) {
                terminalFailure=CameraCaptureFailure.FILING
                Diag.w("camera queue failed: ${failure.javaClass.simpleName}")
            } finally {
                Diag.i("camera shot=$token trace=${recipe.shotSettings?.shutterEvidence?.trace} intake=$input failure=$terminalFailure")
                val missingRequestedPair=input==Input.JPEG&&raw&&useRawDevelop&&
                    recipe.shotSettings?.shutterEvidence?.requestedRaw==true
                mutable.update { it.finish(token,id,terminalFailure,rawUnavailable=missingRequestedPair) }
            }
        }

        private fun logSavedJpegBounds(file: File, dualRawSession: Boolean) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, opts)
                val orient = runCatching {
                    ExifInterface(file).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                Diag.i(
                    "camera shot=$token saved jpeg ${opts.outWidth}x${opts.outHeight} bytes=${file.length()} " +
                        "orient=$orient dualRaw=$dualRawSession",
                )
            }
        }
    }
}

/** Use the actual captured JPEG sidecar, including mirrored quarter-turns.
 * An absent thumbnail must never prevent developing or retaining an original. */
internal fun cameraContactFrame(input: FileInputStream, edge: Int = 384): Bitmap? = runCatching {
    // FileInputStream refers to one inode even after a JPEG has been moved
    // or its companion DNG retained. Rewind, don't reopen a stale pathname.
    input.channel.position(0)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(input, null, bounds)
    val sample = cameraThumbSample(bounds.outWidth, bounds.outHeight, edge) ?: return null
    input.channel.position(0)
    val tag = runCatching {
        ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val transform = placeholderTransform(ExifOrientation.fromExif(tag), SourceRotation.NONE)
    input.channel.position(0)
    val source = BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
        inSampleSize = sample
    }) ?: return null
    OpenPlaceholder.applyTransform(source, transform, edge).also { it.prepareToDraw() }
}.getOrNull()

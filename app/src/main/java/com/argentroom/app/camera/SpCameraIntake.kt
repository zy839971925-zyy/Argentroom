// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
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
        stillActive: () -> Boolean,
    ): Boolean {
        val app = context.applicationContext
        // The roll can advance before the next UI frame after a fast handoff.
        if (SpCameraDevelop.shots.value.count { it.phase.inProgress } >= CAMERA_QUEUE_LIMIT) return false
        val settings = recipe.shotSettings ?: AppSettings.from(app).cameraShotSettings()
        val previous = mutable.value
        val request = previous.issue() ?: return false
        if (!mutable.compareAndSet(previous, request)) return false
        val shutterRecipe = recipe.copy(shotSettings =
            settings.forShutter(kotlin.random.Random.nextInt(1, 1000000)))
        val time = System.currentTimeMillis()
        val raw = capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG
        val token = request.serial
        worker.launch {
            try {
                val files = SpCameraStorage.newCapture(app, time)
                val handler = Save(app, token, files, shutterRecipe, raw, useRawDevelop, appOnly)
                withContext(Dispatchers.Main.immediate) {
                    // Preparation may have overlapped a permission/lifecycle change.
                    if (!stillActive()) {
                        mutable.update { it.finish(token, null) }
                        return@withContext
                    }
                    handler.start(capture, front)
                }
            } catch (failure: Throwable) {
                Diag.w("camera request failed: ${failure.javaClass.simpleName}")
                mutable.update { it.finish(token, null) }
            }
        }
        return true
    }

    private class Save(
        private val app: Context,
        private val token: Long,
        private val target: SpCameraCaptureFiles,
        private val recipe: SpCameraRecipe,
        private val raw: Boolean,
        private val useRawDevelop: Boolean,
        private val privateShot: Boolean,
    ) : ImageCapture.OnImageSavedCallback {
        private val pair = SpCameraCaptureResult(expectsDng = raw, useDng = raw && useRawDevelop)
        private var timeout: Job? = null

        @MainThread
        fun start(capture: ImageCapture, front: Boolean) {
            val metadata = ImageCapture.Metadata().apply { isReversedHorizontal = front }
            fun options(file: File) = ImageCapture.OutputFileOptions.Builder(file).setMetadata(metadata).build()
            val jpeg = options(target.jpeg)
            val dng = if (raw) options(target.dng) else null
            timeout = worker.launch {
                delay(CAPTURE_CALLBACK_TIMEOUT_MS)
                finish(pair.timeout())
            }
            try {
                val executor = lane.asExecutor()
                if (dng == null) capture.takePicture(jpeg, executor, this)
                else capture.takePicture(dng, jpeg, executor, this)
            } catch (failure: Throwable) {
                Diag.w("camera start failed: ${failure.javaClass.simpleName}")
                worker.launch { finish(pair.timeout()) }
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
            if (format == SavedImage.JPEG && file.length() > 0L) {
                logSavedJpegBounds(file, raw)
            }
            val prior = pair.input
            if (prior != null) {
                when {
                    (prior == Input.FAILED || (prior == Input.RETAIN_RAW_ONLY && format == SavedImage.JPEG)) && file.length() > 0L -> {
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
            finish(if (file.length() > 0L) pair.saved(format) else pair.error())
        }

        override fun onError(exception: ImageCaptureException) {
            Diag.w("camera capture error ${exception.imageCaptureError}: ${exception.javaClass.simpleName}")
            finish(pair.error())
        }

        private fun finish(input: Input?) {
            if (input == null) return
            timeout?.cancel()
            var id: Long? = null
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
                if (id == null) mutable.update { it.retained(token) }
            } catch (failure: Throwable) {
                Diag.w("camera queue failed: ${failure.javaClass.simpleName}")
            } finally {
                mutable.update { it.finish(token, id) }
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
                    "camera saved jpeg ${opts.outWidth}x${opts.outHeight} bytes=${file.length()} " +
                        "orient=$orient dualRaw=$dualRawSession",
                )
            }
        }
    }
}

/** Use the actual captured JPEG sidecar, including mirrored quarter-turns.
 * An absent thumbnail must never prevent developing or retaining an original. */
internal fun cameraContactFrame(input: FileInputStream): Bitmap? = runCatching {
    // FileInputStream refers to one inode even after a JPEG has been moved
    // or its companion DNG retained. Rewind, don't reopen a stale pathname.
    input.channel.position(0)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(input, null, bounds)
    val edge = 384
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

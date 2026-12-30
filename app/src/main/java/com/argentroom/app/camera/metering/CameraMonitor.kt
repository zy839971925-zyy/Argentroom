// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as DrawSize
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.ExportRuntimeState
import com.argentroom.app.export.ExportWorkRuntime
import com.argentroom.app.render.EngineHolder
import com.argentroom.app.render.bitmapToLinearProPhoto
import com.argentroom.app.render.simResultToBitmapGraded
import com.argentroom.app.render.runCancellableNative
import com.argentroom.app.render.withOwnedContext
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.SimResult
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asExecutor

/** Optional low-resolution stream. Never hold an ImageProxy across rendering
 * or ask PreviewView to read a full-screen bitmap back onto the UI thread. */
internal fun meterStream(front: Boolean, delivery: MeterSampleHandoff<MeterSample>,physicalId:String?=null, sizes:List<Size> = emptyList()): ImageAnalysis {
    val useCase = ImageAnalysis.Builder()
        .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
            ResolutionStrategy(Size(320, 240), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).apply {
            if(physicalId!=null && sizes.isNotEmpty()){
                val allowed=sizes.toSet()
                setResolutionFilter{ offered,_ -> opticStreamSizes(offered,allowed) }
            }
        }.build())
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .apply{pinPhysicalOutput(this,physicalId)}
        .build()
    var next = 0L
    var warned = false
    useCase.setAnalyzer(ProcessDispatchers.default.asExecutor()) { image ->
        try {
            val now = SystemClock.elapsedRealtime()
            val ticket = if (now >= next && !SpCameraIntake.state.value.busy) delivery.beginSample() else null
            if (ticket != null) {
                next = now + 250L
                val p = image.planes.first()
                val crop = image.cropRect
                delivery.offer(ticket, sampleCameraRgba(p.buffer, p.rowStride, p.pixelStride, crop.left, crop.top,
                    crop.width(), crop.height(), image.imageInfo.rotationDegrees, front))
            }
        } catch (e: Exception) {
            if (!warned) Diag.w("camera meter unavailable: ${e.javaClass.simpleName}")
            warned = true
        } finally {
            image.close()
        }
    }
    return useCase
}

private fun meterBitmap(frame: MeterSample, mark: Boolean) =
    Bitmap.createBitmap(frame.display(mark), frame.width, frame.height, Bitmap.Config.ARGB_8888)

/** A bitmap is still private until the main-thread handoff succeeds. Recycle
 * only an unpublished result; a published bitmap remains owned by Compose. */
private class MeterBitmapDelivery(private val bitmap: Bitmap?, private val renderId: Long = 0L) {
    private val finished = AtomicBoolean(false)
    fun discard() {
        if (finished.compareAndSet(false, true)) {
            bitmap?.recycle()
            SimResult.reportOutcome(renderId, AppRenderOutcome.SUPERSEDED)
        }
    }
    fun publish(): ImageBitmap? {
        check(finished.compareAndSet(false, true))
        return try {
            bitmap?.asImageBitmap().also {
                SimResult.reportOutcome(renderId, AppRenderOutcome.CONSUMED)
            }
        } catch (failure: Throwable) {
            bitmap?.recycle()
            SimResult.reportOutcome(renderId, AppRenderOutcome.FAILED)
            throw failure
        }
    }
}

private fun privateDelivery(bitmap: Bitmap, renderId: Long = 0L): MeterBitmapDelivery =
    try { MeterBitmapDelivery(bitmap, renderId) } catch (failure: Throwable) {
        bitmap.recycle()
        throw failure
    }

private suspend fun proof(context: Context, frame: MeterSample, recipe: SpCameraRecipe): MeterBitmapDelivery {
    if (ExportWorkRuntime.state.value is ExportRuntimeState.Running) return MeterBitmapDelivery(null)
    val engine = EngineHolder.get(context)
    val settings = AppSettings.from(context)
    settings.awaitLoaded()
    val state = SpCameraDevelop.cameraEdit(context, recipe, engine.listProfiles(), settings,
        frame.width.toFloat() / frame.height).state
    val params = state.toParams(previewMaxSizeOverride = 192, skipGrainHalation = true)
    val bitmap = meterBitmap(frame, false)
    val input = try { bitmapToLinearProPhoto(bitmap) } finally { bitmap.recycle() }
    return input.use {
        if (ExportWorkRuntime.state.value is ExportRuntimeState.Running || SpCameraIntake.state.value.busy)
            return MeterBitmapDelivery(null)
        // The effect may leave composition at a shutter, session teardown or
        // recipe switch. Cancel actual native film/grade work, not just its UI.
        runCancellableNative(onLateResult = MeterBitmapDelivery::discard) { cancellation ->
            engine.simulatePreview(input, params, cancellation = cancellation).use { result ->
                try {
                    if (cancellation.isCancellationRequested) throw CancellationException("Camera proof superseded")
                    val print = simResultToBitmapGraded(result, state.savingCctfEncoding, state.saturation,
                        state.vibrance, state.gamutCompress, cancellation = cancellation, filmicLc = state.filmicLc)
                    privateDelivery(print, result.renderId)
                } catch (failure: Throwable) {
                    result.reportOutcome(if (cancellation.isCancellationRequested) AppRenderOutcome.SUPERSEDED else AppRenderOutcome.FAILED)
                    throw failure
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.CameraMonitor(
    app: Context, frames: State<MeterSample?>, recipe: SpCameraRecipe?, refused: Boolean,
) {
    val sample = frames.value
    val exportRunning = ExportWorkRuntime.state.collectAsState().value is ExportRuntimeState.Running
    val picture = remember(recipe, frames) { mutableStateOf<ImageBitmap?>(null) }
    // One sample per film choice while browsing. Leave the live histogram
    // running, but never chase new camera frames with full film simulations.
    LaunchedEffect(recipe, frames, sample != null, exportRunning) {
        if (recipe == null || sample == null || exportRunning || picture.value != null) return@LaunchedEffect
        kotlinx.coroutines.delay(280)
        try {
            val frozenSample = frames.value ?: sample
            picture.value = withOwnedContext(ProcessDispatchers.default, MeterBitmapDelivery::discard) {
                proof(app, frozenSample, recipe)
            }.publish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.w("camera proof skipped: ${e.javaClass.simpleName}")
        } catch (_: OutOfMemoryError) {
            Diag.w("camera proof skipped: memory pressure")
        }
    }
    val print = picture.value
    val marked by produceState<ImageBitmap?>(null, sample, print) {
        value = if (sample == null || print != null) null else withOwnedContext(
            ProcessDispatchers.default, MeterBitmapDelivery::discard,
        ) {
            try { privateDelivery(meterBitmap(sample, true)) }
            catch (_: OutOfMemoryError) { MeterBitmapDelivery(null) }
        }.publish()
    }
    Column(
        Modifier.align(Alignment.TopEnd).padding(8.dp).widthIn(max = 108.dp)
            .background(SpStyle.ink.copy(.82f), RoundedCornerShape(10.dp)).padding(6.dp),
    ) {
        (print ?: marked)?.let {
            Image(it, null, Modifier.width(90.dp).height(96.dp))
        }
        Text(stringResource(when {
            refused -> R.string.cam_meter_unavailable
            print != null -> R.string.cam_meter_proof
            else -> R.string.cam_meter_scope
        }), color = SpStyle.primary, style = SpDesign.caption, maxLines = 2)
        if (sample != null && print == null) {
            val tint = SpStyle.primary
            Canvas(Modifier.width(90.dp).height(28.dp)) {
                val bins = sample.bins
                val high = kotlin.math.sqrt((bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat())
                val step = size.width / bins.size
                for (i in bins.indices) {
                    val h = size.height * kotlin.math.sqrt(bins[i].toFloat()) / high
                    drawRect(tint, Offset(i * step, size.height - h), DrawSize(step, h))
                }
            }
        }
    }
}

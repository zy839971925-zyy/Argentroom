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
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.engine.AppRenderOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext

/** Optional low-resolution stream. Never hold an ImageProxy across rendering
 * or ask PreviewView to read a full-screen bitmap back onto the UI thread. */
internal fun meterStream(front: Boolean, onSample: (MeterSample) -> Unit): ImageAnalysis {
    val useCase = ImageAnalysis.Builder()
        .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
            ResolutionStrategy(Size(320, 240), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).build())
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .build()
    var next = 0L
    var warned = false
    useCase.setAnalyzer(ProcessDispatchers.default.asExecutor()) { image ->
        try {
            val now = SystemClock.elapsedRealtime()
            if (now >= next && !SpCameraIntake.state.value.busy) {
                next = now + 250L
                val p = image.planes.first()
                val crop = image.cropRect
                onSample(sampleCameraRgba(p.buffer, p.rowStride, p.pixelStride, crop.left, crop.top,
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

private suspend fun proof(context: Context, frame: MeterSample, recipe: SpCameraRecipe): ImageBitmap? {
    if (ExportWorkRuntime.state.value is ExportRuntimeState.Running) return null
    val engine = EngineHolder.get(context)
    val settings = AppSettings.from(context)
    settings.awaitLoaded()
    val state = SpCameraDevelop.cameraEdit(context, recipe, engine.listProfiles(), settings,
        frame.width.toFloat() / frame.height).state
    val params = state.toParams(previewMaxSizeOverride = 192, skipGrainHalation = true)
    val bitmap = meterBitmap(frame, false)
    val input = try { bitmapToLinearProPhoto(bitmap) } finally { bitmap.recycle() }
    return input.use {
        if (ExportWorkRuntime.state.value is ExportRuntimeState.Running || SpCameraIntake.state.value.busy) return null
        engine.simulatePreview(input, params).use { result ->
            val print = simResultToBitmapGraded(result, state.savingCctfEncoding, state.saturation,
                state.vibrance, state.gamutCompress, filmicLc = state.filmicLc)
            result.reportOutcome(AppRenderOutcome.CONSUMED)
            print.asImageBitmap()
        }
    }
}

@Composable
internal fun BoxScope.CameraMonitor(
    app: Context, frames: State<MeterSample?>, recipe: SpCameraRecipe?, refused: Boolean,
) {
    val sample = frames.value
    val picture = remember(recipe, frames) { mutableStateOf<ImageBitmap?>(null) }
    // One sample per film choice while browsing. Leave the live histogram
    // running, but never chase new camera frames with full film simulations.
    LaunchedEffect(recipe, frames, sample != null) {
        if (recipe == null || sample == null) return@LaunchedEffect
        kotlinx.coroutines.delay(280)
        try {
            picture.value = withContext(ProcessDispatchers.default) { proof(app, frames.value ?: sample, recipe) }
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
        value = if (sample == null || print != null) null else withContext(ProcessDispatchers.default) {
            try {
                meterBitmap(sample, true).asImageBitmap()
            } catch (_: OutOfMemoryError) { null }
        }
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

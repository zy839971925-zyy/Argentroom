// Argentroom for Android — optional, shot-local RAW reference. GPLv3.
package com.argentroom.app.camera

import android.graphics.BitmapFactory
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.look.ParamsState
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.Locale

/** Use the SDR base only. Median brightness does not need EXIF rotation. */
private fun referenceMedian(file: File): Double? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, opts)
    val longEdge = maxOf(opts.outWidth, opts.outHeight)
    if (minOf(opts.outWidth, opts.outHeight) < 32 || longEdge > 65535) return null
    opts.inJustDecodeBounds = false
    opts.inSampleSize = 1
    while (longEdge > 128 * opts.inSampleSize) opts.inSampleSize *= 2
    val bmp = BitmapFactory.decodeFile(file.path, opts) ?: return null
    return try {
        if (maxOf(bmp.width, bmp.height) > 128) return null
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        OnePlusRawMeter.jpegMedian(pixels)
    } finally {
        bmp.recycle()
    }
}

/** Called on the export worker with the already decoded sensor frame. No second
 * full-size decode or simulation. Persist the selected meter in the ordinary
 * edit so reopening never depends on the temporary JPEG or reapplies a boost. */
internal fun checkCameraRawMeter(
    state: ParamsState, image: LinearImage, jpeg: File, meter: (SpektraParams) -> Double,
) {
    if (!state.autoExposure || state.autoExposureMethod != "center_weighted" ||
        state.exposureCompensationEv != 0f || state.crop || state.inputCctfDecoding ||
        image.colorSpace != "ProPhoto RGB") return
    try {
        val ref = referenceMedian(jpeg) ?: return Diag.i("camera RAW meter: no paired reference")
        val raw = image.acquireDataLease().use {
            OnePlusRawMeter.rawMedian(it.data.asFloatBuffer(), image.width, image.height)
        }
        val params = state.toParams()
        val base = meter(params)
        val center = meter(params.copy(camera = params.camera.copy(autoExposureMethod = "center")))
        val change = OnePlusRawMeter.useLogCenter(raw, ref, base, center)
        Diag.i(String.format(Locale.ROOT,
            "camera RAW meter: rawY=%.5f jpegY=%.3f defaultEV=%.2f centerEV=%.2f switched=%b",
            raw, ref, base, center, change))
        if (change) state.autoExposureMethod = "center"
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        Diag.w("camera RAW reference skipped: ${failure.javaClass.simpleName}")
    } catch (_: OutOfMemoryError) {
        Diag.w("camera RAW reference skipped: memory pressure")
    }
}

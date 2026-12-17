// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** The contact sheet keeps only the identity of the exact JPEG it showed. No saved pixels. */
@Immutable
internal data class CameraPrintIdentity(val bytes: Long, val digest: String)

/** Position in the fitted print, not in the differently shaped camera JPEG or the screen. */
internal fun proofPoint(point: Offset, view: IntSize, photo: IntSize): Offset? {
    if (minOf(view.width, view.height, photo.width, photo.height) <= 0) return null
    val scale = minOf(view.width.toFloat() / photo.width, view.height.toFloat() / photo.height)
    val width = photo.width * scale
    val height = photo.height * scale
    val x = (point.x - (view.width - width) / 2) / width
    val y = (point.y - (view.height - height) / 2) / height
    return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
}

/** A pixel is a pixel. Never enlarge a small photo or allocate a sensor-sized bitmap here. */
internal fun proofWindow(point: Offset, view: IntSize, photo: IntSize): IntRect? {
    if (minOf(view.width, view.height, photo.width, photo.height) <= 0 ||
        point.x !in 0f..1f || point.y !in 0f..1f
    ) return null
    val width = minOf(photo.width, view.width, 1024)
    val height = minOf(photo.height, view.height, 1024)
    val x = (point.x.toDouble() * photo.width - width / 2.0).roundToInt().coerceIn(0, photo.width - width)
    val y = (point.y.toDouble() * photo.height - height / 2.0).roundToInt().coerceIn(0, photo.height - height)
    return IntRect(x, y, x + width, y + height)
}

internal class CameraPrintSample(val image: ImageBitmap, val source: IntSize, val region: IntRect)

/**
 * Worker only, on request. Verify and decode through the SAME open handle. The gallery may
 * replace a row behind a URI, or expose a redacted stream. Never show that other image as
 * proof of this shot, and don't fall back to enlarging the 384 px thumbnail. Camera exports
 * are already upright. This is an SDR detail check, not an HDR screen or colour calibration.
 */
internal fun CameraPrintIdentity.sample(
    context: Context,
    uri: Uri,
    point: Offset,
    view: IntSize,
    isCurrent: () -> Boolean,
): CameraPrintSample? {
    if (bytes !in 1L..(64L * 1024 * 1024) || !isCurrent() || minOf(view.width, view.height) < 1) return null
    return try {
        val fd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { stream ->
            if (fd.statSize != bytes || cameraPayloadSha256(stream, bytes, isCurrent) != digest ||
                !isCurrent()
            ) return null
            stream.channel.position(0L)
            @Suppress("DEPRECATION")
            val decoder = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(fd)
            else BitmapRegionDecoder.newInstance(fd.fileDescriptor, false) ?: return null
            try {
                val dimensions = IntSize(decoder.width, decoder.height)
                val area = proofWindow(point, view, dimensions) ?: return null
                if (!isCurrent()) return null
                val bitmap = decoder.decodeRegion(
                    Rect(area.left, area.top, area.right, area.bottom),
                    BitmapFactory.Options().apply { inSampleSize = 1; inScaled = false },
                ) ?: return null
                if (!isCurrent() || bitmap.width != area.width || bitmap.height != area.height) {
                    bitmap.recycle()
                    return null
                }
                bitmap.prepareToDraw()
                CameraPrintSample(bitmap.asImageBitmap(), dimensions, area)
            } finally {
                decoder.recycle()
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A removed, edited, redacted or no longer accessible gallery row is not
        // a reason to crash the camera. Do not infer that the original was lost.
        null
    }
}

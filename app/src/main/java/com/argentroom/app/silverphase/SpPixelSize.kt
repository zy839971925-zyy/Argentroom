/*
 * Silverphase Android port — the status overlay's original pixel size. GPLv3.
 * Reads the stored dimensions without decoding pixels: BitmapFactory bounds for raster
 * formats, EXIF dimension tags for RAW/DNG. Returns null rather than guessing.
 */
package com.argentroom.app.silverphase

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * Only the phone caption needs original dimensions. Preview bitmaps are smaller and may
 * be cropped; a bare URI is not an image revision. The owner changes even when a picker
 * hands back a replacement at the same URI. No app-wide cache or access to image pixels.
 */
@Composable
internal fun rememberSpPixelSize(
    context: Context,
    uri: Uri?,
    owner: Long,
    visible: Boolean,
    io: CoroutineDispatcher,
): String? {
    if (uri == null) return null
    val app = context.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var loaded by remember(app, uri, owner) { mutableStateOf<SizeRead?>(null) }
    if (visible && loaded == null) {
        LaunchedEffect(app, lifecycle, uri, owner, io) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (loaded == null) {
                    val label = withContext(io) {
                        val reader = coroutineContext.job
                        spReadPixelSize(app, uri) { reader.isActive }
                    }
                    ensureActive()
                    loaded = SizeRead(label)
                }
            }
        }
    }
    return loaded?.label
}

// An absent EXIF result is complete too. Tapping to hide the chrome must not read it again.
private class SizeRead(val label: String?)

internal fun spReadPixelSize(
    ctx: Context,
    uri: Uri,
    mayRead: () -> Boolean = { true },
): String? = runCatching {
    if (!mayRead()) return@runCatching null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    var w = opts.outWidth; var h = opts.outHeight
    var rotated = false
    // A slow bounds stream may outlive the screen. Do not then open a second stream.
    if (!mayRead()) return@runCatching null
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        val exif = ExifInterface(input)
        if (w <= 0 || h <= 0) {
            w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 }
                ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 }
                ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
        }
        rotated = exif.rotationDegrees % 180 != 0
    }
    if (w <= 0 || h <= 0) null else {
        val (a, b) = if (rotated) h to w else w to h
        "$a × $b"
    }
}.getOrNull()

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
import com.argentroom.libraw.RawFormats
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
    rawSource: Boolean = false,
): String? {
    if (uri == null) return null
    val app = context.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var loaded by remember(app, uri, owner, rawSource) { mutableStateOf<SizeRead?>(null) }
    if (visible && loaded == null) {
        LaunchedEffect(app, lifecycle, uri, owner, io, rawSource) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (loaded == null) {
                    val label = withContext(io) {
                        val reader = coroutineContext.job
                        spReadPixelSize(app, uri, rawSource) { reader.isActive }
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
    rawSource: Boolean = false,
    mayRead: () -> Boolean = { true },
): String? = runCatching {
    if (!mayRead()) return@runCatching null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    var primaryWidth=0;var primaryHeight=0;var exifWidth=0;var exifHeight=0
    var rotated = false
    // A slow bounds stream may outlive the screen. Do not then open a second stream.
    if (!mayRead()) return@runCatching null
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        val exif = ExifInterface(input)
        if(opts.outWidth<=0||opts.outHeight<=0||
            (rawSource&&!RawFormats.isRawMimeType(opts.outMimeType))){
            primaryWidth=exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH,0)
            primaryHeight=exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH,0)
            if(!rawSource){
                exifWidth=exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION,0)
                exifHeight=exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION,0)
            }
        }
        rotated = exif.rotationDegrees % 180 != 0
    }
    spSourcePixelLabel(rawSource, opts.outMimeType, opts.outWidth, opts.outHeight,
        primaryWidth, primaryHeight, exifWidth, exifHeight, rotated)
}.getOrNull()

/** A RAW container can give BitmapFactory a tiny embedded JPEG instead of
 * the sensor image (ARW, RAF, DNG). These bounds are not source dimensions.
 * Keep genuine platform RAW bounds when available; otherwise use a complete
 * main-image metadata pair, never the preview's EXIF pixel pair. If main
 * metadata only repeats the known rendered preview bounds, omit the claim.
 * Ordinary raster sources retain the previous bounds/EXIF policy. */
internal fun spSourcePixelLabel(
    rawSource:Boolean,platformMime:String?,bitmapWidth:Int,bitmapHeight:Int,
    primaryWidth:Int,primaryHeight:Int,exifWidth:Int,exifHeight:Int,rotated:Boolean,
):String? {
    fun valid(w:Int,h:Int)=w>0&&h>0
    val platformIsRaw=rawSource&&RawFormats.isRawMimeType(platformMime)
    val pair=when {
        valid(bitmapWidth,bitmapHeight)&&(!rawSource||platformIsRaw)->bitmapWidth to bitmapHeight
        rawSource->{
            if(!valid(primaryWidth,primaryHeight))return null
            if(!platformIsRaw&&valid(bitmapWidth,bitmapHeight)&&
                primaryWidth==bitmapWidth&&primaryHeight==bitmapHeight)return null
            primaryWidth to primaryHeight
        }
        else->(if(primaryWidth>0)primaryWidth else exifWidth) to
            (if(primaryHeight>0)primaryHeight else exifHeight)
    }
    if(!valid(pair.first,pair.second))return null
    val (a,b)=if(rotated)pair.second to pair.first else pair
    return "$a × $b"
}

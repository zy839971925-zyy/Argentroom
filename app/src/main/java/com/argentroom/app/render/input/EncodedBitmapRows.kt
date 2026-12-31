/*
 * Argentroom for Android — output-space ARGB_8888 access. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.os.Build
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer

/**
 * Bitmap.getPixels / setPixels always exchange sRGB ints, not ints in the bitmap's tag.
 * Here an ARGB int means **the file's own encoded samples**. No intermediate sRGB
 * transform may clip them, whether packing, measuring clipping, or sharpening.
 *
 * [writable] requires an exclusively owned, unpublished bitmap. A shared preview is
 * never retagged, mutated or recycled. High-bit and HDR buffers do not use this path.
 */
internal fun <T> withEncodedBitmapRows(
    bitmap: Bitmap,
    writable: Boolean = false,
    action: (EncodedBitmapRows) -> T,
): T {
    if (writable) require(bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) {
        "Writing encoded pixels requires a private mutable ARGB_8888 bitmap"
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || bitmap.config != Bitmap.Config.ARGB_8888) {
        return action(EncodedBitmapRows(bitmap, writable))
    }
    val tag = bitmap.colorSpace
    if (tag == null || tag.isSrgb) return action(EncodedBitmapRows(bitmap, writable))
    // setColorSpace reinterprets the existing bytes; it does not translate them. Both
    // assignments are legal for the normalized RGB tags supported by OutputDescriptor.
    if (writable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        (0..2).all { tag.getMinValue(it) == 0f && tag.getMaxValue(it) == 1f }
    ) {
        bitmap.setColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        try {
            return action(EncodedBitmapRows(bitmap, writable))
        } finally {
            bitmap.setColorSpace(tag)
        }
    }
    return withEncodedBitmapBands(bitmap, writable, action)
}

/**
 * API 26–28 writes and all wide-gamut reads. Canvas copies between like-tagged
 * bitmaps at 1:1. A pair of identical ARGB_8888 strips exchanges bytes through
 * copyPixels*Buffer, which preserves encoding, row padding and premultiplication.
 * This avoids assumptions about native channel order, and a second full-frame copy.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal fun <T> withEncodedBitmapBands(
    bitmap: Bitmap,
    writable: Boolean,
    action: (EncodedBitmapRows) -> T,
): T {
    require(bitmap.config == Bitmap.Config.ARGB_8888)
    val width = bitmap.width
    // A writer may interleave reads and writes in any order. A reader can reuse
    // the same half-megabyte strip across many histogram / clipping rows.
    val height = if (writable) 1 else encodedBandRows(width, bitmap.height)
    val tagged = Bitmap.createBitmap(
        width, height, Bitmap.Config.ARGB_8888, true, requireNotNull(bitmap.colorSpace),
    )
    try {
        val plain = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            check(tagged.rowBytes == plain.rowBytes) { "Encoded bitmap strip stride mismatch" }
            val rows = EncodedBitmapRows(bitmap, writable, tagged, plain)
            try {
                return action(rows)
            } finally {
                rows.detach()
            }
        } finally {
            plain.recycle()
        }
    } finally {
        tagged.recycle()
    }
}

/** Bound each ARGB strip to half a MiB or one exceptionally wide scanline. */
internal fun encodedBandRows(width: Int, height: Int): Int =
    (128 * 1024 / width).coerceIn(1, height)

internal class EncodedBitmapRows(
    private val bitmap: Bitmap,
    private val writable: Boolean,
    private val tagged: Bitmap? = null,
    private val plain: Bitmap? = null,
) {
    private val width = bitmap.width
    private val height = bitmap.height
    private val bytes = tagged?.let { ByteBuffer.allocate(it.byteCount) }
    private val reader = tagged?.let { Canvas(it) }
    private val writer = if (tagged != null && writable) Canvas(bitmap) else null
    private val paint = tagged?.let {
        Paint(0).apply {
            isFilterBitmap = false
            isDither = false
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
    }
    private val inBitmap = Rect()
    private val inStrip = Rect()
    private var first = -1
    private var end = -1

    internal fun detach() {
        reader?.setBitmap(null)
        writer?.setBitmap(null)
    }

    private fun copyBytes(src: Bitmap, dst: Bitmap) {
        val buffer = checkNotNull(bytes)
        buffer.clear()
        src.copyPixelsToBuffer(buffer)
        buffer.rewind()
        dst.copyPixelsFromBuffer(buffer)
    }

    fun read(y: Int, into: IntArray) = readBand(y, into, 1)

    /** Read complete rows. One platform transfer per band instead of one per scanline. */
    fun readBand(y: Int, into: IntArray, count: Int) {
        require(y >= 0 && count > 0 && count <= height - y && count <= into.size / width)
        if (tagged == null || plain == null) return bitmap.getPixels(into, 0, width, 0, y, width, count)
        var start = y
        while (start < y + count) {
            if (start < first || start >= end) {
                first = start
                end = start + minOf(tagged.height, height - start)
                inBitmap.set(0, start, width, end)
                inStrip.set(0, 0, width, end - start)
                checkNotNull(reader).drawBitmap(bitmap, inBitmap, inStrip, paint)
                copyBytes(tagged, plain)
            }
            val rows = minOf(end, y + count) - start
            plain.getPixels(into, (start - y) * width, width, 0, start - first, width, rows)
            start += rows
        }
    }

    fun write(y: Int, from: IntArray) = writeBand(y, from, 1)

    fun writeBand(y: Int, from: IntArray, count: Int) {
        check(writable) { "A preview read lease is not writable" }
        if (tagged == null || plain == null) return bitmap.setPixels(from, 0, width, 0, y, width, count)
        require(y >= 0 && count >= 0 && y <= bitmap.height - count && count <= from.size / width)
        first = -1
        end = -1
        inStrip.set(0, 0, width, 1)
        for (row in 0 until count) {
            plain.setPixels(from, row * width, width, 0, 0, width, 1)
            copyBytes(plain, tagged)
            inBitmap.set(0, y + row, width, y + row + 1)
            checkNotNull(writer).drawBitmap(tagged, inStrip, inBitmap, paint)
        }
    }
}

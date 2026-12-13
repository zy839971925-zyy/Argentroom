/*
 * Argentroom for Android. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 *
 * Output sharpening for 8-bit exports: a light unsharp mask applied ONCE to the final,
 * already-resized bitmap, just before encoding. Downscaling a full-resolution render softens
 * it; this restores some edge contrast for the size the picture will actually be seen at.
 *
 * Deliberately outside the engine: it never touches the parity path, it sees the whole image
 * after tiled rendering (no tile seams), and the 16/32-bit writers (which archive the render
 * itself) never get it. The kernel is a 3x3 binomial blur, and differences smaller than
 * [SHARPEN_THRESHOLD] are left alone so flat areas and fine grain are not turned into noise.
 */
package com.argentroom.app.export

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.library.*
import com.argentroom.app.render.withEncodedBitmapRows
import android.graphics.Bitmap
import androidx.annotation.StringRes
import kotlin.math.abs
import kotlin.math.roundToInt

/** How much output sharpening an export gets. */
enum class OutputSharpen(@StringRes val labelRes: Int, val amount: Float) {
    NONE(R.string.tool_export_sharpen_none, 0f),
    LOW(R.string.tool_export_sharpen_low, 0.35f),
    STANDARD(R.string.tool_export_sharpen_standard, 0.7f),
    HIGH(R.string.tool_export_sharpen_high, 1.1f),
}

/** Per-channel differences at or below this (out of 255) are not sharpened. */
internal const val SHARPEN_THRESHOLD = 2

@Suppress("NOTHING_TO_INLINE")
private inline fun ch(p: Int, shift: Int): Int = (p shr shift) and 0xFF

/**
 * Sharpen row [cur] into [out] given its neighbours [prev] and [next] (pass [cur] itself for a
 * missing neighbour at the top or bottom edge). All rows are packed ARGB of width [w]; alpha is
 * copied through untouched.
 */
internal fun sharpenRow(prev: IntArray, cur: IntArray, next: IntArray, out: IntArray, w: Int, amount: Float) {
    for (x in 0 until w) {
        val xl = if (x > 0) x - 1 else x
        val xr = if (x < w - 1) x + 1 else x
        val c = cur[x]
        var result = c and 0xFF000000.toInt()
        var shift = 16
        while (shift >= 0) {
            // 3x3 binomial: [1 2 1; 2 4 2; 1 2 1] / 16
            val blur = (
                ch(prev[xl], shift) + 2 * ch(prev[x], shift) + ch(prev[xr], shift) +
                    2 * ch(cur[xl], shift) + 4 * ch(c, shift) + 2 * ch(cur[xr], shift) +
                    ch(next[xl], shift) + 2 * ch(next[x], shift) + ch(next[xr], shift) + 8
                ) shr 4
            val v = ch(c, shift)
            val diff = v - blur
            val sharpened = if (abs(diff) <= SHARPEN_THRESHOLD) {
                v
            } else {
                (v + amount * diff).roundToInt().coerceIn(0, 255)
            }
            result = result or (sharpened shl shift)
            shift -= 8
        }
        out[x] = result
    }
}

/**
 * On large exports, keep the exact scalar channel transfer in a 64 KiB table. The index
 * includes the original sample as well as the blur: rounding a floating delta by itself and
 * adding it later is not guaranteed to reproduce (value + amount * diff).roundToInt().
 */
internal class PackedSharpen(amount: Float) {
    private val table = ByteArray(1 shl 16) { index ->
        val value = index ushr 8
        val diff = value - (index and 255)
        val result = if (abs(diff) <= SHARPEN_THRESHOLD) value else {
            (value + amount * diff).roundToInt().coerceIn(0, 255)
        }
        result.toByte()
    }

    fun channel(value: Int, blur: Int): Int =
        table[(value shl 8) or blur].toInt() and 255

    // Isolate B, R, G in 16-bit lanes. The heaviest sum per lane is 16*255 + 8
    // (12 bits), so neither an addition nor the final round can carry to another lane.
    private fun spread(pixel: Int): Long = (pixel and 0x00FF00FF).toLong() or
        ((pixel and 0x0000FF00).toLong() shl 24)

    private fun column(top: Int, current: Int, bottom: Int): Long =
        spread(top) + (spread(current) shl 1) + spread(bottom)

    /** Roll three vertical [1, 2, 1] columns, rounding exactly once after the horizontal sum. */
    fun row(prev: IntArray, cur: IntArray, next: IntArray, out: IntArray) {
        val w = cur.size
        if (w == 0) return
        var center = column(prev[0], cur[0], next[0])
        var left = center
        for (x in 0 until w) {
            val right = if (x + 1 < w) column(prev[x + 1], cur[x + 1], next[x + 1]) else center
            val blur = (left + (center shl 1) + right + 0x0008_0008_0008L) ushr 4
            val c = cur[x]
            val r = channel(ch(c, 16), (blur ushr 16).toInt() and 255)
            val g = channel(ch(c, 8), (blur ushr 32).toInt() and 255)
            val b = channel(ch(c, 0), blur.toInt() and 255)
            out[x] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            left = center
            center = right
        }
    }
}

/**
 * Run the row kernel over an image of [w]x[h] reached through [readRow] / [writeRow], holding
 * only three ORIGINAL rows at a time. Row y is written only after row y+1 has been read, so
 * every row's neighbours are always the unsharpened source.
 */
internal inline fun sharpenRows(
    w: Int,
    h: Int,
    amount: Float,
    readRow: (y: Int, into: IntArray) -> Unit,
    writeRow: (y: Int, from: IntArray) -> Unit,
) {
    if (w <= 0 || h <= 0 || amount <= 0f) return
    // Small images are cheaper in the scalar path than building all 65,536 pairs.
    // Keep the original behavior for non-finite inputs outside the preset contract.
    val packed = if (amount.isFinite() && w.toLong() * h >= 256L * 1024L) PackedSharpen(amount) else null
    var prev = IntArray(w)
    var cur = IntArray(w)
    var next = IntArray(w)
    val out = IntArray(w)
    readRow(0, cur)
    cur.copyInto(prev)
    for (y in 0 until h) {
        if (y + 1 < h) readRow(y + 1, next) else cur.copyInto(next)
        if (packed == null) sharpenRow(prev, cur, next, out, w, amount)
        else packed.row(prev, cur, next, out)
        writeRow(y, out)
        val recycled = prev
        prev = cur
        cur = next
        next = recycled
    }
}

/** Sharpen a mutable [bmp] in place. A no-op for [OutputSharpen.NONE] or an immutable bitmap. */
fun sharpenBitmapInPlace(bmp: Bitmap, sharpen: OutputSharpen) {
    if (sharpen == OutputSharpen.NONE || !bmp.isMutable || bmp.config != Bitmap.Config.ARGB_8888) return
    val w = bmp.width
    // Sharpen in the file's encoded channels. Bitmap.getPixels/setPixels would round-trip
    // through sRGB, clipping wide-gamut colors even in flat regions below the threshold.
    withEncodedBitmapRows(bmp, writable = true) { rows ->
        sharpenRows(w, bmp.height, sharpen.amount, readRow = rows::read, writeRow = rows::write)
    }
}

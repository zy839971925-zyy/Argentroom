// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.nio.ByteBuffer

/** Downsample before retaining anything. Row padding, rotation, front-camera
 * mirroring and crop use the analysis stream's coordinates, never the finder. */
internal fun sampleCameraRgba(
    data: ByteBuffer, rowStride: Int, pixelStride: Int, left: Int, top: Int,
    width: Int, height: Int, rotation: Int, mirror: Boolean,
): MeterSample {
    require(width > 0 && height > 0 && left >= 0 && top >= 0 && pixelStride >= 4 && rowStride > 0)
    val step = (maxOf(width, height) + 191) / 192
    val w = width / step
    val h = height / step
    require(w > 0 && h > 0)
    val rotated = rotation == 90 || rotation == 270
    val outW = if (rotated) h else w
    val outH = if (rotated) w else h
    val px = IntArray(w * h)
    val bins = IntArray(48)
    for (y in 0 until h) for (x in 0 until w) {
        val i = data.position() + (top + y * step + step / 2) * rowStride + (left + x * step + step / 2) * pixelStride
        val r = data[i].toInt() and 255
        val g = data[i + 1].toInt() and 255
        val b = data[i + 2].toInt() and 255
        val luma = (54 * r + 183 * g + 19 * b) shr 8
        bins[luma * bins.size / 256]++
        val u = when (rotation) { 90 -> h - 1 - y; 180 -> w - 1 - x; 270 -> y; else -> x }
        val v = when (rotation) { 90 -> x; 180 -> h - 1 - y; 270 -> w - 1 - x; else -> y }
        px[v * outW + if (mirror) outW - 1 - u else u] = (luma shl 24) or (r shl 16) or (g shl 8) or b
    }
    return MeterSample(px, outW, outH, bins)
}

internal class MeterSample(val pixels: IntArray, val width: Int, val height: Int, val bins: IntArray) {
    /** A local edge cue, not a focus-distance measurement. Thresholds are
     * on the camera's display signal and never claim sensor clipping. */
    fun display(mark: Boolean) = IntArray(pixels.size) { index ->
        val p = pixels[index]
        val y = p ushr 24
        val x = index % width
        val row = index / width
        when {
            mark && y >= 245 && (x + row) % 7 < 3 -> 0xffff8e26.toInt()
            mark && y < 245 && x > 0 && x < width - 1 && row > 0 && row < height - 1 &&
                kotlin.math.abs((pixels[index + 1] ushr 24) - (pixels[index - 1] ushr 24)) +
                kotlin.math.abs((pixels[index + width] ushr 24) - (pixels[index - width] ushr 24)) > 116 ->
                0xff4ce9ce.toInt()
            else -> p or 0xff000000.toInt()
        }
    }
}

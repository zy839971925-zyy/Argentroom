// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import kotlin.math.floor
import kotlin.math.sqrt

/** A print ceiling, NOT a claim about the sensor or a request to interpolate. */
internal enum class CameraPixelLimit(val pixels: Long?) {
    MP12(12_000_000L), MP24(24_000_000L), MP48(48_000_000L), MAX(null);

    companion object {
        fun available(actualPixels: Long): List<CameraPixelLimit> =
            entries.filter { it == MP12 || it == MAX || actualPixels >= requireNotNull(it.pixels) }
    }
}

/** The full-size source is preserved; only the camera's render receives this immutable crop.
 * Both extents are fractions of the ORIGINAL long side, like spektrafilm io.crop_size.
 * Only confirmed, non-switching, uncropped RAW sources may use a digital crop factor. */
internal data class CameraRawFraming(
    val zoom: Float = 1f,
    /** Advertised ordinary RAW_SENSOR sizes, not the JPEG or max-mode map. */
    val fullSizes: List<Pair<Int, Int>> = emptyList(),
    val expectedFocalMm: Float? = null,
) {
    init {
        require(zoom.isFinite() && zoom in 1f..100f)
        require(fullSizes.size <= 64 && fullSizes.all { it.first in 1..32768 && it.second in 1..32768 })
        require(expectedFocalMm == null || expectedFocalMm.isFinite() && expectedFocalMm > 0f)
        require(zoom == 1f || fullSizes.isNotEmpty())
    }

    /** DNG decode may trim optical-black margins or a conservative ActiveArea.
     * Reject independently cropped/smaller payloads, never re-crop a questionable image. */
    fun matchesFullFrame(w: Int, h: Int): Boolean {
        if (zoom == 1f) return true
        if (w <= 0 || h <= 0) return false
        val long = maxOf(w, h)
        val short = minOf(w, h)
        return fullSizes.any { (x, y) ->
            val expectedLong = maxOf(x, y)
            val expectedShort = minOf(x, y)
            long.toDouble() / expectedLong in .92..1.02 &&
                short.toDouble() / expectedShort in .92..1.02
        }
    }

    fun matchesFocalLength(actual: Float?): Boolean =
        expectedFocalMm == null || actual == null ||
            actual.isFinite() && actual > 0f && kotlin.math.abs(actual - expectedFocalMm) <=
                maxOf(.25f, expectedFocalMm * .08f)

    fun extent(aspect: Float, square: Boolean): Pair<Float, Float> {
        require(aspect.isFinite() && aspect > 0)
        val w = minOf(1f, aspect) / zoom
        val h = minOf(1f, 1f / aspect) / zoom
        return if (square) minOf(w, h).let { it to it } else w to h
    }
}

/** Exact integer cap, preserving aspect, never enlarging. Null means full rendered size.
 * This works for all aspect ratios, not just 4:3 (or a hard-coded 4000px edge). */
internal fun cameraPrintDimensions(w: Int, h: Int, limit: Long?): Pair<Int, Int> {
    require(w > 0 && h > 0 && (limit == null || limit > 0))
    val pixels = w.toLong() * h
    if (limit == null || pixels <= limit) return w to h
    val scale = sqrt(limit.toDouble() / pixels)
    var outW = floor(w * scale).toInt().coerceIn(1, w)
    var outH = floor(h * scale).toInt().coerceIn(1, h)
    // Handles extreme aspect ratios where rounding the short axis up to one pixel
    // would otherwise exceed a very small cap. No dimension can increase.
    if (outW.toLong() * outH > limit) {
        if (outW >= outH) outW = (limit / outH).toInt().coerceAtLeast(1)
        else outH = (limit / outW).toInt().coerceAtLeast(1)
    }
    return outW to outH
}

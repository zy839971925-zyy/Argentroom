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
 * A provisional logical view requires the actual same-shot pixels to corroborate its crop. */
internal data class CameraRawFraming(
    val zoom: Float = 1f,
    /** Advertised ordinary RAW_SENSOR sizes, not the JPEG or max-mode map. */
    val fullSizes: List<Pair<Int, Int>> = emptyList(),
    val expectedFocalMm: Float? = null,
    val strictFocalMatch: Boolean = false,
    /** Expected EXIF orientation from the admitted shutter, not the JPEG. */
    val expectedOrientation: Int? = null,
    /** Logical owner, genuinely bound RAW, but no identified physical field. */
    val verifyCompanionField: Boolean = false,
) {
    init {
        require(zoom.isFinite() && zoom in 1f..100f)
        require(fullSizes.size <= 64 && fullSizes.all { it.first in 1..32768 && it.second in 1..32768 })
        require(expectedFocalMm == null || expectedFocalMm.isFinite() && expectedFocalMm > 0f)
        require(zoom == 1f || fullSizes.isNotEmpty())
        require(!verifyCompanionField || zoom > 1f)
        require(expectedOrientation == null || expectedOrientation in setOf(1,3,6,8))
    }

    /** DNG decode may trim optical-black margins or a conservative ActiveArea.
     * Reject independently cropped/smaller payloads, never re-crop a questionable image. */
    fun matchesFullFrame(w: Int, h: Int): Boolean {
        if (zoom == 1f && fullSizes.isEmpty()) return true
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
        if (actual == null) !strictFocalMatch else expectedFocalMm == null ||
            actual.isFinite() && actual > 0f && kotlin.math.abs(actual - expectedFocalMm) <=
                maxOf(.25f, expectedFocalMm * .08f)

    /** Companion JPEG dimensions may be rotated/recorded differently. The
     * DNG's own orientation plus the actual decoded full sensor geometry and
     * the admitted shutter together are stronger proof than its JPEG alone. */
    fun provesUprightOrientation(actualExif: Int?, w: Int, h: Int): Boolean {
        if(expectedOrientation == null || actualExif != expectedOrientation || w <= 0 || h <= 0) return false
        val swap = expectedOrientation == 6 || expectedOrientation == 8
        return fullSizes.any { (sw,sh) ->
            val ow=if(swap)sh else sw
            val oh=if(swap)sw else sh
            w.toDouble()/ow in .92..1.02 && h.toDouble()/oh in .92..1.02
        }
    }

    /** Actual decoder and shutter evidence, not an AndroidX missing-tag
     * value. Unknown focal length at a genuine unity frame never causes a
     * second crop; a digital crop instead requires positive independent
     * evidence. A malformed/contradictory record never grants permission. */
    fun validatesCapturedRaw(
        w: Int, h: Int, metadata: CameraDngMetadata,
        dedicatedRaw: Boolean, companionGeometryProven: () -> Boolean,
    ): Boolean {
        if (metadata.malformed) return false
        if ((zoom > 1f || strictFocalMatch) && !matchesFullFrame(w,h)) return false
        if (verifyCompanionField && zoom > 1f) {
            if (dedicatedRaw || metadata.focalMm?.let { !matchesFocalLength(it) } == true) return false
            return companionGeometryProven()
        }
        if (metadata.focalMm != null) return matchesFocalLength(metadata.focalMm)
        // Native dedicated capture must have its own capture-result proof.
        if (dedicatedRaw && strictFocalMatch) return false
        if (zoom == 1f) return true
        // A bound fixed physical lens previously accepted missing metadata.
        // In a logical multi-camera session, prove that the raw is really
        // full-view rather than just trusting the zoomed JPEG's filename.
        return !strictFocalMatch || companionGeometryProven()
    }

    fun extent(aspect: Float, square: Boolean): Pair<Float, Float> {
        require(aspect.isFinite() && aspect > 0)
        val w = minOf(1f, aspect) / zoom
        val h = minOf(1f, 1f / aspect) / zoom
        return if (square) minOf(w, h).let { it to it } else w to h
    }
}

/** Area available for the print before the user ceiling. A processed JPEG already
 * includes digital zoom. Never divide its dimensions a second time. */
internal fun cameraCropPixels(width: Int, height: Int, rawCrop: Float, square: Boolean): Long {
    if (width <= 0 || height <= 0 || !rawCrop.isFinite() || rawCrop < 1f) return 0
    val w = (width / rawCrop.toDouble()).toLong()
    val h = (height / rawCrop.toDouble()).toLong()
    return if (square) minOf(w, h).let { it * it } else w * h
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

/** Near-square outputs cannot identify a quarter turn. Compare only clear
 * landscape/portrait disagreement with the actual upright same-shot JPEG. */
internal fun captureOrientationsConflict(jpegAspect: Float?, rawWidth: Int, rawHeight: Int): Boolean {
    if (jpegAspect == null || !jpegAspect.isFinite() || jpegAspect <= 0f || rawWidth <= 0 || rawHeight <= 0) return false
    val rawAspect = rawWidth.toFloat() / rawHeight
    return (jpegAspect > 1.1f && rawAspect < 1f / 1.1f) ||
        (jpegAspect < 1f / 1.1f && rawAspect > 1.1f)
}

/** Native overscan's measured gate ratio; only used when explicitly fixed. */
internal fun cameraFilmGateRatio(format: String): Double? = when (format) {
    "135" -> 36.25 / 24.3
    "135_half" -> 24.0 / 18.0
    "120_645" -> 56.0 / 41.5
    "120_6x6" -> 1.0
    "120_6x7" -> 69.5 / 56.0
    "120_6x8" -> 76.0 / 56.0
    "120_6x9" -> 84.0 / 56.0
    "135_xpan" -> 65.0 / 24.0
    "120_6x12" -> 112.0 / 56.0
    "120_6x17" -> 168.0 / 56.0
    else -> null
}

/** Budget the source's actual *visible* area before developing a camera JPEG.
 * A chosen pixel ceiling does not require developing all 50 MP and shrinking
 * afterwards. Keep enough samples for an explicit square or fixed gate.
 * No interpolation upwards, and the retained JPEG bytes are never altered. */
internal fun cameraJpegDecodeEdge(width: Int, height: Int, maxEdge: Int, limit: Long?,
    square: Boolean, fixedGateRatio: Double?): Int {
    if (limit == null || width <= 0 || height <= 0 || limit <= 0) return maxEdge
    var long = maxOf(width, height).toDouble()
    var short = minOf(width, height).toDouble()
    if (square) long = short
    fixedGateRatio?.takeIf { it.isFinite() && it >= 1.0 }?.let { r ->
        if (long / short > r) long = short * r else short = long / r
    }
    val area = long * short
    if (area <= limit) return minOf(maxEdge, maxOf(width, height))
    val scale = kotlin.math.sqrt(limit.toDouble() / area)
    return minOf(maxEdge, maxOf(width, height), kotlin.math.ceil(maxOf(width, height) * scale).toInt().coerceAtLeast(1))
}

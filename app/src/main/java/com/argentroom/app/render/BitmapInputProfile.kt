/* Argentroom — protect camera greens before spectral reconstruction. GPLv3. */
package com.argentroom.app.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import androidx.annotation.RequiresApi
import kotlin.math.abs

/**
 * Matrix/TRC RGB inputs only, using the profile of the actual decoded pixels.
 * Bitmap.getPixels exposes sRGB Ints, so mapping those Ints to ProPhoto would
 * silently discard part of a Display P3 or Adobe RGB negative's colour range.
 * This is a change of coordinates, never a correction of a film's hue.
 *
 * Keep framework ColorSpace references off the pre-26 path. Our private NDK
 * reader additionally requires API 30+ for the bitmap flags.
 */
@RequiresApi(30)
internal object BitmapInputProfile {
    /**
     * The source is an opaque SDR 8-bit bitmap. No HDR EOTFs, extended ranges,
     * gain maps, alpha unpremultiplication or attempted interpretation of
     * arbitrary ICC LUTs. Android may already have converted the original file.
     */
    private fun source(space: ColorSpace?): ColorSpace.Rgb? {
        if (space !is ColorSpace.Rgb || space.transferParameters == null) return null
        // Android's isWideGamut tests a geometric containment heuristic.
        // It can reject PRO_PHOTO_RGB despite its larger chromaticity area.
        // Recognised SDR spaces use the allowlist; retain the conservative
        // heuristic only for custom matrix / TRC input.
        if (space.id < 0 && !space.isWideGamut) return null
        if (space.id >= 0 && space.id !in sdrIds) return null
        if ((0..2).any { space.getMinValue(it) != 0f || space.getMaxValue(it) != 1f }) return null
        return space
    }

    private val sdrIds by lazy {
        setOf(
            ColorSpace.Named.DISPLAY_P3, ColorSpace.Named.ADOBE_RGB, ColorSpace.Named.PRO_PHOTO_RGB,
            ColorSpace.Named.DCI_P3, ColorSpace.Named.BT2020,
        ).mapTo(HashSet()) { ColorSpace.get(it).id }
    }

    /** Preserve the decoder's recognised primaries if the codec can honour them. */
    fun request(bounds: BitmapFactory.Options, actual: BitmapFactory.Options) {
        source(bounds.outColorSpace)?.let { actual.inPreferredColorSpace = it }
    }

    /** No global profile cache: a custom matrix may have the same Android id/name as another. */
    fun table(space: ColorSpace?): FloatArray? {
        val rgb = source(space) ?: return null
        return try {
            val toD50 = ColorSpace.adapt(
                rgb, ColorSpace.ILLUMINANT_D50, ColorSpace.Adaptation.BRADFORD,
            ) as? ColorSpace.Rgb ?: return null
            val pro = ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB) as ColorSpace.Rgb
            val fromXyz = pro.inverseTransform
            val toXyz = toD50.transform
            // Both framework matrices are column-major. Keep signed contributions:
            // independent clipping before the three additions changes the hue.
            val matrix = FloatArray(9) { i ->
                val col = i / 3
                val row = i % 3
                fromXyz[row] * toXyz[3 * col] + fromXyz[row + 3] * toXyz[3 * col + 1] +
                    fromXyz[row + 6] * toXyz[3 * col + 2]
            }
            if (matrix.any { !it.isFinite() || abs(it) > 4f }) return null
            for (i in 0..2) {
                if (abs(matrix[i] + matrix[i + 3] + matrix[i + 6] - 1f) > .003f) return null
            }
            val transfer = rgb.eotf
            val linear = FloatArray(256) { transfer.applyAsDouble(it / 255.0).toFloat() }
            if (linear.any { !it.isFinite() } || abs(linear.first()) > .001f ||
                abs(linear.last() - 1f) > .001f || (1..255).any { linear[it] < linear[it - 1] }
            ) return null
            FloatArray(3 * 256 * 3) { i ->
                val sample = i / 3
                matrix[3 * (sample / 256) + i % 3] * linear[sample % 256]
            }
        } catch (_: IllegalArgumentException) {
            null // unsupported adaptation or malformed colour-space metadata
        }
    }
}

/**
 * Do not let a failed wide-gamut lock reach a second native pass with sRGB
 * coefficients. The caller retries via the platform from the very first row.
 */
@RequiresApi(30)
internal inline fun tryOpaqueWideBands(
    src: Bitmap,
    bandRows: Int,
    isCancelled: () -> Boolean,
    convert: (Int, Int, FloatArray) -> Boolean,
): Boolean {
    if (src.isRecycled) return false
    val terms = BitmapInputProfile.table(src.colorSpace) ?: return false
    return tryOpaqueRows(src, bandRows, isCancelled) { y, rows -> convert(y, rows, terms) }
}

/* Argentroom — protect camera greens before spectral reconstruction. GPLv3. */
package com.argentroom.app.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.abs

// Only ordinary photo decode/cache identities advance; RAW and HDR policy remain intact.
internal const val ORDINARY_PHOTO_ICC_CONTRACT = "sdr-icc-v2"

/**
 * Matrix/TRC RGB inputs only, using the profile of the actual decoded pixels.
 * Bitmap.getPixels exposes sRGB Ints, so mapping those Ints to ProPhoto would
 * silently discard part of a Display P3 or Adobe RGB negative's colour range.
 * This is a change of coordinates, never a correction of a film's hue.
 *
 * Keep framework ColorSpace references off the pre-26 path. Only the
 * private NDK reader requires API 30+ for bitmap flags; the framework
 * matrix/TRC math and colour-managed software strips do not.
 */
@RequiresApi(26)
internal object BitmapInputProfile {
    /**
     * The source is an opaque SDR 8-bit bitmap. No HDR EOTFs, extended ranges,
     * gain maps, alpha unpremultiplication or attempted interpretation of
     * arbitrary ICC LUTs. Android may already have converted the original file.
     */
    private fun source(
        space: ColorSpace?, allowAdobeEquivalent: Boolean, allowEciEquivalent: Boolean,
    ): ColorSpace.Rgb? {
        if (space !is ColorSpace.Rgb || space.transferParameters == null) return null
        // Android's isWideGamut tests a geometric containment heuristic.
        // It can reject PRO_PHOTO_RGB despite its larger chromaticity area.
        // Recognised SDR spaces use the allowlist; retain the conservative
        // heuristic only for custom matrix / TRC input.
        // Some valid Adobe RGB-compatible ICCs are exposed as custom
        // D50-adapted matrix/TRC profiles. Their rounded primaries may fail
        // the platform's triangle containment heuristic. Accept only
        // numerically matching Adobe RGB equivalents in that case, not a
        // name, EXIF hint or original-file profile substituted for these pixels.
        if (space.id < 0 && !space.isWideGamut &&
            !(Build.VERSION.SDK_INT >= 28 &&
                ((allowAdobeEquivalent && nearAdobeRgb(space)) ||
                    (allowEciEquivalent && nearEciRgbV2(space))))
        ) return null
        if (space.id >= 0 && space.id !in sdrIds) return null
        if ((0..2).any { space.getMinValue(it) != 0f || space.getMaxValue(it) != 1f }) return null
        return space
    }

    private fun nearAdobeRgb(space: ColorSpace.Rgb): Boolean = try {
        val reference = ColorSpace.get(ColorSpace.Named.ADOBE_RGB) as ColorSpace.Rgb
        fun adapted(rgb: ColorSpace.Rgb): FloatArray? =
            (ColorSpace.adapt(rgb, ColorSpace.ILLUMINANT_D50, ColorSpace.Adaptation.BRADFORD) as? ColorSpace.Rgb)?.transform
        val observed = adapted(space)
        val expected = adapted(reference)
        observed != null && expected != null && observed.size == expected.size &&
            observed.indices.all { abs(observed[it] - expected[it]) <= .003f } &&
            (0..16).all { i ->
                abs(space.eotf.applyAsDouble(i/16.0) - reference.eotf.applyAsDouble(i/16.0)) <= .002
            }
    } catch (_: IllegalArgumentException) {
        false
    }

    /**
     * ISO 22028-4.2 eciRGB (2008), D50, L* encoding. Its red extends
     * outside sRGB but its blue primary does not enclose the sRGB triangle:
     * Android's isWideGamut therefore rejects it. Match the ACTUAL decoded
     * matrix and every 8-bit transfer code to the published encoding, not
     * an ICC/EXIF name. These reference values are admission tests ONLY;
     * pixel conversion still uses the framework's observed matrix/TRC.
     * https://registry.color.org/rgb-registry/ecirgb
     */
    private fun nearEciRgbV2(space: ColorSpace.Rgb): Boolean = try {
        val adapted = ColorSpace.adapt(
            space, ColorSpace.ILLUMINANT_D50, ColorSpace.Adaptation.BRADFORD,
        ) as? ColorSpace.Rgb
        val observed = adapted?.transform
        val reference = floatArrayOf(
            .65024589f, .32030214f, 0f,
            .17804728f, .60202910f, .06781744f,
            .13590683f, .07766875f, .75708256f,
        )
        observed != null && observed.size == reference.size &&
            observed.indices.all { abs(observed[it] - reference[it]) <= .003f } &&
            (0..255).all { i ->
                val code = i / 255.0
                val t = (code + .16) / 1.16
                val expected = if (code > .08) t * t * t else code / 9.033
                abs(space.eotf.applyAsDouble(code) - expected) <= .002
            }
    } catch (_: IllegalArgumentException) {
        false
    }

    private val sdrIds by lazy {
        setOf(
            ColorSpace.Named.DISPLAY_P3, ColorSpace.Named.ADOBE_RGB, ColorSpace.Named.PRO_PHOTO_RGB,
            ColorSpace.Named.DCI_P3, ColorSpace.Named.BT2020,
        ).mapTo(HashSet()) { ColorSpace.get(it).id }
    }

    /** Preserve the decoder's recognised primaries if the codec can honour them. */
    fun request(
        bounds: BitmapFactory.Options,
        actual: BitmapFactory.Options,
        allowAdobeEquivalent: Boolean = true,
        allowEciEquivalent: Boolean = false,
    ) {
        source(bounds.outColorSpace, allowAdobeEquivalent, allowEciEquivalent)?.let { actual.inPreferredColorSpace = it }
    }

    /** No global profile cache: a custom matrix may have the same Android id/name as another. */
    fun table(
        space: ColorSpace?, allowAdobeEquivalent: Boolean = true, allowEciEquivalent: Boolean = false,
    ): FloatArray? {
        val rgb = source(space, allowAdobeEquivalent, allowEciEquivalent) ?: return null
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
    allowEciEquivalent: Boolean = false,
    convert: (Int, Int, FloatArray) -> Boolean,
): Boolean {
    if (src.isRecycled || (Build.VERSION.SDK_INT >= 34 && src.hasGainmap())) return false
    val terms = BitmapInputProfile.table(src.colorSpace, allowEciEquivalent = allowEciEquivalent) ?: return false
    return tryOpaqueRows(src, bandRows, isCancelled) { y, rows -> convert(y, rows, terms) }
}


/**
 * Bounded read-only wide SDR fallback. Each strip is copied at 1:1 into
 * a like-tagged bitmap by EncodedBitmapRows, then copied as raw bytes to
 * a plain strip. No full-frame pixel array or shared source retagging;
 * all RGB samples use the same Float products/add order as the former
 * getColor-per-pixel fallback and native reader.
 *
 * The caller may restart at row zero on any refusal. Never use this
 * shortcut with a gain map, nonopaque or unfamiliar input profile.
 */
@RequiresApi(26)
internal fun convertOpaqueWideSdrBands(
    src: Bitmap, target: java.nio.FloatBuffer, terms: FloatArray,
    isCancelled: () -> Boolean,
    onReadNanos: (Long) -> Unit = {},
): Boolean {
    if (src.isRecycled || src.hasAlpha() || src.config != Bitmap.Config.ARGB_8888 ||
        (android.os.Build.VERSION.SDK_INT >= 34 && src.hasGainmap()) ||
        terms.size != 3*256*3) return false
    val w = src.width
    val h = src.height
    if (w <= 0 || h <= 0 || w.toLong()*h*3 > target.remaining()) return false
    return try {
        val rowCount = encodedBandRows(w,h)
        val encoded = IntArray(w*rowCount)
        val linear = FloatArray(w*rowCount*3)
        val out = target.duplicate()
        withEncodedBitmapRows(src) { rows ->
            var y = 0
            while (y < h) {
                if (isCancelled()) throw java.util.concurrent.CancellationException("profile band conversion cancelled")
                val n = minOf(rowCount,h-y)
                val readStart = System.nanoTime()
                rows.readBand(y,encoded,n)
                onReadNanos(System.nanoTime() - readStart)
                var i = 0
                for (k in 0 until w*n) {
                    val argb = encoded[k]
                    check(argb ushr 24 == 255) { "opaque profile strip returned transparent samples" }
                    val r = (argb ushr 16) and 255
                    val g = (argb ushr 8) and 255
                    val b = argb and 255
                    for (c in 0..2) linear[i++] = terms[3*r+c] + terms[3*(256+g)+c] + terms[3*(512+b)+c]
                }
                out.put(linear,0,w*n*3)
                y += n
            }
        }
        if (isCancelled()) throw java.util.concurrent.CancellationException("profile band conversion cancelled")
        true
    } catch (cancelled: java.util.concurrent.CancellationException) {
        throw cancelled
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: IllegalStateException) {
        false
    } catch (_: LinkageError) {
        false
    } catch (_: OutOfMemoryError) {
        false
    }
}

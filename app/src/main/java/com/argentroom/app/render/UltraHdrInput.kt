/*
 * Argentroom for Android — API 34+ Ultra HDR input gainmap reconstruction. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Reconstructs scene-linear ProPhoto RGB from an SDR base Bitmap paired with its
 * Android Gainmap (JPEG/R / Ultra HDR) so highlight headroom above SDR 1.0 survives
 * import into the spectral film engine instead of silently clipping at sRGB 255.
 */
package com.argentroom.app.render

import android.graphics.Bitmap
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import kotlin.math.ln
import kotlin.math.pow

/** Pure gainmap metadata copied out of [android.graphics.Gainmap] for JVM testability. */
internal data class GainMapParams(
    val ratioMin: FloatArray,
    val ratioMax: FloatArray,
    val gamma: FloatArray,
    val epsilonSdr: FloatArray,
    val epsilonHdr: FloatArray,
    val displayRatioForFullHdr: Float,
    val minDisplayRatioForHdrTransition: Float,
) {
    val logMin: FloatArray = FloatArray(ratioMin.size) { c ->
        (ln(ratioMin[c].toDouble()) / LN2).toFloat()
    }
    val logMax: FloatArray = FloatArray(ratioMax.size) { c ->
        (ln(ratioMax[c].toDouble()) / LN2).toFloat()
    }
    fun isUsable(): Boolean {
        if (ratioMin.size != 3 || ratioMax.size != 3 || gamma.size != 3 ||
            epsilonSdr.size != 3 || epsilonHdr.size != 3
        ) return false
        if (!displayRatioForFullHdr.isFinite() || displayRatioForFullHdr <= 1.001f) return false
        if (!minDisplayRatioForHdrTransition.isFinite()) return false
        var hasDynamicRange = false
        for (c in 0..2) {
            val rMin = ratioMin[c]
            val rMax = ratioMax[c]
            val gm = gamma[c]
            if (!rMin.isFinite() || !rMax.isFinite() || !gm.isFinite() ||
                !epsilonSdr[c].isFinite() || !epsilonHdr[c].isFinite()
            ) return false
            if (rMin <= 0f || rMax <= 0f || gm <= 0f) return false
            if (rMax > 1.001f || rMin < 0.999f) hasDynamicRange = true
        }
        return hasDynamicRange
    }

    companion object {
        private const val LN2 = 0.6931471805599453
    }
}

internal class ExtractedGainMap(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val singleChannel: Boolean,
    val params: GainMapParams,
)

/** Reconstruct one linear HDR channel sample from linear SDR and normalized gain [0, 1]. */
internal fun reconstructHdrChannel(
    sdrLinear: Float,
    gainSample01: Float,
    logMin: Float,
    logMax: Float,
    gamma: Float,
    epsSdr: Float,
    epsHdr: Float,
): Float {
    val g = gainSample01.coerceIn(0f, 1f)
    // Android Gainmap.getGamma() is already the decoding exponent (W = 1).
    val recovered = if (gamma == 1f) g else g.toDouble().pow(gamma.toDouble()).toFloat()
    val logBoost = logMin * (1f - recovered) + logMax * recovered
    val boost = 2.0.pow(logBoost.toDouble()).toFloat()
    return (((sdrLinear.coerceAtLeast(0f) + epsSdr) * boost) - epsHdr).coerceIn(0f, 64f)
}

/** Bilinearly sample a packed gainmap pixel grid at normalized coordinates `(u, v)`. */
internal fun sampleBilinearGain(
    gainPixels: IntArray,
    gw: Int,
    gh: Int,
    singleChannel: Boolean,
    u: Float,
    v: Float,
    outRgb: FloatArray,
) {
    val fx = (u * gw - 0.5f).coerceIn(0f, (gw - 1).toFloat())
    val fy = (v * gh - 0.5f).coerceIn(0f, (gh - 1).toFloat())
    val x0 = fx.toInt()
    val y0 = fy.toInt()
    val x1 = if (x0 + 1 < gw) x0 + 1 else x0
    val y1 = if (y0 + 1 < gh) y0 + 1 else y0
    val tx = fx - x0
    val ty = fy - y0
    val itx = 1f - tx
    val ity = 1f - ty
    val w00 = itx * ity
    val w10 = tx * ity
    val w01 = itx * ty
    val w11 = tx * ty

    val row0 = y0 * gw
    val row1 = y1 * gw
    val p00 = gainPixels[row0 + x0]
    val p10 = gainPixels[row0 + x1]
    val p01 = gainPixels[row1 + x0]
    val p11 = gainPixels[row1 + x1]
    val inv255 = 1f / 255f

    if (singleChannel) {
        val g00 = (p00 ushr 24) and 0xFF
        val g10 = (p10 ushr 24) and 0xFF
        val g01 = (p01 ushr 24) and 0xFF
        val g11 = (p11 ushr 24) and 0xFF
        val g = (w00 * g00 + w10 * g10 + w01 * g01 + w11 * g11) * inv255
        outRgb[0] = g
        outRgb[1] = g
        outRgb[2] = g
    } else {
        outRgb[0] = (w00 * ((p00 shr 16) and 0xFF) + w10 * ((p10 shr 16) and 0xFF) +
            w01 * ((p01 shr 16) and 0xFF) + w11 * ((p11 shr 16) and 0xFF)) * inv255
        outRgb[1] = (w00 * ((p00 shr 8) and 0xFF) + w10 * ((p10 shr 8) and 0xFF) +
            w01 * ((p01 shr 8) and 0xFF) + w11 * ((p11 shr 8) and 0xFF)) * inv255
        outRgb[2] = (w00 * (p00 and 0xFF) + w10 * (p10 and 0xFF) +
            w01 * (p01 and 0xFF) + w11 * (p11 and 0xFF)) * inv255
    }
}

/** Convert one horizontal band of sRGB Int pixels into scene-linear ProPhoto RGB with gainmap HDR headroom. */
internal fun convertSdrBandWithGainMap(
    rowPix: IntArray,
    width: Int,
    rows: Int,
    yStart: Int,
    totalHeight: Int,
    gainPixels: IntArray,
    gw: Int,
    gh: Int,
    singleChannel: Boolean,
    params: GainMapParams,
    srgbLut: FloatArray,
    srgbToProPhoto: FloatArray,
    outBand: FloatArray,
    // Optional native linear RGB in the source primaries, overwritten in place.
    linearBase: Boolean = false,
) {
    val logMin = params.logMin
    val logMax = params.logMax
    val gamma = params.gamma
    val epsSdr = params.epsilonSdr
    val epsHdr = params.epsilonHdr
    val invW = 1f / width
    val invH = 1f / totalHeight
    val gainSample = FloatArray(3)
    var k = 0
    var o = 0
    for (yOffset in 0 until rows) {
        val v = (yStart + yOffset + 0.5f) * invH
        for (x in 0 until width) {
            val u = (x + 0.5f) * invW
            val argb = if (linearBase) 0 else rowPix[k++]
            val rl = if (linearBase) outBand[o + 0] else srgbLut[(argb shr 16) and 0xFF]
            val gl = if (linearBase) outBand[o + 1] else srgbLut[(argb shr 8) and 0xFF]
            val bl = if (linearBase) outBand[o + 2] else srgbLut[argb and 0xFF]
            sampleBilinearGain(gainPixels, gw, gh, singleChannel, u, v, gainSample)
            val hr = reconstructHdrChannel(rl, gainSample[0], logMin[0], logMax[0], gamma[0], epsSdr[0], epsHdr[0])
            val hg = reconstructHdrChannel(gl, gainSample[1], logMin[1], logMax[1], gamma[1], epsSdr[1], epsHdr[1])
            val hb = reconstructHdrChannel(bl, gainSample[2], logMin[2], logMax[2], gamma[2], epsSdr[2], epsHdr[2])
            outBand[o] = srgbToProPhoto[0] * hr + srgbToProPhoto[1] * hg + srgbToProPhoto[2] * hb
            outBand[o + 1] = srgbToProPhoto[3] * hr + srgbToProPhoto[4] * hg + srgbToProPhoto[5] * hb
            outBand[o + 2] = srgbToProPhoto[6] * hr + srgbToProPhoto[7] * hg + srgbToProPhoto[8] * hb
            o += 3
        }
    }
}

internal fun unpackAlphaGain(bytes: ByteArray, width: Int, height: Int, stride: Int): IntArray {
    require(width > 0 && height > 0 && stride >= width && height <= bytes.size / stride)
    val pixels = IntArray(width * height)
    for (row in 0 until height) for (x in 0 until width) {
        pixels[row * width + x] = bytes[row * stride + x].toInt() shl 24
    }
    return pixels
}

/** Extract gainmap metadata and pixel array from an API 34+ Ultra HDR Bitmap, or null if absent/unusable. */
@RequiresApi(34)
internal fun tryExtractGainMap(src: Bitmap): ExtractedGainMap? = runCatching {
    if (src.isRecycled || !src.hasGainmap()) return null
    val gm = src.gainmap ?: return null
    val params = GainMapParams(
        ratioMin = gm.ratioMin,
        ratioMax = gm.ratioMax,
        gamma = gm.gamma,
        epsilonSdr = gm.epsilonSdr,
        epsilonHdr = gm.epsilonHdr,
        displayRatioForFullHdr = gm.displayRatioForFullHdr,
        minDisplayRatioForHdrTransition = gm.minDisplayRatioForHdrTransition,
    )
    if (!params.isUsable()) return null
    val contents = gm.gainmapContents
    val gw = contents.width
    val gh = contents.height
    if (gw <= 0 || gh <= 0) return null
    val pixelCount = Math.multiplyExact(gw, gh)
    if (pixelCount > 64 * 1024 * 1024) return null

    if (contents.config == Bitmap.Config.ALPHA_8) {
        val buf = ByteBuffer.allocate(contents.byteCount)
        contents.copyPixelsToBuffer(buf)
        val bytes = buf.array()
        val pixels = unpackAlphaGain(bytes, gw, gh, contents.rowBytes)
        ExtractedGainMap(pixels, gw, gh, singleChannel = true, params = params)
    } else {
        val soft = if (contents.config == Bitmap.Config.HARDWARE) {
            contents.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            contents
        }
        try {
            val pixels = IntArray(pixelCount)
            soft.getPixels(pixels, 0, gw, 0, 0, gw, gh)
            ExtractedGainMap(pixels, gw, gh, singleChannel = false, params = params)
        } finally {
            if (soft !== contents) soft.recycle()
        }
    }
}.getOrNull()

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
        if (!minDisplayRatioForHdrTransition.isFinite()||minDisplayRatioForHdrTransition<1f||
            minDisplayRatioForHdrTransition>displayRatioForFullHdr) return false
        var hasDynamicRange = false
        for (c in 0..2) {
            val rMin = ratioMin[c]
            val rMax = ratioMax[c]
            val gm = gamma[c]
            if (!rMin.isFinite() || !rMax.isFinite() || !gm.isFinite() ||
                !epsilonSdr[c].isFinite() || !epsilonHdr[c].isFinite()
            ) return false
            if (rMin <= 0f || rMax < rMin || gm <= 0f) return false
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
    val alphaPlane: AlphaGainPlane? = null,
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
    return applyGainBoost(sdrLinear, gainBoost(gainSample01, logMin, logMax, gamma), epsSdr, epsHdr)
}

private fun gainBoost(gainSample01: Float, logMin: Float, logMax: Float, gamma: Float): Float {
    val g = gainSample01.coerceIn(0f, 1f)
    // Android Gainmap.getGamma() is already the decoding exponent (W = 1).
    val recovered = if (gamma == 1f) g else g.toDouble().pow(gamma.toDouble()).toFloat()
    val logBoost = logMin * (1f - recovered) + logMax * recovered
    return 2.0.pow(logBoost.toDouble()).toFloat()
}

/** Bounded exact memo of a single scalar *Float code*. No quantization,
 * approximate exp2, or cross-image sharing. Every miss runs the original
 * expression. Offset/epsilon arithmetic still happens per channel. */
private class SharedScalarBoostMemo(
    private val logMin: Float, private val logMax: Float, private val gamma: Float,
) {
    private val key = IntArray(4096) { 0x7fc00000 }
    private val value = FloatArray(key.size)

    fun boost(g: Float): Float {
        val bits = g.toRawBits()
        val slot = (bits xor (bits ushr 11) xor (bits ushr 20)) and (key.size - 1)
        if (key[slot] == bits) return value[slot]
        val result = gainBoost(g, logMin, logMax, gamma)
        key[slot] = bits
        value[slot] = result
        return result
    }
}

private fun applyGainBoost(sdrLinear: Float, boost: Float, epsSdr: Float, epsHdr: Float): Float =
    (((sdrLinear.coerceAtLeast(0f) + epsSdr) * boost) - epsHdr).coerceIn(0f, 64f)

// Only the identical scalar transfer is shared. A mono gainmap can still carry
// different decoding curves/epsilons per channel; those must never be averaged.
private fun FloatArray.identical3(): Boolean =
    size == 3 && this[0].toRawBits() == this[1].toRawBits() &&
        this[0].toRawBits() == this[2].toRawBits()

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

/** Owns the exact copied ALPHA_8 codes including Android row padding.
 * Unlike packed RGB, a single sample needs only one byte, not four. */
internal class AlphaGainPlane(
    val bytes: ByteArray, val width: Int, val height: Int, val stride: Int,
) {
    init {
        require(width > 0 && height > 0 && stride >= width && height <= bytes.size / stride)
    }
}

private fun sampleMonoGainAt(
    gainPixels: IntArray, alpha: AlphaGainPlane?,
    row0: Int, row1: Int, x0: Int, x1: Int,
    tx: Float, itx: Float, ty: Float, ity: Float,
): Float {
    val w00 = itx * ity
    val w10 = tx * ity
    val w01 = itx * ty
    val w11 = tx * ty
    val g00: Int
    val g10: Int
    val g01: Int
    val g11: Int
    if (alpha != null) {
        val bytes = alpha.bytes
        g00 = bytes[row0 + x0].toInt() and 255
        g10 = bytes[row0 + x1].toInt() and 255
        g01 = bytes[row1 + x0].toInt() and 255
        g11 = bytes[row1 + x1].toInt() and 255
    } else {
        g00 = (gainPixels[row0 + x0] ushr 24) and 255
        g10 = (gainPixels[row0 + x1] ushr 24) and 255
        g01 = (gainPixels[row1 + x0] ushr 24) and 255
        g11 = (gainPixels[row1 + x1] ushr 24) and 255
    }
    return (w00 * g00 + w10 * g10 + w01 * g01 + w11 * g11) * (1f / 255f)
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
    alphaPlane: AlphaGainPlane? = null,
    // Internal A/B switch: preserve the exact existing branch as a bit oracle.
    allowScalarMemo: Boolean = true,
) {
    require(alphaPlane == null || (singleChannel && alphaPlane.width == gw && alphaPlane.height == gh))
    val logMin = params.logMin
    val logMax = params.logMax
    val gamma = params.gamma
    val epsSdr = params.epsilonSdr
    val epsHdr = params.epsilonHdr
    val invW = 1f / width
    val invH = 1f / totalHeight
    val gainSample = FloatArray(3)
    val sharedBoost = singleChannel && logMin.identical3() && logMax.identical3() && gamma.identical3()
    val memo = if (allowScalarMemo && sharedBoost && width.toLong() * rows >= 16_384)
        SharedScalarBoostMemo(logMin[0], logMax[0], gamma[0]) else null
    // Horizontal coordinates are identical in every row of this band. Cache
    // just the original Float coordinates and integer neighbours (12 B/column).
    // Bilinear sums below retain the original multiplication and addition order.
    // RGB maps retain the prior sampler instead of changing its hot path.
    val columns = if (singleChannel) width else 0
    val x0s = IntArray(columns)
    val x1s = IntArray(columns)
    val txs = FloatArray(columns)
    for (x in 0 until columns) {
        val u = (x + 0.5f) * invW
        val fx = (u * gw - 0.5f).coerceIn(0f, (gw - 1).toFloat())
        val x0 = fx.toInt()
        x0s[x] = x0
        x1s[x] = if (x0 + 1 < gw) x0 + 1 else x0
        txs[x] = fx - x0
    }
    var k = 0
    var o = 0
    for (yOffset in 0 until rows) {
        val v = (yStart + yOffset + 0.5f) * invH
        val fy = (v * gh - 0.5f).coerceIn(0f, (gh - 1).toFloat())
        val y0 = fy.toInt()
        val y1 = if (y0 + 1 < gh) y0 + 1 else y0
        val ty = fy - y0
        val ity = 1f - ty
        val stride = alphaPlane?.stride ?: gw
        val row0 = y0 * stride
        val row1 = y1 * stride
        for (x in 0 until width) {
            val argb = if (linearBase) 0 else rowPix[k++]
            val rl = if (linearBase) outBand[o + 0] else srgbLut[(argb shr 16) and 0xFF]
            val gl = if (linearBase) outBand[o + 1] else srgbLut[(argb shr 8) and 0xFF]
            val bl = if (linearBase) outBand[o + 2] else srgbLut[argb and 0xFF]
            if (singleChannel) {
                val tx = txs[x]
                val g = sampleMonoGainAt(gainPixels, alphaPlane, row0, row1, x0s[x], x1s[x], tx, 1f - tx, ty, ity)
                gainSample[0] = g
                gainSample[1] = g
                gainSample[2] = g
            } else {
                val u = (x + 0.5f) * invW
                sampleBilinearGain(gainPixels, gw, gh, false, u, v, gainSample)
            }
            val hr: Float
            val hg: Float
            val hb: Float
            if (sharedBoost) {
                val boost = if (memo != null) memo.boost(gainSample[0])
                    else gainBoost(gainSample[0], logMin[0], logMax[0], gamma[0])
                hr = applyGainBoost(rl, boost, epsSdr[0], epsHdr[0])
                hg = applyGainBoost(gl, boost, epsSdr[1], epsHdr[1])
                hb = applyGainBoost(bl, boost, epsSdr[2], epsHdr[2])
            } else {
                hr = reconstructHdrChannel(rl, gainSample[0], logMin[0], logMax[0], gamma[0], epsSdr[0], epsHdr[0])
                hg = reconstructHdrChannel(gl, gainSample[1], logMin[1], logMax[1], gamma[1], epsSdr[1], epsHdr[1])
                hb = reconstructHdrChannel(bl, gainSample[2], logMin[2], logMax[2], gamma[2], epsSdr[2], epsHdr[2])
            }
            outBand[o] = srgbToProPhoto[0] * hr + srgbToProPhoto[1] * hg + srgbToProPhoto[2] * hb
            outBand[o + 1] = srgbToProPhoto[3] * hr + srgbToProPhoto[4] * hg + srgbToProPhoto[5] * hb
            outBand[o + 2] = srgbToProPhoto[6] * hr + srgbToProPhoto[7] * hg + srgbToProPhoto[8] * hb
            o += 3
        }
    }
}

/** Gain-map RGB samples are data, not display colors. The platform spec
 * ignores the gainmap bitmap's color space; preserve the raw RGBA8 codes. */
internal fun unpackRgbGain(bytes: ByteArray, width: Int, height: Int, stride: Int): IntArray {
    require(width > 0 && height > 0 && stride.toLong() >= width.toLong() * 4 &&
        stride.toLong() * height <= bytes.size)
    val out = IntArray(Math.multiplyExact(width, height))
    for (y in 0 until height) for (x in 0 until width) {
        val i = y * stride + x * 4
        out[y * width + x] = (0xff shl 24) or ((bytes[i].toInt() and 255) shl 16) or
            ((bytes[i+1].toInt() and 255) shl 8) or (bytes[i+2].toInt() and 255)
    }
    return out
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
internal fun tryExtractGainMap(src: Bitmap,maxScratchBytes:Long=Long.MAX_VALUE): ExtractedGainMap? = runCatching {
    if (src.isRecycled || !src.hasGainmap()) return null
    // Gain is applied in the base image's linear RGB gamut. If the
    // platform's getPixels would instead gamut-convert an unsupported RGB
    // image to sRGB, applying per-channel gains in that new gamut is wrong.
    val baseSpace=src.colorSpace?:return null
    val srgb=baseSpace==android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
    if(src.config!=Bitmap.Config.ARGB_8888||src.hasAlpha()||
        (!srgb&&BitmapInputProfile.table(baseSpace)==null))return null
    val gm = src.gainmap ?: return null
    if (android.os.Build.VERSION.SDK_INT >= 36) {
        if (gm.gainmapDirection != android.graphics.Gainmap.GAINMAP_DIRECTION_SDR_TO_HDR) return null
        val other = gm.alternativeImagePrimaries
        val base = src.colorSpace
        if (other != null && (other !is android.graphics.ColorSpace.Rgb ||
            base !is android.graphics.ColorSpace.Rgb ||
            !other.primaries.contentEquals(base.primaries) ||
            !other.whitePoint.contentEquals(base.whitePoint))) return null
    }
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
    // Actual extraction's transient ownership: packed RGB bytes + IntArray,
    // plus a software copy for a hardware-backed gain plane. A base-only
    // preview must not allocate an arbitrarily large plane just to show a
    // setting. The existing actual HDR path keeps its prior size ceiling.
    val scratch=if(contents.config==Bitmap.Config.ALPHA_8)contents.byteCount.toLong()
        else contents.byteCount.toLong()+pixelCount.toLong()*4L+
            if(contents.config==Bitmap.Config.HARDWARE)pixelCount.toLong()*4L else 0L
    if(scratch>maxScratchBytes)return null

    if (contents.config == Bitmap.Config.ALPHA_8) {
        val buf = ByteBuffer.allocate(contents.byteCount)
        contents.copyPixelsToBuffer(buf)
        val bytes = buf.array()
        val alpha = AlphaGainPlane(bytes, gw, gh, contents.rowBytes)
        ExtractedGainMap(IntArray(0), gw, gh, singleChannel = true, params = params, alphaPlane = alpha)
    } else {
        val soft = if (contents.config == Bitmap.Config.HARDWARE) {
            contents.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            contents
        }
        try {
            if (soft.config != Bitmap.Config.ARGB_8888) return null
            val raw = ByteBuffer.allocate(soft.byteCount)
            soft.copyPixelsToBuffer(raw)
            val pixels = unpackRgbGain(raw.array(), gw, gh, soft.rowBytes)
            ExtractedGainMap(pixels, gw, gh, singleChannel = false, params = params)
        } finally {
            if (soft !== contents) soft.recycle()
        }
    }
}.getOrNull()

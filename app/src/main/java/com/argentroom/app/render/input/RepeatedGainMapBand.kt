// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import kotlin.math.pow

// Exact Ultra HDR optimization for maps with repeated spatial gain codes.
// This path memoizes the original floating-point transfer, never quantizes
// gain samples or changes colour-space, epsilon or headroom policy.

private fun gainBoost(gainSample01: Float, logMin: Float, logMax: Float, gamma: Float): Float {
    val g = gainSample01.coerceIn(0f, 1f)
    // Android Gainmap.getGamma() is already the decoding exponent (W = 1).
    val recovered = if (gamma == 1f) g else g.toDouble().pow(gamma.toDouble()).toFloat()
    val logBoost = logMin * (1f - recovered) + logMax * recovered
    return 2.0.pow(logBoost.toDouble()).toFloat()
}

private fun applyGainBoost(sdrLinear: Float, boost: Float, epsSdr: Float, epsHdr: Float): Float =
    (((sdrLinear.coerceAtLeast(0f) + epsSdr) * boost) - epsHdr).coerceIn(0f, 64f)

// Only the identical scalar transfer is shared. A mono gainmap can still carry
// different decoding curves/epsilons per channel; those must never be averaged.
private fun FloatArray.identical3(): Boolean =
    size == 3 && this[0].toRawBits() == this[1].toRawBits() &&
        this[0].toRawBits() == this[2].toRawBits()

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

/** Source-grid x coordinates are shared by every row and conversion band.
 * Store the original Float fractions, never a quantized approximation. */
internal class GainMapColumnPlan(val width: Int, val gainWidth: Int) {
    init { require(width > 0 && gainWidth > 0) }
    val x0 = IntArray(width)
    val x1 = IntArray(width)
    val tx = FloatArray(width)
    val itx = FloatArray(width)
    init {
        val invW = 1f / width
        for (x in 0 until width) {
            val u = (x + 0.5f) * invW
            val fx = (u * gainWidth - 0.5f).coerceIn(0f, (gainWidth - 1).toFloat())
            val base = fx.toInt()
            x0[x] = base
            x1[x] = if (base + 1 < gainWidth) base + 1 else base
            tx[x] = fx - base
            itx[x] = 1f - tx[x]
        }
    }
}

private fun sampleRgbGainAt(gainPixels: IntArray, row0: Int, row1: Int,
    x0: Int, x1: Int, tx: Float, itx: Float, ty: Float, ity: Float, out: FloatArray) {
    val w00 = itx * ity
    val w10 = tx * ity
    val w01 = itx * ty
    val w11 = tx * ty
    val p00 = gainPixels[row0 + x0]
    val p10 = gainPixels[row0 + x1]
    val p01 = gainPixels[row1 + x0]
    val p11 = gainPixels[row1 + x1]
    val inv255 = 1f / 255f
    out[0] = (w00 * ((p00 shr 16) and 255) + w10 * ((p10 shr 16) and 255) +
        w01 * ((p01 shr 16) and 255) + w11 * ((p11 shr 16) and 255)) * inv255
    out[1] = (w00 * ((p00 shr 8) and 255) + w10 * ((p10 shr 8) and 255) +
        w01 * ((p01 shr 8) and 255) + w11 * ((p11 shr 8) and 255)) * inv255
    out[2] = (w00 * (p00 and 255) + w10 * (p10 and 255) +
        w01 * (p01 and 255) + w11 * (p11 and 255)) * inv255
}

/** Cheap conservative spatial-repeat evidence from the actual gain codes.
 * High-entropy maps never pay the mathematical memo's lookup cost. The
 * maximum number of comparisons is bounded independently of file size. */
internal fun gainMapRepeatEvidence(
    gainPixels: IntArray, width: Int, height: Int, singleChannel: Boolean,
    alpha: AlphaGainPlane? = null,
): Boolean {
    val count = width.toLong() * height
    if (width <= 0 || height <= 0 || count > Int.MAX_VALUE) return false
    if (alpha != null) {
        if (!singleChannel || alpha.width != width || alpha.height != height) return false
    } else if (count > gainPixels.size) return false
    if (count == 1L) return true
    val step = ((count + 4095L) / 4096L).toInt()
    fun code(x: Int, y: Int): Int =
        if (alpha != null) alpha.bytes[y * alpha.stride + x].toInt() and 255
        else if (singleChannel) gainPixels[y * width + x] ushr 24
        else gainPixels[y * width + x] and 0xffffff
    var matches = 0
    var examined = 0
    var i = 0L
    while (i < count) {
        val x = (i % width).toInt()
        val y = (i / width).toInt()
        val sample = code(x, y)
        val neighbor = when {
            x + 1 < width -> code(x + 1, y)
            y + 1 < height -> code(x, y + 1)
            x > 0 -> code(x - 1, y)
            else -> code(x, y - 1)
        }
        if (sample == neighbor) matches++
        examined++
        i += step
    }
    return examined > 0 && matches * 4 >= examined
}

private class ExactGainBoostMemo(
    private val logMin: Float, private val logMax: Float, private val gamma: Float,
) {
    private val keys = IntArray(2048) { Int.MIN_VALUE }
    private val values = FloatArray(keys.size)
    private var lookups = 0
    private var hits = 0
    private var enabled = true

    fun boost(sample: Float): Float {
        if (!enabled) return gainBoost(sample, logMin, logMax, gamma)
        val bits = sample.toRawBits()
        if (bits == Int.MIN_VALUE) return gainBoost(sample, logMin, logMax, gamma)
        val h = bits xor (bits ushr 16)
        val slot = (h * -1640531527) ushr 21
        val result: Float
        if (keys[slot] == bits) {
            result = values[slot]
            hits++
        } else {
            result = gainBoost(sample, logMin, logMax, gamma)
            keys[slot] = bits
            values[slot] = result
        }
        if (++lookups == 4096) {
            if (hits < 512) enabled = false
            lookups = 0
            hits = 0
        }
        return result
    }
}

/** Convert one horizontal band of sRGB Int pixels into scene-linear ProPhoto RGB with gainmap HDR headroom. */
internal fun convertRepeatedGainMapBand(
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
    columns: GainMapColumnPlan,
) {
    require(alphaPlane == null || (singleChannel && alphaPlane.width == gw && alphaPlane.height == gh))
    require(columns.width == width && columns.gainWidth == gw)
    val logMin = params.logMin
    val logMax = params.logMax
    val gamma = params.gamma
    val epsSdr = params.epsilonSdr
    val epsHdr = params.epsilonHdr
    val invH = 1f / totalHeight
    val gainSample = FloatArray(3)
    val sharedBoost = singleChannel && logMin.identical3() && logMax.identical3() && gamma.identical3()
    val boostR = ExactGainBoostMemo(logMin[0], logMax[0], gamma[0])
    val boostG = if (sharedBoost) boostR else ExactGainBoostMemo(logMin[1], logMax[1], gamma[1])
    val boostB = if (sharedBoost) boostR else ExactGainBoostMemo(logMin[2], logMax[2], gamma[2])
    // Both mono and RGB gain maps reuse the same exact coordinate plan.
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
                val g = sampleMonoGainAt(gainPixels, alphaPlane, row0, row1,
                    columns.x0[x], columns.x1[x], columns.tx[x], columns.itx[x], ty, ity)
                gainSample[0] = g
                gainSample[1] = g
                gainSample[2] = g
            } else {
                sampleRgbGainAt(gainPixels, row0, row1, columns.x0[x], columns.x1[x],
                    columns.tx[x], columns.itx[x], ty, ity, gainSample)
            }
            val hr: Float
            val hg: Float
            val hb: Float
            if (sharedBoost) {
                val boost = boostR.boost(gainSample[0])
                hr = applyGainBoost(rl, boost, epsSdr[0], epsHdr[0])
                hg = applyGainBoost(gl, boost, epsSdr[1], epsHdr[1])
                hb = applyGainBoost(bl, boost, epsSdr[2], epsHdr[2])
            } else {
                hr = applyGainBoost(rl, boostR.boost(gainSample[0]), epsSdr[0], epsHdr[0])
                hg = applyGainBoost(gl, boostG.boost(gainSample[1]), epsSdr[1], epsHdr[1])
                hb = applyGainBoost(bl, boostB.boost(gainSample[2]), epsSdr[2], epsHdr[2])
            }
            outBand[o] = srgbToProPhoto[0] * hr + srgbToProPhoto[1] * hg + srgbToProPhoto[2] * hb
            outBand[o + 1] = srgbToProPhoto[3] * hr + srgbToProPhoto[4] * hg + srgbToProPhoto[5] * hb
            outBand[o + 2] = srgbToProPhoto[6] * hr + srgbToProPhoto[7] * hg + srgbToProPhoto[8] * hb
            o += 3
        }
    }
}

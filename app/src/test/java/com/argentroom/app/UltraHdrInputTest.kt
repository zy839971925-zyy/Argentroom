// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.GainMapParams
import com.argentroom.app.render.convertSdrBandWithGainMap
import com.argentroom.app.render.reconstructHdrChannel
import com.argentroom.app.render.sampleBilinearGain
import com.argentroom.app.render.unpackAlphaGain
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltraHdrInputTest {
    private val srgbToProPhoto = floatArrayOf(
        0.5290825f, 0.3303437f, 0.1405738f,
        0.0982640f, 0.8734031f, 0.0283329f,
        0.0167029f, 0.1176946f, 0.8656026f,
    )
    private val srgbLut = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055) / 1.055).pow(2.4).toFloat()
    }

    private fun params(
        ratioMin: FloatArray = floatArrayOf(1f, 1f, 1f),
        ratioMax: FloatArray = floatArrayOf(4f, 4f, 4f),
        gamma: FloatArray = floatArrayOf(1f, 1f, 1f),
        epsSdr: FloatArray = floatArrayOf(0f, 0f, 0f),
        epsHdr: FloatArray = floatArrayOf(0f, 0f, 0f),
        displayFullHdr: Float = 4f,
        minTransition: Float = 1f,
    ) = GainMapParams(ratioMin, ratioMax, gamma, epsSdr, epsHdr, displayFullHdr, minTransition)

    @Test fun paddedRowsAndProfiledChannelsRespectAndroidGainMapOrder() {
        val packed = unpackAlphaGain(byteArrayOf(0, 64, -1, -1, -128, -1, 3, 7), 2, 2, 4)
        assertEquals(listOf(0, 64, 128, 255), packed.map { it ushr 24 })
        val band = floatArrayOf(.1f, .2f, .3f)
        val matrix = floatArrayOf(.8f, .2f, 0f, .2f, .8f, 0f, 0f, 0f, 1f)
        val p = params(gamma = floatArrayOf(2f, 1f, .5f))
        convertSdrBandWithGainMap(
            intArrayOf(), 1, 1, 0, 1, intArrayOf(0xff400040.toInt()), 1, 1,
            false, p, srgbLut, matrix, band, linearBase = true,
        )
        val red = .1 * 4.0.pow((64.0 / 255).pow(2))
        assertEquals(.8 * red + .04, band[0].toDouble(), 1e-5)
        assertEquals(.2 * red + .16, band[1].toDouble(), 1e-5)
        assertEquals(.3 * 4.0.pow(kotlin.math.sqrt(64.0 / 255)), band[2].toDouble(), 1e-5)
        assertFalse(params(ratioMin = floatArrayOf(1f)).isUsable())
    }

    @Test fun neutralVsPlusTwoEvGainMapProducesExactFourXLinearProPhoto() {
        val w = 4
        val h = 2
        val basePix = IntArray(w * h) { (0xFF shl 24) or (200 shl 16) or (150 shl 8) or 100 }
        val zeroGain = IntArray(1) { 0 }
        val fullGain = IntArray(1) { 0xFF shl 24 }
        val p = params()

        val outNeutral = FloatArray(w * h * 3)
        val outHdr = FloatArray(w * h * 3)

        convertSdrBandWithGainMap(
            basePix, w, h, 0, h, zeroGain, 1, 1, singleChannel = true,
            p, srgbLut, srgbToProPhoto, outNeutral,
        )
        convertSdrBandWithGainMap(
            basePix, w, h, 0, h, fullGain, 1, 1, singleChannel = true,
            p, srgbLut, srgbToProPhoto, outHdr,
        )

        for (i in outNeutral.indices) {
            assertEquals("index=$i", outNeutral[i] * 4f, outHdr[i], 1e-4f)
        }
    }

    @Test fun threeChannelGainMapGammaAndEpsilonsReconstructAccurately() {
        val sdr = 0.25f
        val g = 0.25f
        val boosted = reconstructHdrChannel(
            sdrLinear = sdr,
            gainSample01 = g,
            logMin = 0f,
            logMax = 2f,
            gamma = 2f,
            epsSdr = 0.05f,
            epsHdr = 0.02f,
        )
        assertEquals((.30 * 4.0.pow(.25 * .25) - .02).toFloat(), boosted, 1e-5f)

        // Packed RGB gainmap pixel: R=255 (4x), G=0 (1x), B=255 (4x)
        val w = 1
        val h = 1
        val white = IntArray(1) { (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255 }
        val rgbGain = IntArray(1) { (0xFF shl 24) or (255 shl 16) or (0 shl 8) or 255 }
        val out = FloatArray(3)
        convertSdrBandWithGainMap(
            white, w, h, 0, h, rgbGain, 1, 1, singleChannel = false,
            params(), srgbLut, srgbToProPhoto, out,
        )
        val expectedR = srgbToProPhoto[0] * 4f + srgbToProPhoto[1] * 1f + srgbToProPhoto[2] * 4f
        val expectedG = srgbToProPhoto[3] * 4f + srgbToProPhoto[4] * 1f + srgbToProPhoto[5] * 4f
        val expectedB = srgbToProPhoto[6] * 4f + srgbToProPhoto[7] * 1f + srgbToProPhoto[8] * 4f
        assertEquals(expectedR, out[0], 1e-4f)
        assertEquals(expectedG, out[1], 1e-4f)
        assertEquals(expectedB, out[2], 1e-4f)
    }

    @Test fun bilinearSamplingSmoothlyInterpolatesQuarterResGainMap() {
        // 2x2 single-channel gainmap: top-left=0, top-right=255, bottom-left=0, bottom-right=255
        val gain = intArrayOf(
            0x00 shl 24, 0xFF shl 24,
            0x00 shl 24, 0xFF shl 24,
        )
        val sample = FloatArray(3)
        sampleBilinearGain(gain, 2, 2, singleChannel = true, u = 0.5f, v = 0.5f, outRgb = sample)
        assertEquals(0.5f, sample[0], 1e-4f)
        assertEquals(0.5f, sample[1], 1e-4f)
        assertEquals(0.5f, sample[2], 1e-4f)

        sampleBilinearGain(gain, 2, 2, singleChannel = true, u = 0.25f, v = 0.5f, outRgb = sample)
        assertEquals(0f, sample[0], 1e-4f)
        sampleBilinearGain(gain, 2, 2, singleChannel = true, u = 0.75f, v = 0.5f, outRgb = sample)
        assertEquals(1f, sample[0], 1e-4f)
    }

    @Test fun neutralOrInvalidParamsAreRejected() {
        assertTrue(params().isUsable())
        // Neutral 1..1 gainmap adds zero HDR headroom.
        assertFalse(params(ratioMin = floatArrayOf(1f, 1f, 1f), ratioMax = floatArrayOf(1f, 1f, 1f)).isUsable())
        // displayRatioForFullHdr <= 1.0 cannot apply boost.
        assertFalse(params(displayFullHdr = 1f).isUsable())
        // NaN, negative, or zero gamma/ratios rejected.
        assertFalse(params(gamma = floatArrayOf(Float.NaN, 1f, 1f)).isUsable())
        assertFalse(params(gamma = floatArrayOf(0f, 1f, 1f)).isUsable())
        assertFalse(params(ratioMin = floatArrayOf(0f, 1f, 1f)).isUsable())
        assertFalse(params(ratioMax = floatArrayOf(Float.POSITIVE_INFINITY, 1f, 1f)).isUsable())
    }
}

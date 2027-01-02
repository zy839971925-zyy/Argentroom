// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.AlphaGainPlane
import com.argentroom.app.render.GainMapParams
import com.argentroom.app.render.GainMapColumnPlan
import com.argentroom.app.render.gainMapRepeatEvidence
import com.argentroom.app.render.convertSdrBandWithGainMap
import com.argentroom.app.render.convertSdrBandWithGainMapPlan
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

    @org.junit.Test fun rgbGainCodesIgnoreBitmapProfileAndRowPadding() {
        val packed = byteArrayOf(12,35,67,-1,89,101,-56,-1, 0,0,0,0)
        val pixels = com.argentroom.app.render.unpackRgbGain(packed,2,1,12)
        org.junit.Assert.assertArrayEquals(intArrayOf(0xFF0C2343.toInt(),0xFF5965C8.toInt()),pixels)
    }

    // Independent scalar reference: retain the original sampling and channel
    // operations rather than making the optimized implementation its own oracle.
    private fun referenceBand(
        pixels: IntArray, width: Int, rows: Int, yStart: Int, totalHeight: Int,
        gain: IntArray, gw: Int, gh: Int, mono: Boolean, p: GainMapParams,
        out: FloatArray, linear: Boolean,
    ) {
        val invW = 1f / width
        val invH = 1f / totalHeight
        for (y in 0 until rows) for (x in 0 until width) {
            val fx = ((x + .5f) * invW * gw - .5f).coerceIn(0f, (gw - 1).toFloat())
            val fy = ((yStart + y + .5f) * invH * gh - .5f).coerceIn(0f, (gh - 1).toFloat())
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = (x0 + 1).coerceAtMost(gw - 1)
            val y1 = (y0 + 1).coerceAtMost(gh - 1)
            val tx = fx - x0
            val ty = fy - y0
            val itx = 1f - tx
            val ity = 1f - ty
            val offsets = intArrayOf(y0 * gw + x0, y0 * gw + x1, y1 * gw + x0, y1 * gw + x1)
            val weights = floatArrayOf(itx * ity, tx * ity, itx * ty, tx * ty)
            val hdr = FloatArray(3)
            val o = (y * width + x) * 3
            for (c in 0..2) {
                val shift = if (mono) 24 else 16 - c * 8
                val a = (gain[offsets[0]] ushr shift) and 255
                val b = (gain[offsets[1]] ushr shift) and 255
                val d = (gain[offsets[2]] ushr shift) and 255
                val e = (gain[offsets[3]] ushr shift) and 255
                val g = ((weights[0] * a + weights[1] * b + weights[2] * d + weights[3] * e) *
                    (1f / 255f)).coerceIn(0f, 1f)
                val recovered = if (p.gamma[c] == 1f) g else g.toDouble().pow(p.gamma[c].toDouble()).toFloat()
                val logBoost = p.logMin[c] * (1f - recovered) + p.logMax[c] * recovered
                val boost = 2.0.pow(logBoost.toDouble()).toFloat()
                val sdr = if (linear) out[o + c] else srgbLut[(pixels[y * width + x] ushr (16 - c * 8)) and 255]
                hdr[c] = (((sdr.coerceAtLeast(0f) + p.epsilonSdr[c]) * boost) -
                    p.epsilonHdr[c]).coerceIn(0f, 64f)
            }
            for (c in 0..2) {
                out[o + c] = srgbToProPhoto[c * 3] * hdr[0] + srgbToProPhoto[c * 3 + 1] * hdr[1] +
                    srgbToProPhoto[c * 3 + 2] * hdr[2]
            }
        }
    }

    @Test fun monoAndRgbCurvesMatchOriginalFloatBitsAcrossOddBands() {
        val random = kotlin.random.Random(7097714)
        val profiles = listOf(
            params(),
            params(gamma = floatArrayOf(.7f,.7f,.7f), epsSdr = floatArrayOf(.01f,.06f,0f),
                epsHdr = floatArrayOf(.03f,0f,.02f)),
            params(ratioMin = floatArrayOf(.2f,1f,1f), ratioMax = floatArrayOf(64f,8f,2f)),
            params(gamma = floatArrayOf(.7f,.7f,Float.fromBits(.7f.toRawBits() + 1))),
            params(ratioMax = floatArrayOf(1024f,1024f,1024f)),
        )
        for (width in listOf(1,2,7,11,63)) for (height in listOf(1,2,9,17)) {
            for ((gw,gh) in listOf(1 to 1,2 to 3,13 to 7,73 to 33)) {
                val gain = IntArray(gw * gh) { random.nextInt() }
                for (mono in listOf(false,true)) for (linear in listOf(false,true)) for (p in profiles) {
                    val pixels = IntArray(width * height) { random.nextInt() }
                    val initial = FloatArray(width * height * 3) {
                        when(it % 11) { 0 -> -0f; 1 -> -1f; 2 -> 34f; else -> random.nextFloat() * 5f }
                    }
                    val expected = initial.copyOf()
                    referenceBand(pixels,width,height,0,height,gain,gw,gh,mono,p,expected,linear)
                    val whole = initial.copyOf()
                    convertSdrBandWithGainMap(pixels,width,height,0,height,gain,gw,gh,mono,p,srgbLut,srgbToProPhoto,whole,linear)
                    for (i in whole.indices) assertEquals(expected[i].toRawBits(),whole[i].toRawBits())
                    val columns=GainMapColumnPlan(width,gw)
                    val repeated=initial.copyOf()
                    convertSdrBandWithGainMapPlan(pixels,width,height,0,height,gain,gw,gh,mono,p,
                        srgbLut,srgbToProPhoto,repeated,linear,repeatedColumns=columns)
                    for (i in repeated.indices) assertEquals(expected[i].toRawBits(),repeated[i].toRawBits())
                    if (mono) {
                        val stride = gw + 5
                        val bytes = ByteArray(stride * gh) { 77 }
                        for (gy in 0 until gh) for (gx in 0 until gw) {
                            bytes[gy * stride + gx] = (gain[gy * gw + gx] ushr 24).toByte()
                        }
                        val compact = initial.copyOf()
                        convertSdrBandWithGainMap(
                            pixels,width,height,0,height,intArrayOf(),gw,gh,true,p,srgbLut,srgbToProPhoto,
                            compact,linear,AlphaGainPlane(bytes,gw,gh,stride)
                        )
                        for (i in compact.indices) assertEquals(expected[i].toRawBits(),compact[i].toRawBits())
                        val repeatedAlpha=initial.copyOf()
                        convertSdrBandWithGainMapPlan(pixels,width,height,0,height,intArrayOf(),gw,gh,true,p,
                            srgbLut,srgbToProPhoto,repeatedAlpha,linear,AlphaGainPlane(bytes,gw,gh,stride),columns)
                        for(i in repeatedAlpha.indices)assertEquals(expected[i].toRawBits(),repeatedAlpha[i].toRawBits())
                    }
                    var start = 0
                    while (start < height) {
                        val rows = minOf(height - start, random.nextInt(1,5))
                        val band = initial.copyOfRange(start*width*3,(start+rows)*width*3)
                        val base = pixels.copyOfRange(start*width,(start+rows)*width)
                        convertSdrBandWithGainMap(base,width,rows,start,height,gain,gw,gh,mono,p,srgbLut,srgbToProPhoto,band,linear)
                        for (i in band.indices) assertEquals(expected[start*width*3+i].toRawBits(),band[i].toRawBits())
                        val repeatedBand=initial.copyOfRange(start*width*3,(start+rows)*width*3)
                        convertSdrBandWithGainMapPlan(base,width,rows,start,height,gain,gw,gh,mono,p,
                            srgbLut,srgbToProPhoto,repeatedBand,linear,repeatedColumns=columns)
                        for(i in repeatedBand.indices)assertEquals(expected[start*width*3+i].toRawBits(),repeatedBand[i].toRawBits())
                        start += rows
                    }
                }
            }
        }
    }


    @Test fun alphaStorageRejectsInvalidGeometry() {
        for (invalid in listOf(
            { AlphaGainPlane(byteArrayOf(),0,1,0) },
            { AlphaGainPlane(ByteArray(8),4,2,3) },
            { AlphaGainPlane(ByteArray(7),3,2,4) },
        )) {
            try {
                invalid()
                throw AssertionError("Invalid gain plane accepted")
            } catch (_: IllegalArgumentException) {
                // No partially constructed plane reaches the sampler.
            }
        }
    }


    @Test fun onlyRepeatedCodeEvidenceAdmitsTheFastRoute() {
        assertTrue(gainMapRepeatEvidence(intArrayOf(0xff010101.toInt()),1,1,false))
        val w=127;val h=89
        val flat=IntArray(w*h){i->(i shl 24) or 0x345678}
        assertTrue("RGB gain alpha does not count",gainMapRepeatEvidence(flat,w,h,false))
        val random=kotlin.random.Random(181059)
        val highEntropy=IntArray(w*h){random.nextInt()}
        assertFalse(gainMapRepeatEvidence(highEntropy,w,h,false))
        assertFalse(gainMapRepeatEvidence(highEntropy,w,h,true))
        val stride=w+7
        val bytes=ByteArray(stride*h){i->if(i%stride<w)95 else (i and 255).toByte()}
        assertTrue("ALPHA_8 padding is not gain data",gainMapRepeatEvidence(
            intArrayOf(),w,h,true,AlphaGainPlane(bytes,w,h,stride)))
        assertFalse(gainMapRepeatEvidence(intArrayOf(1),w,h,true))
    }

    @Test fun forcedRepeatedKernelStaysExactPastAdaptiveLookupWindow() {
        val random=kotlin.random.Random(452818)
        val w=257;val h=97;val gw=67;val gh=23
        val gain=IntArray(gw*gh){random.nextInt()}
        val source=IntArray(w*h){random.nextInt()}
        val p=params(gamma=floatArrayOf(.73f,1.25f,.9f),ratioMin=floatArrayOf(.2f,.8f,1f))
        for(mono in listOf(false,true)){
            val a=FloatArray(w*h*3)
            val b=FloatArray(a.size)
            convertSdrBandWithGainMap(source,w,h,0,h,gain,gw,gh,mono,p,srgbLut,srgbToProPhoto,a)
            convertSdrBandWithGainMapPlan(source,w,h,0,h,gain,gw,gh,mono,p,srgbLut,srgbToProPhoto,b,
                repeatedColumns=GainMapColumnPlan(w,gw))
            for(i in a.indices)assertEquals(a[i].toRawBits(),b[i].toRawBits())
        }
        try {
            convertSdrBandWithGainMapPlan(source,w,h,0,h,gain,gw,gh,false,p,srgbLut,srgbToProPhoto,
                FloatArray(w*h*3),repeatedColumns=GainMapColumnPlan(w-1,gw))
            throw AssertionError("Different geometry accepted")
        } catch (_:IllegalArgumentException) {}
    }

}

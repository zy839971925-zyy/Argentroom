/* Argentroom · exact Ultra HDR statistics against the original two sorted ranks. GPLv3. */
package com.argentroom.app

import com.argentroom.app.export.HdrRanks
import kotlin.math.min
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HdrRanksTest {
    private val ranks = HdrRanks()

    private fun checkExposure(sdr: FloatArray, scene: FloatArray) {
        val s = sdr.copyOf()
        val t = scene.copyOf()
        val original = ArrayList<Float>()
        for (i in s.indices) {
            if (s[i] in 0.10f..0.50f && t[i] > 1e-5f) original.add(s[i] / t[i])
        }
        original.sort()
        val expected = if (original.size < 64) null else original[original.size / 2]
        assertEquals(expected?.toRawBits(), ranks.exposure(sdr, scene)?.toRawBits())
        assertRawEqual(s, sdr)
        assertRawEqual(t, scene)
    }

    private fun checkHighlights(samples: FloatArray) {
        val input = samples.copyOf()
        val sorted = FloatArray(input.size)
        var count = 0
        for (value in input) if (value > 0.001f) sorted[count++] = value
        sorted.sort(0, count)
        val expected = if (count == 0) 0f else sorted[min(count - 1, (count * 0.999f).toInt())]
        assertEquals(expected.toRawBits(), ranks.highlight(samples).toRawBits())
        assertRawEqual(input, samples)
    }

    private fun assertRawEqual(expected: FloatArray, actual: FloatArray) {
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) assertEquals(expected[i].toRawBits(), actual[i].toRawBits())
    }

    @Test fun minimumPopulationAndUpperMedianOfAnEvenTie() {
        val sdr = FloatArray(64) { .25f }
        val scene = FloatArray(64) { if (it < 32) 1f else 2f }
        assertEquals(.25f, ranks.exposure(sdr, scene)!!, 0f)
        scene[0] = 1e-5f
        assertNull(ranks.exposure(sdr, scene))
        scene[0] = Float.fromBits(1e-5f.toRawBits() + 1)
        checkExposure(sdr, scene)
        checkExposure(FloatArray(65) { .1f }, FloatArray(65) { .5f })
        checkExposure(FloatArray(65) { .5f }, FloatArray(65) { Float.POSITIVE_INFINITY })
    }

    @Test fun signedZerosNonfiniteAndNearWhiteThresholdsMatchTheReference() {
        val values = floatArrayOf(
            Float.NEGATIVE_INFINITY, -Float.MAX_VALUE, -1f, -0f, 0f, Float.MIN_VALUE, 1e-5f,
            Float.fromBits(1e-5f.toRawBits() + 1), .001f, Float.fromBits(.001f.toRawBits() + 1),
            Float.fromBits(.1f.toRawBits() - 1), .1f, .5f, Float.fromBits(.5f.toRawBits() + 1),
            1f, 1.01f, 4f, Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.NaN,
            Float.fromBits(0x7fc00001), Float.fromBits(0xffc00001.toInt()),
        )
        checkExposure(FloatArray(4096) { values[it % values.size] },
            FloatArray(4096) { values[it / values.size % values.size] })
        checkHighlights(FloatArray(15_147) { values[it % values.size] })
        checkHighlights(floatArrayOf(-1f, -0f, 0f, 0.001f, Float.NaN))
        checkHighlights(floatArrayOf(Float.POSITIVE_INFINITY))
    }

    @Test fun exactLowMantissaBitsAreNotHistogramApproximations() {
        val samePrefix = FloatArray(4096) { Float.fromBits(0x3f800000 + (it % 2048)) }
        checkHighlights(samePrefix)
        checkExposure(FloatArray(samePrefix.size) { .2f }, samePrefix)
        samePrefix.reverse()
        checkHighlights(samePrefix)
        checkExposure(FloatArray(samePrefix.size) { .2f }, samePrefix)
    }

    @Test fun sparseHighlightsAndFloatRankRoundingRemainIdentical() {
        for (n in intArrayOf(0, 1, 2, 63, 64, 65, 998, 999, 1000, 1001, 1999, 2000, 8191, 65_537)) {
            checkHighlights(FloatArray(n) { (it + 1) * .01f })
            checkHighlights(FloatArray(n) { if (it % 29 == 0) .5f else 0f })
            checkHighlights(FloatArray(n) { if (it == 0) Float.POSITIVE_INFINITY else 1f })
        }
    }

    @Test fun reusingOneWorkspaceCannotLeakRanksAcrossMaps() {
        val random = Random(140)
        repeat(37) {
            val n = random.nextInt(32, 7000)
            val s = FloatArray(n) { if (it % 5 == 0) Float.fromBits(random.nextInt()) else random.nextFloat() }
            val y = FloatArray(n) {
                if (it % 7 == 0) Float.fromBits(random.nextInt()) else random.nextFloat() * 50f
            }
            checkExposure(s, y)
            checkHighlights(y)
            checkExposure(y, s)
            checkHighlights(s)
        }
    }
}

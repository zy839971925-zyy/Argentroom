// Argentroom for Android. GPLv3.
package com.argentroom.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer

class OnePlusRawMeterTest {
    @Test fun onlyNeutralUncroppedOnePlus15Shots() {
        fun eligible(model: String, brand: String = "OnePlus", sensor: Int? = 0,
                     film: Float = 0f, method: String? = "center_weighted", square: Boolean = false) =
            OnePlusRawMeter.eligible(brand, model, sensor, film, method, square)
        for (model in listOf("PLK110", "cph2745", "CPH2747", "CPH2749", "OnePlus 15")) {
            assertTrue(eligible(model))
        }
        assertFalse(eligible("OnePlus 15R"))
        assertFalse(eligible("CPH2769"))
        assertFalse(eligible("PLK110", brand = "Other"))
        assertFalse(eligible("PLK110", sensor = -1))
        assertFalse(eligible("PLK110", sensor = null))
        assertFalse(eligible("PLK110", film = .3f))
        assertFalse(eligible("PLK110", square = true))
        for (method in listOf(null, "highlight_weighted", "average", "matrix", "center")) {
            assertFalse(eligible("PLK110", method = method))
        }
    }

    @Test fun syntheticLampMatchesNativePortraMeterReadings() {
        // 512x384 linear ProPhoto, disk radius 30 centered at (326,192).
        // spektra.cpp spk_meter_exposure_ev_cancellable, not a phone calibration.
        val data = FloatBuffer.allocate(1 + 512 * 384 * 3)
        data.put(0f)
        for (y in 0 until 384) for (x in 0 until 512) {
            val bright = (x - 326) * (x - 326) + (y - 192) * (y - 192) < 900
            repeat(3) { data.put(if (bright) 1f else .01f) }
        }
        data.position(1)
        val raw = OnePlusRawMeter.rawMedian(data, 512, 384)
        assertEquals(1, data.position())
        assertEquals(.01, raw, 1e-7)
        val ref = OnePlusRawMeter.jpegMedian(intArrayOf(0, 0xff767676.toInt(), -1))
        assertEquals(.18116, ref, .0001)
        assertTrue(OnePlusRawMeter.useLogCenter(raw, ref, 2.0240, 3.9638))
        assertFalse(OnePlusRawMeter.useLogCenter(raw, ref, 4.2016, 4.2016))
    }

    @Test fun intentionalNightAndLargeOrUnsupportedCorrectionsStayUntouched() {
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .03, 2.0, 3.9))
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .1, 2.0, 4.0))
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .18, 2.0, 4.1))
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .18, 2.0, 2.5))
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .18, 2.0, 1.0))
        assertFalse(OnePlusRawMeter.useLogCenter(.10, .30, 0.0, 1.0))
        assertFalse(OnePlusRawMeter.useLogCenter(.06, .11, 0.0, .8))
    }

    @Test fun invalidMeasurementsCannotEnableCorrection() {
        assertTrue(OnePlusRawMeter.rawMedian(FloatBuffer.wrap(floatArrayOf(Float.NaN, 0f, 0f)), 1, 1).isNaN())
        for (bad in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFalse(OnePlusRawMeter.useLogCenter(bad, .18, 2.0, 3.9))
            assertFalse(OnePlusRawMeter.useLogCenter(.01, bad, 2.0, 3.9))
        }
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .18, Double.NaN, 3.9))
        assertFalse(OnePlusRawMeter.useLogCenter(.01, .18, 2.0, Double.POSITIVE_INFINITY))
    }
}

/* Argentroom — optical rail geometry and fallback bounds. GPLv3. */
package com.argentroom.app

import com.argentroom.app.silverphase.*
import org.junit.Assert.*
import org.junit.Test

class StudioLensPolicyTest {
    @Test fun effectsAreOpticalOnlyOnCapableDisplaysWithNoAccessibilityOverride() {
        for (api in 24..37) for (flags in 0..31) {
            val allowed = opticalRailEnabled(
                api, hardware = flags and 1 != 0, lowRam = flags and 2 != 0,
                opaque = flags and 4 != 0, reducedMotion = flags and 8 != 0, inspecting = flags and 16 != 0,
            )
            assertEquals(api >= 33 && flags == 1, allowed)
        }
    }

    @Test fun lensMirrorsInRtlAndStaysInsideItsBackingEvenWhenTheSpringOvershoots() {
        for (width in listOf(320f, 393f, 1080f, 1440f, 1901f)) {
            val segment = width / 7f
            val window = segment - 6f
            for (n in -3..64) {
                val position = segment * n / 10f
                val ltr = lensLeft(width, window, segment, position, false)
                val rtl = lensLeft(width, window, segment, position, true)
                assertTrue(ltr in 0f..(width - window))
                assertTrue(rtl in 0f..(width - window))
                assertEquals(width, ltr + rtl + window, .002f)
            }
            assertEquals(3f, lensLeft(width, window, segment, 0f, false), .001f)
            assertEquals(3f, lensLeft(width, window, segment, 6f * segment, true), .001f)
        }
    }

    @Test fun onlyTheDockAndItsBoundedOpticalShoulderGetAFilterTarget() {
        assertEquals(DockSample(1020, 144, 30), DockSample.fitting(1020, 144, 30f))
        assertEquals(2, DockSample.fitting(300, 48, .6f)?.pad)
        assertEquals(48, DockSample.fitting(600, 80, 49.1f)?.pad)
        assertNull(DockSample.fitting(1728, 288, 20f))
        assertNull(DockSample.fitting(1080, 240, 48f))
        assertNull(DockSample.fitting(1730, 50, 18f))
        assertNull(DockSample.fitting(0, 48, 10f))
        assertNull(DockSample.fitting(Int.MAX_VALUE, Int.MAX_VALUE, 1f))
        assertNull(DockSample.fitting(360, 48, Float.NaN))
    }

    @Test fun contactStaysInBoundsAndSubpixelNoiseDoesNotRebuildOptics() {
        val quiet = DockDragOptics.from(200f, 400f, 0f, 0f)
        assertEquals(quiet, DockDragOptics.from(200.1f, 400f, .007f, -.005f))
        assertEquals(0.5f, quiet.focus, 0f)
        val clamped = DockDragOptics.from(-24f, 320f, 4f, -5f)
        assertEquals(0f, clamped.focus, 0f)
        assertEquals(1f, clamped.stretchX, 0f)
        assertEquals(-1f, clamped.stretchY, 0f)
        assertEquals(quiet, DockDragOptics.from(Float.NaN, 0f, Float.NaN, Float.POSITIVE_INFINITY))
    }
}

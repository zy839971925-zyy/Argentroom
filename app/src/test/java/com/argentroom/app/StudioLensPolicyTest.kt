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

    @Test fun atypicalSizesNeverAllocateAnOpticalLayer() {
        assertTrue(lensFitsBudget(1440, 224, 182))
        assertTrue(lensFitsBudget(2160, 280, 440))
        assertFalse(lensFitsBudget(2160, 280, 700))
        assertFalse(lensFitsBudget(4200, 120, 400))
        assertFalse(lensFitsBudget(3000, 600, 600))
        assertFalse(lensFitsBudget(1024, 400, 980))
        assertFalse(lensFitsBudget(1080, 120, 0))
        assertFalse(lensFitsBudget(0, 0, 1))
        assertFalse(lensFitsBudget(Int.MAX_VALUE, Int.MAX_VALUE, 1))
    }
}

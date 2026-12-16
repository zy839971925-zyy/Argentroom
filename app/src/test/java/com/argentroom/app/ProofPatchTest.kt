/* Argentroom · preview colour readout reference checks. GPLv3. */
package com.argentroom.app

import com.argentroom.app.silverphase.compareProofPatch
import com.argentroom.app.editor.DirTrial
import com.argentroom.app.editor.LightBracket
import com.argentroom.app.editor.lightSettings
import com.argentroom.app.look.ParamsState
import org.junit.Assert.*
import org.junit.Test

class ProofPatchTest {
    private fun patch(rgb: Int) = IntArray(25) { rgb or -0x1000000 }

    @Test fun bracketingPreservesCustomBasesAndOmitsRatherThanClipsTheEnds() {
        fun choices(base: Float) = LightBracket.entries.mapNotNull { it.from(base) }
        assertTrue(choices(Float.NaN).isEmpty())
        assertTrue(choices(Float.POSITIVE_INFINITY).isEmpty())
        assertTrue(choices(4.01f).isEmpty())
        assertTrue(choices(4f).all { it < 4f })
        assertTrue(choices(-4f).all { it > -4f })
        assertEquals(4f, requireNotNull(LightBracket.PLUS_THIRD.from(11f / 3)), 0f)
        assertEquals(-4f, requireNotNull(LightBracket.MINUS_THIRD.from(-11f / 3)), 0f)
        assertEquals(-.875f, requireNotNull(LightBracket.MINUS_ONE.from(.125f)), 0f)
        for (step in -384..384) {
            val base = step / 96f
            val values = choices(base)
            assertTrue(values.size >= 4)
            assertEquals(values.distinct().sorted(), values)
            assertTrue(values.all { it in -4f..4f && it != base })
        }
    }

    @Test fun aMeterOrEnlargerChangeInvalidatesAPlateEvenBeforeTheNextFrameArrives() {
        val s = ParamsState()
        val key = lightSettings(s)
        s.printExposure *= .5f
        assertNotEquals(key, lightSettings(s))
        s.printExposure = key.paperDose
        s.printExposureCompensation = !key.linked
        assertNotEquals(key, lightSettings(s))
        s.printExposureCompensation = key.linked
        s.scanFilm = !key.direct
        assertNotEquals(key, lightSettings(s))
        s.scanFilm = key.direct
        s.autoExposure = !key.meterEnabled
        assertNotEquals(key, lightSettings(s))
        s.autoExposure = key.meterEnabled
        assertEquals(key, lightSettings(s))
        s.exposureCompensationEv += .5f
        assertNotEquals(key, lightSettings(s))
    }

    @Test fun aDirBypassPreservesTheCustomDoseAndRejectsStaleDevelopment() {
        val state = ParamsState()
        state.couplersAmount = .83f
        state.couplersActive = true
        val anchor = state.dirSettings()
        assertTrue(DirTrial.BYPASS.differs(anchor))
        state.acceptDirTrial(anchor, DirTrial.BYPASS.amount)
        val bypass = state.dirSettings()
        assertEquals(anchor.copy(couplersActive = false), bypass)
        assertFalse(DirTrial.BYPASS.differs(bypass))
        state.acceptDirTrial(anchor, DirTrial.SOFT.amount)
        state.acceptDirTrial(bypass, Float.NaN)
        state.acceptDirTrial(bypass, 1.5f)
        assertEquals(bypass, state.dirSettings())
        state.couplersInhibitionInterlayer = .65f
        state.acceptDirTrial(bypass, DirTrial.SOFT.amount)
        assertFalse(state.couplersActive)
        val expected = state.dirSettings().copy(couplersActive = true, couplersAmount = .75f)
        state.acceptDirTrial(state.dirSettings(), DirTrial.SOFT.amount)
        assertEquals(expected, state.dirSettings())
        assertFalse(DirTrial.SOFT.differs(state.dirSettings()))
    }

    @Test fun neutralEndpointsAreNotHues() {
        val d = compareProofPatch(patch(0), patch(0xffffff))!!
        assertEquals(100.0, d.light, 1e-5)
        assertEquals(0.0, d.a, 1e-5)
        assertEquals(0.0, d.b, 1e-5)
        assertTrue(d.limit)
        assertNull(d.hue)
        assertNull(compareProofPatch(patch(0x878886), patch(0x70b675))!!.hue)
    }

    @Test fun greenTowardYellowHasNegativeAngleWithNoBranchCutAtZero() {
        val green = patch(0x00ff00)
        val yellow = patch(0xffff00)
        val d = compareProofPatch(green, yellow)!!
        assertEquals(-33.15, d.hue!!, .1)
        assertEquals(9.40, d.light, .1)
        assertEquals(-d.hue, compareProofPatch(yellow, green)!!.hue!!, .000001)
        val crossing = compareProofPatch(patch(0xb44275), patch(0xb44264))!!
        assertTrue(crossing.hue!! in 5.0..30.0)
        assertFalse(crossing.limit)
    }

    @Test fun averageInLinearLightWithNoAlphaLeak() {
        val dark = patch(0)
        val checker = patch(0).apply { for (i in 0 until 12) this[i] = -1 }
        val d = compareProofPatch(dark, checker)!!
        assertEquals(116.0 * Math.cbrt(12.0 / 25.0) - 16.0, d.light, .00001)
        assertNull(compareProofPatch(dark, checker.apply { this[7] = 0x7faaaaaa }))
        assertNull(compareProofPatch(dark, IntArray(24)))
    }
}

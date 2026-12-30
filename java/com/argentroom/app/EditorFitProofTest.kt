/* Argentroom, view-only display validity. GPL-3.0-or-later. */
package com.argentroom.app
import com.argentroom.app.editor.*
import com.argentroom.app.look.ParamsState
import com.argentroom.engine.ColorSpace
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EditorFitProofTest {
    @Test fun inFlightOrStaleLutNeverCoversCpuProof() {
        assertFalse(gpuProofMatches(0, 0, false))
        assertFalse(gpuProofMatches(8, 7, false))
        assertFalse(gpuProofMatches(7, 7, true))
        assertTrue(gpuProofMatches(7, 7, false))
    }
    @Test fun cubeIsIneligibleWhenDisplayNeedsPostGradeOrWideOutput() {
        val s = ParamsState().apply { outputColorSpace=ColorSpace.SRGB; savingCctfEncoding=true }
        assertTrue(s.cubeCanShowActiveGrade())
        s.saturation=10f; assertFalse(s.cubeCanShowActiveGrade()); s.saturation=0f
        s.vibrance=-8f; assertFalse(s.cubeCanShowActiveGrade()); s.vibrance=0f
        s.gamutCompress=12f; assertFalse(s.cubeCanShowActiveGrade()); s.gamutCompress=0f
        s.filmicLc=true; assertFalse(s.cubeCanShowActiveGrade()); s.filmicLc=false
        s.outputColorSpace=ColorSpace.REC2020; assertFalse(s.cubeCanShowActiveGrade()); s.outputColorSpace=ColorSpace.SRGB
        s.savingCctfEncoding=false; assertFalse(s.cubeCanShowActiveGrade()); s.savingCctfEncoding=true
        assertTrue(s.cubeCanShowActiveGrade())
    }
    @Test fun settlingSpeedupOnlyAppliesToCommittedChangedTones() {
        assertEquals(500L, toneSettleDelay(false,false))
        assertEquals(500L, toneSettleDelay(true,true))
        assertEquals(120L, toneSettleDelay(true,false))
        val s=ParamsState(); val old=s.toneStops()
        s.cameraToneShadows=1f; assertNotEquals(old, s.toneStops())
    }
}

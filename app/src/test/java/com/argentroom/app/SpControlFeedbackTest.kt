/* Argentroom phone editor: display-only feedback. GPL-3.0-or-later. */
package com.argentroom.app

import com.argentroom.app.silverphase.SpControlFeedback
import org.junit.Assert.assertEquals
import org.junit.Test

class SpControlFeedbackTest {
    @Test fun rulerCueTracksInteractionNotEveryTick() {
        fun cue(v: Double, editing: Boolean = false, enabled: Boolean = true) =
            SpControlFeedback.mark(v, 4.0, 0.1, editing, enabled)
        assertEquals(0f, cue(4.000001), 0f)
        assertEquals(1f, cue(4.0, editing = true), 0f)
        assertEquals(1f, cue(5.5, editing = true), 0f)
        assertEquals(0.30f, cue(5.5), 0f)
        assertEquals(0.30f, cue(3.5), 0f)
        assertEquals(0f, cue(4.0), 0f)
        assertEquals(0f, cue(5.5, editing = true, enabled = false), 0f)
    }

    @Test fun reducingMotionMidGestureUsesTheCurrentTarget() {
        assertEquals(0.3f, SpControlFeedback.fraction(1f, 0.3f, false), 0f)
        assertEquals(1f, SpControlFeedback.fraction(1f, 0.3f, true), 0f)
        assertEquals(0f, SpControlFeedback.fraction(0f, 0.6f, true), 0f)
        assertEquals(0.7f, SpControlFeedback.fraction(0.7f, 0.5f, true), 0f)
    }

    @Test fun drawsStayInBounds() {
        assertEquals(0f, SpControlFeedback.fraction(0f, -0.1f, false), 0f)
        assertEquals(1f, SpControlFeedback.fraction(1f, 1.1f, false), 0f)
        assertEquals(0.8f, SpControlFeedback.fraction(0.8f, Float.NaN, false), 0f)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.camera.developFill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Review 1.4.6 #3: the develop underline never shows an unmeasured job as complete. */
class CameraDevelopFillTest {
    @Test fun unknownDevelopIsMeasuringNotFull() {
        assertNull(developFill(stage = 2, progress = null))
        assertNull(developFill(stage = 2, progress = 0f))
        assertNull(developFill(stage = 2, progress = Float.NaN))
        assertNull(developFill(stage = 2, progress = -0.2f))
    }

    @Test fun firstPositiveSampleDrawsItsShare() {
        assertEquals(0.01f, developFill(2, 0.01f)!!, 0f)
        assertEquals(0.5f, developFill(2, 0.5f)!!, 0f)
        assertEquals(1f, developFill(2, 3f)!!, 0f)
    }

    @Test fun earlierStagesAreWholeStageMarkers() {
        assertEquals(1f, developFill(0, null)!!, 0f)
        assertEquals(1f, developFill(1, null)!!, 0f)
    }
}

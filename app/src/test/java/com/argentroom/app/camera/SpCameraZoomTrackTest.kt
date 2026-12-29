// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

class SpCameraZoomTrackTest {
    @Test fun onlyShowsRealRatiosAndKeepsUnityOnSmallScreens() {
        for ((low, high) in listOf(0f to 2f, 1f to 1f, 1.1f to 3f, .5f to Float.NaN, .5f to .9f)) {
            assertNull(SpZoomTrack.from(low, high))
        }
        for (low in listOf(.5f, .97f, 1f)) {
            for (high in listOf(1f, 1.25f, 2f, 3.5f, 5f, 120f)) {
                val track = SpZoomTrack.from(low, high) ?: continue
                for (cols in 1..5) {
                    val stops = track.shortcuts(cols)
                    assertTrue(1f in stops)
                    assertTrue(stops.size <= cols)
                    assertTrue(stops.all { it in low..high })
                    assertTrue(stops.zipWithNext().all { (a,b) -> a < b })
                }
            }
        }
        val track = SpZoomTrack.from(.57f, 3.5f,listOf(.57f,1f,2f,3.5f))!!
        assertEquals(listOf(.57f, 1f, 2f, 3.5f), track.shortcuts(4))
        assertEquals(listOf(.57f, 1f, 3.5f), track.shortcuts(3))
        assertEquals(2f, track.nearest(track.shortcuts(4), 1.45f))
    }

    @Test fun movementIsContinuousWithoutSnappingWhileHapticTicksUseHysteresis() {
        val track = SpZoomTrack.from(.5f, 8f,listOf(.5f,1f,2f,5f))!!
        val drag = track.Gesture(1f)
        assertNull(drag.drain())
        // Continuous movement from 1x must immediately move above 1x (no sticky detent).
        val firstStep = drag.move(1f)
        assertTrue("Expected continuous >1x, got $firstStep", firstStep > 1f)
        assertFalse(drag.tick)
        assertEquals(firstStep, drag.drain())
        assertNull(drag.drain())
        // Dragging smoothly through 2x crosses the 2x haptic detent once without sticking to 2.0f.
        var ticks = 0
        repeat(60) {
            drag.move(1f)
            if (drag.tick) ticks++
        }
        assertEquals(1, ticks)
        val pastTwo = requireNotNull(drag.drain())
        assertTrue("Expected continuous ratio past 2x, got $pastTwo", pastTwo > 2f && pastTwo != 2f)
        // Dragging back through 1x ticks once cleanly.
        val back = drag.move(-61f)
        assertEquals(1f, back, 1e-4f)
        assertTrue(drag.tick)
        // Small wobble near 1x does not re-buzz, yet requested stays continuous.
        val wobble = drag.move(1f)
        assertFalse(drag.tick)
        assertTrue(wobble > 1f)
        // Opposite changes before one presentation cancel cleanly.
        drag.move(-1f)
        assertEquals(back, drag.requested, 1e-4f)
    }

    @Test fun saturatesAtTheRealLimitsAndImmediatelyReverses() {
        val drag = SpZoomTrack.from(.55f, 10f)!!.Gesture(1f)
        assertEquals(10f, drag.move(800f))
        assertEquals(10f, drag.drain())
        assertTrue(drag.move(-1f) < 10f)
        assertEquals(.55f, drag.move(-800f))
        assertEquals(.55f, drag.drain())
        assertEquals(.55f, drag.move(Float.NaN))
        assertNull(drag.drain())
        assertTrue(drag.move(6f) > .55f)
    }
}

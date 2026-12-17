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
        val track = SpZoomTrack.from(.57f, 3.5f)!!
        assertEquals(listOf(.57f, 1f, 2f, 3.5f), track.shortcuts(4))
        assertEquals(listOf(.57f, 1f, 3.5f), track.shortcuts(3))
        assertEquals(2f, track.nearest(track.shortcuts(4), 1.45f))
    }

    @Test fun movementIsRelativeToFingerNotRepeatedZoomAcknowledgements() {
        val track = SpZoomTrack.from(.5f, 8f)!!
        val drag = track.Gesture(1f)
        assertNull(drag.drain())
        repeat(55) { drag.move(1f) }
        assertEquals(2f, drag.drain())
        assertNull(drag.drain())
        drag.move(-55f)
        assertEquals(1f, drag.drain())
        assertTrue(drag.tick)
        drag.move(1f)
        assertFalse(drag.tick)
        assertNull(drag.drain())
        drag.move(2.4f)
        assertTrue(drag.requested > 1f)
        drag.move(-3.4f)
        assertTrue(drag.tick)
        assertEquals(1f, drag.requested)
        // Opposite changes before one presentation need no CameraX request.
        assertNull(drag.drain())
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

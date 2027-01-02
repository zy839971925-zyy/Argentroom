// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

class CameraGestureContinuityTest {
    private fun lens(id:String,max:Float)=CameraHardwareLens("lens:$id","0",id,false,
        null,5f,emptyList(),emptyList(),null,maxDigitalZoom=max)

    @Test fun repeatedPinchMovesCannotRearmTheExhaustedRouteInOneGesture() {
        val two=OpticAnchor(2f,lens("two",6f))
        val five=OpticAnchor(5f,lens("five",3f))
        val dial=FinderAutoZoom(listOf(two,five))
        dial.recordRange(null,1f..3f)
        dial.begin()
        dial.move(10f,null,null)
        assertEquals(five,dial.wanted(10f))
        dial.switched(five)
        assertTrue(dial.recoverFailedAutoBind(five))
        assertEquals(two,dial.module)
        repeat(20) {
            // This is the actual SpCameraScreen pinch callback pattern.
            dial.begin()
            dial.move(10f,null,null)
            assertEquals(two,dial.wanted(10f))
            assertFalse("one alternate preview recovery per gesture",dial.recoverFailedAutoBind(two))
        }
        dial.recordRange(two,1f..6f)
        dial.rebound()
        dial.end();dial.settle()
        // A later real user gesture may explicitly retry the hardware.
        dial.begin();dial.move(10f,null,null)
        assertEquals(five,dial.wanted(10f))
    }

    @Test fun rebaseNewRangeAtTheUserIntentNotTheOldSensorAndReverseImmediately() {
        val initial=SpZoomTrack.from(.55f,8f,listOf(.55f,1f,2f,5f))!!
        val narrow=SpZoomTrack.from(.55f,3f,listOf(.55f,1f,2f))!!
        val expanded=SpZoomTrack.from(.55f,10f,listOf(.55f,1f,2f,5f))!!
        val drag=StableZoomDrag(initial,2f)
        assertTrue(drag.move(initial,80f)>3f)
        assertTrue(requireNotNull(drag.drain(initial,.55f,8f))>3f)
        // Exact observed ceiling changed while the finger was down.
        assertEquals(3f,drag.target(narrow),0f)
        assertEquals(3f,requireNotNull(drag.drain(narrow,.55f,3f)),0f)
        assertNull(drag.drain(narrow,.55f,3f))
        val reversed=drag.move(narrow,-1f)
        assertTrue("no stale dead zone at the boundary",reversed<3f)
        assertEquals(reversed,drag.target(expanded),1e-5f)
        assertEquals(reversed,requireNotNull(drag.drain(expanded,.55f,10f)),1e-5f)
    }

    @Test fun frameMailboxUsesLatestRangeWithoutSendingRepeatedClampedCommands() {
        val external=SpZoomTrack.from(.55f,8f,listOf(.55f,1f,2f,5f))!!
        val drag=StableZoomDrag(external,1f)
        repeat(120){drag.move(external,1f)}
        assertTrue(drag.target(external)>2f)
        assertEquals(2f,requireNotNull(drag.drain(external,1f,2f)),0f)
        repeat(15){assertNull(drag.drain(external,1f,2f))}
        val goal=drag.target(external)
        // Only subsequent actually advertised range can admit the target.
        assertEquals(goal,requireNotNull(drag.drain(external,.55f,8f)),0f)
        assertNull(drag.drain(external,.55f,8f))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.*
import org.junit.Assert.*
import org.junit.Test

class MaxRawPolicyTest {
    @Test fun maximumChoicesAreActualModeSizesAndNeverInventUpsampling() {
        val ordinary=RawSize(4000,3000)
        val max=RawSize(8000,6000)
        assertEquals(listOf(max),rawChoices(listOf(ordinary),listOf(ordinary,max,max)))
        assertTrue(rawChoices(listOf(max),listOf(ordinary)).isEmpty())
        assertTrue(rawChoices(emptyList(),listOf(RawSize(0,6000))).isEmpty())
        assertEquals(12_000_000L,cameraCropPixels(8000,6000,2f,false))
        assertTrue(cameraCropPixels(8000,6000,3.4f,false) in 4_000_000L..4_200_000L)
        assertEquals(12_000_000L,cameraCropPixels(6000,8000,2f,false))
    }
    @Test fun onlySameFrameNativeRawAtVerifiedOpticsMayCommit() {
        assertTrue(rawFramingAllowed(1f,5.6f,6))
        for (zoom in listOf(.6f,2f,Float.NaN)) assertFalse(rawFramingAllowed(zoom,5.6f,1))
        assertTrue(rawMatches(22L,22L,true,true))
        assertFalse(rawMatches(0L,0L,true,true))
        assertFalse(rawMatches(22L,23L,true,true))
        assertFalse(rawMatches(22L,22L,false,true))
        assertFalse(rawMatches(22L,22L,true,false))
    }
    @Test fun groupedSensorRequiresMixedMaximumRequestAndExplicitRegularBayerResult() {
        for (reported in listOf(null,true,false)) for (mixed in listOf(false,true)) {
            assertEquals(mixed && reported == false,regularMaximumBayer(true,mixed,reported))
            assertEquals(reported != true,regularMaximumBayer(false,mixed,reported))
        }
        val small=MaxRawAuxiliary(35,RawSize(640,480))
        val large=MaxRawAuxiliary(256,RawSize(8000,6000))
        assertEquals(small,chooseMaxRawAuxiliary(listOf(large,small)))
        assertNull(chooseMaxRawAuxiliary(listOf(MaxRawAuxiliary(35,RawSize(0,12)))))
        assertTrue(large.reserveBytes>small.reserveBytes)
    }
    @Test fun cancelledCameraNeverHandoffsUntilBothActualOwnersRelease() {
        for (closeFirst in listOf(true,false)) {
            val g=RawBarrier()
            g.beginOpen(); g.connected(); g.write(); g.stop()
            assertFalse(g.takeCompletion())
            if(closeFirst) g.closed() else g.written()
            assertFalse(g.takeCompletion())
            if(closeFirst) g.written() else g.closed()
            assertTrue(g.takeCompletion())
            assertFalse(g.takeCompletion())
        }
        val late=RawBarrier()
        late.beginOpen(); late.stop()
        assertFalse(late.takeCompletion())
        late.connected(); assertFalse(late.takeCompletion())
        late.closed(); assertTrue(late.takeCompletion())
    }
}

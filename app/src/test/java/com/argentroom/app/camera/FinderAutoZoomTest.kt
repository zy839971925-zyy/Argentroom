// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.NormalRawLens
import com.argentroom.app.camera.maxraw.RawSize
import org.junit.Assert.*
import org.junit.Test

class FinderAutoZoomTest {
    private fun lens(child:String?, parent:String="0") = CameraHardwareLens(
        "lens:$parent:$child",parent,child,false,null,2.57f,emptyList(),emptyList(),null)
    private val wide = OpticAnchor(.774f,lens("3"))
    private val tele = OpticAnchor(3.15f,lens("4"))
    private val marks = listOf(wide,OpticAnchor(1f,lens("2")),tele)

    @Test fun noUnambiguousOpticalAnchorRetainsTheReportedCameraRange() {
        // Unknown catalog at startup, or two ambiguous lenses with the same label.
        val equivalent = OpticAnchor(wide.ratio, lens("5"))
        for (anchors in listOf(emptyList(), uniqueOpticMarks(listOf(wide, equivalent)))) {
            assertTrue(anchors.isEmpty())
            val dial = FinderAutoZoom(anchors)
            assertNull(dial.range)
            dial.home = 1f..8f
            assertEquals(1f..8f, dial.range)
            assertNull(automaticModule(anchors, 2f, null, false))
        }
    }

    @Test fun globalDragSurvivesSessionChangeAndReturnsToAuto() {
        val dial = FinderAutoZoom(marks)
        dial.home = 1f..10f
        assertEquals(.774f,dial.range!!.start,0f)
        dial.begin()
        dial.move(.83f,null,null)
        assertEquals(wide,automaticModule(marks,.83f,null,true))
        dial.switched(wide)
        dial.move(.92f,null,null)
        dial.settle()
        assertEquals(.92f/.774f,moduleZoom(dial.target!!,dial.module,1f..5f),.0001f)
        assertNull(automaticModule(marks,1f,wide,true))
        dial.end(true)
        assertFalse(dial.pending)
        assertEquals(tele,automaticModule(marks,5f,null,false))
        assertEquals(5f/3.15f,moduleZoom(5f,tele,1f..8f),.0001f)
        assertEquals(tele,automaticModule(marks,3.12f,tele,true))
        assertNull(automaticModule(marks,3.12f,tele,false))
    }

    @Test fun aReversalDuringBindingDoesNotSettleOnTheOldRequest() {
        val dial = FinderAutoZoom(marks)
        dial.begin()
        dial.move(.774f,null,null)
        dial.switched(wide)
        dial.move(1.5f,null,null)
        dial.end()
        dial.rebound()
        assertTrue(dial.pending)
        assertEquals(1.5f,dial.target!!,0f)
        dial.switched(null)
        dial.rebound()
        assertFalse(dial.pending)
    }

    @Test fun wideCanBeExternalOrLogicalButNeverBelowHardwareLimit() {
        val external = OpticAnchor(.646f,lens("3"))
        assertEquals(external,automaticModule(listOf(external),.7f,null,false))
        assertEquals(1f,moduleZoom(.7f,null,1f..8f),0f)
        assertEquals(.7f/.646f,moduleZoom(.7f,external,1f..8f),.0001f)
        val direct = OpticAnchor(.675f,lens(null,"3"))
        val reading = CameraOpticsObservation("3",2.57f,.7f,logicalCameraId="0")
        assertTrue(logicalModuleSeen(direct,reading))
        assertFalse(logicalModuleSeen(direct,reading.copy(physicalId="2")))
        assertFalse(logicalModuleSeen(direct,reading.copy(focalMm=6.62f)))
        assertFalse(logicalModuleSeen(direct,null))
    }

    @Test fun trialDoesNotInventPreviewProofOrPickAnotherPinnedLens() {
        val size = RawSize(4080,3056)
        val candidate = NormalRawLens("0","3",2.57f,size,size,90,5f,3.75f)
        fun trial(parent:String, route: CameraHardwareLens?) = trialReadout(listOf(candidate),parent,route,
            null, marks[1].route,.85f,marks,0,true)
        assertNull(trial("0",tele.route))
        assertNull(trial("1",null))
        val attempt = requireNotNull(trial("0",null))
        assertNull(attempt.previewTimestamp)
        assertEquals(6,attempt.exif)
        assertEquals(.85f/.774f,attempt.digitalCrop,.0001f)
    }
}

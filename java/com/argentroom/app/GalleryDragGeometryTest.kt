// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.library.*
import org.junit.Assert.*
import org.junit.Test

class GalleryDragGeometryTest {
    @Test fun gapsAndOuterPaddingNeverInventAnInitialFrame() {
        val widths=listOf(100f,110f,75f)
        assertEquals(-1,libraryFrameIndexAtX(5.99f,6f,2f,widths))
        assertEquals(0,libraryFrameIndexAtX(6f,6f,2f,widths))
        assertEquals(0,libraryFrameIndexAtX(105.99f,6f,2f,widths))
        assertEquals(-1,libraryFrameIndexAtX(106f,6f,2f,widths))
        assertEquals(-1,libraryFrameIndexAtX(107.99f,6f,2f,widths))
        assertEquals(1,libraryFrameIndexAtX(108f,6f,2f,widths))
        assertEquals(-1,libraryFrameIndexAtX(218.5f,6f,2f,widths))
        assertEquals(2,libraryFrameIndexAtX(220f,6f,2f,widths))
        assertEquals(-1,libraryFrameIndexAtX(295f,6f,2f,widths))
    }

    @Test fun edgeSpeedIsIndependentOfRefreshRateAndStopsAtBoundaries() {
        val v=libraryDragEdgeVelocity(590f,64f,600f,true,true)
        assertTrue(v>0)
        fun travel(fps:Int):Float {
            var total=0f
            var previous=0L
            for(frame in 1..fps){
                val now=frame*1_000_000_000L/fps
                total+=libraryDragFrameDelta(v,now-previous);previous=now
            }
            return total
        }
        for(fps in listOf(60,90,120))assertEquals(v,travel(fps),.01f)
        assertEquals(0f,libraryDragEdgeVelocity(590f,64f,600f,true,false),0f)
        assertEquals(0f,libraryDragEdgeVelocity(10f,64f,600f,false,true),0f)
        assertEquals(0f,libraryDragEdgeVelocity(300f,64f,600f,true,true),0f)
        assertEquals(0f,libraryDragEdgeVelocity(null,64f,600f,true,true),0f)
        assertEquals(0f,libraryDragEdgeVelocity(Float.NaN,64f,600f,true,true),0f)
        assertEquals(libraryDragEdgeVelocity(600f,64f,600f,true,true),
            libraryDragEdgeVelocity(10000f,64f,600f,true,true),0f)
        assertEquals(libraryDragFrameDelta(v,50_000_000L),libraryDragFrameDelta(v,2_000_000_000L),0f)
        assertEquals(0f,libraryDragFrameDelta(v,-2L),0f)
    }

    @Test fun aStartControlClearsEveryAdjacentOrOverlappingProtectedHole() {
        val holes=listOf(10 to 25,20 to 35,48 to 62)
        val plan=placeBesideCutout(300,holes,listOf(48,48),listOf(48,48))
        assertTrue(plan.fits)
        assertEquals(62,plan.startX[0])
        assertEquals(110,plan.startX[1])
        val targets=plan.startX.toList()+plan.endX.toList()
        for(x in targets)assertTrue("target $x overlaps a cutout",holes.none{(l,r)->x<r&&x+48>l})
        // Deterministic sweep of cutout spacings; a reported fit proves every
        // start and end target clears the full protected region.
        for(a in 1..90 step 7)for(b in a+1..180 step 11){
            val hs=listOf(a to a+20,b to b+31)
            val p=placeBesideCutout(300,hs,listOf(48,48),listOf(48,48))
            if(p.fits){
                assertTrue((p.startX.toList()+p.endX.toList()).all{x->
                    x>=0&&x+48<=300&&hs.none{(l,r)->x<r&&x+48>l}})
            }
        }
    }
}

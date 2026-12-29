package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

class CameraFinderBookmarkTest {
    private val auto = FinderSession("rear",false,null)
    private val pin = FinderOptic("rear:tele","rear","tele",false)
    private val pinned = auto.copy(optic=pin)
    private fun bookmark(route:FinderSession?=auto,zoom:Float?=2f,ev:Float?=.667f)=
        CameraFinderBookmark(route,zoom,ev,1.3f,true,true)

    @Test fun matchingAutoRestoresOnlyFiniteControls(){
        assertEquals(FinderControls(2f,.667f),bookmark().controlsFor(auto,false))
        assertEquals(FinderControls(null,.667f),bookmark(zoom=Float.NaN).controlsFor(auto,false))
        assertEquals(FinderControls(2f,null),bookmark(ev=Float.NEGATIVE_INFINITY).controlsFor(auto,false))
        assertNull(bookmark(zoom=0f,ev=null).controlsFor(auto,false))
        assertEquals(1.3f,bookmark().creativeEv,0f)
        assertTrue(bookmark().quick)
        assertTrue(bookmark().filmicLc)
    }

    @Test fun routeAndPhysicalEvidenceCannotBeGuessed(){
        val b=bookmark(pinned)
        assertNull(b.controlsFor(auto,true))
        assertNull(b.controlsFor(pinned.copy(front=true),true))
        assertNull(b.controlsFor(pinned.copy(logicalId="another"),true))
        assertNull(b.controlsFor(pinned.copy(optic=pin.copy(physicalId="wide")),true))
        assertNull(b.controlsFor(pinned,false))
        assertNull(bookmark(null).controlsFor(auto,true))
        assertEquals(FinderControls(2f,.667f),b.controlsFor(pinned,true))
    }

    @Test fun optionalLensRestoreNeverGatesOrRebindsUsableAutoFinder(){
        assertEquals(FinderRestoreLens.WAIT,finderRestoreLens(pin,null,false,false,false,false))
        assertEquals(FinderRestoreLens.REQUEST,finderRestoreLens(pin,null,true,true,false,false))
        assertEquals(FinderRestoreLens.ABANDON,finderRestoreLens(pin,null,false,false,true,false))
        assertEquals(FinderRestoreLens.ABANDON,finderRestoreLens(pin,null,true,true,true,false))
        assertEquals(FinderRestoreLens.ABANDON,finderRestoreLens(pin,null,true,false,false,false))
        assertEquals(FinderRestoreLens.ABANDON,finderRestoreLens(pin,null,true,true,false,true))
        assertEquals(FinderRestoreLens.USE_SESSION,finderRestoreLens(pin,pin,true,true,false,true))
        assertEquals(FinderRestoreLens.USE_SESSION,finderRestoreLens(null,null,false,false,false,false))
        assertEquals(FinderRestoreLens.ABANDON,finderRestoreLens(null,pin,true,true,true,false))
    }

    @Test fun preTransitionLifecycleWaitsWithoutAbandoningTheAcknowledgedSession(){
        assertEquals(FinderResumeAdmission.WAIT,finderResumeAdmission(false,true,true,false))
        assertEquals(FinderResumeAdmission.READY,finderResumeAdmission(true,true,true,false))
        assertEquals(FinderResumeAdmission.ABANDON,finderResumeAdmission(false,false,true,false))
        assertEquals(FinderResumeAdmission.ABANDON,finderResumeAdmission(true,true,false,false))
        assertEquals(FinderResumeAdmission.ABANDON,finderResumeAdmission(true,true,true,true))
    }

}

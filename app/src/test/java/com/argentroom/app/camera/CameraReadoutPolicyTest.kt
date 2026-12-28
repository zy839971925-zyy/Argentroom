// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.NormalRawLens
import com.argentroom.app.camera.maxraw.RawSize
import org.junit.Assert.*
import org.junit.Test

class CameraReadoutPolicyTest {
    private val full=RawSize(4080,3072)
    private val pre=RawSize(4064,3056)
    private val tele=NormalRawLens("0","8",11f,full,pre,90,6f,4f)
    private val main=tele.copy(physicalId="3",focalMm=6f,size=RawSize(8160,6144),pre=RawSize(8128,6112))
    private val direct=tele.copy(cameraId="8",physicalId=null)
    private val jpeg=RawSize(8000,6000)
    @Test fun frontCameraRetainsBackPreferenceButDoesNotRequestRawForItsJpegShutter() {
        for(front in listOf(false,true))for(prefer in listOf(false,true))for(quick in listOf(false,true)){
            val actual=cameraRawRequested(front,prefer,quick)
            assertEquals(!front&&prefer&&!quick,actual)
            val plan=planCameraSession(front,true,actual,false,1f,1f,true,false)
            assertEquals(actual,plan.usesRawDevelop)
            if(front)assertEquals("front_camera",plan.reason)
        }
    }
    private fun candidate(lenses:List<NormalRawLens>,logical:String?,physical:String?,focal:Float?,
        observedLogical:String?=logical,observedPhysical:String?=physical)=
        nativeReadoutCandidate(lenses,logical,physical,focal,observedLogical,observedPhysical)

    @Test fun uniquePhysicalParentAndActualFocalAreRequired() {
        val lenses=listOf(main,tele,direct,tele.copy(focalMm=16f))
        assertEquals(tele,candidate(lenses,"0","8",11.02f))
        assertEquals(direct,candidate(lenses,"8",null,11f))
        assertEquals(16f,candidate(lenses,"0","8",16f)?.focalMm ?:0f)
        assertNull(candidate(lenses,"0","3",11f))
        assertNull(candidate(lenses,"0","8",null))
        assertNull(candidate(lenses,"0","8",11.25f))
        assertNull(candidate(lenses,"999","8",11f))
        assertNull(candidate(lenses,"0","8",11f,observedPhysical=null))
        assertNull(candidate(lenses,"0","8",11f,observedPhysical="3"))
        assertNull(candidate(lenses,"0","8",11f,observedLogical="8"))
        assertNull(candidate(lenses+tele,"0","8",11f))
        assertNull(candidate(listOf(tele.copy(pre=RawSize(9999,9999))),"0","8",11f))
    }
    @Test fun aPinnedTeleRawCandidateNeverBorrowsTheLargerJpegOrPromisesACrop() {
        val offer=cameraReadoutOffer(true,true,true,tele,false,emptyList(),3.4f,jpeg,false)
        assertEquals(full,offer.nativeRawSource)
        assertEquals(0L,offer.estimatedPrintPixels)
        assertEquals(pre.pixels,offer.limitChoicePixels)
        assertFalse(CameraPixelLimit.MP48 in CameraPixelLimit.available(offer.limitChoicePixels))
        val square=cameraReadoutOffer(true,true,true,tele,false,emptyList(),1f,jpeg,true)
        assertEquals(3056L*3056,square.limitChoicePixels)
        assertEquals(0L,square.estimatedPrintPixels)
    }
    @Test fun unprovenOrUnavailableRawNeverInheritsJpegCapacity() {
        assertEquals(CameraReadoutOffer(),cameraReadoutOffer(true,true,true,null,true,listOf(8000 to 6000),1f,jpeg,false))
        assertEquals(CameraReadoutOffer(),cameraReadoutOffer(true,false,false,null,true,emptyList(),1f,jpeg,false))
        assertEquals(CameraReadoutOffer(),cameraReadoutOffer(true,false,false,null,false,emptyList(),1f,jpeg,false))
        assertEquals(CameraReadoutOffer(),cameraReadoutOffer(true,false,false,null,true,listOf(0 to 6000),1f,jpeg,false))
    }
    @Test fun ordinaryRawAndActuallyBoundJpegKeepSeparateGeometry() {
        val raw=cameraReadoutOffer(true,false,false,null,true,listOf(4080 to 3072),2f,jpeg,false)
        assertEquals(2040L*1536,raw.estimatedPrintPixels)
        val nativeRejectedButOrdinary=cameraReadoutOffer(true,true,false,null,true,listOf(4080 to 3072),2f,jpeg,false)
        assertEquals(raw,nativeRejectedButOrdinary)
        assertEquals(48_000_000L,cameraReadoutOffer(false,false,false,null,false,emptyList(),3.4f,jpeg,false).estimatedPrintPixels)
        assertEquals(36_000_000L,cameraReadoutOffer(false,false,false,null,false,emptyList(),3.4f,jpeg,true).estimatedPrintPixels)
        assertEquals(0L,cameraReadoutOffer(false,false,false,null,false,emptyList(),1f,null,false).estimatedPrintPixels)
    }
    @Test fun onlyActualSelectedMainHasTheMainMaximumMode() {
        val mainId="camera:0/physical:3"
        val teleId="camera:0/physical:8"
        assertTrue(mainMaximumReadoutAllowed(true,null,null,mainId,mainId))
        assertFalse(mainMaximumReadoutAllowed(true,null,null,mainId,teleId))
        assertFalse(mainMaximumReadoutAllowed(true,teleId,"8",mainId,teleId))
        assertFalse(mainMaximumReadoutAllowed(true,mainId,"3",mainId,mainId))
        assertFalse(mainMaximumReadoutAllowed(true,null,null,mainId,null))
        assertFalse(mainMaximumReadoutAllowed(false,null,null,mainId,mainId))
        assertTrue(mainMaximumReadoutAllowed(true,"camera:0",null,"camera:0","camera:0"))
        assertFalse(mainMaximumReadoutAllowed(true,"camera:8",null,"camera:0","camera:8"))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Inventories are controlled topology fixtures, not OEM device claims. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraOpticRecoveryTest {
    private fun l(parent:String,child:String?,mm:Int=75,front:Boolean=false)=
        CameraHardwareLens("camera:$parent"+(child?.let{"/physical:$it"}?:""),parent,child,front,mm,
            10.9f,emptyList(),emptyList(),null,maxDigitalZoom=8f)
    @Test fun aLogicalActiveMainWithoutAPhysicalReceiptMustNotInterruptThePinnedTeleShutter() {
        val tele = l("rear", "tele")
        // A logical result alone is valid on a physically pinned output. It cannot prove
        // a wrong lens and must not open a blocking recovery prompt after the grace timer.
        val logicalOnly = CameraOpticsObservation("wide", 4.3f, 1f, 0, null, "rear")
        val awaiting = physicalLensProof(tele, logicalOnly)
        assertEquals(PhysicalLensProof.AWAITING, awaiting)
        assertFalse(manualOpticNeedsRecovery(awaiting, false, false, false))
        assertFalse(manualOpticNeedsRecovery(physicalLensProof(tele, null), false, false, false))
        val contradictory = physicalLensProof(tele, logicalOnly.copy(physicalOutputResultId = "wide"))
        assertEquals(PhysicalLensProof.CONTRADICTED, contradictory)
        assertTrue(manualOpticNeedsRecovery(contradictory, false, false, false))
        assertTrue(manualOpticNeedsRecovery(awaiting, true, false, false))
        assertTrue(manualOpticNeedsRecovery(awaiting, false, true, false))
        assertTrue(manualOpticNeedsRecovery(awaiting, false, false, true))
    }
    @Test fun separateTeleAndMultipleParentsAreOneChoiceWithAllRealRoutes(){
        val main=l("wide",null,23);val sameFocalOther=l("dual","different");val direct=l("tele",null)
        val p=l("first","tele");val other=l("second","tele")
        val all=listOf(main,p,other,direct,sameFocalOther,p,l("front","tele",front=true))
        assertEquals(listOf(main,direct,sameFocalOther,all.last()),publicCameraLensChoices(all))
        val attempts=opticBindAttempts(direct,all)
        assertEquals(listOf(direct,direct,p,p,other,other),attempts.map{it.route})
        assertEquals(listOf(false,true,false,true,false,true),attempts.map{it.compatible})
        for(i in attempts.indices) assertEquals(if(i==attempts.lastIndex)OpticRetry.EXHAUSTED else OpticRetry.NEXT,
            opticRetry(attempts,i,attempts[i],true,false,false))
    }
    @Test fun overlappingGroupsWithoutDirectIdRemainOneManualChoiceAndDontGuessEqualFocals(){
        val t=l("sat-a","T");val alias=l("sat-b","T");val other=l("sat-b","U")
        val all=listOf(t,alias,other)
        assertEquals(listOf(t,other),publicCameraLensChoices(all))
        assertEquals(listOf(t,alias),opticBindAttempts(t,all).map{it.route}.distinct())
        assertEquals(listOf(t),publicCameraLensChoices(listOf(t)))
        assertTrue(publicCameraLensChoices(listOf(l("only",null))).isEmpty())
    }
    @Test fun staleOrBusyCannotAdvanceAndExperimentCannotTurnIntoAJpeg(){
        val r=l("sat","tele");val a=opticBindAttempts(r,listOf(r))
        assertEquals(OpticRetry.KEEP,opticRetry(a,1,a[0],true,false,false))
        assertEquals(OpticRetry.KEEP,opticRetry(a,0,a[0],false,false,false))
        assertEquals(OpticRetry.KEEP,opticRetry(a,0,a[0],true,true,false))
        assertEquals(OpticRetry.EXHAUSTED,opticRetry(a,0,a[0],true,false,true))
        assertFalse(ordinaryRawCandidate(false,true,true))
    }
    @Test fun compatibleOutputUsesRealCameraXResolutionFilterInSensorOrientation(){
        val missing=Size(8000,6000);val full=Size(4000,3000);val small=Size(1600,1200)
        val offered=listOf(missing,full,small)
        val selector=opticStreamSelector(listOf(full,small,Size(6000,8000)))
        val filter=requireNotNull(selector.resolutionFilter)
        assertEquals(listOf(full,small),filter.filter(offered,0))
        assertEquals(listOf(full,small),filter.filter(offered,90))
        assertTrue(filter.filter(listOf(missing),270).isEmpty())
        assertNull(opticStreamSelector(emptyList()).resolutionFilter)
    }
    @Test fun standaloneOrPinnedViewNeverOffersOtherModulesZoomRange(){
        val p=l("P","T");val d=l("T",null)
        assertEquals(.6f..100f,finderZoomRange(null,.6f,100f))
        assertEquals(1f..8f,finderZoomRange(p,.6f,100f))
        assertEquals(1f..4f,finderZoomRange(d,.6f,4f))
        assertEquals(1f..1f,finderZoomRange(p.copy(maxDigitalZoom=null),.6f,20f))
        assertNull(finderZoomRange(d,Float.NaN,4f))
    }

    @Test fun unequalLogicalActiveWithoutPhysicalFrameIsUnknownNotProofOfWrongLens(){
        val tele=l("group","tele")
        val logicalOnly=CameraOpticsObservation("main",3.5f,3f,logicalCameraId="group")
        assertEquals(PhysicalLensProof.AWAITING,physicalLensProof(tele,logicalOnly))
        val receipt=RequestedOpticReceipt.from(tele,logicalOnly)!!
        assertEquals("group",receipt.logical);assertEquals("tele",receipt.child);assertEquals("main",receipt.seenChild)
        assertNull(receipt.physicalFrame)
        val request=CameraShutterEvidence(CapturePlanRoute.JPEG,false,true,3f,3f,null,null,null,null,
            requestedOptic=receipt)
        assertEquals(request,CameraShutterEvidence.read(request.json()))
        assertNull(CameraShutterEvidence.read(request.json().apply { remove("requestedOptic") })?.requestedOptic)
        assertNull(RequestedOpticReceipt.from(tele.copy(logicalId="/private/path"),logicalOnly))
        val noDevice=RequestedOpticReceipt.from(tele,null)!!
        assertNull(noDevice.seenDevice)
    }
    @Test fun pinchFrameMailboxJoins240PacketsAndNeverCommitsCancelledOrReboundTail(){
        val frames=FinderZoomFrames()
        var callbacks=0
        val submit=mutableListOf<Float>()
        repeat(240){ i->
            if(frames.offer(1f+(i+1)/83.5f))callbacks++
            if(i%4==3)frames.drain()?.let(submit::add)
        }
        assertEquals(60,callbacks);assertEquals(60,submit.size)
        assertEquals(1f+240/83.5f,submit.last(),0f)
        assertTrue(submit.zipWithNext().all{(a,b)->a<b})
        assertTrue(frames.offer(5.12345f));assertEquals(5.12345f,frames.drain()!!,0f)
        assertTrue(frames.offer(8f));frames.cancel();assertNull(frames.drain())
        assertFalse(frames.offer(Float.NaN));assertNull(frames.drain())
        assertTrue(frames.offer(.67f));assertEquals(.67f,frames.drain()!!,0f)
    }
    @Test fun noDuplicateAtBoundaryOrReversalAndFailedRequestCanRetry(){
        val z=ZoomCommandTracker(1f)
        assertNull(z.enqueue(1f));val first=requireNotNull(z.enqueue(2.98765f))
        repeat(40){assertNull(z.enqueue(2.98765f))}
        assertNull(z.enqueue(1.25f));assertNull(z.enqueue(2.98765f))
        assertTrue(z.complete(first,2.98765f,true));assertNull(z.takeQueued())
        assertTrue(z.confirmed);assertNull(z.enqueue(2.98765f))
        assertFalse(z.complete(first,2.98765f,true))
        val failed=requireNotNull(z.enqueue(3.12345f));assertTrue(z.complete(failed,3.12345f,false))
        assertFalse(z.confirmed);assertNotNull(z.enqueue(3.12345f))
    }

    @Test fun threePublicBayerCandidatesRemainDistinctAndNeverClaimMaximumMode(){
        // Anonymous, public-facing geometry reported by a contemporary triple-camera HAL.
        // Capability input only: these rows are not same-shutter samples or proof of physical RAW.
        fun sensor(id:String,mm:Float,w:Double,h:Double)=l("group",id).copy(actualFocalMm=mm,
            focalChoicesMm=listOf(mm),sensorDiagonalMm=kotlin.math.hypot(w,h),rawSizes=listOf(Size(4096,3072)),
            reportsRawCapability=true,rawStreamMapReadable=true)
        val main=sensor("m",6.620f,9.994,7.496).copy(unityOpticalReference=true)
        val ultrawide=sensor("w",2.570f,5.014,3.760)
        val tele=sensor("t",17.100f,8.192,6.144)
        val all=listOf(tele,main,ultrawide);val anchors=opticalAnchors(finderOpticalUnity(all,null),publicCameraLensChoices(all))
        assertEquals(listOf(ultrawide,main,tele),anchors.map{it.route})
        assertEquals(.77386f,anchors[0].ratio,.0001f);assertEquals(3.15136f,anchors[2].ratio,.0001f)
        assertEquals(listOf(.8f,1f,3.2f),anchors.map{opticMarkLabel(it.ratio)})
        assertTrue(all.all{it.largestRaw==12_582_912L && it.maximumModeRaw==null && it.opticalRawSupport==true})
        // ERROR_CAMERA_CLOSED is a session event, not a RAW/JPEG capability claim.
        val closed=cameraXCaptureFailure(androidx.camera.core.ImageCapture.ERROR_CAMERA_CLOSED)
        assertEquals(CameraCaptureFailure.SESSION,closed);assertTrue(closed.retrySameCameraSession())
        assertFalse(closed.canTryBasicConnection());assertTrue(CameraCaptureFailure.REJECTED.canTryBasicConnection())
    }

    @Test fun finderUnityIsNotRawEligibilityOrFirstListedFocal(){
        val wide=l("default","wide").copy(mainMatch=true) // legacy RAW evidence is not a UI unity designation
        val main=l("default","main").copy(unityOpticalReference=true,rawSizes=emptyList())
        val others=listOf(wide,main)
        assertEquals(main,finderOpticalUnity(others,null))
        assertEquals(wide,finderOpticalUnity(others,wide.id))
        assertNull(finderOpticalUnity(listOf(wide),null))
        assertNull(finderOpticalUnity(listOf(main,wide.copy(unityOpticalReference=true)),null))
    }

    @Test fun anchorsUseSensorFieldNotFocalOrDigitalShortcuts(){
        fun fixed(id:String,f:Float,diag:Double)=l("group",id).copy(actualFocalMm=f,
            focalChoicesMm=listOf(f),sensorDiagonalMm=diag)
        val main=fixed("main",6f,9.0)
        val near=fixed("near",12f,6.0)
        val far=fixed("far",17.2f,6.0)
        val bad=fixed("bad",3f,Double.NaN);val variable=near.copy(id="zoom",physicalId="zoom",focalChoicesMm=listOf(12f,15f))
        val anchors=opticalAnchors(main,listOf(far,near,main,bad,variable))
        assertEquals(listOf(1f,3f,4.3f),anchors.map{opticMarkLabel(it.ratio)})
        assertEquals(listOf(main,near,far),anchors.map{it.route})
        assertTrue(opticalAnchors(null,listOf(main,far)).isEmpty())
        assertTrue(opticalAnchors(variable,listOf(main,far)).isEmpty())
        val stereo=near.copy(id="other",physicalId="other")
        assertEquals(listOf(main,far),uniqueOpticMarks(opticalAnchors(main,listOf(main,near,stereo,far))).map{it.route})
        assertEquals(listOf(1f),visibleOpticMarks(emptyList(),4))
        assertEquals(listOf(1f,4.3f),visibleOpticMarks(listOf(1f,3f,4.3f),2))
        assertEquals(listOf(1f),SpZoomTrack.from(.6f,100f)!!.shortcuts(4))
    }
    @Test fun liveFinderSeparatesSystemActiveSelectionPhysicalProofAndDirectDevices(){
        val direct=l("L",null).copy(reportedLogicalMulti=false)
        val p=l("L","T");val catalog=listOf(direct,p)
        fun sample(child:String?,proven:String?=null,parent:String="L")=
            CameraOpticsObservation(child,10.9f,1f,physicalOutputResultId=proven,logicalCameraId=parent)
        assertEquals(FinderOpticProof.IDLE,finderOpticLabel(false,p,sample("T","T"),catalog).proof)
        assertEquals(FinderOpticProof.UNKNOWN,finderOpticLabel(true,p,null,catalog).proof)
        assertEquals(FinderOpticProof.NOT_CONFIRMED,finderOpticLabel(true,p,sample("T"),catalog).proof)
        assertEquals(FinderOpticProof.NOT_CONFIRMED,finderOpticLabel(true,p,sample("T","T","old"),catalog).proof)
        assertEquals(FinderOpticProof.LOGICAL_ACTIVE,finderOpticLabel(true,null,sample("T"),catalog).proof)
        assertEquals(FinderOpticLabel(FinderOpticProof.CONFIRMED,"T",75,10.9f),finderOpticLabel(true,p,sample("T","T"),catalog))
        assertEquals(FinderOpticProof.UNKNOWN,finderOpticLabel(true,null,sample(null),listOf(p)).proof)
        assertEquals("L",finderOpticLabel(true,null,sample(null),listOf(direct)).id)
        assertNull(diagnosticOpticId("a/path/file"))
    }
    @Test fun shutterOnlyFrameSnapshotRejectsStaleGenerationAndNeverLogsByFrame(){
        val slot=FinderFrameFacts()
        slot.reset(1L);slot.record(1L,32L,100L,4,2,2)
        assertEquals("previewFrame=32 previewAgeMs=4 af=4 ae=2 awb=2",slot.summary(1L,4_000_100L))
        slot.reset(2L);slot.record(1L,33L,500L,4,2,2)
        assertEquals("preview3A=unknown",slot.summary(2L,600L))
        slot.record(2L,12L,900L,null,1,null);slot.record(2L,10L,1200L,2,0,99)
        assertEquals("previewFrame=12 previewAgeMs=0 af=null ae=1 awb=null",slot.summary(2L,1400L))
    }
}

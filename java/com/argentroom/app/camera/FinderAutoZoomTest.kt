// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.NormalRawLens
import com.argentroom.app.camera.maxraw.RawSize
import org.junit.Assert.*
import org.junit.Test

class FinderAutoZoomTest {
    private fun lens(child:String?, parent:String="0") = CameraHardwareLens(
        "lens:$parent:$child",parent,child,false,null,2.57f,emptyList(),emptyList(),null, maxDigitalZoom=8f)
    private val wide = OpticAnchor(.774f,lens("3"))
    private val tele = OpticAnchor(3.15f,lens("4"))
    private val marks = listOf(wide,OpticAnchor(1f,lens("2")),tele)

    @Test fun shorterTeleWinsWhenLongerTeleCannotFrameAndMeasuredLimitsSupersedeMetadata() {
        val mid = OpticAnchor(2f, lens("2t").copy(maxDigitalZoom=6f))
        val far = OpticAnchor(5f, lens("5t").copy(maxDigitalZoom=1f))
        val dial = FinderAutoZoom(listOf(mid, far))
        dial.recordRange(null,1f..3f)
        assertEquals(12f, dial.range!!.endInclusive,0f)
        assertEquals(far,dial.wanted(5f))
        assertEquals(mid,dial.wanted(10f))
        assertEquals(5f,moduleZoom(10f,mid,1f..6f),0f)
        dial.recordRange(mid,1f..1f)
        assertEquals(5f,dial.range!!.endInclusive,0f)
        dial.select(4f)
        assertEquals(5f,dial.target!!,0f) // 4→5 is relatively closer than 4→3
        dial.select(3.4f)
        assertEquals(3f,dial.target!!,0f)
        assertNull(dial.wanted(3f))
    }
    @Test fun exhaustedFiveMayKeepTenViaReachableTwoBeforeShutterOnce() {
        val mid = OpticAnchor(2f,lens("mid").copy(maxDigitalZoom=6f))
        val far = OpticAnchor(5f,lens("far").copy(maxDigitalZoom=3f))
        val dial = FinderAutoZoom(listOf(mid,far))
        dial.recordRange(null,1f..3f);dial.select(10f);dial.switched(far)
        assertFalse("stale sensor failure",dial.recoverFailedAutoBind(mid))
        assertTrue(dial.recoverFailedAutoBind(far));assertEquals(mid,dial.module);assertEquals(10f,dial.target!!,0f)
        assertFalse("never chain sensor re-opens",dial.recoverFailedAutoBind(mid))
        dial.recordRange(mid,1f..6f);assertEquals(5f,moduleZoom(dial.target!!,dial.module,1f..6f),0f)
        dial.rebound();assertNull(dial.target);assertEquals(mid,dial.module)
        dial.select(10f);assertEquals("new explicit user intent is not blacklisted",far,dial.wanted(10f))
    }

    @Test fun unknownCeilingCannotPretendRecoveryAndVerifiedHomeCanRetainField() {
        val unknown=OpticAnchor(2f,lens("uncertain").copy(maxDigitalZoom=null))
        val bad=OpticAnchor(5f,lens("five").copy(maxDigitalZoom=2f))
        val d=FinderAutoZoom(listOf(unknown,bad));d.recordRange(null,1f..2f);d.select(10f);d.switched(bad)
        assertFalse("unknown alternate reach",d.recoverFailedAutoBind(bad))
        d.recordRange(null,1f..10f);assertTrue(d.recoverFailedAutoBind(bad));assertNull(d.module)
        assertNull("must not immediately reselect unknown sibling",d.wanted(10f));d.rebound();assertNull(d.target)
        assertFalse("settled finder cannot fire delayed route recovery",d.recoverFailedAutoBind(bad))
    }

    @Test fun missingLensCeilingCanBeTriedWithoutAdvertisingExtraOrLoopingAfterBind() {
        val unknown = OpticAnchor(5f,lens("unknown").copy(maxDigitalZoom=null))
        val dial = FinderAutoZoom(listOf(unknown))
        dial.recordRange(null,1f..10f)
        assertEquals(10f,dial.range!!.endInclusive,0f)
        assertEquals(unknown,dial.wanted(8f))
        dial.recordRange(unknown,1f..1f)
        assertNull(dial.wanted(8f))
    }
    @Test fun temporaryRawFailuresPermitTheNextExplicitRequestAndNeverRetryThisExposure() {
        for(reason in listOf("storage","memory","close_timeout","configuration","exposure_unconfirmed_retained","cancelled","waiting_close"))
            assertFalse(blockSameFinderRawAttempt(42L,43L to reason))
        assertFalse(blockSameFinderRawAttempt(42L,42L to "combination"))
        assertFalse(blockSameFinderRawAttempt(42L,null))
    }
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

    @Test fun hiddenRoundedShortcutDoesNotEraseUniqueDisjointCaptureTransport() {
        val a = OpticAnchor(4.98f,lens("near").copy(maxDigitalZoom=1f))
        val b = OpticAnchor(5.01f,lens("far").copy(maxDigitalZoom=5f))
        val raw = listOf(b,a) // deliberately reverse provider enumeration order
        assertTrue("never show duplicate 5× buttons",uniqueOpticMarks(raw).isEmpty())
        val dial=FinderAutoZoom(raw);dial.recordRange(null,1f..2f)
        assertEquals(25.05f,dial.range!!.endInclusive,.001f)
        dial.select(10f);assertEquals(10f,dial.target!!,0f);assertEquals(b,dial.wanted(10f))
        assertEquals(a,dial.wanted(4.98f))
        dial.recordRange(a,1f..2f) // real session contradicts earlier disjoint metadata
        assertEquals(2f,dial.range!!.endInclusive,0f);assertNull(dial.wanted(10f))
    }

    @Test fun ambiguousUnknownOrTouchingSpansNeverSelectAnotherSensorByDisplayText() {
        val a=OpticAnchor(5f,lens("short").copy(maxDigitalZoom=1f))
        val b=OpticAnchor(5f,lens("long").copy(maxDigitalZoom=5f))
        for (raw in listOf(listOf(a,b),listOf(a.copy(ratio=4.98f,route=a.route.copy(maxDigitalZoom=null)),b))) {
            val dial=FinderAutoZoom(raw);dial.recordRange(null,1f..2f)
            assertEquals(2f,dial.range!!.endInclusive,0f);assertNull(dial.wanted(10f))
        }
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

    @Test fun knownWideAndTeleCannotSilentlyBecomeTheOnlyMainRaw() {
        val size = RawSize(4080,3056)
        val main = NormalRawLens("0","2",6.7f,size,size,90,5f,3.75f)
        val wideRaw = NormalRawLens("0","3",2.57f,size,size,90,5f,3.75f)
        fun test(options:List<NormalRawLens>,zoom:Float,selected:CameraHardwareLens?=null,
                 seen:CameraOpticsObservation?=null) =
            trialReadout(options,"0",selected,seen,marks[1].route,zoom,marks,0,true)
        assertNull(test(listOf(main), .85f))
        assertNull(test(listOf(main), 3.15f))
        assertNull(test(listOf(main), .85f, seen=CameraOpticsObservation("3",2.57f,.85f,logicalCameraId="0")))
        // Even a known wide RAW stream cannot cover more than its full field.
        assertNull(test(listOf(wideRaw), .7f))
        assertEquals(1.5f, requireNotNull(test(listOf(wideRaw),1.5f, selected=wide.route)).digitalCrop,.0001f)
        assertEquals(2f,requireNotNull(test(listOf(main),2f)).digitalCrop,.0001f)
        val direct=NormalRawLens("3",null,2.57f,size,size,90,5f,3.75f)
        val directRoute=OpticAnchor(.774f,lens(null,"3"))
        assertEquals(direct, trialReadout(listOf(direct),"3",null,CameraOpticsObservation("3",2.57f,.85f,logicalCameraId="3"),
            marks[1].route,.85f,listOf(directRoute,marks[1],tele),0,true)?.lens)
    }

    @Test fun nativeTrialNeedsAnAddressableChildNotEveryOptionalOutgoingPreviewField() {
        val size=RawSize(4096,3072)
        val child=NormalRawLens("parent","wide",2.5f,size,size,90,5f,3.75f)
        val pinned=lens("wide","parent").copy(actualFocalMm=2.5f)
        val route=SameFinderRawRoute("parent","wide",size,size)
        val logicalFrame=CameraOpticsObservation("wide",2.5f,.8f,logicalCameraId="parent")
        val pinnedFrame=logicalFrame.copy(physicalOutputResultId="wide",zoomRatio=1f)
        fun offer(selected:CameraHardwareLens?, seen:CameraOpticsObservation?, blocked:Set<SameFinderRawRoute> = emptySet(), jpeg:Boolean=true)=
            sameFinderRawRoute(child,selected,seen,blocked,jpeg)
        assertEquals(route,offer(null,logicalFrame))
        assertEquals(route,offer(pinned,pinnedFrame))
        // The requested child can be tried even if the outgoing finder cannot prove it.
        assertEquals(route,offer(pinned,logicalFrame))
        assertEquals(route,offer(pinned,null))
        assertEquals(route,offer(null,logicalFrame.copy(focalMm=null)))
        assertNull(sameFinderNativeCandidate(listOf(child,child.copy(focalMm=3f)),pinned,null))
        assertNull(offer(pinned,pinnedFrame.copy(physicalOutputResultId="wrong")))
        assertNull(offer(pinned,pinnedFrame.copy(logicalCameraId="unrelated")))
        assertNull(offer(null,logicalFrame.copy(physicalId="main")))
        assertNull(offer(null,logicalFrame.copy(logicalCameraId="unrelated")))
        assertNull(offer(null,logicalFrame.copy(focalMm=8f)))
        assertNull(offer(null,null))
        assertNull(offer(null,logicalFrame,setOf(route)))
        assertEquals(route,offer(null,logicalFrame,setOf(route.copy(size=RawSize(2048,1536)))))
        assertNull(offer(null,logicalFrame,jpeg=false)) // preserve a working ordinary RAW_JPEG session
        assertTrue(blockSameFinderRawAttempt(42L,43L to "combination"))
        assertFalse(blockSameFinderRawAttempt(42L,43L to "configuration"))
        assertFalse(blockSameFinderRawAttempt(42L,42L to "saved")) // stale previous shot
        assertFalse(blockSameFinderRawAttempt(42L,43L to "saved"))
        assertFalse(blockSameFinderRawAttempt(42L,43L to "retained"))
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

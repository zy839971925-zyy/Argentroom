// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class SpCameraSessionPolicyTest {
    @Test fun printCeilingsRebindOnlyActualTargetNegotiatedJpegOrMissingBinding(){
        for(basic in listOf(false,true))for(compatible in listOf(false,true)){
            assertFalse(outputCapNeedsCameraRebind(CameraCaptureFormat.RAW_JPEG,basic,compatible))
            assertEquals(!basic&&!compatible,outputCapNeedsCameraRebind(CameraCaptureFormat.JPEG,basic,compatible))
            assertTrue(outputCapNeedsCameraRebind(null,basic,compatible))
        }
        // The exact same native/fixed stream still honors each new print
        // ceiling after capture, rather than silently using an old recipe.
        val actualWidth=8000;val actualHeight=6000
        assertEquals(4000 to 3000,cameraPrintDimensions(actualWidth,actualHeight,CameraPixelLimit.MP12.pixels))
        val mid=cameraPrintDimensions(actualWidth,actualHeight,CameraPixelLimit.MP24.pixels)
        assertTrue(mid.first.toLong()*mid.second in 23_990_000L..24_000_000L)
        assertEquals(actualWidth to actualHeight,cameraPrintDimensions(actualWidth,actualHeight,CameraPixelLimit.MP48.pixels))
        assertEquals(actualWidth to actualHeight,cameraPrintDimensions(actualWidth,actualHeight,CameraPixelLimit.MAX.pixels))
        // An 8 MP ultra-wide remains exactly its actual dimensions at all caps.
        assertTrue(CameraPixelLimit.entries.all{cameraPrintDimensions(3264,2448,it.pixels)==(3264 to 2448)})
    }

    @Test fun confirmedZoomIsDistinctFromUnityAndRequiresMatchingReport() {
        val tracker = ZoomCommandTracker(1f)
        val token = tracker.start(2f)
        assertTrue(tracker.complete(token, 2f, true))
        fun plan(ratio: Float) = planCameraSession(false, true, true, false, 2f, ratio, tracker.confirmed, false)
        assertEquals("non_unity_zoom_jpeg", plan(2f).reason)
        assertEquals("zoom_unconfirmed", plan(1f).reason)
        assertFalse(plan(1f).usesRawDevelop)
    }

    @Test fun confirmedFixedLensUsesRawCropButLogicalSwitchAndStaleZoomDoNot() {
        val fixed = planCameraSession(false, true, true, false, 2f, 2f, true, false, true)
        assertTrue(fixed.usesRawDevelop)
        assertEquals("linear_raw_crop", fixed.reason)
        assertFalse(planCameraSession(false, true, true, false, 2f, 1f, true, false, true).usesRawDevelop)
        assertFalse(planCameraSession(false, true, true, false, .6f, .6f, true, false, true).usesRawDevelop)
        assertFalse(planCameraSession(false, true, true, false, 2f, 2f, true, false, false).usesRawDevelop)
    }

    @Test
    fun sessionPlanSeparatesCapabilityPreferenceBindAndDevelopSource() {
        val unityRaw = planCameraSession(
            frontCamera = false, rawSupported = true, prefersRaw = true, rawBindRefused = false,
            requestedRatio = 1f, confirmedRatio = 1f, zoomConfirmed = true, zoomAdjusting = false,
        )
        assertTrue(unityRaw.rawSupported)
        assertEquals(CameraCaptureFormat.RAW_JPEG, unityRaw.boundFormat)
        assertEquals(CameraDevelopSource.RAW_DNG, unityRaw.developSource)
        assertEquals("unity_raw", unityRaw.reason)

        val twoX = planCameraSession(
            frontCamera = false, rawSupported = true, prefersRaw = true, rawBindRefused = false,
            requestedRatio = 2f, confirmedRatio = 2f, zoomConfirmed = true, zoomAdjusting = false,
        )
        assertTrue(twoX.rawSupported)
        assertEquals(CameraCaptureFormat.RAW_JPEG, twoX.boundFormat)
        assertEquals(CameraDevelopSource.CAMERA_JPEG, twoX.developSource)
        assertEquals("non_unity_zoom_jpeg", twoX.reason)

        val refused = planCameraSession(
            frontCamera = false, rawSupported = true, prefersRaw = true, rawBindRefused = true,
            requestedRatio = 1f, confirmedRatio = 1f, zoomConfirmed = true, zoomAdjusting = false,
        )
        // Device capability remains true so user keeps format entry even if one bind failed.
        assertTrue(refused.rawSupported)
        assertEquals(CameraCaptureFormat.JPEG, refused.boundFormat)
        assertEquals(CameraDevelopSource.CAMERA_JPEG, refused.developSource)
        assertEquals("raw_bind_refused", refused.reason)

        val userJpeg = planCameraSession(
            frontCamera = false, rawSupported = true, prefersRaw = false, rawBindRefused = false,
            requestedRatio = 2f, confirmedRatio = 2f, zoomConfirmed = true, zoomAdjusting = false,
        )
        assertEquals(CameraCaptureFormat.JPEG, userJpeg.boundFormat)
        assertEquals("user_jpeg", userJpeg.reason)
    }

    @Test
    fun zoomCommandTrackerInvalidatesTimedOutAndSupersededCallbacks() {
        val tracker = ZoomCommandTracker(initialRatio = 2f)
        assertFalse(tracker.atUnity(2f))
        assertFalse(tracker.atUnity(1f))

        val first = tracker.start(1f)
        assertTrue(tracker.pending)
        assertFalse(tracker.atUnity(1f))

        // Timeout invalidates `first`: a late completion must NOT confirm unity.
        assertTrue(tracker.timeout())
        assertFalse(tracker.pending)
        assertFalse(tracker.complete(first, 1f, ok = true))
        assertFalse(tracker.atUnity(1f))

        // Out-of-order completion: second request supersedes third only if newer.
        val second = tracker.start(2f)
        val third = tracker.start(1f)
        assertFalse(tracker.complete(second, 2f, ok = true))
        assertTrue(tracker.pending)
        assertTrue(tracker.complete(third, 1f, ok = true))
        assertFalse(tracker.pending)
        assertTrue(tracker.atUnity(1f))

        // Dragging gates unity RAW eligibility until release.
        tracker.setDragging(true)
        assertFalse(tracker.atUnity(1f))
        tracker.setDragging(false)
        assertTrue(tracker.atUnity(1f))
    }

    @Test
    fun formatZoomNeverDisguisesNonUnityAsPlainOneX() {
        assertEquals("1×", formatZoom(1f))
        assertEquals("2×", formatZoom(2f))
        assertEquals(".6×", formatZoom(0.6f))
        assertEquals("2.35×", formatZoom(2.35f))
        assertEquals("1.03×", formatZoom(1.03f))
        assertEquals("≈1×", formatZoom(1.003f))
        assertEquals("≈1×", formatZoom(0.997f))
        // Dragging always displays 2 decimals for responsive micro-adjustment.
        assertEquals("1.00×", formatZoom(1f, dragging = true))
        assertEquals("2.35×", formatZoom(2.35f, dragging = true))
        assertEquals("≈1.00×", formatZoom(1.003f, dragging = true))
    }

    @Test
    fun zoomCommandTrackerCoalescesBurstsToOneInFlightPlusTail() {
        val tracker = ZoomCommandTracker(initialRatio = 1f)
        val first = requireNotNull(tracker.enqueue(1.5f))
        assertTrue(tracker.pending)
        assertFalse(tracker.atUnity(1f))

        // Rapid 120-240 Hz pinch events coalesce into a single latest tail.
        assertEquals(null, tracker.enqueue(2.0f))
        assertEquals(null, tracker.enqueue(2.4f))
        assertEquals(null, tracker.enqueue(1.0f))
        assertEquals(1.0f, tracker.desiredRatio, 0f)
        assertFalse(tracker.atUnity(1f))

        assertTrue(tracker.complete(first, 1.5f, ok = true))
        val tail = requireNotNull(tracker.takeQueued())
        assertEquals(1.0f, tail, 0f)
        assertEquals(null, tracker.takeQueued())

        val second = tracker.start(tail)
        assertFalse(tracker.atUnity(1f))
        assertTrue(tracker.complete(second, 1.0f, ok = true))
        assertTrue(tracker.atUnity(1f))

        // Timeout and close must clear any pending tail so nothing replays.
        val third = requireNotNull(tracker.enqueue(2.5f))
        assertEquals(null, tracker.enqueue(3.0f))
        assertTrue(tracker.timeout())
        assertFalse(tracker.pending)
        assertEquals(null, tracker.takeQueued())
        assertFalse(tracker.complete(third, 2.5f, ok = true))

        val fourth = requireNotNull(tracker.enqueue(1.8f))
        assertEquals(null, tracker.enqueue(1.0f))
        tracker.close()
        assertFalse(tracker.pending)
        assertEquals(null, tracker.takeQueued())
        assertFalse(tracker.complete(fourth, 1.8f, ok = true))
    }

    @Test
    fun zoomCommandTrackerSyncsInitialNullReportWithoutOverridingFailures() {
        val tracker = ZoomCommandTracker(initialRatio = null)
        assertFalse(tracker.atUnity(1f))
        assertTrue(tracker.observeReported(1f))
        assertTrue(tracker.atUnity(1f))
        // Repeated identical report is a no-op.
        assertFalse(tracker.observeReported(1f))

        // After a failed or timed-out user zoom request, passive reports must NOT re-confirm unity.
        val req = requireNotNull(tracker.enqueue(2f))
        assertFalse(tracker.observeReported(1f))
        assertTrue(tracker.timeout())
        assertFalse(tracker.atUnity(1f))
        assertFalse(tracker.observeReported(1f))
        assertFalse(tracker.atUnity(1f))
        assertFalse(tracker.complete(req, 2f, ok = true))
    }

    @Test fun observedLogicalOpticsAllowRealDigitalRawButNotAnUnsupportedWideLens() {
        for (z in listOf(1f,2f,3.4f)) {
            val crop = opticalDigitalCropRatio(z,23,23)
            assertEquals(z,crop ?: -1f,0f)
            val main = planCameraSession(false,true,true,false,z,z,true,false,true,crop,true)
            assertTrue(main.usesRawDevelop)
            assertEquals(z,main.rawCropRatio ?: -1f,0f)
        }
        val wide = opticalDigitalCropRatio(.6f,23,15)
        assertEquals(1f,wide ?: -1f,0f)
        assertFalse(planCameraSession(false,true,true,false,.6f,.6f,true,false,true,wide,false).usesRawDevelop)
        assertTrue(planCameraSession(false,true,true,false,.6f,.6f,true,false,true,wide,true).usesRawDevelop)
        assertFalse(planCameraSession(false,true,true,false,2f,2f,true,false,false,null,null).usesRawDevelop)
        assertNull(opticalDigitalCropRatio(.6f,23,23))
    }

    @Test fun quickZoomAtShutterCannotUseAnOlderOpticalObservation(){
        assertTrue(opticsMatchesConfirmedZoom(2f,2f))
        assertFalse(opticsMatchesConfirmedZoom(1f,3.4f))
        assertFalse(opticsMatchesConfirmedZoom(3.4f,2f))
        assertFalse(opticsMatchesConfirmedZoom(Float.NaN,2f))
        assertFalse(opticsMatchesConfirmedZoom(null,null))
        assertTrue(opticsMatchesConfirmedZoom(null,3.4f)) // old camera API; DNG validation remains
        val newRatio=opticalDigitalCropRatio(3.4f,23,23)
        assertEquals(3.4f,newRatio!!,.0001f)
        val staleObservation=planCameraSession(false,true,true,false,3.4f,3.4f,true,false,
            fixedRawFieldOfView=false,observedRawCropRatio=null)
        assertFalse(staleObservation.usesRawDevelop)
        assertEquals("non_unity_zoom_jpeg",staleObservation.reason)
        val confirmed=planCameraSession(false,true,true,false,3.4f,3.4f,true,false,
            fixedRawFieldOfView=true,observedRawCropRatio=newRatio,opticalRawSupport=true)
        assertTrue(confirmed.usesRawDevelop);assertEquals(3.4f,confirmed.rawCropRatio!!,.0001f)
        val switching=planCameraSession(false,true,true,false,2f,3.4f,true,true,
            fixedRawFieldOfView=true,observedRawCropRatio=newRatio,opticalRawSupport=true)
        assertFalse(switching.usesRawDevelop);assertEquals("zoom_unconfirmed",switching.reason)
        assertFalse(planCameraSession(false,true,true,false,.6f,.6f,true,false,
            fixedRawFieldOfView=false,observedRawCropRatio=null,opticalRawSupport=false).usesRawDevelop)
    }
}

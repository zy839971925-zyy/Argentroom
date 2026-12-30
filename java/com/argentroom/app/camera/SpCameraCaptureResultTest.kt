package com.argentroom.app.camera

import com.argentroom.app.camera.SpCameraCaptureResult.Input
import com.argentroom.app.camera.SpCameraCaptureResult.SavedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpCameraCaptureResultTest {
    @Test
    fun dualCaptureWaitsForBothFilesInEitherOrder() {
        for (first in SavedImage.entries) {
            val capture = SpCameraCaptureResult(expectsDng = true, useDng = true)
            val second = SavedImage.entries.single { it != first }
            assertNull(capture.saved(first))
            assertNull(capture.saved(first))
            assertEquals(Input.RAW, capture.saved(second))
            assertNull(capture.saved(second))
            assertNull(capture.error())
        }
    }

    @Test
    fun processingErrorDoesNotDiscardTheOtherFormatsLateJpeg() {
        val capture = SpCameraCaptureResult(expectsDng = true, useDng = true)
        assertNull(capture.error())
        assertEquals(Input.JPEG, capture.saved(SavedImage.JPEG))
        assertNull(capture.saved(SavedImage.DNG))
    }

    @Test
    fun missingDngUsesTheCompletedJpegAtTimeout() {
        val capture = SpCameraCaptureResult(expectsDng = true, useDng = true)
        assertNull(capture.saved(SavedImage.JPEG))
        assertEquals(Input.JPEG, capture.timeout())
    }

    @Test
    fun zoomedDualCaptureReleasesJpegWithoutWaitingForUnusedRaw() {
        val capture = SpCameraCaptureResult(expectsDng = true, useDng = false)
        assertEquals(Input.JPEG, capture.saved(SavedImage.JPEG))
        assertEquals(true, capture.awaitingDng)
        assertNull(capture.saved(SavedImage.DNG))
        val rawFirst = SpCameraCaptureResult(expectsDng = true, useDng = false)
        assertNull(rawFirst.saved(SavedImage.DNG))
        assertEquals(Input.JPEG, rawFirst.saved(SavedImage.JPEG))
        assertEquals(false, rawFirst.awaitingDng)
    }

    @Test
    fun jpegOnlyCaptureCompletesAsSoonAsItHasAJpeg() {
        val good = SpCameraCaptureResult(expectsDng = false, useDng = false)
        assertEquals(Input.JPEG, good.saved(SavedImage.JPEG))
        val bad = SpCameraCaptureResult(expectsDng = false, useDng = false)
        assertEquals(Input.FAILED, bad.error())
        assertNull(bad.saved(SavedImage.JPEG))
    }

    @Test
    fun callbackTimeoutWithCompletedDngRetainsRawPrivatelyInsteadOfFailing() {
        val capture = SpCameraCaptureResult(expectsDng = true, useDng = true)
        assertNull(capture.saved(SavedImage.DNG))
        assertEquals(Input.RETAIN_RAW_ONLY, capture.timeout())
        assertNull(capture.saved(SavedImage.JPEG))
        assertNull(capture.timeout())
    }

    @Test
    fun jpegErrorWithCompletedDngSettlesImmediatelyToRetainRawOnlyInEitherOrder() {
        val dngFirst = SpCameraCaptureResult(expectsDng = true, useDng = false)
        assertNull(dngFirst.saved(SavedImage.DNG))
        assertEquals(Input.RETAIN_RAW_ONLY, dngFirst.error())
        assertNull(dngFirst.timeout())

        val errorFirst = SpCameraCaptureResult(expectsDng = true, useDng = true)
        assertNull(errorFirst.error())
        assertEquals(Input.RETAIN_RAW_ONLY, errorFirst.saved(SavedImage.DNG))
        assertNull(errorFirst.saved(SavedImage.JPEG))
    }

    @Test
    fun dualErrorsOrEmptyTimeoutFailOnce() {
        val bothFailed = SpCameraCaptureResult(expectsDng = true, useDng = true)
        assertNull(bothFailed.error())
        assertEquals(Input.FAILED, bothFailed.error())
        assertNull(bothFailed.timeout())

        val timedOutEmpty = SpCameraCaptureResult(expectsDng = true, useDng = true)
        assertEquals(Input.FAILED, timedOutEmpty.timeout())
        assertNull(timedOutEmpty.timeout())
    }
}

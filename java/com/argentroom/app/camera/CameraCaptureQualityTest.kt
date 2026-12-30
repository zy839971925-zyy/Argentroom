// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

class CameraCaptureQualityTest {
    @Test fun digitalCropStartsFromActualSensorNotInterpolatedJpeg() {
        val plan = CameraRawFraming(2f, listOf(8192 to 6144), 6.4f)
        assertEquals(.5f to .375f, plan.extent(4f / 3f, false))
        assertEquals(.375f to .5f, plan.extent(3f / 4f, false))
        assertEquals(.375f to .375f, plan.extent(4f / 3f, true))
        assertTrue(plan.matchesFullFrame(8192, 6144))
        assertTrue(plan.matchesFullFrame(6080, 8100))
        assertFalse(plan.matchesFullFrame(4096, 3072))
        assertFalse(plan.matchesFullFrame(4000, 3000))
        assertFalse(plan.matchesFocalLength(12f))
        assertTrue(plan.matchesFocalLength(6.35f))
    }

    @Test fun neverEnlargeActualCropAndCapEveryAspect() {
        assertEquals(2000 to 1500, cameraPrintDimensions(2000, 1500, 12_000_000))
        assertEquals(3264 to 2448, cameraPrintDimensions(3264, 2448, 12_000_000))
        assertEquals(8192 to 6144, cameraPrintDimensions(8192, 6144, null))
        for (w in listOf(1, 1024, 1500, 4000, 8192, 16384))
            for (h in listOf(1, 768, 2000, 3000, 6144, 16384))
                for (limit in listOf(1L, 12_000_000L, 24_000_000L, 48_000_000L)) {
                    val (a, b) = cameraPrintDimensions(w, h, limit)
                    assertTrue(a in 1..w && b in 1..h)
                    assertTrue(a.toLong() * b <= limit)
                    if (w.toLong() * h <= limit) assertEquals(w to h, a to b)
                }
    }

    @Test fun limitUsesBothCroppedAxesAndIgnoresOrientation() {
        assertEquals(4096L * 3072, cameraCropPixels(8193, 6145, 2f, false))
        assertEquals(3072L * 3072, cameraCropPixels(6145, 8193, 2f, true))
        assertEquals(3000L * 3000, cameraCropPixels(4000, 3000, 1f, true))
        assertEquals(0L, cameraCropPixels(8192, 6144, Float.NaN, false))
        for (ratio in listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f, -2f)) {
            assertFalse(planCameraSession(false, true, true, false, ratio, 2f, true, false, true).usesRawDevelop)
        }
    }

    @Test fun optionsDependOnReportedRouteCapacity() {
        assertEquals(listOf(CameraPixelLimit.MP12, CameraPixelLimit.MAX), CameraPixelLimit.available(8_000_000))
        assertEquals(listOf(CameraPixelLimit.MP12, CameraPixelLimit.MP24, CameraPixelLimit.MAX),
            CameraPixelLimit.available(25_000_000))
        assertEquals(CameraPixelLimit.entries, CameraPixelLimit.available(50_000_000))
    }

    @Test fun realJpegCapKeepsCropSamplesWithoutRerenderingAnEntireRemosaic() {
        assertEquals(4000, cameraJpegDecodeEdge(8000,6000,16384,12_000_000L,false,null))
        assertEquals(4619, cameraJpegDecodeEdge(8000,6000,16384,12_000_000L,true,null))
        assertEquals(4000, cameraJpegDecodeEdge(3000,4000,16384,12_000_000L,false,null))
        assertEquals(2400, cameraJpegDecodeEdge(1800,2400,2400,12_000_000L,false,null))
        assertTrue(cameraJpegDecodeEdge(8000,6000,16384,12_000_000L,false,cameraFilmGateRatio("135")) > 4000)
    }

    @Test fun onlyClearUprightOrientationDisagreementRejectsRaw() {
        assertTrue(captureOrientationsConflict(.75f,4080,3056))
        assertTrue(captureOrientationsConflict(1.333f,3056,4080))
        assertFalse(captureOrientationsConflict(.75f,3056,4080))
        assertFalse(captureOrientationsConflict(1f,3056,4080))
        assertFalse(captureOrientationsConflict(null,3056,4080))
    }

    @Test fun observedPhysicalIdentityIsCheckedEvenWithoutDigitalCrop() {
        val optical = CameraRawFraming(1f,listOf(4080 to 3056),6.4f,strictFocalMatch=true)
        assertTrue(optical.matchesFullFrame(3056,4080))
        assertFalse(optical.matchesFullFrame(1500,2000))
        assertTrue(optical.matchesFocalLength(6.4f))
        assertFalse(optical.matchesFocalLength(2.1f))
        assertFalse(optical.matchesFocalLength(null))
    }

}

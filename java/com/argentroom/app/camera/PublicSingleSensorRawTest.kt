// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.NormalRawLens
import com.argentroom.app.camera.maxraw.RawSize
import org.junit.Assert.*
import org.junit.Test

/** Real core selection with Camera2-shaped inventory, not a hardware capture or OEM claim. */
class PublicSingleSensorRawTest {
    private val size = RawSize(4080, 3072)
    private val native = NormalRawLens("tele", null, 8f, size, size, 90, 6f, 4f)
    private val tele = CameraHardwareLens("direct:tele", "tele", null, false, 80, 8f,
        emptyList(), emptyList(), null, reportedLogicalMulti = false)
    private val route = SameFinderRawRoute("tele", "tele", size, size)
    private val observed = CameraOpticsObservation(null, 8f, 2f, logicalCameraId = "tele")

    @Test fun directTeleHasNoSeparateChildIdButCanOfferAndCropItsOwnRawAtTwoAndFiveTimes() {
        assertEquals(native, sameFinderNativeCandidate(listOf(native), tele, null))
        assertEquals(route, sameFinderRawRoute(native, tele, null, emptySet(), true))
        // No active physical ID is normal for an already open single-sensor CameraDevice.
        assertEquals(route, sameFinderRawRoute(native, null, observed, emptySet(), true))
        for (zoom in listOf(2f, 5f)) {
            val chosen = requireNotNull(sameFinderNativeCandidate(listOf(native), tele, observed))
            val attempt = requireNotNull(trialReadout(listOf(chosen), "tele", tele, observed, null, zoom, emptyList(), 90, false))
            assertEquals(zoom, attempt.digitalCrop, 0f)
            assertEquals("tele", attempt.lens.cameraId)
            assertNull(attempt.previewTimestamp) // not photographic proof
        }
    }

    @Test fun noWrongPhysicalSourceNoImplicitFallbackAndNoChangingUnrelatedStreams() {
        assertNull(sameFinderNativeCandidate(listOf(native), tele, observed.copy(logicalCameraId = "other")))
        assertNull(sameFinderNativeCandidate(listOf(native), tele, observed.copy(physicalId = "wider")))
        assertNull(sameFinderNativeCandidate(listOf(native), tele, observed.copy(physicalOutputResultId = "wider")))
        assertNull(sameFinderNativeCandidate(listOf(native), tele.copy(reportedLogicalMulti = true), null))
        assertNull(sameFinderNativeCandidate(listOf(native, native.copy(focalMm = 10f)), tele, null))
        assertNull(sameFinderNativeCandidate(listOf(native), null, null))
        assertNull(sameFinderRawRoute(native, tele, observed, setOf(route), true))
        assertNull(sameFinderRawRoute(native, tele, observed, emptySet(), false))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.ImageCapture
import org.junit.Assert.*
import org.junit.Test

class PhysicalSizeEvidenceTest {
    private val offered = listOf(203, 101, 303, 404)
    @Test fun dualRawPrimaryNeverBlocksTheShutterOnAJpegOnlySizeMismatch() {
        val sensor = 4048 to 3044
        val photo = 4032 to 3024
        fun fact(format: Int?, actual: Pair<Int,Int>?, rawComplete:Boolean=true, jpegComplete:Boolean=true) =
            pinnedStillSize(format, actual, listOf(sensor), rawComplete, listOf(photo), jpegComplete)
        for (raw in listOf(ImageCapture.OUTPUT_FORMAT_RAW_JPEG, ImageCapture.OUTPUT_FORMAT_RAW)) {
            assertEquals(PinnedStillSize.MATCH, fact(raw, sensor))
            // A RAW surface unavailable in the reported RAW list is not a proven
            // JPEG substitution. Allow one exposure; validate the actual retained DNG.
            assertEquals(PinnedStillSize.RAW_MAP_DISAGREEMENT, fact(raw, photo))
            assertFalse(fact(raw, photo).blocksShutter)
            assertEquals(PinnedStillSize.UNKNOWN, fact(raw, photo, rawComplete=false))
            assertEquals(PinnedStillSize.UNKNOWN, fact(raw, null))
        }
        assertEquals(PinnedStillSize.MATCH, fact(ImageCapture.OUTPUT_FORMAT_JPEG, photo))
        assertTrue(fact(ImageCapture.OUTPUT_FORMAT_JPEG, sensor).blocksShutter)
        assertEquals(PinnedStillSize.UNKNOWN, fact(ImageCapture.OUTPUT_FORMAT_JPEG, sensor, jpegComplete=false))
        assertEquals(PinnedStillSize.UNKNOWN, fact(null, sensor))
    }
    @Test fun eitherFailedMapNeverEliminatesAnotherUsablePhysicalOutput() {
        for (throwsFast in listOf(false, true)) for (throwsSlow in listOf(false, true)) {
            val r = readPhysicalSizes(
                normal = { if (throwsFast) throw IllegalArgumentException("HAL map"); listOf(101, -1) },
                slow = { if (throwsSlow) throw IllegalStateException("HAL map"); listOf(303, 101) },
                usable = { it > 0 },
            )
            assertEquals(!throwsFast && !throwsSlow, r.complete)
            val candidates = orderedPhysicalSizes(offered, r.values.toSet(), r.complete)
            if (!r.complete) {
                assertEquals(offered.toSet(), candidates.toSet())
                assertFalse(conflictsWithPhysicalSizes(404, r.values, r.complete))
                assertEquals(offered.filter(r.values::contains), candidates.take(r.values.size))
            } else {
                assertEquals(listOf(101, 303), candidates)
                assertTrue(conflictsWithPhysicalSizes(404, r.values, r.complete))
            }
            assertFalse(conflictsWithPhysicalSizes(null, r.values, r.complete))
        }
    }
    @Test fun nullHighResolutionMapIsNormalOnNonBurstDevicesAndOutOfMemoryIsNotAnEmptyMap() {
        val r = readPhysicalSizes(normal = { listOf(203, 203) }, slow = { null }, usable = { it > 0 })
        assertTrue(r.complete); assertEquals(listOf(203), r.values)
        assertEquals(listOf(203), orderedPhysicalSizes(offered, r.values.toSet(), r.complete))
        var triedAnother = false
        assertThrows(OutOfMemoryError::class.java) {
            readPhysicalSizes<Int>({ throw OutOfMemoryError("injected") }, { triedAnother = true; null }, { true })
        }
        assertFalse(triedAnother)
    }
}

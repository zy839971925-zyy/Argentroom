// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test

class FinderFormatBindingTest {
    @Test fun unknownMetadataDoesNotMeanUnsupportedRaw() {
        val jpeg = 7; val dual = 14
        assertNull(reportedRawJpeg(null, jpeg, dual))
        assertNull(reportedRawJpeg(emptySet(), jpeg, dual))
        assertNull(reportedRawJpeg(setOf(123), jpeg, dual))
        assertEquals(false, reportedRawJpeg(setOf(jpeg), jpeg, dual))
        assertEquals(true, reportedRawJpeg(setOf(jpeg, dual), jpeg, dual))
        for (report in listOf(null, false, true)) {
            assertEquals(report != false, attemptFinderRaw(false, false, report))
            assertFalse(attemptFinderRaw(true, false, report))
            assertFalse(attemptFinderRaw(false, true, report))
        }
    }

    @Test fun allActualBindingOutcomesHaveFiniteAttemptsAndNoShutter() {
        // 0=success, 1=the format builder throws, 2=HAL refuses use-case bind.
        for (requested in listOf(false, true)) for (raw in 0..2) for (jpeg in 0..2) {
            val built = mutableListOf<Boolean>(); val bound = mutableListOf<Boolean>()
            val cleaned = mutableListOf<Boolean>(); var rawRefusals = 0
            val negotiated = bindFinderFormat(
                requested,
                build = { mode -> built += mode
                    if ((if (mode) raw else jpeg) == 1) throw IllegalArgumentException()
                    mode
                },
                bind = { mode -> bound += mode
                    if ((if (mode) raw else jpeg) == 2) Result.failure(IllegalStateException()) else Result.success("bound")
                },
                unbindRejected = { cleaned += it },
                reportRawRefusal = { rawRefusals++ },
            )
            val firstFailed = requested && raw != 0
            val finalRaw = requested && raw == 0
            val status = if (finalRaw) raw else jpeg
            val attempts = if (firstFailed) listOf(true, false) else listOf(requested)
            assertEquals(attempts, built)
            assertEquals(attempts.filter { (if (it) raw else jpeg) != 1 }, bound)
            assertEquals(if (requested && raw == 2) listOf(true) else emptyList<Boolean>(), cleaned)
            assertEquals(if (firstFailed) 1 else 0, rawRefusals)
            assertEquals(firstFailed, negotiated.rawRefused)
            assertEquals(if (status == 1) null else finalRaw, negotiated.capture)
            assertEquals(status == 0, negotiated.camera.isSuccess)
        }
    }

    @Test fun fatalVirtualMachineFailureIsNotReinterpretedAsUnsupportedFormat() {
        var jpegAttempts = 0
        assertThrows(OutOfMemoryError::class.java) {
            bindFinderFormat<Boolean, String>(true, build = {
                if (!it) jpegAttempts++
                throw OutOfMemoryError("injected")
            }, bind = { Result.success("unused") }, unbindRejected = {}, reportRawRefusal = {})
        }
        assertEquals(0, jpegAttempts)
    }
}

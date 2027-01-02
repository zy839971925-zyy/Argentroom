// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.runtime.mutableStateOf
import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.app.silverphase.SpLatitude
import com.argentroom.app.silverphase.SpLatitudeUi
import com.argentroom.engine.SpektraParams
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercises the production collector, not a competing preview decode. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@OptIn(ExperimentalCoroutinesApi::class)
class EditorLatitudeOwnershipTest {
    private fun measurement(ev: Double) = SpLatitude(
        DoubleArray(128).also { it[64] = 1.0 }, -16.0, 16.0,
        -4.0, 4.0, doubleArrayOf(-4.0, 4.0), doubleArrayOf(0.01, 0.9),
        1.0, 1, ev, false,
    )
    private fun ready() = LatitudeInput.Ready(DecodedSourceCache.FrameIdentity(), SpektraParams(
        "kodak_portra_400", "kodak_portra_endura"))
    @Test fun draggingCancelsExistingAnalysisAndOnlyTheCurrentDisplayedIdentityPublishes() = runTest {
        val a = ready()
        val b = ready()
        val input = MutableStateFlow<LatitudeInput>(a)
        val ui = mutableStateOf<SpLatitudeUi>(SpLatitudeUi.Idle)
        var started = 0
        var completed = 0
        var stopped = 0
        val job = launch {
            collectLatitudeInputs(input, { input.value }, ui, "unavailable") { request ->
                started++
                try {
                    delay(1000)
                    completed++
                    measurement(if (request == a) -2.0 else 1.0)
                } finally { stopped++ }
            }
        }
        try {
            runCurrent(); advanceTimeBy(301); runCurrent()
            assertEquals(1, started)
            input.value = LatitudeInput.Editing
            runCurrent()
            assertEquals(SpLatitudeUi.Paused, ui.value)
            assertEquals(1, stopped)
            assertEquals(0, completed)
            advanceTimeBy(1500); runCurrent()
            assertEquals(1, started)
            // Same URI could have been redecoded; identity, not URI, is decisive.
            a.frame.retire()
            input.value = b
            advanceTimeBy(1301); runCurrent()
            assertEquals(2, started)
            assertEquals(1, completed)
            assertEquals(1.0, (ui.value as SpLatitudeUi.Ready).latitude.meterEv, 0.0)
            // The verified same settled input may reuse its record after a
            // temporary pause, without remeasuring or beginning a decode.
            input.value = LatitudeInput.Editing
            runCurrent()
            assertTrue((ui.value as SpLatitudeUi.Ready).pausedByEdit)
            input.value = b
            runCurrent()
            assertFalse((ui.value as SpLatitudeUi.Ready).pausedByEdit)
            assertEquals(2, started)
        } finally { job.cancel() }
    }

    @Test fun waitingTimesOutWithoutStartingAnotherDecodeAndRecoversWhenProofArrives() = runTest {
        val input = MutableStateFlow<LatitudeInput>(LatitudeInput.Waiting)
        val ui = mutableStateOf<SpLatitudeUi>(SpLatitudeUi.Idle)
        var started = 0
        val job = launch {
            collectLatitudeInputs(input, { input.value }, ui, "source failed") {
                started++
                measurement(0.25)
            }
        }
        try {
            runCurrent()
            advanceTimeBy(METER_REFERENCE_WAIT_MS + 1); runCurrent()
            assertEquals(SpLatitudeUi.Failed("source failed"), ui.value)
            assertEquals(0, started)
            input.value = ready()
            advanceTimeBy(301); runCurrent()
            assertEquals(1, started)
            assertEquals(0.25, (ui.value as SpLatitudeUi.Ready).latitude.meterEv, 0.0)
        } finally { job.cancel() }
    }
}

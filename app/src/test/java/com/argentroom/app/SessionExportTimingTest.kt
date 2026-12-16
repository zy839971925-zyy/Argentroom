/* Argentroom · display only timings from the same commit as the saved file. GPLv3. */
package com.argentroom.app

import com.argentroom.app.export.EditorExportTrace
import com.argentroom.app.export.EditorExportTrace.Route
import com.argentroom.app.export.EditorExportTrace.Step
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportPairSeal
import com.argentroom.app.export.ExportPhaseSnapshot
import com.argentroom.app.export.ExportRouteProof
import com.argentroom.engine.SpektraParams
import com.argentroom.app.export.ExportReading
import com.argentroom.app.export.ExportReading.Part
import com.argentroom.app.export.ExportReadingSlot
import com.argentroom.app.export.ExportReconciliationPendingException
import com.argentroom.app.export.ExportTerminalOutcome
import org.junit.Assert.*
import org.junit.Test

class SessionExportTimingTest {
    private val format = ExportFormat.JPEG
    private val success = ExportTerminalOutcome.Success(
        format, 18, null, 19, ExportPhaseSnapshot(0, 0, 0, 0, 0, 0),
        publishedUri = "content://example/private/source.jpg",
    )

    private fun measured(route: Route = Route.RENDER, ms: Long = 15_001): ExportReading.Saved {
        var t = 2_000L
        val trace = EditorExportTrace { t }
        trace.route = route
        trace.enter(if (route == Route.RENDER) Step.SIMULATE else Step.ENCODE_PUBLISH)
        t += ms
        trace.published()
        t += 125
        trace.finish(17, true)
        return requireNotNull(trace.reading(format))
    }

    private fun pairSeal(value: String = "a".repeat(64)) = ExportPairSeal.capture(
        SpektraParams(filmProfile = "cinestill_800t", printProfile = "kodak_2383"), value,
    ) { error("a second key is not needed for Exact") }

    private fun fresh(fast: Boolean) = measured(ms = if (fast) 12_345L else 70_123L).copy(
        proof = ExportRouteProof(4096, fast, fastNoise = true, gpu = true),
        decoded = ExportReading.Pixels(5856, 3909),
        rendered = ExportReading.Pixels(5856, 3909),
        output = ExportReading.Pixels(4096, 2734),
    )

    @Test fun onlyAdjacentFreshOppositeRequestsAreComparedInEitherOrder() {
        val slot = ExportReadingSlot()
        fun publish(saved: ExportReading.Saved, seal: ExportPairSeal? = pairSeal()): ExportReading.PairTiming? {
            slot.begin(true)
            slot.complete(success, saved, seal)
            return (slot.value.value as ExportReading.Saved).consecutive
        }
        val fast = fresh(true)
        val exact = fresh(false)
        val wanted = ExportReading.PairTiming(12_345L, 70_123L)
        assertNull(publish(fast))
        assertNull(publish(fast))
        assertEquals(wanted, publish(exact))
        assertEquals(wanted, publish(fast))
        val published = slot.value.value.toString()
        assertFalse(published.contains("a".repeat(64)))
        assertFalse(published.contains("source.jpg"))
        assertNull(publish(exact, pairSeal("b".repeat(64))))
        assertNull(publish(fast))
        assertNull(publish(exact, null))
        assertNull(publish(fast))
        slot.begin(false)
        assertNull(publish(exact))
        slot.begin(true)
        slot.clear()
        slot.complete(success, fast, pairSeal())
        assertNull(slot.value.value)
        assertNull(publish(exact))
        slot.begin(true)
        slot.complete(ExportTerminalOutcome.Cancelled(format, 8, 2), fast, pairSeal())
        assertNull(publish(exact))
    }

    @Test fun sizeOrRouteChangesNeverClaimMatchedTimings() {
        val fast = fresh(true)
        val exact = fresh(false)
        val proof = requireNotNull(exact.proof)
        val other = ExportReading.Pixels(100, 100)
        for (invalid in listOf(
            exact.copy(joined = true), exact.copy(route = Route.ENCODED_CACHE),
            exact.copy(route = Route.PAYLOAD_CACHE), exact.copy(route = Route.SCENE_LINEAR),
            exact.copy(steps = emptyList()), exact.copy(proof = null), exact.copy(toSaveMs = 0),
            exact.copy(proof = proof.copy(gpu = false)), exact.copy(proof = proof.copy(fastNoise = false)),
            exact.copy(proof = proof.copy(longEdge = null)), exact.copy(format = ExportFormat.PNG),
            exact.copy(decoded = null), exact.copy(decoded = other), exact.copy(rendered = other),
            exact.copy(output = other), exact.copy(output = null),
        )) {
            val slot = ExportReadingSlot()
            for (reading in listOf(fast, invalid, fast)) {
                slot.begin(true)
                slot.complete(success, reading, pairSeal())
                assertNull((slot.value.value as ExportReading.Saved).consecutive)
            }
        }
    }

    @Test fun attributionIsDisjointAndAgreesWithTheUnmodifiedLog() {
        var t = 900L
        val trace = EditorExportTrace { t }
        trace.route = Route.RENDER
        trace.joined = true
        trace.inputWidth = 6000
        trace.inputHeight = 4000
        trace.renderWidth = 5500
        trace.renderHeight = 3800
        trace.outputWidth = 2056
        trace.outputHeight = 1620
        // Include every segment, an interrupted setup, and a repeated metadata read.
        for (step in Step.entries) {
            if (step == Step.AFTER_COMMIT) {
                trace.published()
                trace.published()
            } else trace.enter(step)
            t += step.ordinal + 1L
            if (step == Step.GPU_BEFORE) { trace.enter(Step.SETUP); t += 41 }
            if (step == Step.METADATA) { trace.enter(Step.METADATA); t += 87 }
        }
        val log = trace.finish(774, true)
        val result = requireNotNull(trace.reading(format))
        val values = result.steps.associate { it.part to it.ms }
        assertEquals(Part.entries, result.steps.map { it.part })
        assertEquals(1L + 41 + 2 + 3 + 4 + 6, values[Part.PREPARE])
        assertEquals(5L, values[Part.WAIT])
        assertEquals(7L + 8 + 87, values[Part.READ])
        assertEquals(9L, values[Part.RENDER])
        assertEquals(10L + 12, values[Part.FINISH])
        assertEquals(11L, values[Part.CACHE])
        assertEquals(13L, values[Part.WRITE])
        assertEquals(result.toSaveMs, values.values.sum())
        assertEquals(14L + 15 + 16, result.afterSaveMs)
        assertEquals(t - 900, result.toSaveMs + result.afterSaveMs)
        assertEquals(ExportReading.Pixels(6000, 4000), result.decoded)
        assertEquals(ExportReading.Pixels(5500, 3800), result.rendered)
        assertEquals(ExportReading.Pixels(2056, 1620), result.output)
        assertTrue(result.joined)
        assertFalse(log.contains("6000") || log.contains("2056"))
        assertTrue(log.endsWith(" toGallery=${result.toSaveMs} total=${t - 900}"))
    }

    @Test fun cacheRoutesDoNotInventDimensionsOrSimulation() {
        for (route in listOf(Route.ENCODED_CACHE, Route.PAYLOAD_CACHE, Route.SCENE_LINEAR)) {
            val result = measured(route, 182)
            assertEquals(route, result.route)
            assertEquals(182L, result.toSaveMs)
            assertEquals(125L, result.afterSaveMs)
            assertNull(result.decoded)
            assertNull(result.rendered)
            assertNull(result.output)
            assertEquals(listOf(ExportReading.Section(Part.WRITE, 182)), result.steps)
        }
    }

    @Test fun noMissingTimeIsDisplayedAsAZeroSecondSave() {
        val slot = ExportReadingSlot()
        val trace = EditorExportTrace { 0L }
        trace.route = Route.RENDER
        trace.finish(14, true)
        assertNull(trace.reading(format))
        slot.begin(true)
        slot.complete(success, null)
        assertEquals(ExportReading.SavedWithoutTiming, slot.value.value)
        // A true sub-tick interval is distinguishable from a missing marker.
        val instant = measured(ms = 0)
        assertEquals(0L, instant.toSaveMs)
        assertTrue(instant.steps.isEmpty())
    }

    @Test fun phasesAfterTheCommitCannotCountTowardTheTimeToSave() {
        var t = 100L
        val trace = EditorExportTrace { t }
        trace.route = Route.RENDER
        t += 700
        trace.published()
        trace.enter(Step.ENCODE_PUBLISH) // invalid attribution: keep the two verified endpoints only
        t += 600
        trace.finish(2, true)
        val reading = requireNotNull(trace.reading(format))
        assertEquals(700L, reading.toSaveMs)
        assertEquals(600L, reading.afterSaveMs)
        assertTrue(reading.steps.isEmpty())
    }

    @Test fun slotCannotResurfaceAClearedOrUnrelatedResult() {
        val slot = ExportReadingSlot()
        assertNull(slot.value.value)
        val saved = measured()
        slot.begin(true)
        slot.complete(success, saved)
        assertSame(saved, slot.value.value)
        slot.begin(true)
        slot.complete(success, saved.copy(consecutive = ExportReading.PairTiming(11, 77)))
        assertEquals(saved, slot.value.value) // A stale unsealed pair may not survive.

        assertFalse(slot.value.value.toString().contains("example"))
        slot.begin(true)
        assertEquals(ExportReading.Running, slot.value.value)
        slot.clear()
        slot.complete(success, saved)
        assertNull(slot.value.value)
        slot.begin(false)
        slot.complete(success, saved)
        assertNull(slot.value.value)
        slot.begin(true)
        slot.complete(ExportTerminalOutcome.Cancelled(format, 8, 2), saved)
        assertEquals(ExportReading.Cancelled, slot.value.value)
        slot.complete(success, saved)
        assertEquals(ExportReading.Cancelled, slot.value.value)
        slot.begin(true)
        slot.complete(ExportTerminalOutcome.Failure(format, 17, 4, Error("private")), saved)
        assertEquals(ExportReading.Failed, slot.value.value)
        slot.begin(true)
        slot.complete(ExportTerminalOutcome.Failure(
            format, 17, 4, ExportReconciliationPendingException("private"),
        ), null)
        assertEquals(ExportReading.Unconfirmed, slot.value.value)
        slot.begin(false)
        assertNull(slot.value.value)
    }
}

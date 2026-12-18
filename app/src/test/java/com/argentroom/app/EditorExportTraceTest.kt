/* Argentroom for Android — export interval accounting. GPLv3. */
package com.argentroom.app

import com.argentroom.app.export.EditorExportTrace
import com.argentroom.app.export.EditorExportTrace.Step
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportTerminalOutcome
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorExportTraceTest {
    private fun fields(line: String): Map<String, String> = line.split(' ')
        .filter { '=' in it }
        .associate { it.substringBefore('=') to it.substringAfter('=') }

    @Test
    fun galleryCommitAndCleanupAreDistinctAndStoreIsChargedExactlyOnce() {
        var now = 8000L
        val trace = EditorExportTrace { now }
        trace.route = EditorExportTrace.Route.RENDER
        now += 3; trace.enter(Step.GPU_BEFORE)
        now += 7; trace.enter(Step.SETUP)
        now += 5; trace.enter(Step.DECODE)
        now += 12; trace.enter(Step.SIMULATE)
        now += 8000; trace.enter(Step.PAYLOAD_STORE)
        now += 300; trace.enter(Step.GRADE)
        now += 80; trace.enter(Step.ENCODE_PUBLISH)
        now += 1000; trace.published()
        val commit = now - 8000L
        now += 5; trace.published() // cannot move the commit point
        now += 3; trace.enter(Step.CLEANUP)
        now += 15; trace.enter(Step.GPU_AFTER)
        now += 35
        val parts = fields(trace.finish(4, true))
        assertEquals("8", parts["setup"])
        assertEquals("300", parts["payloadStore"])
        assertEquals("8000", parts["simulate"])
        assertEquals("1000", parts["encodePublish"])
        assertEquals("8", parts["afterCommit"])
        assertEquals("35", parts["gpuAfter"])
        assertEquals(commit.toString(), parts["toGallery"])
        assertEquals((now - 8000L).toString(), parts["total"])
        assertEquals(now - 8000L, Step.entries.sumOf { parts.getValue(it.label).toLong() })
    }

    @Test
    fun liveFailureTraceRecordsOnlyActualStepsAndFixedCategories() {
        var now = 12L
        val lines = mutableListOf<String>()
        val trace = EditorExportTrace({ lines.add(it) }) { now }
        trace.queued(ExportFormat.JPEG)
        now += 8; trace.enter(Step.IDENTITY)
        now += 5; trace.enter(Step.FLIGHT)
        now += 100
        trace.completed(ExportTerminalOutcome.Failure(
            ExportFormat.JPEG, 0L, 113L, IOException("content://do-not-log/a.jpg"),
        ))
        assertEquals(listOf(
            "export-journey format=JPEG event=queued",
            "export-journey step=identity elapsedMs=8",
            "export-journey step=flight elapsedMs=13",
            "export-journey event=worker_outcome status=failure category=io elapsedMs=113",
        ), lines)
    }

    @Test
    fun skippedLargeWriteIsNotCountedAsAStoreOrACacheHit() {
        val trace = EditorExportTrace { 0L }
        trace.route = EditorExportTrace.Route.RENDER
        trace.skippedLargeFastStore = true
        val parts = fields(trace.finish(6, true))
        assertEquals("RENDER", parts["route"])
        assertEquals("largeFast", parts["storeSkip"])
        assertEquals("0", parts["payloadStore"])
        assertEquals("false", parts["stored"])
    }

    @Test
    fun cacheOrFailureDoesNotInventRenderTimeOrGalleryCommit() {
        var now = 0L
        val trace = EditorExportTrace { now }
        trace.route = EditorExportTrace.Route.ENCODED_CACHE
        trace.enter(Step.ENCODE_PUBLISH)
        now += 300
        val parts = fields(trace.finish(5, false))
        assertEquals("ENCODED_CACHE", parts["route"])
        assertEquals("0", parts["simulate"])
        assertEquals("0", parts["decode"])
        assertEquals("-1", parts["toGallery"])
        assertEquals("300", parts["total"])
        assertEquals("false", parts["success"])
    }
}

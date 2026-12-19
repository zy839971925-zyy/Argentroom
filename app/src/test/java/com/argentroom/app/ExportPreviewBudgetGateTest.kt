/* Argentroom for Android. GPLv3. */
package com.argentroom.app

import com.argentroom.app.render.ExportPreviewBudgetGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPreviewBudgetGateTest {
    @Test fun exportWaitsForPreviewAndDetachedDecoderCleanupAndBlocksNewZoomWork() = runBlocking {
        withTimeout(5_000) {
            val gate = ExportPreviewBudgetGate()
            val finishFit = CompletableDeferred<Unit>()
            val finishCodec = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            val fit = launch(start = CoroutineStart.UNDISPATCHED) {
                gate.withPreview { finishFit.await(); events += "fit drained" }
            }
            val codec = launch(start = CoroutineStart.UNDISPATCHED) {
                gate.withPreview {
                    // A real platform decoder may not stop as soon as the caller cancels.
                    withContext(NonCancellable) { finishCodec.await(); events += "codec drained" }
                }
            }
            val export = async(start = CoroutineStart.UNDISPATCHED) {
                gate.acquireExport().also { events += "export start" }
            }
            val zoom = launch(start = CoroutineStart.UNDISPATCHED) {
                gate.withPreview { events += "zoom start" }
            }
            finishFit.complete(Unit)
            fit.join()
            codec.cancel()
            assertFalse(export.isCompleted)
            assertFalse(zoom.isCompleted)
            finishCodec.complete(Unit)
            codec.join()
            val permit = export.await()
            assertEquals(listOf("fit drained", "codec drained", "export start"), events)
            permit.close()
            zoom.join()
            assertEquals("zoom start", events.last())
        }
    }

    @Test fun cancellationDuringDrainUnblocksTheNextPreviewAndNextExport() = runBlocking {
        withTimeout(5_000) {
            val gate = ExportPreviewBudgetGate()
            val oldDone = CompletableDeferred<Unit>()
            val old = launch(start = CoroutineStart.UNDISPATCHED) { gate.withPreview { oldDone.await() } }
            val export = launch(start = CoroutineStart.UNDISPATCHED) {
                gate.acquireExport().use { error("must not acquire until old preview drains") }
            }
            val next = async(start = CoroutineStart.UNDISPATCHED) { gate.withPreview { true } }
            assertFalse(next.isCompleted)
            export.cancelAndJoin()
            assertTrue(next.await())
            oldDone.complete(Unit)
            old.join()
            gate.acquireExport().close()
        }
    }

    @Test fun thrownPreviewWorkDoesNotLeaveTheExportWaiting() = runBlocking {
        val gate = ExportPreviewBudgetGate()
        val failure = runCatching { gate.withPreview { throw IllegalArgumentException("preview failed") } }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        withTimeout(5_000) { gate.acquireExport().close() }
    }
}

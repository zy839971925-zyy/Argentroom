/*
 * Argentroom — delayed export interactions must follow their own job. GPLv3.
 */
package com.argentroom.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.BatchExportProgressEffect
import com.argentroom.app.export.*
import com.argentroom.app.library.LibraryExportProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Use the production dispatch, cancel, terminal reconciliation and both Compose hosts.
 * Only the worker body is controlled: no actual photo, MediaStore row or native render.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h720dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchCardOwnershipTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    private data class Run(val card: BatchExportProgress, val finish: CompletableDeferred<Unit>) {
        val id get() = card.runId
    }

    private fun <T> waitFor(block: suspend () -> T): T =
        runBlocking { withTimeout(15_000L) { block() } }

    private fun start(pair: Boolean = false): Run {
        val entered = CompletableDeferred<BatchExportProgress>()
        val finish = CompletableDeferred<Unit>()
        val id = checkNotNull(
            ExportWorkRuntime.launchBatch(
                app, ExportFormat.JPEG, System.currentTimeMillis(), BatchExportStart(1, "same.jpg", pair),
            ) { first ->
                entered.complete(first)
                finish.await()
                BatchExportTracker.publish(first.copy(done = 1, current = null, finished = true))
                ExportTerminalOutcome.Success(
                    ExportFormat.JPEG, 0, null, 1, ExportPhaseSnapshot(0, 0, 0, 0, 0, 0),
                )
            },
        )
        val card = waitFor { entered.await() }
        assertEquals(id, card.runId)
        assertEquals(card, BatchExportTracker.state.value)
        return Run(card, finish)
    }

    private fun claim(id: Long): ExportTerminalOutcome {
        waitFor { ExportWorkRuntime.state.first { it is ExportRuntimeState.Finished && it.runId == id } }
        return checkNotNull(ExportWorkRuntime.claimFinished(id))
    }

    private fun complete(run: Run) {
        run.finish.complete(Unit)
        assertTrue(claim(run.id) is ExportTerminalOutcome.Success)
    }

    @After fun retireOnlyTheTestJob() {
        when (val s = ExportWorkRuntime.state.value) {
            is ExportRuntimeState.Running -> {
                ExportWorkRuntime.cancel(s.runId)
                claim(s.runId)
            }
            is ExportRuntimeState.Finished -> ExportWorkRuntime.claimFinished(s.runId)
            ExportRuntimeState.Idle -> Unit
        }
        BatchExportTracker.state.value?.let { BatchExportTracker.acknowledge(it) }
        assertNull(BatchExportTracker.state.value)
    }

    @Test fun anOldStopCannotCancelTheNextJobButThisStopStillWorks() {
        val first = start()
        val oldStop = { BatchExportTracker.cancel(first.card) }
        complete(first)
        val second = start()
        assertEquals(first.id + 1, second.id)
        assertFalse(oldStop())
        assertTrue(BatchExportTracker.cancel(second.card))
        assertTrue(claim(second.id) is ExportTerminalOutcome.Cancelled)
        val result = checkNotNull(BatchExportTracker.state.value)
        assertTrue(result.finished && result.cancelled)
        assertEquals(second.id, result.runId)
        assertEquals(0, result.failed)
        assertFalse(BatchExportTracker.cancel(second.card))
    }

    @Test fun aHeldLibraryStopDoesNotTransferToAnIdenticalButtonAfterTheBatchChanges() {
        val first = start()
        compose.setContent { MaterialTheme { LibraryExportProgress() } }
        val stop = compose.onNodeWithText(app.getString(R.string.library_export_stop))
        stop.assertIsDisplayed().performTouchInput { down(center) }
        complete(first)
        val second = start()
        stop.assertIsDisplayed().performTouchInput { up() }
        compose.waitForIdle()
        complete(second) // Would be Cancelled if UP completed a click on the new job.
        val third = start()
        stop.assertIsDisplayed().performClick()
        assertTrue(claim(third.id) is ExportTerminalOutcome.Cancelled)
    }

    @Test fun aLateSnackbarActionCannotStopTheNewPairAndTheNewActionCan() {
        val first = start(pair = true)
        val host = SnackbarHostState()
        compose.setContent {
            MaterialTheme {
                BatchExportProgressEffect(LocalContext.current, rememberCoroutineScope(), host) {}
                SnackbarHost(hostState = host)
            }
        }
        val old = compose.runOnIdle { checkNotNull(host.currentSnackbarData) }
        complete(first)
        val second = start(pair = true)
        val fresh = compose.runOnIdle { checkNotNull(host.currentSnackbarData) }
        assertNotSame(old, fresh)
        compose.runOnIdle { old.performAction() }
        compose.waitForIdle()
        complete(second)
        val third = start(pair = true)
        compose.runOnIdle { checkNotNull(host.currentSnackbarData).performAction() }
        compose.waitForIdle()
        assertTrue(claim(third.id) is ExportTerminalOutcome.Cancelled)
    }

    @Test fun lateCameraThumbnailAndResultTimeoutCannotConsumeTheNextOnePhotoResult() {
        val camera = start()
        complete(camera)
        val previous = checkNotNull(BatchExportTracker.state.value)
        val lateThumbnail = { BatchExportTracker.acknowledgeCamera(camera.id) }
        val library = start()
        assertEquals(camera.id + 1, library.id)
        assertFalse(lateThumbnail())
        complete(library)
        // Except for the run id the two results are intentionally identical.
        val now = previous.copy(runId = library.id)
        assertEquals(now, BatchExportTracker.state.value)
        assertFalse(lateThumbnail())
        assertFalse(BatchExportTracker.acknowledge(previous))
        assertEquals(now, BatchExportTracker.state.value)
        assertTrue(BatchExportTracker.acknowledge(now))
        assertNull(BatchExportTracker.state.value)

        val one = start()
        assertFalse(BatchExportTracker.acknowledgeCamera(one.id))
        complete(one)
        assertTrue(BatchExportTracker.acknowledgeCamera(one.id))
        assertFalse(BatchExportTracker.acknowledgeCamera(one.id))
        val pair = start(pair = true)
        complete(pair)
        assertFalse(BatchExportTracker.acknowledgeCamera(pair.id))
        assertTrue(checkNotNull(BatchExportTracker.state.value).pair)
    }

    @Test fun admissionAndSetupFailureCannotLeaveAnOrphanStopAction() {
        fun submit() = ExportWorkRuntime.launchBatch(
            app, ExportFormat.JPEG, System.currentTimeMillis(), BatchExportStart(4, "setup.jpg"),
        ) { error("before first photo") }
        val active = start()
        assertNull(submit())
        assertEquals(active.card, BatchExportTracker.state.value)
        complete(active)
        val id = checkNotNull(submit())
        assertTrue(claim(id) is ExportTerminalOutcome.Failure)
        val result = checkNotNull(BatchExportTracker.state.value)
        assertTrue(result.finished && !result.cancelled && !result.pair)
        assertEquals(4, result.failed)
        assertEquals(id, result.runId)
        assertFalse(BatchExportTracker.cancel(result))
    }
}

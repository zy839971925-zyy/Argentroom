/* Argentroom for Android — reported stages belong to the job, not its meter. GPLv3. */
package com.argentroom.app

import android.content.Context
import com.argentroom.app.export.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExportStageRuntimeTest {
    @Test fun ownedStagesFollowRealIoAndANewRunStartsWithoutAnInheritedStage() = runBlocking {
        val runtime = ExportWorkRuntime
        val app: Context = RuntimeEnvironment.getApplication()
        val begin = CompletableDeferred<Unit>()
        val next = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        val id = checkNotNull(runtime.launch(app, ExportFormat.JPEG, 0L, ExportSourceIdentity.UNBOUND, trace = null) {
            begin.await()
            withContext(Dispatchers.IO) { runtime.reportStage(ExportStage.EXIF) }
            ready.complete(Unit)
            next.await()
            // Batch reads source metadata before actually decoding pixels.
            withContext(Dispatchers.IO) { runtime.reportStage(ExportStage.DECODE) }
            complete.await()
            ExportTerminalOutcome.Cancelled(ExportFormat.JPEG, 0, 0)
        })
        try {
            assertEquals(ActiveExportStage(id), runtime.activeStage.value)
            runtime.reportStage(ExportStage.SIMULATE) // no export coroutine ownership
            assertEquals(ActiveExportStage(id), runtime.activeStage.value)
            begin.complete(Unit)
            withTimeout(10_000) { ready.await() }
            assertEquals(ExportStage.EXIF, runtime.activeStage.value?.stage)
            val before = runtime.progress.value
            next.complete(Unit)
            withTimeout(10_000) { runtime.activeStage.first { it?.stage == ExportStage.DECODE } }
            assertTrue(runtime.progress.value >= before)
        } finally {
            complete.complete(Unit)
        }
        withTimeout(10_000) { runtime.state.first { it is ExportRuntimeState.Finished } }
        assertNull(runtime.claimFinished(id + 1))
        assertNotNull(runtime.claimFinished(id))
        assertNull(runtime.activeStage.value)
        val stop = CompletableDeferred<Unit>()
        val newId = checkNotNull(runtime.launch(app, ExportFormat.JPEG, 0L, ExportSourceIdentity.UNBOUND, trace = null) {
            stop.await()
            ExportTerminalOutcome.Cancelled(ExportFormat.JPEG, 0, 0)
        })
        try {
            assertEquals(ActiveExportStage(newId), runtime.activeStage.value)
            assertNull(activeExportStageFor(id, runtime.activeStage.value))
            assertFalse(runtime.cancel(id))
        } finally {
            stop.complete(Unit)
            withTimeout(10_000) { runtime.state.first { it is ExportRuntimeState.Finished } }
            runtime.claimFinished(newId)
        }
    }

    @Test fun phaseUsesApiSpecificTextAndDoesNotInferFromProgress() {
        val noEvidence = ActiveExportStage(7)
        assertEquals(R.string.export_stage_unknown, noEvidence.label(true))
        val publish = noEvidence.copy(stage = ExportStage.PUBLISH)
        assertEquals(R.string.export_stage_publish, publish.label(true))
        assertEquals(R.string.export_stage_publish_legacy, publish.label(false))
        assertEquals(R.string.export_stage_cancelling, publish.copy(cancellationRequested = true).label(true))
        assertNull(activeExportStageFor(6, publish))
        assertEquals(publish, activeExportStageFor(7, publish))
        assertTrue(ExportStage.FINALIZE.startFraction < 1f)
    }
}

/* Argentroom for Android — the real editor overlay shows reported phases. GPLv3. */
package com.argentroom.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.ExportMask
import com.argentroom.app.export.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h640dp-port-mdpi")
class ExportStageMaskUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun indeterminateDecodePublishAndCancellationUseRealStageAndKeepCancelAccessible() {
        val app = RuntimeEnvironment.getApplication()
        val runtime = ExportWorkRuntime
        val decode = CompletableDeferred<Unit>()
        val publish = CompletableDeferred<Unit>()
        val leave = CompletableDeferred<Unit>()
        val mounted = mutableStateOf(true)
        val id = checkNotNull(runtime.launch(app, ExportFormat.JPEG, 0L, ExportSourceIdentity.UNBOUND, trace = null) {
            try {
                decode.await()
                runtime.reportStage(ExportStage.DECODE)
                publish.await()
                runtime.reportStage(ExportStage.PUBLISH)
                leave.await()
            } finally {
                // A real upload can be unwinding after Cancel. Preserve the cancellation
                // report rather than flashing a later stage or success during that window.
                withContext(NonCancellable) {
                    runtime.reportStage(ExportStage.FINALIZE)
                    leave.await()
                }
            }
            ExportTerminalOutcome.Cancelled(ExportFormat.JPEG, 0, 0)
        })
        fun text(res: Int) = app.getString(res)
        try {
            compose.setContent {
                SpektraTheme(dark = false, dynamicColor = false) {
                    if (mounted.value) ExportMask(id, onCancel = { runtime.cancel(id) })
                }
            }
            compose.onNodeWithText(text(R.string.export_stage_unknown)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.export_estimate_unavailable)).assertIsDisplayed()
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                    .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo],
            )
            compose.runOnIdle { decode.complete(Unit) }
            compose.waitUntil(10_000) { runtime.activeStage.value?.stage == ExportStage.DECODE }
            compose.onNodeWithText(text(R.string.export_stage_decode)).assertIsDisplayed()
            compose.runOnIdle { publish.complete(Unit) }
            compose.waitUntil(10_000) { runtime.activeStage.value?.stage == ExportStage.PUBLISH }
            compose.onNodeWithText(text(R.string.export_stage_publish)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.editor_export_cancel)).performClick()
            compose.onNodeWithText(text(R.string.export_stage_cancelling)).assertIsDisplayed()
            assertTrue(runtime.activeStage.value!!.cancellationRequested)
            compose.onNodeWithText(text(R.string.export_stage_finalize)).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.editor_export_saved)).assertDoesNotExist()
        } finally {
            leave.complete(Unit)
            runBlocking { withTimeout(10_000) { runtime.state.first { it is ExportRuntimeState.Finished } } }
            runtime.claimFinished(id)
            compose.runOnIdle { mounted.value = false }
        }
        assertNull(runtime.activeStage.value)
    }
    @Test fun signalAnnouncesOnlyTheCurrentJobAndHandlesReducedMotion() {
        val app = RuntimeEnvironment.getApplication()
        val stage = MutableStateFlow(ActiveExportStage(11, ExportStage.DECODE))
        val run = mutableStateOf(12L)
        val reduce = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalSpReduceMotion provides reduce.value) {
                    ExportStageSignal(run.value, MaterialTheme.colorScheme.onSurface,
                        MaterialTheme.typography.bodySmall, stages = stage)
                }
            }
        }
        val signal = compose.onNodeWithTag("ar_export_real_stage")
        signal.assertTextEquals(app.getString(R.string.export_stage_unknown))
        compose.runOnIdle { stage.value = ActiveExportStage(12, ExportStage.SIMULATE) }
        signal.assertTextEquals(app.getString(R.string.export_stage_simulate))
        compose.runOnIdle {
            reduce.value = true
            stage.value = ActiveExportStage(12, ExportStage.ENCODE)
        }
        signal.assertTextEquals(app.getString(R.string.export_stage_encode))
        compose.runOnIdle { stage.value = ActiveExportStage(12, ExportStage.ENCODE, cancellationRequested = true) }
        signal.assertTextEquals(app.getString(R.string.export_stage_cancelling))
        compose.runOnIdle { run.value = 13L }
        signal.assertTextEquals(app.getString(R.string.export_stage_unknown))
    }
}

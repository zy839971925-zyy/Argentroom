/* Argentroom for Android. GPLv3. */
package com.argentroom.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.source.ExportSourceDegradedException
import com.argentroom.app.source.SourceKind
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExportRecoveryUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun bind(id: String, revoked: Boolean = false) =
        ExportSourceIdentityAuthority.bind("content://gallery/$id", SourceKind.PHOTO, revoked)

    @Test fun aSaveOpensImmediatelyAndCancelsQueuedShareDuringPreview() {
        val busy = mutableStateOf(true)
        val owner = bind("A")
        val log = mutableListOf<ExportTap>()
        lateinit var press: (ExportTap) -> Unit
        compose.setContent { press = rememberExportTap(owner, busy, awaitCancel = { false }) { log += it } }
        compose.runOnIdle {
            press(ExportTap.SHARE)
            press(ExportTap.SHARE)
            assertTrue(log.isEmpty())
            press(ExportTap.SAVE)
            assertEquals(listOf(ExportTap.SAVE), log)
        }
        compose.runOnIdle { busy.value = false }
        compose.runOnIdle { assertEquals(listOf(ExportTap.SAVE), log) }
    }

    @Test fun shareStillWaitsForThePreview() {
        val busy = mutableStateOf(true)
        val owner = bind("A")
        val log = mutableListOf<ExportTap>()
        lateinit var press: (ExportTap) -> Unit
        compose.setContent { press = rememberExportTap(owner, busy, awaitCancel = { false }) { log += it } }
        compose.runOnIdle {
            press(ExportTap.SHARE)
            press(ExportTap.SHARE)
            assertTrue(log.isEmpty())
            busy.value = false
        }
        compose.runOnIdle { assertEquals(listOf(ExportTap.SHARE), log) }
    }

    @Test fun anImmediatePressSupersedesAQueuedShareBeforeTheNextFrame() {
        val busy = mutableStateOf(true)
        val owner = bind("A")
        val log = mutableListOf<ExportTap>()
        lateinit var press: (ExportTap) -> Unit
        compose.setContent { press = rememberExportTap(owner, busy, awaitCancel = { false }) { log += it } }
        compose.runOnIdle { press(ExportTap.SHARE) }
        compose.runOnIdle {
            busy.value = false
            press(ExportTap.SAVE)
        }
        compose.runOnIdle { assertEquals(listOf(ExportTap.SAVE), log) }
    }

    @Test fun staleShareCannotFollowARevokedOrReboundPhoto() {
        val busy = mutableStateOf(true)
        var owner by mutableStateOf(bind("A"))
        val log = mutableListOf<ExportTap>()
        lateinit var press: (ExportTap) -> Unit
        compose.setContent { press = rememberExportTap(owner, busy, awaitCancel = { false }) { log += it } }
        compose.runOnIdle { press(ExportTap.SHARE) }
        compose.runOnIdle {
            owner = bind("A", revoked = true)
            busy.value = false
            press(ExportTap.SHARE) // old closure before recomposition
        }
        compose.runOnIdle {
            press(ExportTap.SHARE) // revoked
            owner = bind("A") // identical URI, new generation
        }
        compose.runOnIdle {
            assertTrue(log.isEmpty())
            busy.value = true
            press(ExportTap.SHARE)
        }
        compose.runOnIdle { owner = bind("B") }
        compose.runOnIdle { busy.value = false }
        compose.runOnIdle {
            assertTrue(log.isEmpty())
            press(ExportTap.SAVE)
            assertEquals(listOf(ExportTap.SAVE), log)
        }
    }

    @Test fun cancellingASlowShareWithdrawsItWithoutCancellingThePreview() {
        val busy = mutableStateOf(true)
        val owner = bind("A")
        val cancel = CompletableDeferred<Boolean>()
        val called = mutableListOf<ExportTap>()
        lateinit var press: (ExportTap) -> Unit
        compose.setContent {
            press = rememberExportTap(owner, busy, awaitCancel = { action ->
                called += action
                cancel.await()
            }) { error("Cancelled tap escaped: $it") }
        }
        compose.runOnIdle { press(ExportTap.SHARE) }
        // Commit the snapshot that starts LaunchedEffect *before* moving
        // its virtual delay. A tap inside runOnIdle schedules that next frame.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(450)
        compose.runOnIdle {
            assertEquals(listOf(ExportTap.SHARE), called)
            cancel.complete(true)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(busy.value)
            busy.value = false
        }
        compose.waitForIdle()
    }

    @Test fun onlyTheCurrentFailureCanInviteAReview() {
        val vm = ExportViewModel()
        val photo = bind("A")
        vm.onAction(ExportAction.Terminal(EditorExportPhase.FAILURE))
        val offered = vm.current
        vm.onAction(ExportAction.Running(24L))
        vm.reviewExportChoices(photo, offered)
        assertFalse(vm.current.sheetOpen)
        vm.onAction(ExportAction.Terminal(EditorExportPhase.FAILURE))
        vm.reviewExportChoices(photo, offered)
        assertEquals(offered, vm.current)
        assertFalse(vm.current.sheetOpen)
        val recent = vm.current
        bind("B")
        vm.reviewExportChoices(photo, recent)
        assertFalse(vm.current.sheetOpen)
        val active = bind("A")
        vm.onAction(ExportAction.Running(25L))
        vm.onAction(ExportAction.Terminal(EditorExportPhase.FAILURE))
        vm.reviewExportChoices(active, vm.current)
        assertTrue(vm.current.sheetOpen)
        assertFalse(vm.current.inFlight)
        assertFalse(vm.current.shareWhenDone)
    }

    @Test fun adviceDistinguishesSourceRepairFromOutputSettings() {
        val preview = exportAdvice(ExportSourceDegradedException(true, 320, 240))
        assertFalse(preview.review)
        assertEquals(R.string.editor_msg_export_failed_raw_preview, preview.message)
        assertFalse(exportAdvice(ExportSourceChangedException()).review)
        assertFalse(exportAdvice(ExportSourceDegradedException(false, 0, 0)).review)
        val heap = exportAdvice(OutOfMemoryError())
        assertTrue(heap.review)
        assertEquals(R.string.editor_msg_export_failed_memory, heap.message)
        assertEquals(R.string.editor_msg_export_hdr_failed, exportAdvice(UltraHdrAttachmentException()).message)
        assertEquals(R.string.editor_msg_export_failed, exportAdvice(IOException("not public")).message)
    }
}

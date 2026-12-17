package com.argentroom.app

import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportViewModelTest {
    private val options = ExportOptions(ExportFormat.PNG, 90, ExportSize.FULL, 2048, "name")

    private fun restored(
        phase: EditorExportPhase = EditorExportPhase.IDLE,
        runId: Long? = null,
        sheetOpen: Boolean = false,
    ) = EditorExportState(
        sheetOpen = sheetOpen,
        options = options,
        keepGps = true,
        phase = phase,
        runtimeRunId = runId,
    )

    private fun vm(state: EditorExportState = restored()) = ExportViewModel().apply { restore(state) }

    @Test fun restoreSeedsEveryJournalledFieldAndClearsShare() {
        val vm = vm(restored(EditorExportPhase.SUCCESS, null, sheetOpen = true))
        vm.onAction(ExportAction.SetShare("content://x" to "image/png"))
        vm.restore(restored(EditorExportPhase.SUCCESS, null, sheetOpen = true))
        val s = vm.current
        assertTrue(s.sheetOpen)
        assertEquals(options, s.options)
        assertTrue(s.keepGps)
        assertEquals(EditorExportPhase.SUCCESS, s.phase)
        assertNull(s.lastShare)
        assertEquals(s, vm.uiState.value)
    }

    @Test fun sessionStateRoundTripsWithoutShare() {
        val saved = restored(EditorExportPhase.RUNNING, 7L, sheetOpen = true)
        assertEquals(saved, ExportUiState.from(saved).toSessionState())
    }

    @Test fun derivedFlagsFollowThePhase() {
        val vm = vm()
        assertFalse(vm.current.inFlight); assertFalse(vm.current.maskVisible)
        vm.onAction(ExportAction.Running(3L))
        assertTrue(vm.current.inFlight); assertTrue(vm.current.maskVisible); assertFalse(vm.current.done)
        vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS))
        assertFalse(vm.current.inFlight); assertTrue(vm.current.done); assertTrue(vm.current.maskVisible)
        vm.onAction(ExportAction.Terminal(EditorExportPhase.FAILURE))
        assertFalse(vm.current.maskVisible)
    }

    @Test fun sheetAndChoices() {
        val vm = vm()
        vm.onAction(ExportAction.OpenSheet)
        assertTrue(vm.current.sheetOpen)
        val jpeg = options.copy(format = ExportFormat.JPEG)
        vm.onAction(ExportAction.SetOptions(jpeg))
        vm.onAction(ExportAction.SetKeepGps(false))
        vm.onAction(ExportAction.CloseSheet)
        assertFalse(vm.current.sheetOpen)
        assertEquals(jpeg, vm.current.options)
        assertFalse(vm.current.keepGps)
    }

    @Test fun runningTracksTheRunAndTerminalReleasesIt() {
        val vm = vm()
        vm.onAction(ExportAction.Running(42L))
        assertEquals(EditorExportPhase.RUNNING, vm.current.phase)
        assertEquals(42L, vm.current.runtimeRunId)
        vm.onAction(ExportAction.Terminal(EditorExportPhase.CANCELLED))
        assertEquals(EditorExportPhase.CANCELLED, vm.current.phase)
        assertNull(vm.current.runtimeRunId)
    }

    @Test fun disowningOnlyAffectsTheTrackedRun() {
        val vm = vm()
        vm.onAction(ExportAction.Running(5L))
        vm.onAction(ExportAction.RunDisowned(6L))
        assertEquals(EditorExportPhase.RUNNING, vm.current.phase)
        assertEquals(5L, vm.current.runtimeRunId)
        vm.onAction(ExportAction.RunDisowned(5L))
        assertEquals(EditorExportPhase.RECONCILING, vm.current.phase)
        assertNull(vm.current.runtimeRunId)
    }

    @Test fun runtimeIdleClearsRunIdOnlyWhileReconciling() {
        val running = vm(restored(EditorExportPhase.RUNNING, 9L))
        running.onAction(ExportAction.RuntimeIdle)
        assertEquals(9L, running.current.runtimeRunId)

        val reconciling = vm(restored(EditorExportPhase.RECONCILING, 9L))
        reconciling.onAction(ExportAction.RuntimeIdle)
        assertEquals(EditorExportPhase.RECONCILING, reconciling.current.phase)
        assertNull(reconciling.current.runtimeRunId)
    }

    @Test fun setPhaseKeepsRunTrackingAndDismissResets() {
        val vm = vm()
        vm.onAction(ExportAction.Running(1L))
        vm.onAction(ExportAction.SetPhase(EditorExportPhase.SUCCESS))
        assertEquals(1L, vm.current.runtimeRunId)
        vm.onAction(ExportAction.SetShare("content://media/1" to "image/jpeg"))
        assertEquals("content://media/1" to "image/jpeg", vm.current.lastShare)
        vm.onAction(ExportAction.DismissResult)
        assertEquals(EditorExportPhase.IDLE, vm.current.phase)
        assertNull(vm.current.runtimeRunId)
        assertNull(vm.current.lastShare)
    }

    @Test fun unconsumedShareIsNotInheritedAcrossRunsEvenIfTheNewRunningEventIsSkipped() {
        for (observeRunning in listOf(true, false)) {
            val vm = vm()
            vm.onAction(ExportAction.ShareWhenDone())
            vm.onAction(ExportAction.Running(5L))
            vm.onAction(ExportAction.Running(5L))
            vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS, 5L))
            assertTrue(vm.current.shareWhenDone)
            if (observeRunning) vm.onAction(ExportAction.Running(6L))
            vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS, 6L))
            val next = "content://media/6" to "image/jpeg"
            vm.onAction(ExportAction.SetShare(next))
            assertFalse(vm.current.shareWhenDone)
            assertEquals(ExportHandoff.SAVED, vm.claimResult(next, true))
        }
    }

    @Test fun shareRequestSurvivesASuccessfulRun() {
        val vm = vm()
        vm.onAction(ExportAction.ShareWhenDone())
        vm.onAction(ExportAction.Running(3L))
        vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS))
        vm.onAction(ExportAction.SetShare("content://media/3" to "image/jpeg"))
        vm.onAction(ExportAction.SetPhase(EditorExportPhase.SUCCESS))
        assertTrue(vm.current.shareWhenDone)
        vm.onAction(ExportAction.ShareHandled)
        assertFalse(vm.current.shareWhenDone)
    }

    /** A failed or cancelled run must not leave a share armed for the next plain export. */
    @Test fun shareRequestDiesWithAFailedOrCancelledRun() {
        for (phase in listOf(EditorExportPhase.FAILURE, EditorExportPhase.CANCELLED, EditorExportPhase.RECONCILING)) {
            val terminal = vm()
            terminal.onAction(ExportAction.ShareWhenDone())
            terminal.onAction(ExportAction.Running(4L))
            terminal.onAction(ExportAction.Terminal(phase))
            assertFalse("Terminal($phase)", terminal.current.shareWhenDone)

            val refined = vm()
            refined.onAction(ExportAction.ShareWhenDone())
            refined.onAction(ExportAction.Running(4L))
            refined.onAction(ExportAction.SetPhase(phase))
            assertFalse("SetPhase($phase)", refined.current.shareWhenDone)
        }
    }

    @Test fun sheetExportAndDismissNeverInheritAShare() {
        val viaSheet = vm()
        viaSheet.onAction(ExportAction.ShareWhenDone())
        viaSheet.onAction(ExportAction.OpenSheet)
        assertFalse(viaSheet.current.shareWhenDone)

        val dismissed = vm()
        dismissed.onAction(ExportAction.ShareWhenDone())
        dismissed.onAction(ExportAction.DismissResult)
        assertFalse(dismissed.current.shareWhenDone)
    }

    /** Session-local, like lastShare: a restored editor never opens a share sheet by itself. */
    @Test fun restoreClearsAPendingShare() {
        val vm = vm()
        vm.onAction(ExportAction.ShareWhenDone())
        vm.restore(restored(EditorExportPhase.RUNNING, 2L))
        assertFalse(vm.current.shareWhenDone)
    }

    /** Codex on #535: Share must wait for the new run's file, never send the previous one. */
    @Test fun aNewRunDropsThePreviousResult() {
        val vm = vm()
        vm.onAction(ExportAction.Running(1L))
        vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS))
        vm.onAction(ExportAction.SetShare("content://media/1" to "image/jpeg"))
        vm.onAction(ExportAction.ShareWhenDone())
        vm.onAction(ExportAction.Running(2L))
        assertNull(vm.current.lastShare)
        assertTrue(vm.current.shareWhenDone)
    }

    private fun savedWithLocation() = vm().apply {
        onAction(ExportAction.Running(4L))
        onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS))
        onAction(ExportAction.SetShare("content://media/4" to "image/png"))
    }

    @Test fun optingOutAfterASaveRequiresANewFileEvenIfThePresetSaysYes() {
        val vm = savedWithLocation()
        val last = ExportPreset("previous", options, true)
        vm.onAction(ExportAction.OpenWithPreset(last))
        vm.onAction(ExportAction.SetKeepGps(false))
        vm.onAction(ExportAction.CloseSheet)
        assertFalse(vm.current.done)
        assertNull(vm.current.lastShare)
        vm.onAction(ExportAction.ShareWhenDone(last))
        assertFalse(vm.current.keepGps)
        assertTrue(vm.current.shareWhenDone)
    }

    @Test fun onlyChangedChoicesExpireTheSavedFileAndQuickShareHonoursTheNewFormat() {
        val vm = savedWithLocation()
        vm.onAction(ExportAction.OpenWithPreset(null))
        vm.onAction(ExportAction.SetKeepGps(true))
        vm.onAction(ExportAction.SetOptions(options))
        assertTrue(vm.current.done)
        assertEquals("content://media/4", vm.current.lastShare?.first)
        val changed = options.copy(format = ExportFormat.JPEG, jpegQuality = 75)
        vm.onAction(ExportAction.SetOptions(changed))
        vm.onAction(ExportAction.CloseSheet)
        assertNull(vm.current.lastShare)
        vm.onAction(ExportAction.ShareWhenDone(ExportPreset("previous", options, true)))
        assertEquals(changed, vm.current.options)
    }

    @Test fun aGlobalOptOutAlsoRetiresTheFastShareAndNeverOptsBackIn() {
        val vm = savedWithLocation()
        assertFalse(vm.respectLocationOptOut(true))
        assertTrue(vm.current.lastShare != null)
        assertTrue(vm.respectLocationOptOut(false))
        assertNull(vm.current.lastShare)
        assertFalse(vm.current.keepGps)
        assertFalse(vm.respectLocationOptOut(true))
        assertFalse(vm.current.keepGps)
    }

    @Test fun aLateOptOutStopsTheDeferredShareButNotAFileAlreadyWrittenWithoutGps() {
        val file = "content://media/5" to "image/png"
        for (gps in listOf(false, true)) {
            val vm = vm(restored().copy(keepGps = gps))
            vm.onAction(ExportAction.ShareWhenDone())
            vm.onAction(ExportAction.Running(5L))
            vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS))
            vm.onAction(ExportAction.SetShare(file))
            assertEquals(ExportHandoff.STALE, vm.claimResult("content://media/4" to "image/png", false))
            assertTrue(vm.current.shareWhenDone)
            val expected = if (gps) ExportHandoff.LOCATION_CHANGED else ExportHandoff.SHARE
            assertEquals(expected, vm.claimResult(file, locationAllowed = false))
            assertFalse(vm.current.shareWhenDone)
            assertFalse(vm.current.keepGps)
            assertEquals(if (gps) null else file, vm.current.lastShare)
            assertEquals(if (gps) ExportHandoff.STALE else ExportHandoff.SAVED, vm.claimResult(file, true))
        }
    }

    @Test fun restoredIdleChoicesAreNotDefaultsForALaterPreset() {
        val vm = vm()
        vm.restore(restored().copy(keepGps = false), seedPreset = false)
        val old = ExportPreset("old", options.copy(format = ExportFormat.JPEG), true)
        vm.onAction(ExportAction.ShareWhenDone(old))
        assertEquals(options, vm.current.options)
        assertFalse(vm.current.keepGps)
    }

    @Test fun settingsChangesDoNotRelabelTheFileAlreadyBeingWritten() {
        val vm = vm()
        vm.onAction(ExportAction.Running(7L))
        val running = vm.current
        assertFalse(vm.respectLocationOptOut(false))
        vm.onAction(ExportAction.SetKeepGps(false))
        vm.onAction(ExportAction.SetOptions(options.copy(format = ExportFormat.JPEG)))
        assertEquals(running, vm.current)
    }

    @Test fun aLatePresetCannotTurnGpsBackOnOrResetAnOpenChoice() {
        val last = ExportPreset("old", options.copy(format = ExportFormat.JPEG), true)
        val vm = vm()
        vm.onAction(ExportAction.OpenWithPreset(null))
        vm.onAction(ExportAction.SetKeepGps(false))
        vm.onAction(ExportAction.OpenWithPreset(last))
        assertFalse(vm.current.keepGps)
        assertEquals(options, vm.current.options)
        vm.onAction(ExportAction.CloseSheet)
        vm.onAction(ExportAction.OpenWithPreset(last))
        assertFalse(vm.current.keepGps)
        assertEquals(options, vm.current.options)
        vm.onAction(ExportAction.SetKeepGps(true)) // explicit switch still works
        assertTrue(vm.current.keepGps)
    }

    @Test fun quickShareAndFirstOpenRespectBothLocationChoices() {
        for (user in listOf(true, false)) for (preset in listOf(true, false)) {
            val last = ExportPreset("cached", options.copy(format = ExportFormat.JPEG), preset)
            for (share in listOf(true, false)) {
                val vm = vm(restored().copy(keepGps = user))
                vm.onAction(if (share) ExportAction.ShareWhenDone(last) else ExportAction.OpenWithPreset(last))
                assertEquals(last.options, vm.current.options)
                assertEquals(share, vm.current.shareWhenDone)
                assertEquals(!share, vm.current.sheetOpen)
                assertEquals(user && preset, vm.current.keepGps)
            }
        }
    }

    @Test fun presetCannotReplaceRestoredOrFailedChoicesOrInterruptAWrite() {
        val last = ExportPreset("stale", options.copy(format = ExportFormat.JPEG), true)
        for (state in listOf(restored(sheetOpen = true), restored(EditorExportPhase.FAILURE),
            restored(EditorExportPhase.CANCELLED), restored(EditorExportPhase.RUNNING, runId = 923L))) {
            val vm = vm(state.copy(keepGps = false))
            vm.onAction(ExportAction.OpenWithPreset(last))
            assertEquals(options, vm.current.options)
            assertFalse(vm.current.keepGps)
            assertEquals(state.phase != EditorExportPhase.RUNNING, vm.current.sheetOpen)
            vm.onAction(ExportAction.ShareWhenDone(last))
            assertFalse(vm.current.shareWhenDone)
            assertEquals(options, vm.current.options)
        }
    }
}

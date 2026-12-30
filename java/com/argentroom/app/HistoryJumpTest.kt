// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.editor.*
import org.junit.Assert.*
import org.junit.Test

class HistoryJumpTest {
    private fun frame(index: Int) = EditSnapshot("frame-$index", 0)
    private val crop = CropCommit(true, .35f to .4f, .5f to .25f, 1.1f)

    @Test fun everyDestinationRoundTripsWithTheSameIntermediateReferences() {
        val frames = List(51, ::frame)
        val history = EditHistory()
        frames.dropLast(1).forEach(history::push)
        var current = 50
        for (next in listOf(0, 49, 20, 3, 43, 50, 1, 0, 50)) {
            assertSame(frames[next], history.moveBy(next - current, frames[current]))
            current = next
            val state = history.snapshotState()
            assertEquals(frames to current, historyTimeline(state, frames[current]))
            assertTrue(state.undo.withIndex().all { (i, s) -> s === frames[i] })
            assertTrue(state.redo.withIndex().all { (i, s) -> s === frames[50 - i] })
        }
    }

    @Test fun invalidMovesAndStaleRedoCannotMutateEitherBranch() {
        val history = EditHistory()
        history.push(frame(0))
        history.push(frame(1))
        assertEquals(frame(1), history.undo(frame(2)))
        val saved = history.snapshotState()
        for (delta in listOf(0, Int.MIN_VALUE, -3, 1, Int.MAX_VALUE)) {
            assertNull(history.moveBy(delta, frame(4), listOf(frame(1))))
            assertEquals(saved, history.snapshotState())
        }
        assertEquals(frame(2), history.redo(frame(1)))
    }

    @Test fun oversizedLiveFrameCannotEvictTheSelectedDestinationMidJump() {
        val h = EditHistory(4, 36)
        repeat(3) { h.push(frame(it)) }
        assertEquals(frame(0), h.moveBy(-3, EditSnapshot("蓝".repeat(12), 90)))
        // An oversized redo is dropped only after reaching the selected frame.
        assertEquals(listOf(frame(2), frame(1)), h.snapshotState().redo)
        assertEquals(frame(2), h.moveBy(2, frame(0)))
        h.push(frame(2))
        assertEquals(List(3, ::frame), h.snapshotState().undo)
    }

    @Test fun pendingFramesRespectBothBudgetsEvenAtFullDepth() {
        val h = EditHistory(4, 44)
        repeat(4) { h.push(frame(it)) }
        assertEquals(frame(3), h.moveBy(-3, frame(6), listOf(frame(4), frame(5))))
        val state = h.snapshotState()
        assertEquals(listOf(frame(1), frame(2)), state.undo)
        assertEquals(listOf(frame(5), frame(4)), state.redo)
        EditHistory(4, 44).restoreState(state)
    }

    @Test fun pendingEditRightAfterUndoDoesNotSkipTheRestoredBaseline() {
        val s = EditorSession(document = null, rotationDegrees = 0)
        s.settle()
        s.params.exposureCompensationEv = .5f
        s.settle()
        val first = s.snapshot()
        s.params.exposureCompensationEv = .8f
        s.settle()
        assertEquals(first, s.undo())
        s.params.exposureCompensationEv = .7f
        val pending = s.snapshot()
        assertNull(s.redo())
        assertEquals(pending, s.snapshot())
        assertEquals(first, s.undo())
        assertFalse(s.settle())
        assertEquals(pending, s.redo())
        assertEquals(pending, s.snapshot())
        assertFalse(s.history.canRedo)
    }

    @Test fun dismissingTheListDoesNotApplyTheDraftOrLoseTheExistingFuture() {
        val s = EditorSession(document = null, rotationDegrees = 90)
        s.settle()
        val base = s.snapshot()
        s.params.exposureCompensationEv = 1f
        s.settle()
        val next = s.snapshot()
        assertEquals(base, s.undo())
        val saved = s.history.snapshotState()
        val (timeline, cursor) = s.visibleHistory(crop)
        assertEquals(1, cursor)
        assertEquals(2, timeline.size)
        assertEquals(base, timeline[0])
        assertNotEquals(base, timeline.last())
        assertEquals(base, s.snapshot())
        assertEquals(saved, s.history.snapshotState())
        assertTrue(s.restoring.value)
        assertEquals(next, s.redo())
    }

    @Test fun settlingBehindTheSheetKeepsTheSameTimelineAndRedoRestoresTheExactDraft() {
        val s = EditorSession(document = null, rotationDegrees = 90)
        s.settle()
        val base = s.snapshot()
        s.params.exposureCompensationEv = .25f
        val first = s.snapshot()
        val (timeline, cursor) = s.visibleHistory(crop)
        assertEquals(2, cursor)
        assertEquals(listOf(base, first), timeline.dropLast(1))
        assertTrue(s.settle())
        assertTrue(s.selectHistory(timeline, cursor, 0, crop))
        assertEquals(base, s.snapshot())
        assertEquals(first, s.redo())
        assertEquals(timeline.last(), s.redo())
        assertEquals(timeline.last(), s.snapshot())
        assertEquals(crop.center, s.params.cropCenter)
        assertEquals(crop.size, s.params.cropSize)
        assertEquals(crop.straighten, s.params.straightenDegrees)
        assertFalse(s.settle())
    }

    @Test fun stalePicksAndBackingOutLeaveTheLiveGestureIntact() {
        val s = EditorSession(document = null, rotationDegrees = 0)
        s.settle()
        s.params.exposureCompensationEv = .25f
        s.settle()
        val (timeline, cursor) = s.visibleHistory(crop)
        val old = s.history.snapshotState()
        val current = s.snapshot()
        for (index in listOf(-1, cursor, timeline.size, Int.MAX_VALUE)) {
            assertFalse(s.selectHistory(timeline, cursor, index, crop))
        }
        assertFalse(s.selectHistory(timeline, cursor, 0, null))
        assertFalse(s.selectHistory(timeline, cursor, 0, crop.copy(straighten = 2f)))
        assertEquals(old, s.history.snapshotState())
        assertEquals(current, s.snapshot())
        s.params.exposureCompensationEv = .1f
        assertFalse(s.selectHistory(timeline, cursor, 0, crop))
        assertEquals(.1f, s.params.exposureCompensationEv)
        assertEquals(old, s.history.snapshotState())
    }
}

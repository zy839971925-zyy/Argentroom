// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.runtime.snapshots.Snapshot

private data class HistoryPosition(
    val timeline: List<EditSnapshot>,
    val current: Int,
    val pending: List<EditSnapshot>,
)

/**
 * Include the on-screen crop without applying it. In particular, holding
 * Undo, glancing at the list, and backing out must not invalidate Redo.
 */
private fun EditorSession.position(draft: CropCommit?): HistoryPosition {
    val live = snapshot()
    val base = settleDecision(restoring.value, committedSnapshot.value, live).push
    val displayed = if (draft == null) live else {
        val fork = Snapshot.takeMutableSnapshot()
        try {
            fork.enter {
                commitFraming(draft, turnClockwise = false)
                snapshot()
            }
        } finally {
            // This is a projection, not an edit. Never apply the fork.
            fork.dispose()
        }
    }
    val pending = listOfNotNull(base, live.takeIf { displayed != live })
    val saved = history.snapshotState()
    val state = if (pending.isEmpty()) saved else EditHistoryState(saved.undo + pending, emptyList())
    val (timeline, current) = historyTimeline(state, displayed)
    return HistoryPosition(timeline, current, pending)
}

internal fun EditorSession.visibleHistory(draft: CropCommit?): Pair<List<EditSnapshot>, Int> =
    position(draft).let { it.timeline to it.current }

/** A delayed release must not apply an old index to a changed history. */
internal fun EditorSession.selectHistory(
    shown: List<EditSnapshot>,
    from: Int,
    to: Int,
    draft: CropCommit?,
): Boolean {
    if (from == to || from !in shown.indices || to !in shown.indices) return false
    val now = position(draft)
    if (now.current != from || now.timeline != shown) return false
    val target = history.moveBy(to - from, shown[from], now.pending) ?: return false
    restore(target)
    return true
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.runtime.MutableState

/** One set of cursor rules for the toolbar, keyboard shortcuts, compact menu and history
 * sheet. Never mutate history during an export or from a sheet for a previous photograph. */
internal class EditorHistoryNavigation(
    private val session: EditorSession,
    private val sheet: MutableState<Pair<List<EditSnapshot>, Int>?>,
    private val exportInFlight: () -> Boolean,
    private val pendingFrame: () -> CropCommit?,
    private val draftTouched: () -> Boolean,
    private val discardCropDraft: () -> Boolean,
    private val onDiscardedDraft: () -> Unit,
    private val onMove: (backward: Boolean) -> Unit,
) {
    fun undo() {
        if (exportInFlight()) return
        if (discardCropDraft()) { onDiscardedDraft(); return }
        session.undo() ?: return
        onMove(true)
    }

    fun redo() {
        if (exportInFlight() || draftTouched()) return
        session.redo() ?: return
        onMove(false)
    }

    fun open() {
        if (!exportInFlight()) sheet.value = session.visibleHistory(pendingFrame())
    }

    fun select(timeline: List<EditSnapshot>, from: Int, to: Int) {
        if (sheet.value?.first !== timeline) return
        sheet.value = null
        if (exportInFlight() || !session.selectHistory(timeline, from, to, pendingFrame())) return
        discardCropDraft()
        onMove(to < from)
    }
}

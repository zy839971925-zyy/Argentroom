// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.runtime.*
import com.argentroom.app.export.ExportAction
import com.argentroom.app.export.ExportViewModel

/** One editing session owns its unfinished crop. Leaving the crop, rotating, undoing and
 * sharing all observe the same draft instead of waiting for a frame to invalidate an export. */
@Stable
internal class EditorCropInteraction(
    private val session: EditorSession,
    private val toolVm: EditorToolViewModel,
    private val exportVm: ExportViewModel,
    private val screen: EditorScreenState,
) {
    var draft by mutableStateOf<CropDraft?>(null)
    var epoch by mutableIntStateOf(0)
        private set
    val touched: Boolean get() = draft?.touched == true
    fun frame(): CropCommit? = draft?.takeIf { it.touched }?.commit()

    fun commit(turnClockwise: Boolean = false) {
        if (!session.commitFraming(frame(), turnClockwise)) return
        draft = null
        if (turnClockwise) {
            // The old decode can finish before Compose observes a change, even if four
            // quick turns coalesce to the previous orientation.
            screen.publicationGate.invalidate()
            screen.previewTickState.intValue++
        }
        if (exportVm.current.done) exportVm.onAction(ExportAction.DismissResult)
    }

    fun close() {
        if (!toolVm.current.cropOpen) return
        commit()
        draft = null
        toolVm.onAction(EditorToolAction.CloseCrop)
    }
    fun discard(): Boolean {
        if (!touched) return false
        draft = null
        epoch++
        return true
    }
    fun toggle() {
        if (toolVm.current.cropOpen) close() else toolVm.onAction(EditorToolAction.OpenCrop)
    }
}

/** A restored, already-open crop retains the panel saved in that same checkpoint. */
@Composable
internal fun ObserveEditorCropTab(open: Boolean, activeCategory: MutableState<Category?>, screen: EditorScreenState) {
    var seen by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (cropJustOpened(seen, open)) activeCategory.value = null
        if (open != seen) {
            seen = open
            screen.previewTickState.intValue++
        }
    }
}

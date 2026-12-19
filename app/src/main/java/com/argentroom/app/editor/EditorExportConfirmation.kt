/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.editor

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.argentroom.app.R
import com.argentroom.app.export.ExportSourceIdentity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PREVIEW_EXPORT_WAIT_MS = 30_000L

internal class EditorExportConfirmation(
    val pending: Boolean,
    @StringRes val notice: Int?,
    val request: () -> Unit,
    val cancel: () -> Unit,
)

/**
 * 1.3.9 waited for the editor preview before the Save dialog. Keep that readiness boundary
 * at the actual write instead; choosing options doesn't allocate full-resolution buffers.
 * One tap belongs to one live sheet, photo and selection, including across OS permission UI.
 */
@Composable
internal fun <Selection : Any> rememberEditorExportConfirmation(
    owner: ExportSourceIdentity,
    open: Boolean,
    isOpen: () -> Boolean,
    readBlock: () -> Int?,
    readPreviewBusy: () -> Boolean,
    readSelection: () -> Selection,
    askPermission: (() -> Unit) -> Unit,
    start: () -> Unit,
    waitMs: Long = PREVIEW_EXPORT_WAIT_MS,
): EditorExportConfirmation {
    val scope = rememberCoroutineScope()
    val liveOpen by rememberUpdatedState(isOpen)
    val liveBlock by rememberUpdatedState(readBlock)
    val livePreviewBusy by rememberUpdatedState(readPreviewBusy)
    val liveSelection by rememberUpdatedState(readSelection)
    val permission by rememberUpdatedState(askPermission)
    val beginExport by rememberUpdatedState(start)
    var pending by remember(owner, open) { mutableStateOf<Any?>(null) }
    var notice by remember(owner, open) { mutableStateOf<Int?>(null) }
    var job by remember(owner, open) { mutableStateOf<Job?>(null) }

    fun cancel() {
        pending = null // also invalidates a permission answer not yet returned
        job?.cancel()
        job = null
    }
    DisposableEffect(owner, open) { onDispose { cancel() } }

    return EditorExportConfirmation(
        pending = pending != null,
        notice = notice,
        request = request@{
            if (!open || !liveOpen() || pending != null) return@request
            notice = liveBlock()
            if (notice != null) return@request
            val selection = liveSelection()
            val request = Any()
            pending = request
            permission permissionResult@{
                if (pending !== request || !liveOpen()) return@permissionResult
                job = scope.launch {
                    try {
                        // Wait asynchronously and leave the normal export runtime idle. The
                        // foreground service, decoder and renderer aren't started while waiting.
                        val blockBeforeWait = liveBlock()
                        if (blockBeforeWait != null) {
                            notice = blockBeforeWait
                            return@launch
                        }
                        val ready = withTimeoutOrNull(waitMs) {
                            snapshotFlow { !livePreviewBusy() }.first { it && !livePreviewBusy() }
                        } == true
                        if (pending !== request || !liveOpen()) return@launch
                        notice = liveBlock() ?: when {
                            !ready -> R.string.editor_export_preview_wait_timeout
                            selection != liveSelection() -> R.string.editor_export_selection_changed
                            else -> null
                        }
                        if (notice == null) beginExport()
                    } finally {
                        if (pending === request) pending = null
                    }
                }
            }
        },
        cancel = {
            cancel()
            notice = null
        },
    )
}

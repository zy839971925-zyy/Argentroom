/*
 * Argentroom for Android — actionable export recovery. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.editor

import androidx.annotation.StringRes
import com.argentroom.app.R
import com.argentroom.app.export.ExportAction
import com.argentroom.app.export.ExportSourceChangedException
import com.argentroom.app.export.ExportSourceIdentity
import com.argentroom.app.export.ExportSourceIdentityAuthority
import com.argentroom.app.export.ExportUiState
import com.argentroom.app.export.ExportViewModel
import com.argentroom.app.export.UltraHdrAttachmentException
import com.argentroom.app.render.isMemoryExhaustion
import com.argentroom.app.source.ExportSourceDegradedException
import com.argentroom.libraw.DecodeStatus
import com.argentroom.libraw.RawDecodeException

/** A message may outlive the binding, so never retain pixels, a path or a Throwable. */
internal data class ExportAdvice(@StringRes val message: Int, val review: Boolean)

internal fun exportAdvice(cause: Throwable): ExportAdvice = when {
    cause is ExportSourceChangedException ->
        ExportAdvice(R.string.editor_msg_export_source_changed, false)
    cause is ExportSourceDegradedException && cause.previewOnly ->
        ExportAdvice(R.string.editor_msg_export_failed_raw_preview, false)
    cause is ExportSourceDegradedException ||
        cause is RawDecodeException && cause.status == DecodeStatus.NO_MEMORY ->
        ExportAdvice(R.string.editor_msg_export_failed_raw_memory, false)
    isMemoryExhaustion(cause) -> ExportAdvice(R.string.editor_msg_export_failed_memory, true)
    cause is UltraHdrAttachmentException -> ExportAdvice(R.string.editor_msg_export_hdr_failed, true)
    else -> ExportAdvice(R.string.editor_msg_export_failed, true)
}

/**
 * The action is a review, not a blind retry. No new output is written without
 * a second tap. A snackbar still visible after a new export or source change
 * must not pop a sheet over the next photo, even if it has identical options.
 */
internal fun ExportViewModel.reviewExportChoices(
    owner: ExportSourceIdentity,
    offered: ExportUiState,
) {
    if (owner.authorizationRequired || !ExportSourceIdentityAuthority.isCurrentBinding(owner)) return
    if (current !== offered || offered.sheetOpen || offered.inFlight) return
    onAction(ExportAction.OpenSheet)
}

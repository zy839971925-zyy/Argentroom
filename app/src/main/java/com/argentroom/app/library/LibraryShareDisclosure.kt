/* Argentroom — deliberate sharing of unchanged originals. SPDX-License-Identifier: GPL-3.0-or-later */
package com.argentroom.app.library

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.argentroom.app.R

/**
 * Android's URI grant exposes the actual source, not the app's EXIF-filtered
 * export. The explicit choice applies equally to RAW, HEIC, JPEG and SAF sources,
 * including metadata the app cannot safely rewrite. No file or upload is created
 * by opening or dismissing the disclosure.
 */
@Composable
internal fun rememberOriginalShareRequest(
    onExport: (List<LibraryEntry>) -> Unit,
): (List<LibraryEntry>) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<List<LibraryEntry>?>(null) }
    pending?.let { frames ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.library_share_original_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.library_share_original_body))
                    TextButton(onClick = {
                        if (pending != null) {
                            pending = null
                            onExport(frames)
                        }
                    }) { Text(stringResource(R.string.library_share_original_export)) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pending != null) {
                        pending = null
                        shareLibraryFrames(context, frames)
                    }
                }) { Text(stringResource(R.string.library_share_original_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.album_cancel)) }
            },
        )
    }
    return { frames -> if (frames.isNotEmpty() && pending == null) pending = frames.toList() }
}

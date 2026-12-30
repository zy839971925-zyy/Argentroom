// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import com.argentroom.app.diagnostics.Diag

/**
 * An editor export from an already-retained camera original creates its own
 * version receipt. The exact source key and original bytes are shared; the
 * current working recipe is NOT overwritten by saving another print. The
 * instance is confined to one export, never to the Activity or live editor.
 */
internal class CameraPrintPublication(
    context: Context,
    private val original: Uri,
    private val recipe: String,
    private val rotation: Int,
    private val isCurrent: () -> Boolean,
) {
    private val ledger = CameraPrintLedger(context)
    private var pending: CameraPrintLedger.Pending? = null

    fun prepared(bytes: Long, digest: String, sourceDigest: Pair<String,Long>? = null) {
        pending = checkNotNull(ledger.prepare(original, recipe, bytes, digest,
            manualRotationDeg = rotation, expectedOriginal = sourceDigest, isCurrent = isCurrent)) {
            "retained camera original or version receipt unavailable"
        }
    }

    fun reserved(row: Uri) = ledger.reserve(checkNotNull(pending), row)

    fun published(row: Uri?) {
        // Actual successful publication must not be reported as failure because
        // post-commit receipt recovery needs another local read/write.
        runCatching {
            val record = checkNotNull(pending)
            ledger.seal(record, original)
            if (row != null) ledger.notePublication(record, row)
        }.onFailure { Diag.w("camera editor print receipt completion failed: ${it.javaClass.simpleName}") }
    }
}

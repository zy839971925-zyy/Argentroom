/*
 * Argentroom for Android — export/preview memory coordination. GPLv3.
 */
package com.argentroom.app.render

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The process budget is shared by the full export and interactive allocations. Closing the
 * options sheet is not a memory barrier: the last preview/zoom or its detached source decoder
 * may still own a buffer. Give export priority so a continuous stream of UI revisions cannot
 * starve it. Wait for admitted owners to leave their cleanup blocks, not just to be cancelled.
 *
 * Do not nest [withPreview] or wrap a waiter whose detached decoder also needs a permit.
 */
internal class ExportPreviewBudgetGate {
    private val lock = Any()
    private var readers = 0
    private var drained = CompletableDeferred(Unit)
    private var exportDone: CompletableDeferred<Unit>? = null

    suspend fun <T> withPreview(work: suspend () -> T): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            val pending = synchronized(lock) {
                exportDone ?: run {
                    if (readers++ == 0) drained = CompletableDeferred()
                    null
                }
            }
            if (pending == null) break
            pending.await()
        }
        try {
            currentCoroutineContext().ensureActive()
            return work()
        } finally {
            val lastReader = synchronized(lock) {
                check(readers > 0)
                if (--readers == 0) drained else null
            }
            lastReader?.complete(Unit)
        }
    }

    /** The export runtime already guarantees at most one writer. */
    suspend fun acquireExport(): AutoCloseable {
        val done = CompletableDeferred<Unit>()
        val lease = AutoCloseable {
            val owned = synchronized(lock) {
                if (exportDone !== done) false else {
                    exportDone = null
                    true
                }
            }
            if (owned) done.complete(Unit)
        }
        val waitFor = synchronized(lock) {
            check(exportDone == null)
            exportDone = done
            drained
        }
        try {
            waitFor.await()
            currentCoroutineContext().ensureActive()
            return lease
        } catch (failure: Throwable) {
            lease.close()
            throw failure
        }
    }
}

internal val exportPreviewBudgetGate = ExportPreviewBudgetGate()

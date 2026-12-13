/*
 * Argentroom for Android — cross-dispatcher publication coordination. GPLv3.
 */
package com.argentroom.app

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Records the irreversible destination-publication linearization point from the worker thread.
 *
 * `withContext` has prompt cancellation on its return dispatch. Consequently, code after
 * `withContext` is not guaranteed to run even when the worker already published the destination.
 * The publishing adapter calls [markPublished] at its actual commit point (confirmed MediaStore
 * `PUBLISHED`, or the successful legacy atomic rename), before control crosses any cancellable
 * dispatcher return. The outer failure classifier can then make publication win over late cancel.
 */
internal class ExportCommitLinearization {
    // Atomic together: a dispatcher-return cancellation must not observe “published”
    // without the MediaStore handle that arrived in that very same callback.
    private class Publication(val contentUri: String?)

    private val publication = AtomicReference<Publication?>(null)

    val isPublished: Boolean
        get() = publication.get() != null

    val contentUri: String?
        get() = publication.get()?.contentUri

    fun markPublished(uri: String? = null) {
        publication.compareAndSet(null, Publication(uri.shareableGalleryUri()))
    }

    /** On API 24–28 the rename commits before indexing. Only a content URI is shareable. */
    fun rememberLegacyIndex(uri: String) {
        val content = uri.shareableGalleryUri() ?: return
        val confirmed = publication.get() ?: return
        if (confirmed.contentUri == null) publication.compareAndSet(confirmed, Publication(content))
    }
}

/** A legacy rename can succeed even when MediaStore indexing fails. Never share file://. */
internal fun String?.shareableGalleryUri(): String? =
    this?.takeIf { it.startsWith("content://") && it.length > "content://".length }

internal data class RoiRenderPublicationTicket(
    val renderKey: Int,
    val requestId: Long,
)

/** Last-request-wins gate which also rejects every result from an older edit/render key. */
internal class RoiRenderPublicationGate {
    private val latestRequestId = AtomicLong(0L)

    fun begin(renderKey: Int): RoiRenderPublicationTicket = RoiRenderPublicationTicket(
        renderKey = renderKey,
        requestId = latestRequestId.incrementAndGet(),
    )

    fun invalidate() {
        latestRequestId.incrementAndGet()
    }

    fun canPublish(
        ticket: RoiRenderPublicationTicket,
        currentRenderKey: Int,
    ): Boolean = ticket.renderKey == currentRenderKey &&
        ticket.requestId == latestRequestId.get()
}

/* Argentroom for Android — shared, crop-aligned compare frame. GPLv3. */
package com.argentroom.app.render

import android.graphics.Bitmap

/**
 * Metadata for the single *already displayed* original. A look change may reuse its
 * pixels, but a decode replacement or a different pixel rectangle must not. Keep no
 * image lease or decoded allocation here; composition still owns the published Bitmap.
 */
internal class OriginalPreview private constructor(
    val bitmap: Bitmap,
    private val identity: DecodedSourceCache.FrameIdentity,
    private val region: CropBox,
    private val key: GradeCache.Key,
) {
    /** A cancelled native render can have populated the grade cache before publication. */
    fun canRegrade(next: GradeCache.Key): Boolean =
        !identity.retired && !bitmap.isRecycled && key == next

    // Main-thread stamp only. A grade-only edit can reuse this wrapper. A draft, a
    // failed settle, or a new edit still in its debounce period must not lend old pixels.
    private var settledRevision = 0L

    fun markSettled(revision: Long) { settledRevision = revision }

    fun proofFrame(uri: String, revision: Long): DecodedSourceCache.FrameIdentity? =
        identity.takeIf {
            revision > 0L && revision == settledRevision && key.decode.uri == uri &&
                !it.retired && !bitmap.isRecycled
        }

    companion object {
        fun prepare(
            source: DecodedSourceCache.Lease,
            key: GradeCache.Key,
            visible: OriginalPreview?,
            checkpoint: () -> Unit = {},
        ): OriginalPreview {
            checkpoint()
            val box = beforeFrameBox(source.image, key.engineParams)
            if (visible != null && visible.identity === source.identity && !source.identity.retired &&
                !visible.bitmap.isRecycled && visible.region == box && visible.key.decode == key.decode
            ) {
                // Refresh the binding, not the pixels. The old and new wrapper deliberately
                // share the Bitmap so a cancelled submission cannot retire the visible one.
                return OriginalPreview(visible.bitmap, source.identity, box, key)
            }
            return disposeOnFailure(
                displayRegionBitmap(source.image, box, checkpoint), Bitmap::recycle,
            ) { bitmap -> OriginalPreview(bitmap, source.identity, box, key) }
        }
    }
}

/** Only a newly minted original belongs to a pending render; the visible one is borrowed. */
internal class SettledPreview(
    val before: OriginalPreview,
    val after: Bitmap,
    visible: OriginalPreview?,
) {
    private val ownsOriginal = before.bitmap !== visible?.bitmap

    fun discard() {
        if (!after.isRecycled) after.recycle()
        if (ownsOriginal && !before.bitmap.isRecycled) before.bitmap.recycle()
    }
}

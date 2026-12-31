/*
 * Argentroom for Android — hand off an independent packed bitmap. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.export

import com.argentroom.engine.SimResult

/**
 * Call only after simResultToBitmapGraded has returned AND the caller has registered
 * the new bitmap for failure cleanup. The packed bitmap owns its pixels; neither
 * resizing nor frames nor sharpening read the original 12-byte-per-pixel float buffer.
 * Only an HDR gain map still needs the graded floats, until it is attached.
 *
 * The outer export still closes the result in its finally block for failures before
 * this hand-off. SimResult.close is idempotent and lets existing data leases drain.
 * TIFF and PNG16 writers need their float data through encoding and must not enter here.
 */
internal inline fun <T> SimResult.finishPackedBitmap(
    descriptor: OutputDescriptor,
    finish: (gainSource: SimResult?) -> T,
): T {
    require(
        descriptor.encoder == OutputEncoder.ANDROID_BITMAP_PNG ||
            descriptor.encoder == OutputEncoder.ANDROID_BITMAP_JPEG,
    ) { "A float writer cannot hand off a bitmap" }
    if (descriptor.metadata.hdrGainMap != null) return use { finish(it) }
    close()
    return finish(null)
}

/*
 * Argentroom for Android — bounded working size for a requested Fast export. GPLv3.
 */
package com.argentroom.app.export

/**
 * Only large ordinary photos with a finite SDR output cap enter this policy. Pick the smallest
 * platform JPEG decode sample whose edited photo still covers that cap. The full render keeps
 * its route when not a real sample reduction (or when Exact, RAW, HDR or archive output is used).
 * [editedLongEdge] must reflect EXIF/user rotation, straighten and the engine's crop. A film gate
 * can grow the canvas; not counting its extra area here cannot make the output undersized.
 *
 * The value is the model's working edge, not the final writer cap. Deriving both from the same
 * selection makes 1K/2K/4K different memory requests instead of the same 50 MP decode.
 */
internal fun fastExportSampledEdge(
    sourceWidth: Int,
    sourceHeight: Int,
    targetEdge: Int?,
    eligible: Boolean,
    wholeFrameLimit: Long,
    editedLongEdge: (width: Int, height: Int) -> Int,
): Int? {
    if (!eligible || targetEdge == null || targetEdge <= 0 ||
        sourceWidth <= 0 || sourceHeight <= 0 ||
        sourceWidth.toLong() * sourceHeight <= wholeFrameLimit ||
        editedLongEdge(sourceWidth, sourceHeight) <= targetEdge
    ) return null
    var workingEdge: Int? = null
    var sample = 2
    while (sample <= minOf(sourceWidth, sourceHeight)) {
        val width = sourceWidth / sample
        val height = sourceHeight / sample
        if (editedLongEdge(width, height) < targetEdge) break
        workingEdge = maxOf(width, height)
        if (sample > Int.MAX_VALUE / 2) break
        sample *= 2
    }
    return workingEdge
}

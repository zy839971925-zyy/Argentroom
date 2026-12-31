// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.ImageCapture

/** ResolutionInfo is the attached *primary* surface, not the simultaneous JPEG.
 * A RAW map disagreement is diagnostic only: do not disable a bound shutter before
 * its actual DNG can be checked. A contradictory reported physical ID remains separate. */
internal enum class PinnedStillSize(val blocksShutter: Boolean = false) {
    UNKNOWN, MATCH, RAW_MAP_DISAGREEMENT, JPEG_CONFLICT(true),
}

internal fun <S> pinnedStillSize(
    format: Int?, actual: S?, raw: Collection<S>, rawComplete: Boolean,
    jpeg: Collection<S>, jpegComplete: Boolean,
): PinnedStillSize {
    if (actual == null) return PinnedStillSize.UNKNOWN
    return when (format) {
        ImageCapture.OUTPUT_FORMAT_RAW, ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> when {
            actual in raw -> PinnedStillSize.MATCH
            conflictsWithPhysicalSizes(actual, raw, rawComplete) -> PinnedStillSize.RAW_MAP_DISAGREEMENT
            else -> PinnedStillSize.UNKNOWN
        }
        ImageCapture.OUTPUT_FORMAT_JPEG -> when {
            actual in jpeg -> PinnedStillSize.MATCH
            conflictsWithPhysicalSizes(actual, jpeg, jpegComplete) -> PinnedStillSize.JPEG_CONFLICT
            else -> PinnedStillSize.UNKNOWN
        }
        else -> PinnedStillSize.UNKNOWN // Do not interpret future producers as ordinary JPEG.
    }
}

/** The ordinary and slower high-resolution lists are separate public Camera2 queries.
 * A partial list can recommend negotiation sizes, never rule out another size that
 * CameraX actually offers. Never transpose sensor coordinates or invent a buffer.
 * A complete nonempty child map still constrains its explicitly pinned output. */
internal fun <S> orderedPhysicalSizes(offered: List<S>, reported: Set<S>, complete: Boolean): List<S> {
    if (reported.isEmpty()) return offered
    if (complete) return offered.filter { it in reported }
    val (known, unreported) = offered.partition { it in reported }
    return known + unreported
}

internal fun <S> conflictsWithPhysicalSizes(actual: S?, reported: Collection<S>, complete: Boolean): Boolean =
    complete && actual != null && reported.isNotEmpty() && actual !in reported

/** A null slower list is a normal successful reply on a non-BURST camera. An exception
 * is different: retain the other positive answers but do not use omissions as evidence.
 * An actual VM error must not start another allocation/query or masquerade as a HAL report. */
internal data class PhysicalSizeReport<S>(val values: List<S>, val complete: Boolean)
internal fun <S> readPhysicalSizes(
    normal: () -> List<S>?, slow: () -> List<S>?, usable: (S) -> Boolean,
): PhysicalSizeReport<S> {
    var complete = true
    fun optional(query: () -> List<S>?): List<S> = try { query().orEmpty() }
        catch (_: RuntimeException) { complete = false; emptyList() }
    return PhysicalSizeReport((optional(normal) + optional(slow)).filter(usable).distinct(), complete)
}

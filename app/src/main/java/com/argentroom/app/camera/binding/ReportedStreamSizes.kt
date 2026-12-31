// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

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

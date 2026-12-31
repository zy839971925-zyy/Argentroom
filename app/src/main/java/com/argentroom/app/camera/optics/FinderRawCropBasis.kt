// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size

internal typealias FinderRawGeometry = Pair<List<Pair<Int, Int>>, Float?>
internal data class FinderBoundRawField(val geometry: FinderRawGeometry, val provisional: Boolean)

internal fun finderBoundRawField(sizes: List<Size>, focalMm: Float?, provisional: Boolean): FinderBoundRawField? {
    val ordinary = sizes.asSequence().filter { it.width in 1..32768 && it.height in 1..32768 }
        .map { it.width to it.height }.distinct().take(64).toList()
    if (ordinary.isEmpty()) return null
    // An aggregate's one nominal focal does not identify which child made a DNG.
    val focal = focalMm?.takeIf { !provisional && it.isFinite() && it > 0f }
    return FinderBoundRawField(ordinary to focal, provisional)
}

internal data class FinderRawCropBasis(
    val geometry: FinderRawGeometry?,
    val observedLocalCrop: Float? = null,
    val verifyCompanionField: Boolean = false,
    val opticalRawSupport: Boolean? = null,
)

/** Snapshot fresh evidence for the actual shutter; the UI uses a separate snapshot.
 * A candidate enables a real RAW exposure. It does not authorize applying a
 * speculative zoom to the resulting sensor pixels, or developing the JPEG instead. */
internal fun finderRawCropBasis(
    bound: FinderBoundRawField?, observedOptic: CameraHardwareLens?, confirmedZoom: Float?,
    referenceEquivalentMm: Int?, observedPhysicalId: String?,
): FinderRawCropBasis {
    val positivelyObserved = observedPhysicalId != null &&
        (observedOptic?.physicalId ?: observedOptic?.logicalId) == observedPhysicalId
    // A focal-only guess cannot veto the RAW stream which actually bound.
    val support = observedOptic?.opticalRawSupport?.takeUnless { bound?.provisional == true && !positivelyObserved }
    if (bound != null && !bound.provisional) return FinderRawCropBasis(bound.geometry, opticalRawSupport = support)
    if (observedOptic?.actualFocalMm != null && (bound == null || positivelyObserved)) {
        val local = opticalDigitalCropRatio(confirmedZoom, referenceEquivalentMm, observedOptic.equivalentMm)
        val observed = if (positivelyObserved &&
            (observedOptic.physicalId != null || observedOptic.reportedLogicalMulti != true)) {
            finderBoundRawField(observedOptic.rawSizes, observedOptic.actualFocalMm, provisional = false)?.geometry
        } else observedOptic.rawGeometry()
        if (local != null && observed != null) return FinderRawCropBasis(
            observed, local, verifyCompanionField = bound?.provisional == true && local > 1f,
            opticalRawSupport = support,
        )
    }
    // Same-shot image comparison is deliberately after, never before, the shutter.
    return FinderRawCropBasis(bound?.geometry, verifyCompanionField = bound?.provisional == true &&
        confirmedZoom != null && confirmedZoom > 1f, opticalRawSupport = support)
}

/** Journal the admitted crop, never a stale composition's estimate. Invalid
 * geometry doesn't disable an ordinary shutter or grant an unrequested crop. */
internal fun freezeFinderRawFraming(
    basis: FinderRawCropBasis, plan: CameraSessionPlan, selectedPhysical: Boolean,
    observedFocalMm: Float?, orientation: Int?,
): CameraRawFraming? = runCatching {
    val geometry = basis.geometry
    val crop = plan.rawCropRatio
    if (plan.usesRawDevelop && geometry != null && crop != null) {
        CameraRawFraming(crop, geometry.first, geometry.second,
            strictFocalMatch = basis.observedLocalCrop != null || selectedPhysical,
            expectedOrientation = orientation,
            // CameraX's pinned writer is not admitted as physical RAW.
            verifyCompanionField = !selectedPhysical && basis.verifyCompanionField && crop > 1f)
    } else {
        CameraRawFraming(expectedFocalMm = observedFocalMm, strictFocalMatch = selectedPhysical,
            expectedOrientation = orientation)
    }
}.getOrNull()

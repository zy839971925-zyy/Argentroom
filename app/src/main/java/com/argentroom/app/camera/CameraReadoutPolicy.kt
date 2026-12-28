// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.NormalRawLens
import com.argentroom.app.camera.maxraw.RawSize
import kotlin.math.abs

/** The existing front-camera contract deliberately uses a camera JPEG.
 * The saved back-camera RAW preference remains unchanged across a flip. */
internal fun cameraRawRequested(front: Boolean, preferRaw: Boolean, quickJpeg: Boolean): Boolean =
    !front && preferRaw && !quickJpeg

/** A requested readout is not a saved photograph. In particular the JPEG
 * companion of a pinned RAW lens is not the physical RAW stream. */
internal data class CameraReadoutOffer(
    val estimatedPrintPixels: Long = 0L,
    val limitChoicePixels: Long = estimatedPrintPixels,
    val nativeRawSource: RawSize? = null,
)

/** Use the same unique native candidate and actual reported focal for both
 * the photo control and shutter; never select another module by focal alone. */
internal fun nativeReadoutCandidate(
    candidates: List<NormalRawLens>, logicalId: String?, physicalId: String?, actualFocalMm: Float?,
    observedLogicalId: String?, observedPhysicalId: String?,
): NormalRawLens? {
    if (logicalId == null || observedLogicalId != logicalId ||
        (physicalId != null && observedPhysicalId != physicalId) ||
        actualFocalMm == null || !actualFocalMm.isFinite() || actualFocalMm <= 0f)
        return null
    return candidates.singleOrNull {
        it.cameraId == logicalId && it.physicalId == physicalId &&
            it.size.valid && it.pre.valid && it.pre.width <= it.size.width && it.pre.height <= it.size.height &&
            it.focalMm.isFinite() && abs(it.focalMm-actualFocalMm) < .05f
    }
}

/** The current maximum-resolution implementation admits only the observed
 * main optic on Auto, or its directly selectable non-pinned camera. Preserve
 * a saved main maximum choice while browsing another physical lens, but do
 * not present that choice as a mode of the other lens. */
internal fun mainMaximumReadoutAllowed(
    rawRequested: Boolean, selectedId: String?, selectedPhysicalId: String?,
    mainId: String?, observedId: String?,
): Boolean = rawRequested && mainId != null && observedId == mainId &&
    selectedPhysicalId == null && (selectedId == null || selectedId == mainId)

internal fun cameraReadoutOffer(
    rawRequested: Boolean, nativeDesired: Boolean, nativeRequired: Boolean,
    native: NormalRawLens?, legacyUsesRaw: Boolean, legacyRawSizes: List<Pair<Int, Int>>,
    rawCrop: Float, boundJpeg: RawSize?, square: Boolean,
): CameraReadoutOffer {
    if (rawRequested) {
        if (nativeDesired && native != null) {
            // Native candidate is a complete shutter stream before digital
            // crop. Its actual ROI is frozen from a same-session preview at
            // capture. Never use a logical zoom or JPEG dimensions here.
            return CameraReadoutOffer(
                estimatedPrintPixels=0L,
                limitChoicePixels=cameraCropPixels(native.pre.width,native.pre.height,1f,square),
                nativeRawSource=native.size,
            )
        }
        if (nativeRequired || !legacyUsesRaw) return CameraReadoutOffer()
        // Normal CameraX RAW may be usable even if optional stream metadata
        // is unavailable. In that case preserve RAW eligibility, not a bogus
        // estimate computed from the separately compressed JPEG stream.
        val pixels=legacyRawSizes.filter{it.first in 1..32768&&it.second in 1..32768}
            .maxOfOrNull{(w,h)->cameraCropPixels(w,h,rawCrop,square)}?:0L
        return CameraReadoutOffer(pixels)
    }
    val jpeg = boundJpeg?.takeIf { it.valid } ?: return CameraReadoutOffer()
    return CameraReadoutOffer(cameraCropPixels(jpeg.width,jpeg.height,1f,square))
}

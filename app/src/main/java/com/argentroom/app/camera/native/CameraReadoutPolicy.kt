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

/** Experimental sensor requests do not need the outgoing CameraX preview
 * to prove a frame that will be captured by a new Camera2 session. Prefer
 * the requested/observed module. In Auto, use the known optical baseline
 * when preview metadata is absent. Never manufacture a capture receipt. */
internal fun trialReadout(
    candidates: List<NormalRawLens>, parent: String?, selected: CameraHardwareLens?,
    seen: CameraOpticsObservation?, main: CameraHardwareLens?, zoom: Float,
    marks: List<OpticAnchor>, rotation: Int, night: Boolean,
): com.argentroom.app.camera.maxraw.NativeRawMode.Normal? {
    if (candidates.isEmpty() || parent == null || zoom !in .01f..100f || rotation !in listOf(0,90,180,270)) return null
    val options = candidates.distinct().filter {
        it.cameraId == parent && it.size.valid && it.orientation in listOf(0,90,180,270) &&
            it.focalMm.isFinite() && it.focalMm > 0 &&
            (!night || it.size.pixels <= 20_000_000L && it.size.width % 2 == 0 && it.size.height % 2 == 0)
    }
    val observed = seen?.takeIf { it.logicalCameraId == parent }
    fun NormalRawLens.sensorId(): String = physicalId ?: cameraId
    val requested = selected?.let { it.physicalId ?: it.logicalId }
        ?: observed?.physicalId
        ?: (automaticModule(marks, zoom, null, false)?.route ?: main)
            ?.let { it.physicalId ?: it.logicalId }
    // Being the only RAW-capable camera does not make a different sensor
    // able to frame the requested optical field. Try unknown evidence, but
    // never override a known sensor with an unrelated RAW stream.
    val preferred = if (requested == null) options else options.filter { it.sensorId() == requested }
    val choice = preferred.singleOrNull() ?: preferred.singleOrNull {
        observed?.focalMm?.let { f -> abs(f-it.focalMm) < .05f } == true
    } ?: return null
    val scale = if (selected != null) 1f else marks.singleOrNull {
        (it.route.physicalId ?: it.route.logicalId) == choice.sensorId()
    }?.ratio ?: main?.takeIf { (it.physicalId ?: it.logicalId) == choice.sensorId() }?.let { 1f }
    // No native trial can synthesize a field wider than its own physical
    // lens. A small tolerance admits float rounding at the optical anchor.
    // Unknown geometry is still trial-eligible at unity, not arbitrary zoom.
    val crop = scale?.let { (zoom / it).takeIf { q -> q >= .999f && q <= 100f }?.coerceAtLeast(1f) }
        ?: (if (scale == null && zoom == 1f) 1f else return null)
    val exif = intArrayOf(1,6,3,8)[((choice.orientation-rotation+360)%360)/90]
    return com.argentroom.app.camera.maxraw.NativeRawMode.Normal(choice,rotation,exif,zoom,crop,null)
}


/** Explicit route identity, never a focal-length-only substitution. */
internal data class SameFinderRawRoute(val parent: String, val child: String, val size: RawSize, val sensorArea: RawSize)
internal data class SameFinderRawAttempt(val route: SameFinderRawRoute, val previousNotice: Long?)

/** Select an addressable sensor, never a physically different camera with a matching focal
 * length. NormalRawCamera.probe returns a child-less candidate only for a directly openable
 * rear *single-sensor* CameraDevice (not a logical group). Its own ID is sufficient: Android
 * need not report an active child on a device with no children. Actual still checks stay in
 * the capture session; neither this selection nor a successful preview is a RAW receipt. */
internal fun sameFinderNativeCandidate(candidates: List<NormalRawLens>, pinned: CameraHardwareLens?,
                                       observed: CameraOpticsObservation?): NormalRawLens? {
    val parent = pinned?.logicalId ?: observed?.logicalCameraId ?: return null
    if (observed?.logicalCameraId?.let { it != parent } == true ||
        physicalLensProof(pinned, observed) == PhysicalLensProof.CONTRADICTED) return null
    val direct = pinned?.physicalId == null && pinned?.reportedLogicalMulti != true &&
        candidates.any { it.cameraId == parent && it.physicalId == null }
    val child = if (direct) null else pinned?.physicalId ?: observed?.physicalId ?: return null
    val outgoing = if (direct) {
        // A reported different lens contradicts the supposed standalone stream. Unlike a pinned
        // stream, neither the active logical's child nor a physical output can differ here.
        if (observed?.physicalId?.let { it != parent } == true ||
            observed?.physicalOutputResultId?.let { it != parent } == true) return null
        parent
    } else {
        val proof = if (pinned != null) observed?.physicalOutputResultId else observed?.physicalId
        if (proof != null && proof != child) return null
        proof
    }
    // On a pinned stream the logical frame's focal may belong to a different sensor.
    val focal = if (outgoing != null) observed?.focalMm else null
    return candidates.singleOrNull {
        it.cameraId == parent && it.physicalId == child && it.size.valid && it.pre.valid &&
            it.pre.width <= it.size.width && it.pre.height <= it.size.height &&
            it.focalMm.isFinite() && it.focalMm > 0f &&
            (focal == null || abs(focal-it.focalMm) < .05f)
    }
}

internal fun sameFinderRawRoute(
    candidate: NormalRawLens?, selected: CameraHardwareLens?,
    observed: CameraOpticsObservation?, rejected: Set<SameFinderRawRoute>,
    eligibleOrdinaryJpeg: Boolean,
): SameFinderRawRoute? {
    if (!eligibleOrdinaryJpeg || candidate == null ||
        sameFinderNativeCandidate(listOf(candidate), selected, observed) == null) return null
    val route = SameFinderRawRoute(candidate.cameraId, candidate.physicalId ?: candidate.cameraId,
        candidate.size, candidate.pre)
    return route.takeUnless { it in rejected }
}

/** An in-flight notice is not a terminal decision. At the end of a failed
 * ordinary native attempt keep the finder usable without a second exposure.
 * A retained, valid DNG is still usable evidence for the physical route. */
internal fun blockSameFinderRawAttempt(previous: Long?, notice: Pair<Long, String>?): Boolean =
    // Only a fresh explicit isSessionConfigurationSupported=false is durable negative
    // evidence for this stream tuple. onConfigureFailed may be temporary (HAL contention).
    notice != null && notice.first != previous && notice.second == "combination"

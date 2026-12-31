// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/**
 * Pure session & develop-source planning extracted from CameraX binding so device
 * capability, user preference, actual bound format, zoom confirmation and develop
 * source stay distinct and unit-testable.
 */
internal enum class CameraCaptureFormat { RAW_JPEG, JPEG }

/** Print limits are not sensor-mode requests. The actual RAW+JPEG builder
 * always uses HIGHEST_AVAILABLE; basic/compatible JPEG builders do not use
 * the selected print limit either. Only the normal JPEG builder negotiates
 * from that target. If no actual binding exists, permit a fresh negotiation
 * (lower JPEG resolution may help an already rejected configuration).
 */
internal fun outputCapNeedsCameraRebind(actual:CameraCaptureFormat?,basic:Boolean,compatible:Boolean):Boolean =
    when(actual){
        CameraCaptureFormat.RAW_JPEG->false
        CameraCaptureFormat.JPEG->!basic&&!compatible
        null->true
    }

internal enum class CameraDevelopSource { RAW_DNG, CAMERA_JPEG }

internal data class CameraSessionPlan(
    val rawSupported: Boolean,
    val preferredFormat: CameraCaptureFormat,
    val boundFormat: CameraCaptureFormat,
    val requestedRatio: Float,
    val confirmedRatio: Float?,
    val developSource: CameraDevelopSource,
    val reason: String,
    val rawCropRatio: Float? = null,
) {
    val usesRawDevelop: Boolean get() = developSource == CameraDevelopSource.RAW_DNG
    val dualRawSession: Boolean get() = boundFormat == CameraCaptureFormat.RAW_JPEG
}

internal fun planCameraSession(
    frontCamera: Boolean,
    rawSupported: Boolean,
    prefersRaw: Boolean,
    rawBindRefused: Boolean,
    requestedRatio: Float,
    confirmedRatio: Float?,
    zoomConfirmed: Boolean,
    zoomAdjusting: Boolean,
    fixedRawFieldOfView: Boolean = false,
    observedRawCropRatio: Float? = null,
    /** Null when physical RAW capability cannot be observed. */
    opticalRawSupport: Boolean? = null,
    /** A CameraX-selectable unpinned camera already bound as RAW+JPEG at
     * true unity can provide a genuine RAW despite optional preview/stream
     * catalogue metadata. Never apply this exception to a pinned child
     * output (its disk DngCreator is calibrated against the logical device). */
    automaticLogicalCamera: Boolean = false,
): CameraSessionPlan {
    val capable = !frontCamera && rawSupported
    val preferred = if (capable && prefersRaw) CameraCaptureFormat.RAW_JPEG else CameraCaptureFormat.JPEG
    val bound = if (preferred == CameraCaptureFormat.RAW_JPEG && !rawBindRefused) {
        CameraCaptureFormat.RAW_JPEG
    } else {
        CameraCaptureFormat.JPEG
    }
    val unityConfirmed = rawMatchesFraming(confirmedRatio, zoomConfirmed, zoomAdjusting)
    val (source, reason) = when {
        frontCamera -> CameraDevelopSource.CAMERA_JPEG to "front_camera"
        !rawSupported && rawBindRefused && prefersRaw -> CameraDevelopSource.CAMERA_JPEG to "raw_bind_refused"
        !rawSupported -> CameraDevelopSource.CAMERA_JPEG to "raw_unsupported"
        !prefersRaw -> CameraDevelopSource.CAMERA_JPEG to "user_jpeg"
        rawBindRefused -> CameraDevelopSource.CAMERA_JPEG to "raw_bind_refused"
        bound != CameraCaptureFormat.RAW_JPEG -> CameraDevelopSource.CAMERA_JPEG to "bound_jpeg"
        zoomAdjusting || !zoomConfirmed || confirmedRatio == null ||
            !requestedRatio.isFinite() || !confirmedRatio.isFinite() || requestedRatio <= 0f || confirmedRatio <= 0f ||
            kotlin.math.abs(requestedRatio - confirmedRatio) > 0.0001f ||
            (requestedRatio == 1f) != (confirmedRatio == 1f) -> CameraDevelopSource.CAMERA_JPEG to "zoom_unconfirmed"
        opticalRawSupport == false && !(automaticLogicalCamera && unityConfirmed) ->
            CameraDevelopSource.CAMERA_JPEG to "active_lens_no_raw"
        observedRawCropRatio != null && fixedRawFieldOfView && observedRawCropRatio in 1f..100f ->
            CameraDevelopSource.RAW_DNG to (if (observedRawCropRatio > 1f) "linear_raw_crop" else "optical_raw")
        !unityConfirmed && fixedRawFieldOfView && confirmedRatio!! in 1f..100f ->
            CameraDevelopSource.RAW_DNG to "linear_raw_crop"
        !unityConfirmed -> CameraDevelopSource.CAMERA_JPEG to "non_unity_zoom_jpeg"
        else -> CameraDevelopSource.RAW_DNG to "unity_raw"
    }
    return CameraSessionPlan(
        rawSupported = capable,
        preferredFormat = preferred,
        boundFormat = bound,
        requestedRatio = requestedRatio,
        confirmedRatio = confirmedRatio,
        developSource = source,
        reason = reason,
        rawCropRatio = if (source == CameraDevelopSource.RAW_DNG && fixedRawFieldOfView)
            observedRawCropRatio ?: confirmedRatio?.takeIf { it >= 1f } else null,
    )
}

/** The logical zoom control is measured relative to the main camera. The
 * physical lens's natural view may be wider or narrower. In ambiguous
 * genuinely different optics, never divide unless the nominal field of view
 * is consistent with the reported zoom. Primary 1x retains exact digital ratio. */
internal fun opticalDigitalCropRatio(global: Float?, mainEquivalent: Int?, activeEquivalent: Int?): Float? {
    if (global == null || !global.isFinite() || global <= 0f ||
        mainEquivalent == null || activeEquivalent == null || mainEquivalent <= 0 || activeEquivalent <= 0) return null
    if (activeEquivalent == mainEquivalent) return global.takeIf { it in 1f..100f }
    val native = activeEquivalent.toFloat() / mainEquivalent
    val factor = global / native
    // The vendor rounds native optical marks (e.g. 15mm/23mm named 0.6x).
    // A lens cannot capture more than its native field. Accept a true native
    // exposure only within a small rounding allowance; never enlarge RAW.
    if (factor in .91f..1.04f) return 1f
    if (factor < 1f || factor > 100f) return null
    return factor
}

/** Match an observation against the *live confirmed control ratio*, not a
 * previous composition. Older devices may omit CONTROL_ZOOM_RATIO; their
 * actual DNG focal/frame validation still applies. */
internal fun opticsMatchesConfirmedZoom(metadataZoom:Float?,confirmed:Float?):Boolean =
    confirmed!=null&&confirmed.isFinite()&&confirmed>0f&&
        (metadataZoom==null||(metadataZoom.isFinite()&&metadataZoom>0f&&
            kotlin.math.abs(metadataZoom-confirmed)<=maxOf(.025f,confirmed*.025f)))

/** Ordinary CameraX is always allowed to expose its currently bound stream.
 * RAW eligibility is a develop decision, not an exposure permission. A pinned
 * physical CameraX disk DNG is not safe with the logical DngCreator metadata;
 * only the independent opt-in native adapter can establish that source. */
internal data class OrdinaryCameraShutter(val useRawDevelop:Boolean,val jpegInsteadOfPreferredRaw:Boolean)
internal fun ordinaryCameraShutter(plan:CameraSessionPlan,boundRawJpeg:Boolean,
    rawRequested:Boolean,pinnedPhysical:Boolean):OrdinaryCameraShutter {
    val develop=boundRawJpeg&&rawRequested&&plan.usesRawDevelop&&!pinnedPhysical
    return OrdinaryCameraShutter(develop,rawRequested&&!develop)
}


/** CameraX's actual ImageCapture capability is the candidate admission.
 * Optional camera catalogue fields are not capture capabilities. Keep
 * explicitly pinned child RAW out of CameraX's logical DNG writer; the
 * independent real physical-RAW experiment handles that route. */
internal fun ordinaryRawCandidate(front:Boolean,pinnedPhysical:Boolean,cameraXRawJpeg:Boolean):Boolean =
    attemptFinderRaw(front, pinnedPhysical, cameraXRawJpeg)

/** Restore a previous composition only through real, finite zoom limits.
 * An OEM with missing/invalid zoom metadata must not keep a bound camera
 * in a permanent restore gate. Its current finder can still take a photo. */
internal fun cameraRestoreZoom(wanted:Float,minimum:Float?,maximum:Float?,reported:Float?):Float? {
    if(!wanted.isFinite()||wanted<=0f||minimum==null||maximum==null||reported==null||
        !minimum.isFinite()||!maximum.isFinite()||!reported.isFinite()||minimum<=0f||
        maximum<minimum||reported !in minimum..maximum)return null
    return wanted.coerceIn(minimum,maximum)
}

/** One smaller ordinary preview+JPEG configuration is permitted after actual
 * stream rejection (or an explicit retry of a stalled/failed finder). Never
 * change a configured experimental RAW contract, active shutter, or pause.
 * A subsequent manual retry can reopen the same basic configuration, but an
 * automatic failure cannot oscillate between the two configurations. */
internal enum class CameraSessionRecovery { BASIC_JPEG, RETRY, WAIT }
internal fun cameraSessionRecovery(ordinary:Boolean,basic:Boolean,streamConfigRejected:Boolean,
    finderFailed:Boolean,manual:Boolean,busy:Boolean,resumed:Boolean):CameraSessionRecovery=when {
    busy||!resumed -> CameraSessionRecovery.WAIT
    ordinary&&!basic&&(streamConfigRejected||(manual&&finderFailed)) -> CameraSessionRecovery.BASIC_JPEG
    manual -> CameraSessionRecovery.RETRY
    else -> CameraSessionRecovery.WAIT
}

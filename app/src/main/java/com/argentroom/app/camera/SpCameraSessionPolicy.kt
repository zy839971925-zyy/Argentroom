// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/**
 * Pure session & develop-source planning extracted from CameraX binding so device
 * capability, user preference, actual bound format, zoom confirmation and develop
 * source stay distinct and unit-testable.
 */
internal enum class CameraCaptureFormat { RAW_JPEG, JPEG }

internal enum class CameraDevelopSource { RAW_DNG, CAMERA_JPEG }

internal data class CameraSessionPlan(
    val rawSupported: Boolean,
    val preferredFormat: CameraCaptureFormat,
    val boundFormat: CameraCaptureFormat,
    val requestedRatio: Float,
    val confirmedRatio: Float?,
    val developSource: CameraDevelopSource,
    val reason: String,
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
        !rawSupported -> CameraDevelopSource.CAMERA_JPEG to "raw_unsupported"
        !prefersRaw -> CameraDevelopSource.CAMERA_JPEG to "user_jpeg"
        rawBindRefused -> CameraDevelopSource.CAMERA_JPEG to "raw_bind_refused"
        bound != CameraCaptureFormat.RAW_JPEG -> CameraDevelopSource.CAMERA_JPEG to "bound_jpeg"
        zoomAdjusting || !zoomConfirmed || confirmedRatio == null ||
            kotlin.math.abs(requestedRatio - confirmedRatio) > 0.0001f ||
            (requestedRatio == 1f) != (confirmedRatio == 1f) -> CameraDevelopSource.CAMERA_JPEG to "zoom_unconfirmed"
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
    )
}

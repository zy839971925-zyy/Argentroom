// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.argentroom.app.R
import com.argentroom.app.camera.maxraw.RawSize

/** Distinguish sensor pixels before crop from printable pixels after crop and
 * the user's output ceiling. Readouts are estimates, never capture receipts. */
@Composable
internal fun finderCaptureReadout(
    offer: CameraReadoutOffer, plan: CameraSessionPlan, wantsRaw: Boolean, night: Boolean,
    limit: CameraPixelLimit,
): String {
    val format = when {
        offer.nativeRawSource != null -> stringResource(R.string.camera_native_raw_candidate)
        wantsRaw && night -> stringResource(R.string.camera_raw_unavailable)
        plan.reason == "linear_raw_crop" ->
            stringResource(R.string.camera_raw_candidate) + " · " + stringResource(R.string.camera_linear_crop)
        plan.usesRawDevelop -> stringResource(R.string.camera_raw_candidate)
        wantsRaw -> stringResource(R.string.camera_compat_jpeg_label)
        else -> "JPEG"
    }
    val source = offer.nativeRawSource
    val size = if (source != null) {
        stringResource(R.string.camera_raw_candidate_pre_crop, cameraPixelQuantity(source.pixels, CameraPixelPrecision.NATIVE_SENSOR))
    } else {
        estimatedCapturePixelCeiling(offer.estimatedPrintPixels, limit)?.let {
            stringResource(R.string.camera_print_candidate_pixels, cameraPixelQuantity(it, CameraPixelPrecision.FINDER))
        }
    }
    return if (size == null) format else "$format  ·  $size"
}

@Composable
internal fun finderMaximumCaptureReadout(
    extent: RawSize?, zoom: Float, square: Boolean, limit: CameraPixelLimit,
): String {
    val format = stringResource(R.string.camera_raw_candidate) + " MAX"
    val pixels = extent?.let { cameraCropPixels(it.width, it.height, zoom, square) } ?: return format
    val cap = estimatedCapturePixelCeiling(pixels, limit) ?: return format
    return format + " · " + stringResource(R.string.camera_print_candidate_pixels, cameraPixelQuantity(cap, CameraPixelPrecision.FINDER))
}

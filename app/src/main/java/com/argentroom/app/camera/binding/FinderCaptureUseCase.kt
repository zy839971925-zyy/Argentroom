// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import androidx.camera.core.ImageCapture
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy

/** Builds a still use case. Binding, format consent and the shutter remain the finder's job. */
internal class FinderCaptureUseCase(
    private val selectedHardware: CameraHardwareLens?,
    private val compatibleOptic: Boolean,
    private val basicPreview: Boolean,
    private val quick: Boolean,
    private val flashMode: Int,
    private val deviceRotation: Int,
    private val targetSize: Size?,
    private val observeRaw: ((ImageCapture.Builder) -> Unit)?,
) {
    fun build(raw: Boolean): ImageCapture {
        val builder = ImageCapture.Builder()
            .setFlashMode(flashMode)
            .setTargetRotation(deviceRotation)
        if (compatibleOptic) {
            builder.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(opticStreamSelector(selectedHardware?.jpegSizes.orEmpty(),
                    selectedHardware?.jpegStreamMapReadable == true))
            pinPhysicalOutput(builder, selectedHardware?.physicalId)
            return builder.build()
        }
        if (basicPreview) {
            return builder.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        }
        val mode = if (quick && !raw) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                   else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        builder.setCaptureMode(mode).setResolutionSelector(ordinaryResolution(raw))
        pinPhysicalOutput(builder, selectedHardware?.physicalId)
        if (raw) {
            builder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
            observeRaw?.invoke(builder)
        }
        return builder.build()
    }

    private fun ordinaryResolution(raw: Boolean): ResolutionSelector {
        val rate = if (raw || !quick) ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                   else ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION
        val size = if (raw || targetSize == null) ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
                   else ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
        val builder = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setAllowedResolutionMode(rate)
            .setResolutionStrategy(size)
        val child = selectedHardware?.takeIf { it.physicalId != null }
        if (!raw && child != null && child.jpegSizes.isNotEmpty()) {
            val allowed = child.jpegSizes.toSet()
            builder.setResolutionFilter { offered, _ -> orderedPhysicalSizes(offered, allowed, child.jpegStreamMapReadable) }
        }
        return builder.build()
    }
}

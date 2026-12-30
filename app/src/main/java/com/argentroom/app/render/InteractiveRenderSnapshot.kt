/*
 * Argentroom for Android — immutable magnifier/ROI render state. GPLv3.
 */
package com.argentroom.app.render

import com.argentroom.app.editor.*
import com.argentroom.app.look.*
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.engine.SpektraParams

/** One edit generation used unchanged by every worker pass and its final grade. */
internal data class InteractiveRenderSnapshot(
    val renderKey: Int,
    val params: SpektraParams,
    val cctfEncoded: Boolean,
    val saturation: Float,
    val vibrance: Float,
    val gamutCompress: Float,
    val localAdjustments: List<LocalAdjustment>,
    val filmicLc: Boolean = false,
) {
    /** Viewport coordinates refer to the photographed (possibly cropped) frame, not
     * the full decoded negative. Translate that window exactly once before rendering. */
    fun viewportFrame(width: Int, height: Int): CropBox {
        if (!params.io.crop) return CropBox(0, 0, width, height)
        val frame = engineCropBox(width, height, params.io.cropCenter, params.io.cropSize)
        require(frame.width > 0 && frame.height > 0) { "Empty crop in zoom proxy" }
        return frame
    }

    fun paramsForCrop(
        cropFraction: Float,
        previewMaxSize: Int? = null,
    ): SpektraParams {
        require(cropFraction.isFinite() && cropFraction > 0f) {
            "crop fraction must be finite and positive"
        }
        val settings = if (previewMaxSize == null) {
            params.settings
        } else {
            require(previewMaxSize > 0) { "preview size must be positive" }
            params.settings.copy(previewMaxSize = previewMaxSize)
        }
        return params.copy(
            camera = params.camera.copy(
                filmFormatMm = params.camera.filmFormatMm * cropFraction,
                // Auto-exposure meters the image the engine is given. On a crop that is only
                // the zoomed region, so the zoom patch and the magnifier came out brighter or
                // darker than the same pixels in the full preview. The caller meters the WHOLE
                // frame instead ([frameExposureGain]) and folds that gain into the crop's
                // pixels ([cropLinearImageBox]), so the crop render must not meter again.
                autoExposure = false,
                // The date-back imprint is placed in the corner of the frame the engine
                // sees; on a cropped ROI/magnifier source that corner is the wrong place
                // (and its size would follow the crop), so these partial renders omit it.
                dateStamp = params.camera.dateStamp.copy(active = false),
                filmEdge = com.argentroom.engine.FilmEdgeParams(),
            ),
            // The contrast mask's blur is a fraction of the long edge the engine sees. On
            // a crop that edge is shorter, so the fraction grows by 1/cropFraction to keep
            // the mask the same physical size as on the whole frame. (The cropped render
            // still cannot see the mask's context beyond the crop; close is the best a
            // partial render can do, and it is far closer than dropping the mask.)
            printRender = params.printRender.copy(
                contrastMask = params.printRender.contrastMask.copy(
                    scale = params.printRender.contrastMask.scale / cropFraction,
                ),
            ),
            // The caller already sliced the visible negative in source coordinates.
            // Keeping io.crop here would crop the sliced patch a second time.
            io = if (params.io.crop) params.io.copy(crop = false) else params.io,
            settings = settings,
        )
    }
}

/** Must be called on the UI thread that owns [ParamsState]. */
internal fun ParamsState.captureInteractiveRenderSnapshot(
    renderKey: Int,
    params: SpektraParams = toParams(),
): InteractiveRenderSnapshot = InteractiveRenderSnapshot(
    renderKey = renderKey,
    params = params,
    cctfEncoded = savingCctfEncoding,
    saturation = saturation,
    vibrance = vibrance,
    filmicLc = filmicLc,
    gamutCompress = gamutCompress,
    localAdjustments = localAdjustments.toList(),
)

/** Convert a box within the visible frame back to decoded-source coordinates;
 * no interpolation, reorientation, or new full-size buffer. */
internal fun CropBox.toSourceBox(local: CropBox): CropBox {
    require(local.x0 >= 0 && local.y0 >= 0 && local.width > 0 && local.height > 0 &&
        local.x0 + local.width <= width && local.y0 + local.height <= height)
    return local.copy(x0 = x0 + local.x0, y0 = y0 + local.y0)
}

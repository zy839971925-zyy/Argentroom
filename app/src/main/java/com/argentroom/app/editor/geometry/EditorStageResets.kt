// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import com.argentroom.app.export.ExportAction
import com.argentroom.app.export.ExportViewModel
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.silverphase.SpStage
import com.argentroom.app.silverphase.SpUiKeys

/** Reset only the selected studio stage. The paper on one negative, its physical rebate and
 * the app-wide frame default are independent; a reset never edits another photo. */
internal class EditorStageResets(
    private val state: ParamsState, private val spUi: SpUiKeys,
    private val cropInteraction: EditorCropInteraction, private val exportVm: ExportViewModel,
    private val savedPaper: () -> FrameSpec?, private val changed: () -> Unit,
) {
    private fun categories(vararg cats: Category) {
        for (c in cats) categoryDefaults(c)?.let { d -> runCatching { Presets.decode(d, state) } }
        changed()
    }
    fun stage(st: SpStage) {
        when (st) {
            SpStage.CAMERA -> categories(Category.EXPOSURE, Category.RAW_WB, Category.CAMERA_DIFFUSION)
            SpStage.FILM -> categories(Category.FILM_FORMAT, Category.GRAIN, Category.HALATION)
            SpStage.DEVELOPMENT -> {
                spUi.resetDevelopment(state, PARAM_DEFAULTS)
                categories(Category.COUPLERS)
            }
            SpStage.PRINT -> {
                spUi.resetPrint(state, PARAM_DEFAULTS)
                categories(Category.PRINT_EXPOSURE, Category.PRINT_COLOR, Category.PREFLASH, Category.ENLARGER)
            }
            SpStage.OUTPUT -> {
                spUi.resetOutput(state, PARAM_DEFAULTS)
                categories(Category.SCANNER, Category.GLARE)
            }
            SpStage.GEOMETRY -> {
                cropInteraction.discard()
                state.crop = PARAM_DEFAULTS.crop
                state.cropCenter = PARAM_DEFAULTS.cropCenter
                state.cropSize = PARAM_DEFAULTS.cropSize
                state.straightenDegrees = PARAM_DEFAULTS.straightenDegrees
                changed()
            }
            // Only the physical rebate and date stamp. The paper override has its own,
            // separately named reset (paper); see stageResetItems below.
            SpStage.FILM_EDGE -> categories(Category.DATE_STAMP)
        }
    }
    /** Whether "restore this photo's paper" would change anything right now. */
    fun paperDetached(): Boolean {
        val options = exportVm.current.options
        val capture = state.cameraOutputFrame ?: return !options.useGlobalFrame
        val base = savedPaper() ?: capture
        return !options.useGlobalFrame || capture != base
    }
    /**
     * Review 1.4.6 #2: restore THIS photo's paper only. An album photo follows the app-wide
     * default again; a camera negative goes back to the frame it carried when opened. Neither
     * touches AppSettings.exportFrameSpec or any other photo, and the physical rebate is left
     * exactly as it is (that has its own reset).
     */
    fun paper() {
        val options = exportVm.current.options
        val capture = state.cameraOutputFrame
        if (capture != null) {
            val base = savedPaper() ?: capture
            state.cameraOutputFrame = base
            exportVm.onAction(ExportAction.SetOptions(options.copy(border = base.style, frame = base.look, useGlobalFrame = true)))
        } else {
            exportVm.onAction(ExportAction.SetOptions(options.copy(useGlobalFrame = true)))
        }
        changed()
    }
}

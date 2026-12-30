/*
 * Argentroom for Android — immutable magnifier/ROI render snapshot regressions. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.look.*
import com.argentroom.app.render.*
import org.junit.Assert.assertEquals
import org.junit.Test

class InteractiveRenderSnapshotTest {
    @Test
    fun previewKeepsTheCacheKeysEngineParamsAndTheSameGenerationGrade() {
        val state = ParamsState().apply { saturation = 25f; vibrance = 7f; gamutCompress = 15f }
        val key = state.toParams().let { it.copy(settings = it.settings.copy(previewMaxSize = 768)) }
        val grade = state.captureInteractiveRenderSnapshot(19, key)
        state.saturation = -20f
        state.vibrance = 1f
        state.gamutCompress = 2f
        assertEquals(key, grade.params)
        assertEquals(768, grade.params.settings.previewMaxSize)
        assertEquals(25f, grade.saturation, 0f)
        assertEquals(7f, grade.vibrance, 0f)
        assertEquals(15f, grade.gamutCompress, 0f)
    }

    @Test
    fun oneSnapshotFeedsBothRoiPassesAfterUiStateChanges() {
        val state = ParamsState().apply {
            exposureCompensationEv = 1.25f
            filmFormatMm = 36f
            savingCctfEncoding = false
            saturation = 0.2f
            vibrance = 0.3f
            gamutCompress = 0.4f
        }
        val snapshot = state.captureInteractiveRenderSnapshot(renderKey = 17)

        state.exposureCompensationEv = -3f
        state.filmFormatMm = 70f
        state.savingCctfEncoding = true
        state.saturation = 0.9f

        val draft = snapshot.paramsForCrop(cropFraction = 0.5f, previewMaxSize = 640)
        val final = snapshot.paramsForCrop(cropFraction = 0.5f, previewMaxSize = 1600)

        assertEquals(17, snapshot.renderKey)
        assertEquals(1.25f, draft.camera.exposureCompensationEv, 0f)
        assertEquals(1.25f, final.camera.exposureCompensationEv, 0f)
        assertEquals(18f, draft.camera.filmFormatMm, 0f)
        assertEquals(18f, final.camera.filmFormatMm, 0f)
        assertEquals(640, draft.settings.previewMaxSize)
        assertEquals(1600, final.settings.previewMaxSize)
        assertEquals(false, snapshot.cctfEncoded)
        assertEquals(0.2f, snapshot.saturation, 0f)
        assertEquals(0.3f, snapshot.vibrance, 0f)
        assertEquals(0.4f, snapshot.gamutCompress, 0f)
    }

    @Test
    fun cameraCropLoupeAndPatchReadOnlyTheOnceCroppedNegative() {
        val state = ParamsState().apply {
            crop = true
            cropCenter = .75f to .5f
            cropSize = .5f to .375f
        }
        val shot = state.captureInteractiveRenderSnapshot(1)
        val frame = shot.viewportFrame(2048, 1536)
        assertEquals(CropBox(1024,384,1024,768), frame)
        val local = centredCropBox(frame.width, frame.height, .75f, .25f, 512, 512)
        val actual = frame.toSourceBox(local)
        assertEquals(CropBox(1536,384,512,512), actual)
        val old = engineCropBox(512,512,state.cropCenter,state.cropSize)
        assertEquals(CropBox(256,160,256,192), old)
        assertEquals(false,shot.paramsForCrop(.25f).io.crop)
        assertEquals(true,shot.params.io.crop) // the shutter's original edit stays non-destructive

        val roi = com.argentroom.app.library.RoiRect(.83f,.22f,.2f,.3f)
        val patch = RoiPatch.box(roi, frame.width, frame.height)
        val sourcePatch = frame.toSourceBox(patch)
        assertEquals(frame.x0 + patch.x0, sourcePatch.x0)
        assertEquals(frame.y0 + patch.y0, sourcePatch.y0)
        assertEquals(patch.width, sourcePatch.width)
        assertEquals(patch.height, sourcePatch.height)
        val noCrop = ParamsState().captureInteractiveRenderSnapshot(2).viewportFrame(4000,3000)
        assertEquals(CropBox(0,0,4000,3000),noCrop)
        assertEquals(actual,noCrop.toSourceBox(actual))
    }

    @Test
    fun aCroppedRenderKeepsTheContrastMaskTheSamePhysicalSize() {
        val state = ParamsState().apply {
            contrastMaskActive = true
            contrastMaskScale = 0.03f
        }
        val crop = state.captureInteractiveRenderSnapshot(renderKey = 1)
            .paramsForCrop(cropFraction = 0.25f)
        assertEquals(true, crop.printRender.contrastMask.active)
        assertEquals(0.12f, crop.printRender.contrastMask.scale, 1e-6f)
    }
}

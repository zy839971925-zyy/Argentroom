/*
 * Argentroom camera — film format of a camera shot (24 mm x capture aspect). GPLv3.
 */
package com.argentroom.app.camera

import com.argentroom.app.look.*
import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.app.look.ParamsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpCameraFilmFormatTest {
    @Test
    fun presetResolvesBeforeCaptureAndOrdinaryShotsNeverInheritIt() {
        val original = "cinestill_800t"
        val lc = cameraSelection(original, SpCameraMetering.OFF, .5f, true, true)
        assertEquals(SpCameraRecipe(LcPreset.BASE, SpCameraMetering.OFF, .5f, true, true), lc)
        val plain = cameraSelection(original, SpCameraMetering.OFF, .5f, true, false)
        assertEquals(SpCameraRecipe(original, SpCameraMetering.OFF, .5f, true, false), plain)
        assertEquals(original, plain.copy(filmicLc = true).filmId) // historical pending request
    }


    @Test fun onlyAnExplicitCameraLookCanPinTheShotToEncodedSrgb() {
        val shot = ParamsState()
        shot.outputColorSpace = com.argentroom.engine.ColorSpace.REC2020
        shot.savingCctfEncoding = false
        val before = shot.toParams()
        applyCameraDisplayLook(shot, false)
        assertEquals(before, shot.toParams())
        assertTrue(!shot.filmicLc)
        applyCameraDisplayLook(shot, true)
        assertEquals(com.argentroom.engine.ColorSpace.SRGB, shot.outputColorSpace)
        assertTrue(shot.savingCctfEncoding && shot.filmicLc)
        val reopened = ParamsState()
        Presets.decode(Presets.encode(shot), reopened)
        assertTrue(reopened.filmicLc && reopened.savingCctfEncoding)
        assertEquals(com.argentroom.engine.ColorSpace.SRGB, reopened.outputColorSpace)
    }

    @Test
    fun shortSideIs24mmAtTheCaptureAspect() {
        assertEquals(32f, cameraFilmFormatMm(4f / 3f), 1e-4f)
        assertEquals(36f, cameraFilmFormatMm(3f / 2f), 1e-4f)
        assertEquals(24f * 16f / 9f, cameraFilmFormatMm(16f / 9f), 1e-4f)
        assertEquals(24f, cameraFilmFormatMm(1f), 1e-4f)
    }

    @Test
    fun orientationDoesNotMatter() {
        assertEquals(cameraFilmFormatMm(4000f / 3000f), cameraFilmFormatMm(3000f / 4000f), 1e-4f)
        assertEquals(cameraFilmFormatMm(16f / 9f), cameraFilmFormatMm(9f / 16f), 1e-4f)
    }

    @Test
    fun unusableAspectFallsBackTo43() {
        assertEquals(32f, cameraFilmFormatMm(0f), 1e-4f)
        assertEquals(32f, cameraFilmFormatMm(-2f), 1e-4f)
        assertEquals(32f, cameraFilmFormatMm(Float.NaN), 1e-4f)
        assertEquals(32f, cameraFilmFormatMm(Float.POSITIVE_INFINITY), 1e-4f)
    }

    @Test
    fun extremeAspectsStayInTheEngineRange() {
        val range = OperationalParamLimits.FILM_FORMAT_MM
        assertTrue(cameraFilmFormatMm(100f) in range)
        assertTrue(cameraFilmFormatMm(0.01f) in range)
        assertEquals(range.endInclusive, cameraFilmFormatMm(100f), 1e-4f)
    }

    @Test
    fun squareMasksOnlyTheDevelopedFrameAndRechecksAfterDecode() {
        val state = ParamsState()
        applyCameraFilmFormat(state, null)
        assertTrue(!state.crop)
        applyCameraFilmFormat(state, null, square = true)
        assertEquals(.75f to .75f, state.cropSize)
        for ((w, h) in listOf(3024 to 4032, 6400 to 3600, 4031 to 3025, 6016 to 4016, 2048 to 2048)) {
            applyCameraFilmFormat(state, w.toFloat() / h, square = true)
            assertEquals(w != h, state.crop)
            val box = com.argentroom.app.render.engineCropBox(w, h, state.cropCenter, state.cropSize)
            assertEquals(minOf(w, h), box.width)
            assertEquals(box.width, box.height)
            assertTrue(kotlin.math.abs(2 * box.x0 + box.width - w) <= 2)
            assertTrue(kotlin.math.abs(2 * box.y0 + box.height - h) <= 2)
            assertEquals(cameraFilmFormatMm(w.toFloat() / h), state.filmFormatMm, 1e-5f)
        }
    }

    @Test
    fun cameraEditSetsTheFormatOnTheState() {
        val state = ParamsState()
        assertEquals("precondition: the editor default is a 35 mm frame", 35f, state.filmFormatMm, 1e-4f)
        applyCameraFilmFormat(state, 4032f / 3024f)
        assertEquals(32f, state.filmFormatMm, 1e-4f)
        applyCameraFilmFormat(state, null)
        assertEquals("unknown aspect develops as 4:3", 32f, state.filmFormatMm, 1e-4f)
        applyCameraFilmFormat(state, 9f / 16f)
        assertEquals(24f * 16f / 9f, state.filmFormatMm, 1e-4f)
    }
}

/* Argentroom for Android — Silverphase process controls through real recipe I/O. GPLv3. */
package com.argentroom.app

import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.silverphase.SP_FRAMES
import com.argentroom.app.silverphase.SpGrainSize
import com.argentroom.app.silverphase.SpUiKeys
import com.argentroom.app.silverphase.spFrameChoice
import com.argentroom.app.silverphase.spSideFactor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpProcessStateTest {
    private fun roundTrip(state: ParamsState): ParamsState = ParamsState().also {
        Presets.decode(Presets.parseImportJson(Presets.toJsonString(state)), it)
    }

    @Test fun allFramesAndBothBasesSurviveUndoAndRecipeValidation() {
        val ui = SpUiKeys()
        val state = ParamsState()
        for (frame in SP_FRAMES) for (side in listOf("short", "long")) {
            for (aspect in listOf(1f, 1.5f, 2f / 3f, 3f)) {
                val choice = spFrameChoice(frame.id, side, aspect, 35.0)
                ui.selectFrame(state, choice)
                assertEquals(choice, ui.frame(state))
                assertEquals(choice.longMm, roundTrip(state).filmFormatMm, 0f)
            }
        }
    }

    @Test fun onlyTheNominalSuper8GateIsAcceptedBelowEightMillimetres() {
        val state = ParamsState()
        val ui = SpUiKeys()
        val gate = spFrameChoice("Super 8", "long", 1.5f, 1.0)
        assertEquals(5.79f, gate.longMm, 0f)
        assertFalse(gate.limited)
        val short = spFrameChoice("Super 8", "short", 1.5f, 1.0)
        assertTrue(short.limited)
        assertEquals(gate.longMm, short.longMm, 0f)
        ui.selectFrame(state, gate)
        val restored = roundTrip(state)
        assertEquals("Super 8", SpUiKeys().frame(restored).id)
        assertEquals(5.79f, restored.toParams().camera.filmFormatMm, 0f)
        for (mm in listOf(0.0, 4.0, 5.789, 5.791, 7.999, 120.001)) {
            val edited = JSONObject(Presets.toJsonString(state))
            edited.getJSONObject("camera").put("filmFormatMm", mm)
            assertThrows(IllegalArgumentException::class.java) { Presets.parseImportJson(edited.toString()) }
        }
    }

    @Test fun theCustomSizeUsesTheEffectiveLongEdgeAndSurvivesExternalEdits() {
        val ui = SpUiKeys()
        val state = ParamsState()
        for (aspect in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY, 1f, 1.5f, 2f / 3f, 3f)) {
            val factor = spSideFactor("short", aspect)
            assertEquals(35f, spFrameChoice("Custom", "short", aspect, 35.0 / factor).longMm, 0f)
            assertEquals(8f, spFrameChoice("Custom", "short", aspect, 1.0).longMm, 0f)
            assertEquals(120f, spFrameChoice("Custom", "short", aspect, 200.0).longMm, 0f)
        }
        ui.selectFrame(state, spFrameChoice("135", "short", 1.5f, 0.0))
        state.filmFormatMm = 78f
        assertEquals("Custom", ui.frame(state).id)
        assertEquals(78.0, ui.frame(state).referenceMm, 0.0)
    }

    @Test fun grainSizeNeverWritesAnUnrecoverableParticleArea() {
        val state = ParamsState()
        for (scale in listOf(-1.0, 0.5, 1.0, 1.7, 2.0, SpGrainSize.max, 100.0, Double.NaN)) {
            state.grainParticleAreaUm2 = SpGrainSize.areaUm2(scale)
            assertTrue(state.grainParticleAreaUm2 in OperationalParamLimits.GRAIN_PARTICLE_AREA_UM2)
            assertEquals(state.grainParticleAreaUm2, roundTrip(state).grainParticleAreaUm2, 0f)
        }
        assertEquals(0.2f, SpGrainSize.areaUm2(0.5), 0f)
        assertEquals(0.8f, SpGrainSize.areaUm2(2.0), 0f)
    }

    @Test fun printBypassRestoresOnlyThisPhotosGlareAndPreflash() {
        val ui = SpUiKeys()
        val state = ParamsState().apply { preflashExposure = 0.04f; glareActive = false }
        ui.setPrintEnabled(state, false)
        assertFalse(ui.printEnabled(roundTrip(state)))
        ui.setPrintEnabled(state, true)
        assertEquals(0.04f, state.preflashExposure, 0f)
        assertFalse(state.glareActive)
        ui.setPrintEnabled(state, false)
        SpUiKeys().setPrintEnabled(state, true)
        assertTrue(state.glareActive)
        assertEquals(0f, state.preflashExposure, 0f)
    }

    @Test fun zeroStrengthDoesNotStrandSharpeningAndResetDoesNotTouchCurves() {
        val ui = SpUiKeys()
        val state = ParamsState().apply {
            scanUnsharpMask = 1.2f to 0.49f
            contrast = 20f; saturation = 35f; vibrance = -11f; gamutCompress = 24f
            toneCurveActive = true
        }
        ui.setSharpenAmount(state, 0f)
        assertEquals(1.2f to 0f, roundTrip(state).scanUnsharpMask)
        ui.setSharpenEnabled(state, true)
        assertEquals(1.2f to 0.49f, state.scanUnsharpMask)
        ui.setSharpenEnabled(state, false)
        ui.resetOutput(state, ParamsState())
        ui.setSharpenEnabled(state, true)
        assertEquals(1.2f to 0.7f, state.scanUnsharpMask)
        assertEquals(listOf(0f, 0f, 0f, 0f), listOf(state.contrast, state.saturation, state.vibrance, state.gamutCompress))
        assertTrue(state.toneCurveActive)
    }

    @Test fun stageResetClearsOnlyTheVisibleClockAndTheRelevantControls() {
        val ui = SpUiKeys()
        val defaults = ParamsState()
        val state = ParamsState().apply {
            filmProfile = "lab_double_x"
            printProfile = "lab_print_2302"
            filmDevelopmentSeconds = 720
            printDevelopmentSeconds = 210
            filmGammaFactor = 1.2f
            scanFilm = false
        }
        ui.resetDevelopment(state, defaults)
        assertEquals(0, state.filmDevelopmentSeconds)
        assertEquals(defaults.filmGammaFactor, state.filmGammaFactor, 0f)
        assertEquals(210, roundTrip(state).printDevelopmentSeconds)
        state.filmDevelopmentSeconds = 540
        ui.resetPrint(state, defaults)
        assertEquals(0, state.printDevelopmentSeconds)
        assertEquals(540, roundTrip(state).filmDevelopmentSeconds)
        state.printDevelopmentSeconds = 420
        state.scanFilm = true
        state.filmProfile = "lab_tri_x_r"
        ui.resetPrint(state, defaults)
        ui.resetDevelopment(state, defaults)
        assertEquals(420, state.printDevelopmentSeconds)
        assertEquals(540, state.filmDevelopmentSeconds)
    }

    @Test fun scannerResetUsesAnAtomicColourPairWithoutChangingTheOutputFormat() {
        val ui = SpUiKeys()
        val defaults = ParamsState()
        val state = ParamsState().apply {
            savingCctfEncoding = !defaults.savingCctfEncoding
            digitalIntermediate = true
            ColourIntent.BALANCED.applyTo(this)
        }
        ui.resetOutput(state, defaults)
        assertEquals(ColourIntent.BALANCED, ColourIntent.read(state))
        state.digitalIntermediate = false
        ui.resetOutput(state, defaults)
        assertEquals(ColourIntent.CLASSIC, ColourIntent.read(state))
        assertEquals(!defaults.savingCctfEncoding, state.savingCctfEncoding)
    }
}

package com.argentroom.app.camera

import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameLook
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.NEW_PHOTO_DEFAULT_FILM
import com.argentroom.app.look.freshFilmId
import com.argentroom.engine.ColorSpace
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CameraShotSettingsTest {
    private val frozen = CameraShotSettings(
        "cinestill_800t", "kodak_2383", ColourIntent.BALANCED, ColorSpace.SRGB, 93,
        FrameSpec(FilmBorder.CAMERA_PROOF, FrameLook(width = .08f)),
        keepGps = false, fastRender = false, fastNoise = false,
    )

    @Test fun snapshotRoundTripPreservesPhotographicAndPublicationSettings() {
        assertEquals(frozen, CameraShotSettings.decode(frozen.encode()))
        val state = ParamsState()
        frozen.applyDefaults(state, listOf("cinestill_800t", "kodak_2383"))
        assertEquals("cinestill_800t", state.filmProfile)
        assertEquals("kodak_2383", state.printProfile)
        assertEquals(ColourIntent.BALANCED, ColourIntent.read(state))
        assertEquals(ColorSpace.SRGB, state.outputColorSpace)
        assertFalse(frozen.keepGps)
        assertFalse(frozen.fastRender)
        assertFalse(frozen.fastNoise)
        assertNull(CameraShotSettings.decode(JSONObject(frozen.encode()).apply { remove("keepGps") }.toString()))
        assertNull(CameraShotSettings.decode(JSONObject(frozen.encode()).put("version", 99).toString()))
    }

    @Test fun cameraPresetIsFrozenPerShutterAndNativeEffectsAndFooterRoundTrip() {
        val preset = CameraOutputPreset(filmEdge = true, format = "120_645", leaks = 1.7f,
            fog = .8f, stamp = CameraStamp.BOTH, dotDate = true, halation = 1.3f, headroomEv = 5.67f)
        val first = frozen.withOutputPreset(preset).forShutter(91281)
        val second = frozen.withOutputPreset(preset.copy(format = "135", leaks = .2f)).forShutter(138)
        assertEquals(first, CameraShotSettings.decode(first.encode()))
        assertEquals(second, CameraShotSettings.decode(second.encode()))
        assertEquals("120_645", first.outputPreset!!.format)
        assertEquals(91281, requireNotNull(first.outputPreset).frameSeed)
        assertEquals(138, second.outputPreset!!.frameSeed)
        val state = ParamsState()
        requireNotNull(first.outputPreset).applyTo(state)
        val reopened = ParamsState()
        Presets.decode(org.json.JSONObject(Presets.toJsonString(state)), reopened)
        assertEquals(state.filmEdge, reopened.filmEdge)
        assertEquals(5.67f, reopened.halationHeadroomEv, 0f)
        assertEquals(1.3f, reopened.halHalationAmount, 0f)
        assertEquals(FrameSpec.NONE, reopened.cameraOutputFrame)
        assertTrue(reopened.filmEdge.dateWithData)
        val noRebate = preset.copy(filmEdge = false, stamp = CameraStamp.BOTH)
        noRebate.applyTo(state)
        assertFalse(state.filmEdge.active)
        assertTrue(state.filmEdge.dateActive)
        assertEquals(FrameSpec(FilmBorder.CAMERA_PROOF), state.cameraOutputFrame)
        Presets.decode(org.json.JSONObject(Presets.toJsonString(state)), reopened)
        assertEquals(FrameSpec(FilmBorder.CAMERA_PROOF), reopened.cameraOutputFrame)
        // Applying another photo's look does not adopt its per-negative output paper.
        Presets.decodeLook(Presets.encode(ParamsState()), reopened)
        assertEquals(FrameSpec(FilmBorder.CAMERA_PROOF), reopened.cameraOutputFrame)
        Presets.decode(Presets.encode(ParamsState()), reopened)
        assertNull(reopened.cameraOutputFrame)
    }

    @Test fun legacySnapshotRemainsReadableAndInvalidWideDatePresetFailsClosed() {
        val old = JSONObject(frozen.encode()).put("version",1).apply { remove("outputPreset") }
        assertEquals(frozen,CameraShotSettings.decode(old.toString()))
        val wide = CameraOutputPreset(filmEdge=true,format="135_xpan",stamp=CameraStamp.BOTH)
        assertFalse(wide.valid())
        assertNull(CameraOutputPreset.decode(wide.encode()))
        val noNativeRebate=CameraOutputPreset(filmEdge=false,format="135_xpan",stamp=CameraStamp.DATA)
        assertTrue(noNativeRebate.valid())
        assertEquals(FrameSpec(FilmBorder.CAMERA_PROOF),noNativeRebate.outputFrame())
        assertNull(CameraShotSettings.decode(JSONObject(frozen.encode()).apply { remove("outputPreset") }.toString()))
    }

    @Test fun capturedRawFramingAndOutputCeilingRoundTripAndLegacyIsUncapped() {
        val shot = frozen.copy(pixelLimit = CameraPixelLimit.MP24,
            rawFraming = CameraRawFraming(2f, listOf(8192 to 6144), 6.4f))
        assertEquals(shot, CameraShotSettings.decode(shot.encode()))
        val old = JSONObject(frozen.encode()).put("version", 2)
        assertEquals(frozen, CameraShotSettings.decode(old.toString()))
        assertNull(CameraShotSettings.decode(JSONObject(shot.encode()).apply { remove("rawSizes") }.toString()))
    }

    @Test fun newDefaultIsVelvia100DirectPositiveButExplicitPortraIsPreserved() {
        val available = listOf(NEW_PHOTO_DEFAULT_FILM, "kodak_portra_400", "kodak_2383")
        assertEquals("fujifilm_velvia_100", freshFilmId("", available))
        assertEquals("kodak_portra_400", freshFilmId("kodak_portra_400", available))
        val state = ParamsState()
        frozen.copy(defaultFilm = NEW_PHOTO_DEFAULT_FILM).applyDefaults(state, available)
        assertEquals(NEW_PHOTO_DEFAULT_FILM,state.filmProfile)
        assertTrue(state.scanFilm)
        frozen.copy(defaultFilm = "kodak_portra_400").applyDefaults(state, available)
        assertEquals("kodak_portra_400",state.filmProfile)
        assertFalse(state.scanFilm)
    }
}

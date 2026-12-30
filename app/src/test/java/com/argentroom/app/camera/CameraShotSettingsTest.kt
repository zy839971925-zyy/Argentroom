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
import com.argentroom.libraw.WhiteBalance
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
        assertFalse(state.filmEdge.dateActive)
        assertEquals(FrameSpec.NONE, state.cameraOutputFrame)
        Presets.decode(org.json.JSONObject(Presets.toJsonString(state)), reopened)
        assertEquals(FrameSpec.NONE, reopened.cameraOutputFrame)
        // Applying another photo's look does not adopt its per-negative output paper.
        Presets.decodeLook(Presets.encode(ParamsState()), reopened)
        assertEquals(FrameSpec.NONE, reopened.cameraOutputFrame)
        Presets.decode(Presets.encode(ParamsState()), reopened)
        assertNull(reopened.cameraOutputFrame)
    }

    @Test fun hiddenEdgeNeverAddsPaperAndOldAutomaticFooterIsMigrated() {
        for (stamp in CameraStamp.entries) {
            val preset = CameraOutputPreset(filmEdge = false, stamp = stamp)
            val shot = frozen.withOutputPreset(preset)
            val state = ParamsState()
            preset.applyTo(state)
            assertEquals(FrameSpec.NONE, shot.frame)
            assertFalse(state.filmEdge.dateActive)
            assertFalse(state.filmEdge.dateWithData)
            if (stamp == CameraStamp.BOTH || stamp == CameraStamp.DATA) {
                val old = JSONObject(shot.encode()).put("border", "CAMERA_PROOF")
                assertEquals(shot, CameraShotSettings.decode(old.toString()))
                preset.copy(filmEdge = true).applyTo(state)
                assertTrue(state.filmEdge.dateActive)
            }
        }
    }

    @Test fun resettingCameraOutputDoesNotInheritEditorPaperOrRewriteOldReceipts() {
        assertEquals(FilmBorder.CAMERA_PROOF,frozen.frame.style)
        assertEquals(.08f,requireNotNull(frozen.frame.look.width),0f)
        val reset = frozen.withOutputPreset(null)
        assertEquals(FrameSpec.NONE, reset.frame)
        assertNull(reset.outputPreset)
        assertEquals(frozen.defaultFilm, reset.defaultFilm)
        assertEquals(frozen.quality, reset.quality)
        assertEquals(reset, CameraShotSettings.decode(reset.encode()))
        // Persisted receipts represent already captured data. Never remove a
        // paper frame the user chose intentionally in an earlier version.
        assertEquals(frozen, CameraShotSettings.decode(frozen.encode()))
    }

    @Test fun legacySnapshotRemainsReadableAndInvalidWideDatePresetFailsClosed() {
        val old = JSONObject(frozen.encode()).put("version",1).apply { remove("outputPreset") }
        assertEquals(frozen,CameraShotSettings.decode(old.toString()))
        val wide = CameraOutputPreset(filmEdge=true,format="135_xpan",stamp=CameraStamp.BOTH)
        assertFalse(wide.valid())
        assertNull(CameraOutputPreset.decode(wide.encode()))
        val noNativeRebate=CameraOutputPreset(filmEdge=false,format="135_xpan",stamp=CameraStamp.DATA)
        assertTrue(noNativeRebate.valid())
        assertEquals(FrameSpec.NONE,noNativeRebate.outputFrame())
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

    @Test fun optionalShutterObservationDoesNotChangeLegacyCaptureSettings(){
        val choice=CameraShutterEvidence(CapturePlanRoute.CROP,true,false,3.4f,3.4f,
            23,23,6.4f,CaptureExtent(8192,6144))
        val changed=frozen.copy(shutterEvidence=choice)
        assertEquals(changed,CameraShotSettings.decode(changed.encode()))
        val invalid=JSONObject(changed.encode()).apply{
            getJSONObject("shutterEvidence").put("plan","unknown_future")
        }
        assertEquals(frozen,CameraShotSettings.decode(invalid.toString()))
        assertEquals(frozen,CameraShotSettings.decode(JSONObject(changed.encode()).apply{remove("shutterEvidence")}.toString()))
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

    @Test fun newDefaultEdgeFollowsCompositionWhileOldPhotoRecipeKeepsItsGate() {
        val oldPreset = CameraOutputPreset(true, "135").encode().apply { remove("preserveComposition") }
        assertTrue(CameraOutputPreset.decode(oldPreset)!!.preserveComposition)
        assertFalse(CameraOutputPreset.decode(oldPreset, legacyPreserveComposition = false)!!.preserveComposition)
        val state = ParamsState()
        CameraOutputPreset(true,"135").applyTo(state)
        assertTrue(state.filmEdge.preserveComposition)
        state.cameraJpegBaseOnly = true
        val saved = Presets.encode(state)
        val reopened = ParamsState()
        Presets.decode(saved,reopened)
        assertTrue(reopened.filmEdge.preserveComposition)
        assertTrue(reopened.cameraJpegBaseOnly)
        Presets.decodeLook(Presets.encode(ParamsState()),reopened)
        assertTrue(reopened.cameraJpegBaseOnly)
        val legacy = Presets.encode(state)
        legacy.getJSONObject("camera").getJSONObject("filmEdge").remove("preserveComposition")
        legacy.getJSONObject("camera").remove("captureJpegBaseOnly")
        Presets.decode(legacy,reopened)
        assertFalse(reopened.filmEdge.preserveComposition)
        assertFalse(reopened.cameraJpegBaseOnly)
    }

    @Test fun captureRawBalanceIsExplicitFrozenAndOldRecipesDefaultToAsShot() {
        val original = CameraOutputPreset(stamp = CameraStamp.DATA)
        val legacy = original.encode().apply { remove("rawWhiteBalance"); remove("rawTemperature"); remove("rawTint") }
        assertEquals(original, CameraOutputPreset.decode(legacy))
        val preset = original.copy(rawWhiteBalance = WhiteBalance.CALIBRATED_AS_SHOT)
        val custom = original.copy(rawWhiteBalance = WhiteBalance.CUSTOM, rawTemperature = 3500f, rawTint = .87f)
        for (choice in listOf(preset, custom)) {
            val snapshot = frozen.withOutputPreset(choice).forShutter(211)
            val restored = requireNotNull(CameraShotSettings.decode(snapshot.encode())).outputPreset!!
            assertEquals(choice.copy(frameSeed = 211), restored)
            val state = ParamsState(); restored.applyTo(state)
            val reopened = ParamsState(); Presets.decode(JSONObject(Presets.toJsonString(state)), reopened)
            assertEquals(choice.rawWhiteBalance, reopened.rawWhiteBalance)
            assertEquals(choice.rawTemperature, reopened.rawTemperature, 0f)
            assertEquals(choice.rawTint, reopened.rawTint, 0f)
        }
        assertNull(CameraOutputPreset.decode(original.encode().put("rawWhiteBalance", "unknown")))
        assertNull(CameraOutputPreset.decode(original.encode().put("rawTemperature", -100)))
        assertNull(CameraOutputPreset.decode(original.encode().put("rawTint", 3)))
    }

}

package com.argentroom.app.camera

import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameLook
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.ParamsState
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
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.look.ColorGrade
import com.argentroom.app.look.FilmicLcStandard
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.render.captureInteractiveRenderSnapshot
import com.argentroom.engine.ColorSpace
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FilmicLcStandardTest {
    private val width = 733
    private val height = 281

    private fun rgb(pixels: Int) = ByteBuffer.allocateDirect(pixels * 12).order(ByteOrder.nativeOrder()).also { b ->
        val view = b.asFloatBuffer()
        repeat(pixels * 3) { view.put((((it * 997 + 2231) % 1051) - 14) / 1023f) }
    }

    @Test fun reversibleLookSurvivesARecipeAndNotAFullOldEdit() {
        val state = ParamsState()
        val before = Presets.toJsonString(state)
        assertFalse(before.contains("displayLook"))
        val spectral = state.toParams()
        state.filmicLc = true
        assertEquals(spectral, state.toParams())
        val encoded = JSONObject(Presets.toJsonString(state))
        assertEquals(FilmicLcStandard.ID, encoded.getJSONObject("grade").getString("displayLook"))
        val restored = ParamsState()
        Presets.decode(encoded, restored)
        assertTrue(restored.filmicLc)
        val preview = restored.captureInteractiveRenderSnapshot(4)
        Presets.decode(JSONObject().put("grade", JSONObject().put("contrast", 15)), restored)
        assertTrue(restored.filmicLc)
        Presets.decode(JSONObject(before), restored)
        assertFalse(restored.filmicLc)
        assertTrue(preview.filmicLc)
        encoded.getJSONObject("grade").put("displayLook", "unknown")
        Presets.decode(encoded, restored)
        assertFalse(restored.filmicLc)
    }

    @Test fun identityIsByteExactOffAndOnNonDisplayOutputs() = runBlocking {
        val original = rgb(351)
        for (space in ColorSpace.entries) {
            for (encoded in listOf(false, true)) {
                for (selected in listOf(false, true)) {
                    if (selected && encoded && space == ColorSpace.SRGB) continue
                    // Real read-only data. Any write is a failure.
                    val data = original.asReadOnlyBuffer()
                    ColorGrade.applyInPlace(data, 27, 13, space, encoded, 0f, 0f, filmicLc = selected)
                    ColorGrade.applyForExport(data, 27, 13, space, encoded, 0f, 0f, 0f,
                        Dispatchers.Default, lanes = 3, filmicLc = selected)
                    assertEquals(original, data)
                }
            }
        }
    }

    @Test fun previewAndAllExportLaneCountsAgreeOnOddAndPartialBands() = runBlocking {
        val n = width * height
        for (otherGrade in listOf(false, true)) {
            val saturation = if (otherGrade) 11.8f else 0f
            val vibrance = if (otherGrade) -23.4f else 0f
            val gamut = if (otherGrade) 6.1f else 0f
            val preview = rgb(n)
            ColorGrade.applyInPlace(preview, width, height, ColorSpace.SRGB, true, saturation,
                vibrance, gamut, filmicLc = true)
            assertNotEquals(preview, rgb(n))
            for (lanes in 1..3) {
                val image = rgb(n)
                ColorGrade.applyForExport(image, width, height, ColorSpace.SRGB, true,
                    saturation, vibrance, gamut, Dispatchers.Default, lanes, filmicLc = true)
                assertEquals("lanes=$lanes", preview, image)
            }
        }
    }

    @Test fun rangeIsBoundedAndTheLastPartialBandDoesNotBleed() {
        val band = floatArrayOf(Float.NaN, -1f, -2f, 1.8f, Float.POSITIVE_INFINITY, 1.3f, -4f, -4f, -4f)
        FilmicLcStandard.apply(band, 6)
        // The licensed source rolls a clipped white down to floor(.95 × 255).
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 242f / 255f, 242f / 255f, 242f / 255f, -4f, -4f, -4f), band, 0f)
    }
}

// SPDX-License-Identifier: MIT
// Adapted from yingwang/filmic @ 219e30356cc80ae90e98d78be2af5da149d49116
// Styles.kt (Leica_Standard) and LutProcessor.kt (applyMatrix, applyToneCurve).
// Copyright (c) 2026 Ying Wang. Full MIT text in NOTICE.md and in APK legal notices.
// Changes: fuse the same matrix on an opaque RGB band instead of a Bitmap;
// use Android ColorMatrix.setSaturation weights, preserve both 8-bit boundaries,
// and run in the existing app-side grade workers. No LUT file or grain is used.
package com.argentroom.app.look

import com.argentroom.engine.ColorSpace
import kotlin.math.pow

/**
 * Community display look, never a spectral profile or a colour calibration.
 * Like the source ARGB_8888 pipeline this expects encoded sRGB, not a raw
 * sensor, unbounded linear values, or wide-primary channel coordinates.
 */
internal object FilmicLcStandard {
    const val ID = "filmic.lc_standard.219e3035"

    fun supports(space: ColorSpace, cctf: Boolean): Boolean = space == ColorSpace.SRGB && cctf

    private const val SATURATION = 1.02f
    private const val CONTRAST = 1.08f
    private const val MID = 128f * (1f - CONTRAST)
    private const val LIFT = .01f
    private const val ROLL = .05f
    // Same weights as android.graphics.ColorMatrix.setSaturation; not Rec.601.
    private const val SR = (1f - SATURATION) * .213f
    private const val SG = (1f - SATURATION) * .715f
    private const val SB = (1f - SATURATION) * .072f

    // Match the source's truncation here, not roundToInt(). Convert to a
    // normalized float only *after* evaluating the integer code.
    private val tone = FloatArray(256) { i ->
        val x = i / 255f
        var y = x.pow(1f - LIFT)
        if (y > .7f) {
            val over = (y - .7f) / .3f
            y = .7f + (.3f - ROLL) * (1f - (1f - over).pow(2f))
        }
        (y.coerceIn(0f, 1f) * 255f).toInt() / 255f
    }

    private fun byte(code: Float): Int = (code + .5f).toInt().coerceIn(0, 255)

    /** [end] counts floats, not pixels. This private scratch band is owned by one worker. */
    fun apply(band: FloatArray, end: Int) {
        require(end in 0..band.size && end % 3 == 0)
        var k = 0
        while (k < end) {
            val r = byte(band[k] * 255f) * 1.02f + 4f
            val g = byte(band[k + 1] * 255f) + 1f
            val b = byte(band[k + 2] * 255f) * .96f - 3f
            val mix = r * SR + g * SG + b * SB
            band[k] = tone[byte((SATURATION * r + mix) * CONTRAST + MID)]
            band[k + 1] = tone[byte((SATURATION * g + mix) * CONTRAST + MID)]
            band[k + 2] = tone[byte((SATURATION * b + mix) * CONTRAST + MID)]
            k += 3
        }
    }
}

/**
 * One selectable recipe, not a new emulsion. Never pass [CARD] to the engine.
 * Historical display-look IDs and queued captures keep their own film.
 */
internal object LcPreset {
    const val CARD = "preset_lc_standard"
    const val BASE = "fujifilm_provia_100f"

    fun supported(state: ParamsState) = FilmicLcStandard.supports(state.outputColorSpace, state.savingCctfEncoding)

    fun selected(state: ParamsState) = state.filmicLc && state.filmProfile == BASE && state.scanFilm

    fun filmFor(key: String) = if (key == CARD) BASE else key
}

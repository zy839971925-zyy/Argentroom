/* Argentroom — immutable shutter-time develop defaults. SPDX-License-Identifier: GPL-3.0-or-later */
package com.argentroom.app.camera

import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameLook
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.SilverPrint
import com.argentroom.engine.ColorSpace
import org.json.JSONObject

/** Pixel-affecting app defaults and publication preferences evaluated at the shutter,
 * not when the background develop queue eventually acquires the export slot. */
internal data class CameraShotSettings(
    val defaultFilm: String,
    val defaultPrint: String,
    val colourIntent: ColourIntent,
    val colorSpace: ColorSpace,
    val quality: Int,
    val frame: FrameSpec,
    val keepGps: Boolean,
    val fastRender: Boolean,
    val fastNoise: Boolean,
) {
    fun applyDefaults(state: ParamsState, availableProfiles: List<String>) {
        colourIntent.applyTo(state)
        state.outputColorSpace = colorSpace
        if (defaultFilm.isNotBlank() && defaultFilm in availableProfiles) state.filmProfile = defaultFilm
        if (defaultPrint.isNotBlank() && defaultPrint in availableProfiles) state.printProfile = defaultPrint
        if (SilverPrint.isMismatched(state.filmProfile, state.printProfile) &&
            SilverPrint.MULTIGRADE in availableProfiles
        ) state.printProfile = SilverPrint.MULTIGRADE
    }

    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("film", defaultFilm)
        put("print", defaultPrint)
        put("intent", colourIntent.name)
        put("space", colorSpace.name)
        put("quality", quality)
        put("border", frame.style.name)
        put("frame", frame.look.toJson())
        put("keepGps", keepGps)
        put("fastRender", fastRender)
        put("fastNoise", fastNoise)
    }.toString()

    companion object {
        /** Missing, malformed or unknown snapshots cannot authorize a public recovery.
         * A legacy journal without a snapshot is handled separately by the caller. */
        fun decode(encoded: String): CameraShotSettings? = runCatching {
            require(encoded.length <= 16_384)
            val json = JSONObject(encoded)
            require(json.getInt("version") == 1)
            val quality = json.getInt("quality")
            require(quality in 1..100)
            val intent = ColourIntent.valueOf(json.getString("intent"))
            require(intent in ColourIntent.defaults)
            CameraShotSettings(
                json.getString("film"), json.getString("print"), intent,
                ColorSpace.valueOf(json.getString("space")), quality,
                FrameSpec(FilmBorder.valueOf(json.getString("border")), FrameLook.fromJson(json.getJSONObject("frame"))),
                json.getBoolean("keepGps"), json.getBoolean("fastRender"), json.getBoolean("fastNoise"),
            )
        }.getOrNull()
    }
}

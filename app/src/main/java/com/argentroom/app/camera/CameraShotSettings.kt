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
    val outputPreset: CameraOutputPreset? = null,
    val pixelLimit: CameraPixelLimit = CameraPixelLimit.MAX,
    val rawFraming: CameraRawFraming = CameraRawFraming(),
) {
    fun applyDefaults(state: ParamsState, availableProfiles: List<String>) {
        colourIntent.applyTo(state)
        state.outputColorSpace = colorSpace
        if (defaultFilm.isNotBlank() && defaultFilm in availableProfiles) {
            state.filmProfile = defaultFilm
            state.scanFilm = defaultFilm == com.argentroom.app.look.NEW_PHOTO_DEFAULT_FILM
        }
        if (defaultPrint.isNotBlank() && defaultPrint in availableProfiles) state.printProfile = defaultPrint
        if (SilverPrint.isMismatched(state.filmProfile, state.printProfile) &&
            SilverPrint.MULTIGRADE in availableProfiles
        ) state.printProfile = SilverPrint.MULTIGRADE
    }

    fun withOutputPreset(preset: CameraOutputPreset?): CameraShotSettings =
        if (preset == null) this else copy(frame = preset.outputFrame(), outputPreset = preset)

    fun forShutter(seed: Int): CameraShotSettings =
        if (outputPreset == null) this else copy(outputPreset = outputPreset.copy(frameSeed = seed))

    fun encode(): String = JSONObject().apply {
        put("version", 3)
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
        put("outputPreset", outputPreset?.encode() ?: JSONObject.NULL)
        put("pixelLimit", pixelLimit.name)
        put("rawZoom", rawFraming.zoom.toDouble())
        put("rawSizes", org.json.JSONArray().apply {
            rawFraming.fullSizes.forEach { (w, h) -> put(org.json.JSONArray().put(w).put(h)) }
        })
        put("rawFocalMm", rawFraming.expectedFocalMm?.toDouble() ?: JSONObject.NULL)
    }.toString()

    companion object {
        /** Missing, malformed or unknown snapshots cannot authorize a public recovery.
         * A legacy journal without a snapshot is handled separately by the caller. */
        fun decode(encoded: String): CameraShotSettings? = runCatching {
            require(encoded.length <= 16_384)
            val json = JSONObject(encoded)
            val version = json.getInt("version")
            require(version in 1..3)
            val outputPreset = if (version == 1) null else {
                require(json.has("outputPreset"))
                if (json.isNull("outputPreset")) null else
                    CameraOutputPreset.decode(json.getJSONObject("outputPreset")) ?: return null
            }
            val quality = json.getInt("quality")
            require(quality in 1..100)
            val intent = ColourIntent.valueOf(json.getString("intent"))
            require(intent in ColourIntent.defaults)
            CameraShotSettings(
                json.getString("film"), json.getString("print"), intent,
                ColorSpace.valueOf(json.getString("space")), quality,
                FrameSpec(FilmBorder.valueOf(json.getString("border")), FrameLook.fromJson(json.getJSONObject("frame"))),
                json.getBoolean("keepGps"), json.getBoolean("fastRender"), json.getBoolean("fastNoise"),
                outputPreset,
                if (version >= 3) CameraPixelLimit.valueOf(json.getString("pixelLimit")) else CameraPixelLimit.MAX,
                if (version >= 3) CameraRawFraming(
                    json.getDouble("rawZoom").toFloat(),
                    json.getJSONArray("rawSizes").let { array ->
                        require(array.length() <= 64)
                        List(array.length()) { i -> array.getJSONArray(i).let { it.getInt(0) to it.getInt(1) } }
                    },
                    if (json.isNull("rawFocalMm")) null else json.getDouble("rawFocalMm").toFloat(),
                ) else CameraRawFraming(),
            ).also { require(outputPreset == null || outputPreset.outputFrame() == it.frame) }
        }.getOrNull()
    }
}

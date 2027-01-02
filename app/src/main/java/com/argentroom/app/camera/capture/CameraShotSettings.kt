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
/** A finder-relative position and the actual gate aspect. The coordinates
 * are transformed into the capture's upright orientation at shutter time,
 * including the front camera's already-mirrored output. */
internal data class CameraFilmSpot(val x:Float,val y:Float,val aspect:Float){
    init{require(x.isFinite()&&y.isFinite()&&x in 0f..1f&&y in 0f..1f&&aspect.isFinite()&&aspect in .1f..10f)}
    fun rotated(clockwise:Int):CameraFilmSpot=when(clockwise){
        0->this
        90->CameraFilmSpot(1f-y,x,1f/aspect)
        180->CameraFilmSpot(1f-x,1f-y,aspect)
        270->CameraFilmSpot(y,1f-x,1f/aspect)
        else->throw IllegalArgumentException("not an orthogonal capture rotation")
    }
    fun json()=JSONObject().put("x",x.toDouble()).put("y",y.toDouble()).put("aspect",aspect.toDouble())
    companion object{
        fun read(j:JSONObject)=runCatching{CameraFilmSpot(j.getDouble("x").toFloat(),j.getDouble("y").toFloat(),
            j.getDouble("aspect").toFloat())}.getOrNull()
    }
}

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
    val shutterEvidence:CameraShutterEvidence?=null,
    val nativeCapture:CameraNativeEvidence?=null,
    val filmSpot:CameraFilmSpot?=null,
    val nativeJpegCapture:CameraNativeJpegEvidence?=null,
    val recordFilmMeter:Boolean=false,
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

    // Editor export defaults (including deliberately selected paper frames)
    // belong to the editor. Camera reset/first capture means a clean print.
    // Old persisted snapshots still decode their own explicitly stored frame.
    fun withOutputPreset(preset: CameraOutputPreset?): CameraShotSettings =
        copy(frame = preset?.outputFrame() ?: FrameSpec.NONE, outputPreset = preset)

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
        if(recordFilmMeter) put("recordFilmMeter", true)
        put("fastNoise", fastNoise)
        put("outputPreset", outputPreset?.encode() ?: JSONObject.NULL)
        put("pixelLimit", pixelLimit.name)
        put("rawZoom", rawFraming.zoom.toDouble())
        put("rawSizes", org.json.JSONArray().apply {
            rawFraming.fullSizes.forEach { (w, h) -> put(org.json.JSONArray().put(w).put(h)) }
        })
        put("rawFocalMm", rawFraming.expectedFocalMm?.toDouble() ?: JSONObject.NULL)
        if (rawFraming.verifyCompanionField) put("rawCompanionField", true)
        if (rawFraming.strictFocalMatch) put("rawStrictFocal", true)
        rawFraming.expectedOrientation?.let { put("rawExpectedOrientation", it) }
        shutterEvidence?.let{put("shutterEvidence",it.json())}
        nativeCapture?.let{put("nativeCapture",it.json())}
        filmSpot?.let{put("filmSpot",it.json())}
        nativeJpegCapture?.let{put("nativeJpegCapture",it.json())}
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
                    CameraOutputPreset.decode(json.getJSONObject("outputPreset"), legacyPreserveComposition = false) ?: return null
            }
            val quality = json.getInt("quality")
            require(quality in 1..100)
            val intent = ColourIntent.valueOf(json.getString("intent"))
            require(intent in ColourIntent.defaults)
            val shutterJson = json.optJSONObject("shutterEvidence")
            val shutterEvidence = shutterJson?.let(CameraShutterEvidence::read)
            // A damaged explicit hardware target must not quietly become a
            // neutral dedicated RAW for a recovered publication queue. Old
            // records without that optional field retain their old meaning.
            if(shutterJson?.has("requestedSensorExposure") == true)
                require(shutterEvidence?.requestedSensorExposure != null)
            val storedFrame = FrameSpec(FilmBorder.valueOf(json.getString("border")), FrameLook.fromJson(json.getJSONObject("frame")))
            // Migrate exactly the implicit footer emitted by v2/v3 snapshots.
            // Preserve deliberately selected editor paper and unrelated legacy frames.
            val implicit = outputPreset != null && !outputPreset.filmEdge &&
                outputPreset.stamp in listOf(CameraStamp.DATA, CameraStamp.BOTH) &&
                storedFrame == FrameSpec(FilmBorder.CAMERA_PROOF)
            CameraShotSettings(
                json.getString("film"), json.getString("print"), intent,
                ColorSpace.valueOf(json.getString("space")), quality,
                if (implicit) FrameSpec.NONE else storedFrame,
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
                    json.optBoolean("rawStrictFocal", false),
                    if (json.isNull("rawExpectedOrientation")) null else json.getInt("rawExpectedOrientation"),
                    if (json.has("rawCompanionField")) requireNotNull(json.get("rawCompanionField") as? Boolean) else false,
                ) else CameraRawFraming(),
                shutterEvidence,
                json.optJSONObject("nativeCapture")?.let(CameraNativeEvidence::read),
                json.optJSONObject("filmSpot")?.let(CameraFilmSpot::read),
                json.optJSONObject("nativeJpegCapture")?.let(CameraNativeJpegEvidence::read),
                json.optBoolean("recordFilmMeter",false),
            ).also { require(outputPreset == null || outputPreset.outputFrame() == it.frame) }
        }.getOrNull()
    }
}

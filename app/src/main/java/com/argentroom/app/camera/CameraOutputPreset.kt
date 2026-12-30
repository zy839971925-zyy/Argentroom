/* Argentroom — camera-specific, editable capture output choices. GPL-3.0-or-later. */
package com.argentroom.app.camera

import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.app.look.ParamsState
import com.argentroom.engine.FilmEdgeParams
import com.argentroom.libraw.WhiteBalance
import org.json.JSONObject

internal enum class CameraStamp { NONE, DATE, DATA, BOTH }

/** User choices only; capture metadata is acquired from the actual source after shutter. */
internal data class CameraOutputPreset(
    val filmEdge: Boolean = false,
    val format: String = "135",
    val mode: String = "strip",
    val fog: Float = 1f,
    val leaks: Float = 0f,
    val stamp: CameraStamp = CameraStamp.NONE,
    val dotDate: Boolean = false,
    val halation: Float? = null,
    val headroomEv: Float? = null,
    /** Set once for the actual admitted shutter, not rerolled during retry/recovery. */
    val frameSeed: Int = 1,
    val preserveComposition: Boolean = true,
    val reconstructJpegHdr: Boolean = false,
    val rawWhiteBalance: WhiteBalance = WhiteBalance.AS_SHOT,
    val rawTemperature: Float = 5500f,
    val rawTint: Float = 1f,
) {
    val canStamp: Boolean get() = !filmEdge || format in stampFormats

    // Camera stamps never implicitly select a paper frame. Preserve the
    // preset while the edge is hidden so re-enabling restores its lettering.
    fun outputFrame(): FrameSpec = FrameSpec.NONE

    fun applyTo(state: ParamsState) {
        require(valid())
        val nativeData = filmEdge && (stamp == CameraStamp.DATA || stamp == CameraStamp.BOTH)
        val date = filmEdge && (stamp == CameraStamp.DATE || stamp == CameraStamp.BOTH)
        state.filmEdge = FilmEdgeParams(
            active = filmEdge,
            format = if (filmEdge) format else "135",
            mode = mode,
            fog = fog,
            leaks = leaks,
            frameSeed = frameSeed,
            preserveComposition = preserveComposition,
            dateActive = date || nativeData,
            dateStyle = if (nativeData && !date) "data" else if (dotDate) "dots" else "lcd",
            dateWithData = nativeData && date,
        )
        // These parameters are consumed only by SourceKind.RAW. Captured JPEG
        // already has vendor white balance and must not be balanced again.
        state.rawWhiteBalance = rawWhiteBalance
        state.rawTemperature = rawTemperature
        state.rawTint = rawTint
        state.dateStampActive = false
        halation?.let { state.halHalationAmount = it }
        headroomEv?.let { state.halationHeadroomEv = it }
        state.cameraOutputFrame = outputFrame()
    }

    fun valid(): Boolean = format in OperationalParamLimits.FILM_EDGE_FORMATS &&
        mode in setOf("strip", "filed") && fog in OperationalParamLimits.FILM_EDGE_AMOUNT &&
        leaks in OperationalParamLimits.FILM_EDGE_AMOUNT && frameSeed in 1..999999 &&
        (halation == null || halation in 0f..4f) &&
        (headroomEv == null || headroomEv in OperationalParamLimits.HALATION_HEADROOM_EV) &&
        rawTemperature in 1000f..12000f && rawTint in .2f..1.8f &&
        (canStamp || stamp == CameraStamp.NONE)

    fun encode(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("filmEdge", filmEdge); put("format", format); put("mode", mode)
        put("fog", fog.toDouble()); put("leaks", leaks.toDouble())
        put("stamp", stamp.name); put("dotDate", dotDate); put("frameSeed", frameSeed)
        put("preserveComposition", preserveComposition)
        if (reconstructJpegHdr) put("reconstructJpegHdr", true)
        if (rawWhiteBalance != WhiteBalance.AS_SHOT) put("rawWhiteBalance", rawWhiteBalance.name)
        if (rawTemperature != 5500f) put("rawTemperature", rawTemperature.toDouble())
        if (rawTint != 1f) put("rawTint", rawTint.toDouble())
        put("halation", halation?.toDouble() ?: JSONObject.NULL)
        put("headroomEv", headroomEv?.toDouble() ?: JSONObject.NULL)
    }

    companion object {
        private val stampFormats = setOf("135", "135_half", "120_645", "120_6x6",
            "120_6x7", "120_6x8", "120_6x9")

        fun decode(value: JSONObject, legacyPreserveComposition: Boolean = true): CameraOutputPreset? = runCatching {
            require(value.getInt("version") == 1)
            fun optionalFloat(key: String): Float? {
                require(value.has(key))
                return if (value.isNull(key)) null else value.getDouble(key).toFloat()
            }
            CameraOutputPreset(
                value.getBoolean("filmEdge"), value.getString("format"), value.getString("mode"),
                value.getDouble("fog").toFloat(), value.getDouble("leaks").toFloat(),
                CameraStamp.valueOf(value.getString("stamp")), value.getBoolean("dotDate"),
                optionalFloat("halation"), optionalFloat("headroomEv"), value.getInt("frameSeed"),
                value.optBoolean("preserveComposition", legacyPreserveComposition),
                value.optBoolean("reconstructJpegHdr", false),
                WhiteBalance.valueOf(value.optString("rawWhiteBalance", WhiteBalance.AS_SHOT.name)),
                value.optDouble("rawTemperature", 5500.0).toFloat(),
                value.optDouble("rawTint", 1.0).toFloat(),
            ).takeIf { it.valid() }
        }.getOrNull()
    }
}

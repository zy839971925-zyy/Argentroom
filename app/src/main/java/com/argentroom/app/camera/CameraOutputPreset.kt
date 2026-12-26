/* Argentroom — camera-specific, editable capture output choices. GPL-3.0-or-later. */
package com.argentroom.app.camera

import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.app.look.ParamsState
import com.argentroom.engine.FilmEdgeParams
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
) {
    val canStamp: Boolean get() = !filmEdge || format in stampFormats

    /** With no emulsion rebate, the native data line has nowhere to print.
     * The existing white capture-metadata proof is the independent output alternative. */
    fun outputFrame(): FrameSpec =
        if (!filmEdge && (stamp == CameraStamp.DATA || stamp == CameraStamp.BOTH))
            FrameSpec(FilmBorder.CAMERA_PROOF)
        else FrameSpec.NONE

    fun applyTo(state: ParamsState) {
        require(valid())
        val nativeData = filmEdge && (stamp == CameraStamp.DATA || stamp == CameraStamp.BOTH)
        val date = stamp == CameraStamp.DATE || stamp == CameraStamp.BOTH
        state.filmEdge = FilmEdgeParams(
            active = filmEdge,
            format = if (filmEdge) format else "135",
            mode = mode,
            fog = fog,
            leaks = leaks,
            frameSeed = frameSeed,
            dateActive = date || nativeData,
            dateStyle = if (nativeData && !date) "data" else if (dotDate) "dots" else "lcd",
            dateWithData = nativeData && date,
        )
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
        (canStamp || stamp == CameraStamp.NONE)

    fun encode(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("filmEdge", filmEdge); put("format", format); put("mode", mode)
        put("fog", fog.toDouble()); put("leaks", leaks.toDouble())
        put("stamp", stamp.name); put("dotDate", dotDate); put("frameSeed", frameSeed)
        put("halation", halation?.toDouble() ?: JSONObject.NULL)
        put("headroomEv", headroomEv?.toDouble() ?: JSONObject.NULL)
    }

    companion object {
        private val stampFormats = setOf("135", "135_half", "120_645", "120_6x6",
            "120_6x7", "120_6x8", "120_6x9")

        fun decode(value: JSONObject): CameraOutputPreset? = runCatching {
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
            ).takeIf { it.valid() }
        }.getOrNull()
    }
}

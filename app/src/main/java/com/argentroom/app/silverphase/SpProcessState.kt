/* Argentroom for Android — phone process controls and recipe-safe units. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.argentroom.app.look.OperationalParamLimits
import com.argentroom.engine.CinemaDevelopment
import com.argentroom.app.look.ParamsState
import kotlin.math.sqrt

/** MobileProcessContract.ui.frames. */
internal data class SpFrame(val id: String, val short: Double, val long: Double)

internal val SP_FRAMES = listOf(
    SpFrame("Super 8", 4.01, 5.79), SpFrame("16mm", 7.49, 10.26), SpFrame("Super 16", 7.41, 12.52),
    SpFrame("Super 35", 14.0, 24.89), SpFrame("65mm", 23.01, 52.63), SpFrame("110", 13.0, 17.0),
    SpFrame("APS", 16.7, 30.2), SpFrame("135", 24.0, 36.0), SpFrame("120", 56.0, 56.0), SpFrame("Custom", 24.0, 36.0),
)

/** The recipe stores only the effective long edge. A named frame also has a physical short side. */
internal data class SpFrameChoice(
    val id: String,
    val side: String,
    val referenceMm: Double,
    val longMm: Float,
    val limited: Boolean = false,
)

internal fun spSideFactor(side: String, aspect: Float): Double {
    if (side == "long") return 1.0
    val a = aspect.toDouble()
    return if (a.isFinite() && a > 0.0) maxOf(a, 1.0 / a) else 1.5
}

internal fun spFrameChoice(id: String, side: String, aspect: Float, customMm: Double): SpFrameChoice {
    val factor = spSideFactor(side, aspect)
    val frame = SP_FRAMES.firstOrNull { it.id == id && id != "Custom" }
    val reference = when {
        frame == null -> customMm.takeIf { it.isFinite() } ?: (35.0 / factor)
        side == "long" -> frame.long
        else -> frame.short
    }
    val range = OperationalParamLimits.FILM_FORMAT_MM
    val requested = (reference * factor).toFloat()
    val effective = if (id == "Super 8" && requested < range.start) {
        OperationalParamLimits.SUPER_8_MM
    } else {
        requested.coerceIn(range)
    }
    return SpFrameChoice(
        id = frame?.id ?: "Custom", side = side,
        referenceMm = if (frame == null) effective / factor else reference,
        longMm = effective, limited = effective != requested,
    )
}

/** Area is quadratic in visual size. Never let an edit produce a recipe the app rejects. */
internal object SpGrainSize {
    private val area = OperationalParamLimits.GRAIN_PARTICLE_AREA_UM2
    private val BASE = area.start.toDouble()
    val min = scale(area.start)
    val max = scale(area.endInclusive)
    fun scale(areaUm2: Float): Double = sqrt(areaUm2 / BASE)
    fun areaUm2(scale: Double): Float {
        val bounded = scale.takeIf { it.isFinite() }?.coerceIn(min, max) ?: 1.0
        return (BASE * bounded * bounded).toFloat().coerceIn(area)
    }
}

internal const val SCANNER_BASE = 0.7

/** Changing a Film inspector section is navigation, never a recipe mutation. */
internal enum class SpFilmSection { GRAIN, HALATION, FRAME }

/** Per photo, not saveable or shared. Read enabled states from the recipe, never a parallel Boolean. */
internal class SpUiKeys {
    var filmSection by mutableStateOf<SpFilmSection?>(null)
    var sideUnit by mutableStateOf("mm")
    private var selected by mutableStateOf<SpFrameChoice?>(null)
    private var printRestore: Pair<Float, Boolean>? = null
    private var sharpenRestore: Float? = null

    fun frame(state: ParamsState): SpFrameChoice {
        val mm = state.filmFormatMm
        selected?.takeIf { it.longMm == mm }?.let { return it }
        // Undo, opening a photo or loading a preset can change the size behind the panel.
        val known = SP_FRAMES.firstOrNull { it.id != "Custom" && it.long.toFloat() == mm }
        return SpFrameChoice(known?.id ?: "Custom", "long", mm.toDouble(), mm)
    }

    fun selectFrame(state: ParamsState, frame: SpFrameChoice) {
        selected = frame
        state.filmFormatMm = frame.longMm
    }

    fun printEnabled(state: ParamsState) = state.preflashExposure > 0f || state.glareActive

    fun setPrintEnabled(state: ParamsState, on: Boolean) {
        if (on == printEnabled(state)) return
        if (on) {
            val restore = printRestore ?: (0f to true)
            state.preflashExposure = restore.first
            state.glareActive = restore.second
            printRestore = null
        } else {
            printRestore = state.preflashExposure to state.glareActive
            state.preflashExposure = 0f
            state.glareActive = false
        }
    }

    fun setSharpenAmount(state: ParamsState, amount: Float) {
        val (sigma, previous) = state.scanUnsharpMask
        if (amount == 0f && previous > 0f) sharpenRestore = previous
        state.scanUnsharpMask = sigma to amount
    }

    fun setSharpenEnabled(state: ParamsState, on: Boolean) {
        if (on == (state.scanUnsharpMask.second > 0f)) return
        setSharpenAmount(state, if (on) sharpenRestore ?: SCANNER_BASE.toFloat() else 0f)
        if (on) sharpenRestore = null
    }

    fun resetDevelopment(state: ParamsState, defaults: ParamsState) {
        state.filmGammaFactor = defaults.filmGammaFactor
        // A hidden time is a remembered setting for another stock, not an
        // adjustment to the currently visible one. Don't orphan the print clock.
        if (state.filmProfile == CinemaDevelopment.FILM.stock) state.filmDevelopmentSeconds = 0
    }

    fun resetPrint(state: ParamsState, defaults: ParamsState) {
        printRestore = null
        state.morphActive = defaults.morphActive
        state.morphGammaFactor = defaults.morphGammaFactor
        if (!state.scanFilm && !state.digitalIntermediate && state.printProfile == CinemaDevelopment.PRINT.stock)
            state.printDevelopmentSeconds = 0
    }

    fun resetOutput(state: ParamsState, defaults: ParamsState) {
        sharpenRestore = null
        printRestore = null // paper glare is also reset here
        state.extendedDynamicRange = defaults.extendedDynamicRange
        state.contrast = defaults.contrast
        state.saturation = defaults.saturation
        state.vibrance = defaults.vibrance
        state.filmicLc = defaults.filmicLc
        state.gamutCompress = defaults.gamutCompress
        if (!state.digitalIntermediate)
            state.setColourPair(defaults.inputGamutCompress, defaults.outputGamutCompress)
    }
}

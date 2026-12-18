/* Argentroom phone editor: ruler arithmetic. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.editorNumber
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** ToolRulerScale.swift. */
internal object SpRulerScale {
    const val SPACING_DP = 12f
    // -100..100 over ~480dp of travel, not 2,400dp. Separate gesture gain from
    // numeric/accessibility precision; the physical recipe and its zero are unchanged.
    const val CAMERA_TONE_DRAG_STEP = 5.0

    fun step(lo: Double, hi: Double): Double {
        val raw = maxOf(0.0001, (hi - lo) / 40.0)
        val scale = 10.0.pow(floor(log10(raw)))
        return (listOf(1.0, 2.0, 2.5, 5.0, 10.0).firstOrNull { it * scale >= raw - 1e-10 } ?: 10.0) * scale
    }

    fun quantized(v: Double, lo: Double, hi: Double, resolution: Double): Double {
        val bounded = v.coerceIn(lo, hi)
        if (resolution == 0.0) return bounded // continuous drag; engraved marks are not detents
        val rounded = (bounded / resolution).roundToLong() * resolution
        return rounded.coerceIn(lo, hi)
    }

    private fun Double.roundToLong(): Long = kotlin.math.round(this).toLong()

    /** Accept either decimal separator. Never silently clamp a typed edit. */
    fun parseEntry(text: String, lo: Double, hi: Double): Double? =
        text.editorNumber().toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= lo && it <= hi }

    fun majorStep(minor: Double): Double {
        if (abs(minor - 1.0 / 3) < 1e-8) return 1.0
        val raw = minor * 4
        val scale = 10.0.pow(floor(log10(raw)))
        return (listOf(1.0, 2.0, 5.0, 10.0).firstOrNull { it * scale >= raw - 1e-10 } ?: 10.0) * scale
    }

    /**
     * Emit the same sorted tick stream without allocating lists, Tick values or
     * a comparator during a drag. Exact bounds and the default displace nearby
     * minor lines. Only the visible span is walked, even for very large ranges.
     */
    inline fun forEachTick(
        visLo: Double, visHi: Double, lo: Double, hi: Double, step: Double, anchor: Double,
        major: Double, emit: (Double, Boolean) -> Unit,
    ) {
        if (visLo > visHi || step <= 0.0 || lo > hi) return
        val first = ceil(maxOf(lo, visLo) / step - 1e-9).toInt()
        val last = floor(minOf(hi, visHi) / step + 1e-9).toInt()
        val near = step * 0.45
        val hasAnchor = anchor > lo && anchor < hi
        var showAnchor = hasAnchor && anchor >= visLo && anchor <= visHi
        if (lo >= visLo && lo <= visHi) emit(lo, true)
        for (i in first..last) {
            val v = i * step
            if (abs(lo - v) < near || abs(hi - v) < near || (hasAnchor && abs(anchor - v) < near)) continue
            if (showAnchor && anchor < v) {
                emit(anchor, true)
                showAnchor = false
            }
            emit(v, abs(v / major - kotlin.math.round(v / major)) < 1e-7)
        }
        if (showAnchor) emit(anchor, true)
        if (hi != lo && hi >= visLo && hi <= visHi) emit(hi, true)
    }
}

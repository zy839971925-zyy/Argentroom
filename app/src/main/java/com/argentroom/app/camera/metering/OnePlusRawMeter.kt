// Argentroom for Android — camera RAW metering guard. GPLv3.
package com.argentroom.app.camera

import java.nio.FloatBuffer
import kotlin.math.pow

/**
 * A small bright source can dominate center_weighted on a scene-linear DNG.
 * Never infer a sensor offset from a model name. Only consider the engine's
 * existing log-center meter if this shutter's JPEG corroborates dark midtones.
 * These conservative thresholds are policy, not a device calibration.
 */
internal object OnePlusRawMeter {
    fun eligible(brand: String?, model: String?, sensorIndex: Int?, filmEv: Float,
                 method: String?, square: Boolean): Boolean =
        brand.equals("OnePlus", ignoreCase = true) &&
            model?.trim()?.uppercase() in setOf("PLK110", "CPH2745", "CPH2747", "CPH2749", "ONEPLUS 15") &&
            sensorIndex == 0 && filmEv == 0f && method == "center_weighted" && !square

    // A fixed grid makes this bounded, independent of sensor size and EXIF rotation.
    // Retain zero samples in the median. Ignoring black would bias night scenes.
    fun rawMedian(rgb: FloatBuffer, width: Int, height: Int): Double {
        val grid = 41
        val y = DoubleArray(grid * grid)
        for (j in 0 until grid) for (i in 0 until grid) {
            val row = (2 * j + 1) * height / (2 * grid)
            val col = (2 * i + 1) * width / (2 * grid)
            val pos = rgb.position() + (row * width + col) * 3
            // Linear ProPhoto Y, as in autoexposure.cpp.
            val luma = .288 * rgb[pos] + .7119 * rgb[pos + 1] + .0001 * rgb[pos + 2]
            if (!luma.isFinite()) return Double.NaN
            y[j * grid + i] = luma
        }
        y.sort()
        return y[y.size / 2]
    }

    private val srgb = DoubleArray(256) { code ->
        val x = code / 255.0
        if (x <= .04045) x / 12.92 else ((x + .055) / 1.055).pow(2.4)
    }

    fun jpegMedian(argb: IntArray): Double {
        if (argb.isEmpty()) return Double.NaN
        val y = DoubleArray(argb.size) { i ->
            val v = argb[i]
            .2126 * srgb[v ushr 16 and 255] + .7152 * srgb[v ushr 8 and 255] + .0722 * srgb[v and 255]
        }
        y.sort()
        return y[(y.size - 1) / 2]
    }

    fun useLogCenter(rawY: Double, jpegY: Double, defaultEv: Double, centerEv: Double): Boolean {
        // Veto dark JPEGs and already normal frames. JPEG tone mapping is not
        // a gain target. Require at least one stop of disagreement and reject
        // a switch that overshoots the reference by more than half a stop.
        val before = rawY * 2.0.pow(defaultEv)
        val after = rawY * 2.0.pow(centerEv)
        return jpegY in .10..1.0 && before > 0.0 && before < .09 && before * 2 <= jpegY &&
            centerEv - defaultEv in .75..2.0 && after <= minOf(.23, jpegY * 1.414214)
    }
}

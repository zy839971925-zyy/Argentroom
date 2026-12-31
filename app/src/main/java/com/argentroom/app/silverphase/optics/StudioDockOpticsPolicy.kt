/* Argentroom — bounded capture sizing and smooth uniform quantization for floating docks. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.silverphase

import kotlin.math.round

/** Kept separate from the old refractive theme and from animation settings. */
internal data class FrostDockPolicy(val translucent: Boolean, val blur: Boolean)

internal fun frostDockPolicy(
    sdk: Int, hardware: Boolean, lowRam: Boolean,
    reduceTransparency: Boolean, highContrast: Boolean, inspecting: Boolean,
): FrostDockPolicy {
    val translucent = !lowRam && !reduceTransparency && !highContrast
    return FrostDockPolicy(translucent, translucent && sdk >= 31 && hardware && !inspecting)
}

/** Dark and light materials retain enough opacity to make small foreground labels legible. */
internal fun dockFrostTintAlpha(light: Boolean): Float = if (light) .82f else .76f


/** At most ~1.3 MiB for a 32-bit target, plus bounded local optical overscan. */
internal data class DockSample(val width: Int, val height: Int, val pad: Int) {
    val extentX get() = width + pad * 2
    val extentY get() = height + pad * 2

    companion object {
        fun fitting(width: Int, height: Int, availablePadPx: Float): DockSample? {
            if (width !in 1..1728 || height !in 1..288 || !availablePadPx.isFinite()) return null
            val pad = availablePadPx.toInt().coerceIn(2, 48)
            val layout = DockSample(width, height, pad)
            return layout.takeIf { it.extentX * it.extentY <= 336 * 1024 }
        }
    }
}

/**
 * Quantized optical shader inputs. High-resolution bins eliminate visible stepping
 * during slow drags while still skipping redundant RenderEffect rebuilds when idle
 * or experiencing sub-pixel capacitive noise.
 */
internal data class DockDragOptics(
    val focusBin: Int,
    val pullXBin: Int,
    val pullYBin: Int,
    val widthBin: Int = 256,
    val heightBin: Int = 256,
    val liftBin: Int = 0,
) {
    val focus get() = focusBin / 1024f
    val stretchX get() = pullXBin / 64f
    val stretchY get() = pullYBin / 64f
    val scaleX get() = widthBin / 256f
    val scaleY get() = heightBin / 256f
    val lift get() = liftBin / 128f

    companion object {
        fun from(
            focusPx: Float,
            width: Float,
            x: Float,
            y: Float,
            scaleX: Float = 1f,
            scaleY: Float = 1f,
            lift: Float = 0f,
        ): DockDragOptics {
            fun sane(v: Float, fallback: Float) = if (v.isFinite()) v else fallback
            val focus = if (width.isFinite() && width > 0f) {
                sane(focusPx / width, .5f).coerceIn(0f, 1f)
            } else .5f
            return DockDragOptics(
                focusBin = (focus * 1024f + .5f).toInt(),
                pullXBin = round(sane(x, 0f).coerceIn(-1f, 1f) * 64f).toInt(),
                pullYBin = round(sane(y, 0f).coerceIn(-1f, 1f) * 64f).toInt(),
                widthBin = round(sane(scaleX, 1f).coerceIn(.7f, 1.6f) * 256f).toInt(),
                heightBin = round(sane(scaleY, 1f).coerceIn(.7f, 1.6f) * 256f).toInt(),
                liftBin = round(sane(lift, 0f).coerceIn(0f, 1.5f) * 128f).toInt(),
            )
        }
    }
}

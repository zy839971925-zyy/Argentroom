/* Argentroom — bounded capture sizing for the floating dock. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app.silverphase

/** At most ~1.3 MiB for a 32-bit target, plus at most 24dp of local optical overscan. */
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

internal data class DockDragOptics(
    val focusBin: Int, val pullXBin: Int, val pullYBin: Int,
    val widthBin: Int = 128, val heightBin: Int = 128,
) {
    val focus get() = focusBin / 1024f
    val stretchX get() = pullXBin / 24f
    val stretchY get() = pullYBin / 24f

    companion object {
        fun from(
            focusPx: Float, width: Float, x: Float, y: Float,
            scaleX: Float = 1f, scaleY: Float = 1f,
        ): DockDragOptics {
            fun sane(v: Float, fallback: Float) = if (v.isFinite()) v else fallback
            val focus = if (width.isFinite() && width > 0f) sane(focusPx / width, .5f).coerceIn(0f, 1f) else .5f
            return DockDragOptics(
                (focus * 1024f + .5f).toInt(),
                kotlin.math.round(sane(x, 0f).coerceIn(-1f, 1f) * 24f).toInt(),
                kotlin.math.round(sane(y, 0f).coerceIn(-1f, 1f) * 24f).toInt(),
                kotlin.math.round(sane(scaleX, 1f).coerceIn(.7f, 1.6f) * 128f).toInt(),
                kotlin.math.round(sane(scaleY, 1f).coerceIn(.7f, 1.6f) * 128f).toInt(),
            )
        }
    }
}

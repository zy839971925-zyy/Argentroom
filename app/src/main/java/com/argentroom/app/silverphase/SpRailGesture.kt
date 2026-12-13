/* Argentroom phone editor: one finger, one release, at most one stage. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

/** Capture geometry on DOWN, not at composition time. Never select across a resize. */
internal class SpRailGesture(
    private val width: Int,
    private val height: Int,
    private val count: Int,
    private val rtl: Boolean,
) {
    private var cancelled = false

    /** Null rejects this entire gesture, even if the finger later returns to the strip. */
    fun sample(
        x: Float, y: Float, currentWidth: Int, currentHeight: Int,
        singlePrimary: Boolean, consumed: Boolean,
    ): Int? {
        if (cancelled || !singlePrimary || consumed || width <= 0 || height <= 0 || count <= 0 ||
            width != currentWidth || height != currentHeight || !x.isFinite() || !y.isFinite() ||
            y < -height * 1.5f || y > height * 2.5f
        ) {
            cancelled = true
            return null
        }
        val physical = (x * count / width).toInt().coerceIn(0, count - 1)
        return if (rtl) count - 1 - physical else physical
    }
}

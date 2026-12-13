/* Argentroom phone editor: display-only feedback. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import kotlin.math.abs

/** Pure UI values. Never feed animation frames back into a recipe or a render key. */
internal object SpControlFeedback {
    /** A drag highlights immediately. Resting values ignore sub-display precision noise. */
    fun mark(value: Double, default: Double, resolution: Double, editing: Boolean, enabled: Boolean): Float =
        when {
            !enabled -> 0f
            editing -> 1f
            abs(value - default) >= resolution * 0.5 -> 0.30f
            else -> 0f
        }

    /** A live change to Remove animations must settle even if a spring was in flight. */
    fun fraction(target: Float, animated: Float, reduceMotion: Boolean): Float =
        (if (reduceMotion || !animated.isFinite()) target else animated).coerceIn(0f, 1f)
}

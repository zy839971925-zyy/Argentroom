/* Argentroom — keep glass local to the control, never the photograph. GPLv3. */
package com.argentroom.app.silverphase

/** Never touch API-33 shader classes for reduced effects, low-memory or software rendering. */
internal fun opticalRailEnabled(
    sdk: Int, hardware: Boolean, lowRam: Boolean, opaque: Boolean, reducedMotion: Boolean, inspecting: Boolean,
): Boolean = sdk >= 33 && hardware && !lowRam && !opaque && !reducedMotion && !inspecting

/** Positions are logical (start-relative) until drawing, including in a scrolling RTL rail. */
internal fun lensLeft(
    railWidth: Float, windowWidth: Float, segmentWidth: Float, position: Float, rtl: Boolean,
): Float {
    val limit = (railWidth - windowWidth).coerceAtLeast(0f)
    val fromStart = (position + (segmentWidth - windowWidth) * .5f).coerceIn(0f, limit)
    return if (rtl) limit - fromStart else fromStart
}

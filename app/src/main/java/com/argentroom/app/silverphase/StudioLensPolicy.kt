/* Argentroom — keep glass local to the control, never the photograph. GPLv3. */
package com.argentroom.app.silverphase

/** Never touch API-33 shader classes for reduced effects, low-memory or software rendering. */
internal fun opticalRailEnabled(
    sdk: Int, hardware: Boolean, lowRam: Boolean, opaque: Boolean, reducedMotion: Boolean, inspecting: Boolean,
): Boolean = sdk >= 33 && hardware && !lowRam && !opaque && !reducedMotion && !inspecting

/** Backing is a display list of the rail only. Only the highlighted window gets a shader pass. */
internal fun lensFitsBudget(railWidth: Int, height: Int, windowWidth: Int): Boolean =
    railWidth in 1..4096 && height in 1..512 && windowWidth in 1..railWidth &&
        railWidth * height <= 1024 * 1024 && windowWidth * height <= 512 * 256

/** Positions are logical (start-relative) until drawing, including in a scrolling RTL rail. */
internal fun lensLeft(
    railWidth: Float, windowWidth: Float, segmentWidth: Float, position: Float, rtl: Boolean,
): Float {
    val limit = (railWidth - windowWidth).coerceAtLeast(0f)
    val fromStart = (position + (segmentWidth - windowWidth) * .5f).coerceIn(0f, limit)
    return if (rtl) limit - fromStart else fromStart
}

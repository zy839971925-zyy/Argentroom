// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

/** Admission for optional disk reuse only. It never downscales, vetoes an export, or blocks
 * an in-memory handoff. The free-space allowance includes a second full export stage. */
internal object RenderStorageBudget {
    const val MAX_BYTES = 768L shl 20
    const val RESERVE_BYTES = 256L shl 20
    private const val RGB_BYTES = 12L

    fun rgbBytes(width: Int, height: Int): Long? {
        if (width <= 0 || height <= 0) return null
        val pixels = width.toLong() * height
        return if (pixels <= MAX_BYTES / RGB_BYTES) pixels * RGB_BYTES else null
    }

    fun fits(bytes: Long, freeBytes: Long): Boolean =
        bytes in 1L..MAX_BYTES && freeBytes >= RESERVE_BYTES && bytes <= (freeBytes - RESERVE_BYTES) / 2L

    fun sceneBytes(width: Int, height: Int): Long? {
        if (width <= 0 || height <= 0) return null
        val pixels = width.toLong() * height
        return if (pixels <= MAX_BYTES / 4L) pixels * 4L else null
    }
}

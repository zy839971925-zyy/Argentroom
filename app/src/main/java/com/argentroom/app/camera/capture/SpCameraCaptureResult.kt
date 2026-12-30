// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/**
 * Collects CameraX's on-disk callbacks on one serial lane. A result is emitted once.
 * Separates develop eligibility from original retention: if JPEG fails or times out while a
 * valid DNG was written, emit [Input.RETAIN_RAW_ONLY] so the DNG is kept privately instead of
 * being deleted or auto-published uncropped.
 */
internal class SpCameraCaptureResult(private val expectsDng: Boolean, private val useDng: Boolean, private val requireRaw: Boolean = false) {
    enum class SavedImage { JPEG, DNG }
    enum class Input { JPEG, RAW, RETAIN_RAW_ONLY, RETAIN_JPEG_ONLY, FAILED }

    private var jpegSaved = false
    private var dngSaved = false
    val awaitingDng: Boolean get() = expectsDng && !dngSaved
    private var errorCount = 0
    var input: Input? = null
        private set

    fun saved(image: SavedImage): Input? {
        if (input != null) return null
        when (image) {
            SavedImage.JPEG -> jpegSaved = true
            SavedImage.DNG -> dngSaved = true
        }
        val complete = when {
            !expectsDng || (jpegSaved && !useDng) -> jpegSaved
            jpegSaved && dngSaved -> true
            (jpegSaved || dngSaved) && errorCount > 0 -> true
            else -> false
        }
        return if (complete) settle() else null
    }

    fun error(): Input? {
        if (input != null) return null
        errorCount += 1
        // Processing the two formats can finish in either order, even if one save fails.
        // Settle immediately once one format succeeded (JPEG -> develop, DNG -> retain-only)
        // or both expected saves failed.
        return if (!expectsDng || jpegSaved || dngSaved || errorCount >= 2) settle() else null
    }

    fun timeout(): Input? = if (input == null) settle() else null

    private fun settle(): Input = when {
        jpegSaved && useDng && dngSaved && errorCount == 0 -> Input.RAW
        requireRaw && dngSaved -> Input.RETAIN_RAW_ONLY
        requireRaw && jpegSaved -> Input.RETAIN_JPEG_ONLY
        jpegSaved -> Input.JPEG
        dngSaved -> Input.RETAIN_RAW_ONLY
        else -> Input.FAILED
    }.also { input = it }
}

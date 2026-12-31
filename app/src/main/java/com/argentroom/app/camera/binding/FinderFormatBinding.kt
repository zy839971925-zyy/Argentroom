// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/** AndroidX guarantees that a valid report includes ordinary JPEG. A thrown query, empty
 * result or malformed list without JPEG is not proof that the sensor lacks RAW. */
internal fun reportedRawJpeg(formats: Set<Int>?, jpeg: Int, dual: Int): Boolean? = when {
    formats == null -> null
    dual in formats -> true
    jpeg in formats -> false
    else -> null
}

/** The only exception concerns a missing capability report. An explicit negative, a
 * front-camera JPEG policy or a pinned child's DNG calibration boundary is respected. */
internal fun attemptFinderRaw(front: Boolean, pinned: Boolean, reported: Boolean?): Boolean =
    !front && !pinned && reported != false

internal class FinderFormatBinding<T : Any, C : Any>(
    val capture: T?, val camera: Result<C>, val rawRefused: Boolean,
)

/** Negotiate formats when opening the finder, never after a user's shutter. At most one
 * RAW and one JPEG setup are attempted. RAW refusal does not consent to a JPEG exposure.
 * Neither this controller nor its callbacks can call takePicture. */
internal fun <T : Any, C : Any> bindFinderFormat(
    tryRaw: Boolean,
    build: (Boolean) -> T,
    bind: (T) -> Result<C>,
    unbindRejected: (T) -> Unit,
    reportRawRefusal: (Throwable) -> Unit,
): FinderFormatBinding<T, C> {
    fun configure(raw: Boolean): FinderFormatBinding<T, C> {
        val capture = try { build(raw) } catch (e: Exception) {
            return FinderFormatBinding(null, Result.failure(e), rawRefused = raw)
        }
        val camera = bind(capture)
        return FinderFormatBinding(capture, camera, rawRefused = raw && camera.isFailure)
    }
    val first = configure(tryRaw)
    if (!first.rawRefused) return first
    reportRawRefusal(checkNotNull(first.camera.exceptionOrNull()))
    first.capture?.let(unbindRejected)
    val jpeg = configure(false)
    return FinderFormatBinding(jpeg.capture, jpeg.camera, rawRefused = true)
}

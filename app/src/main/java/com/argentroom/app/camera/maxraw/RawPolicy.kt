// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

internal data class RawSize(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height
    val valid: Boolean get() = width in 1..32768 && height in 1..32768
    val reserveBytes: Long get() = pixels * 6 + 32L * 1024 * 1024
    val diskBytes: Long get() = pixels * 2 + 64L * 1024 * 1024
}

internal fun rawChoices(defaults: Collection<RawSize>, maximum: Collection<RawSize>): List<RawSize> {
    val floor = defaults.filter { it.valid }.maxOfOrNull { it.pixels } ?: 0L
    return maximum.distinct().filter { it.valid && it.pixels > floor }
        .sortedWith(compareByDescending<RawSize> { it.pixels }.thenByDescending { it.width })
}

// Single use. All state mutations on one Handler. No restore before both owners release.
internal class RawBarrier {
    var opening = false
        private set
    var device = false
        private set
    var writing = false
        private set
    var stopping = false
        private set
    var delivered = false
        private set
    fun beginOpen() { check(!opening && !device && !stopping); opening = true }
    fun rejected() { opening = false; stopping = true }
    fun connected() { opening = false; device = true }
    fun closed() { opening = false; device = false; stopping = true }
    fun stop() { stopping = true }
    fun write(finalFrame:Boolean=true) { check(device && !stopping && !writing); writing = true; if(finalFrame)stopping = true }
    fun written() { check(writing); writing = false }
    fun takeCompletion(): Boolean {
        if (!stopping || delivered || opening || device || writing) return false
        delivered = true
        return true
    }
}

internal fun rawMatches(imageNs: Long, resultNs: Long?, maximum: Boolean, sameOptics: Boolean) =
    imageNs > 0 && imageNs == resultNs && maximum && sameOptics

internal fun rawFramingAllowed(zoom: Float, focal: Float, orientation: Int) =
    zoom == 1f && focal.isFinite() && focal > 0f && orientation in setOf(1, 3, 6, 8)

/** A grouped maximum sensor is never written as a regular Bayer DNG unless
 * the actual still result explicitly says a regular Bayer pattern was used.
 * Missing metadata is not proof; ordinary ungrouped mode stays compatible. */
internal fun regularMaximumBayer(groupedSensor: Boolean, mixedRequest: Boolean, binningUsed: Boolean?): Boolean =
    if (groupedSensor) mixedRequest && binningUsed == false else binningUsed != true

/** Extra max-mode non-RAW output triggers the HAL's documented remosaic
 * path. It is drained, not used as a replacement photo. Conservatively
 * budget its queue separately from both RAW and normal 3A meter buffers. */
internal data class MaxRawAuxiliary(val format: Int, val size: RawSize) {
    val reserveBytes: Long get() = size.pixels * 6L + 32L*1024*1024
}
internal fun chooseMaxRawAuxiliary(choices: Collection<MaxRawAuxiliary>): MaxRawAuxiliary? =
    choices.filter { it.size.valid }.distinct().minWithOrNull(compareBy<MaxRawAuxiliary> { it.reserveBytes }.thenBy { it.format })

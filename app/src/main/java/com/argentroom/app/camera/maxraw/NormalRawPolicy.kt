// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

import kotlin.math.abs

/** The default preserves all existing MAX callers. Only Normal uses the ordinary map. */
internal sealed interface NativeRawMode {
    data object Maximum : NativeRawMode
    class Normal internal constructor(
        val lens: NormalRawLens,
        val displayDegrees: Int,
        val exif: Int,
        val confirmedZoom: Float,
        val digitalCrop: Float,
        /** Null for a trial relying on the new session and its still result. */
        val previewTimestamp: Long?,
    ) : NativeRawMode
}

internal data class NormalRawLens(
    val cameraId: String, val physicalId: String?, val focalMm: Float,
    val size: RawSize, val pre: RawSize, val orientation: Int,
    val sensorWidthMm: Float, val sensorHeightMm: Float,
) {
    // Tangents of both half-angles, multiplied by two. A ranking hint only.
    val field get() = RawField(sensorWidthMm / focalMm, sensorHeightMm / focalMm)
}

internal data class RawField(val width: Float, val height: Float) {
    val valid get() = width.isFinite() && height.isFinite() && width > 0 && height > 0
    fun at(zoom: Float) = RawField(width / zoom, height / zoom)
}

/** Recommend before previewing. A narrower lens cannot supply a wider frame.
 * Rebind, observe the selected lens and freeze its actual crop before capture.
 * No equivalent-mm rounding and no inference of intermediate zoom-lens stops. */
internal fun nearestNormalLens(target: RawField, lenses: List<NormalRawLens>): NormalRawLens? {
    if (!target.valid) return null
    return lenses.filter {
        it.size.valid && it.field.valid && it.field.width >= target.width && it.field.height >= target.height
    }.minWithOrNull(compareBy<NormalRawLens> {
        maxOf(it.field.width / target.width, it.field.height / target.height)
    }.thenByDescending { it.size.pixels })
}

internal fun ordinaryRawSize(advertised: List<RawSize>, pre: RawSize, pixel: RawSize?): RawSize? {
    if (!pre.valid || pixel?.let { !it.valid || it.width < pre.width || it.height < pre.height } == true) return null
    return advertised.filter { it == pre || it == pixel }.maxByOrNull { it.pixels }
}

internal data class RawWindow(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun relativeTo(originX:Int,originY:Int)=copy(x=x-originX,y=y-originY)
    fun centeredFactor(full: RawSize): Float? {
        if (!full.valid || width !in 1..full.width || height !in 1..full.height ||
            x !in 0..full.width-width || y !in 0..full.height-height ||
            abs(2*x+width-full.width) > 2 || abs(2*y+height-full.height) > 2) return null
        val ratio = full.width.toFloat() / width
        if (abs(full.height / ratio - height) > 2f) return null
        return ratio.takeIf { it in 1f..100f }
    }
}

internal fun freezeNormal(
    lens: NormalRawLens, displayDegrees: Int, requested: Float, confirmed: Float,
    observed: Float, physicalFactor: Float, focal: Float, timestamp: Long,
): NativeRawMode.Normal? {
    if (!requested.isFinite() || !confirmed.isFinite() || !observed.isFinite() ||
        requested <= 0f || confirmed <= 0f || observed <= 0f ||
        abs(requested - confirmed) > .0001f || abs(observed - confirmed) > .0001f ||
        physicalFactor !in 1f..100f || timestamp <= 0 || !lens.size.valid ||
        !focal.isFinite() || focal <= 0 || !lens.focalMm.isFinite() || lens.focalMm <= 0 ||
        abs(focal - lens.focalMm) >= .05f ||
        displayDegrees !in setOf(0,90,180,270) || lens.orientation !in setOf(0,90,180,270)) return null
    val exif = intArrayOf(1,6,3,8)[((lens.orientation-displayDegrees+360)%360)/90]
    return NativeRawMode.Normal(lens, displayDegrees, exif, confirmed, physicalFactor, timestamp)
}

/** Successful source facts. Separate from decoded crop and export dimensions. */
internal data class NativeRawReceipt(
    val raw: RawSize, val cameraId: String, val physicalId: String?,
    val timestampNs: Long, val focalMm: Float, val reportedPixelMode: Int?,
    val maximum: Boolean, val orientation: Int,
    val sensorExposure: NativeExposureIntent? = null,
)

internal class NormalRawRejected(val reason: String) : Exception(reason)

internal fun normalFrameFailure(
    mode: NativeRawMode.Normal, physicalId: String?, focal: Float?, resultNs: Long?,
    imageNs: Long, actual: RawSize, fullCrop: Boolean, zoom: Float?,
    defaultMode: Boolean, groupedBayer: Boolean, croppedRaw: Boolean,
): String? = when {
    mode.lens.physicalId != physicalId -> "physical_id"
    actual != mode.lens.size -> "raw_dimensions"
    imageNs <= 0 || resultNs != imageNs -> "raw_timestamp"
    focal == null || !focal.isFinite() || abs(focal-mode.lens.focalMm) >= .05f -> "raw_focal"
    !fullCrop || croppedRaw || (zoom != null && zoom != 1f) -> "raw_cropped"
    !defaultMode -> "raw_pixel_mode"
    groupedBayer -> "grouped_raw_result"
    else -> null
}

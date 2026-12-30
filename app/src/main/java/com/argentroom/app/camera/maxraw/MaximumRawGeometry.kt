// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

import com.argentroom.app.camera.nativeRaw16Extent
import kotlin.math.abs

/** A maximum-mode map alone is not a full active-array DNG. AOSP DngCreator
 * identifies the sensor mode from the buffer dimensions, not the requested
 * pixel-mode metadata: only the pixel array or pre-correction array is valid.
 * Keep these coordinate spaces separate, including optical-black offsets. */
internal data class MaximumRawGeometry(
    val ordinaryPixel: RawSize,
    val ordinaryPre: RawWindow,
    val maximumPixel: RawSize,
    val maximumPre: RawWindow,
    val maximumActive: RawWindow,
) {
    val preSize get() = RawSize(maximumPre.width,maximumPre.height)
    val activeSize get() = RawSize(maximumActive.width,maximumActive.height)
    val valid get() = contains(ordinaryPixel,ordinaryPre) &&
        contains(maximumPixel,maximumPre) && contains(maximumPixel,maximumActive) &&
        preSize.width > 16 && preSize.height > 16 &&
        preSize.pixels > RawSize(ordinaryPre.width,ordinaryPre.height).pixels

    fun admits(size: RawSize): Boolean {
        if (!valid || !size.valid || size.width % 2 != 0 || size.height % 2 != 0) return false
        // An overlapping full extent is ambiguous to DngCreator regardless
        // of the reported SENSOR_PIXEL_MODE. Never relabel ordinary RAW.
        if (size == ordinaryPixel || size == RawSize(ordinaryPre.width,ordinaryPre.height)) return false
        if (size != maximumPixel && size != preSize) return false
        // A pre-array-only buffer starts its Bayer grid at that array origin.
        // AOSP does not change CFAPattern for a shifted pre-only buffer.
        if (size == preSize && (maximumPre.x % 2 != 0 || maximumPre.y % 2 != 0)) return false
        // The existing durable single full-size source contract trims at most
        // ordinary optical/interpolation margins. Prefer a pre-only stream
        // on a padded sensor rather than promise an undecodable cropped print.
        return (preSize.width - 16).toDouble() / size.width >= .92 &&
            (preSize.height - 16).toDouble() / size.height >= .92
    }

    /** TIFF ActiveArea is [top,left,bottom,right] in BUFFER coordinates.
     * The pixel-array offset is zero only for a premargin-trimmed RAW buffer. */
    fun activeArea(size: RawSize): List<Long>? {
        if (!admits(size)) return null
        val x = if(size == preSize) 0 else maximumPre.x
        val y = if(size == preSize) 0 else maximumPre.y
        return listOf(y.toLong(),x.toLong(),y.toLong()+preSize.height,x.toLong()+preSize.width)
    }

    /** Conservative DngCreator default printable area excluding its documented
     * eight pixel interpolation border. Actual decoded/encoded dimensions win. */
    fun estimatedDevelopExtent(size: RawSize): RawSize? =
        if(admits(size))RawSize(preSize.width-16,preSize.height-16)else null

    fun cropDomain(distortionOff:Boolean) = if(distortionOff) preSize else activeSize

    private fun contains(pixel:RawSize,region:RawWindow):Boolean =
        pixel.valid && region.width in 1..pixel.width && region.height in 1..pixel.height &&
            region.x in 0..pixel.width-region.width && region.y in 0..pixel.height-region.height
}

/** Same-shot evidence for a FULL maximum-mode RAW16. No logical zoom request
 * or equal-sized cropped stream is proof of a full sensor readout. The
 * API34 CROPPED_RAW route needs its own calibrated DNG writer/geometry,
 * so a non-null raw crop is never accepted by this full-frame contract. */
internal fun maximumFullFrameFailure(
    geometry: MaximumRawGeometry, requested: RawSize, actual: RawSize,
    imageNs: Long, resultNs: Long?, maximumMode:Boolean,
    focal:Float?, expectedFocal:Float,
    zoom:Float?, zoomAdvertised:Boolean,
    scalerCrop:RawWindow?, distortionOff:Boolean,
    rawCropPresent:Boolean, physicalCrop:RawWindow?=null,
    physicalDomain:RawSize?=null,
):String? = when {
    !geometry.admits(requested) || actual!=requested -> "max_geometry"
    imageNs<=0 || resultNs!=imageNs -> "raw_timestamp"
    !maximumMode -> "raw_pixel_mode"
    focal==null || !focal.isFinite() || !expectedFocal.isFinite() || expectedFocal<=0f ||
        abs(focal-expectedFocal)>=.05f -> "raw_focal"
    zoomAdvertised && zoom==null -> "raw_zoom_missing"
    zoom!=null && (!zoom.isFinite() || zoom!=1f) -> "raw_zoom_changed"
    rawCropPresent -> "raw_cropped"
    !isFullSensorWindow(scalerCrop,geometry.cropDomain(distortionOff)) -> "raw_scaler_crop"
    physicalCrop!=null && !isFullSensorWindow(physicalCrop,physicalDomain) -> "raw_physical_crop"
    else -> null
}

internal fun isFullSensorWindow(window:RawWindow?, domain:RawSize?):Boolean =
    domain?.valid==true && window==RawWindow(0,0,domain.width,domain.height)

/** DngCreator takes RAW_SENSOR (16-bit Bayer), not packed RAW10/12 or a
 * JPEG companion. Validate the actual Image plane, including the last row. */
internal fun maximumRaw16Plane(
    size:RawSize, format:Int, rawSensorFormat:Int, crop:RawWindow?,
    planeCount:Int, rowStride:Int, pixelStride:Int, remainingBytes:Long,
):Boolean {
    if(!size.valid || format!=rawSensorFormat || !isFullSensorWindow(crop,size) ||
        planeCount!=1) return false
    return nativeRaw16Extent(size.width,size.height,rowStride,pixelStride,remainingBytes)
}

internal data class MaximumDngExpectation(
    val geometry:MaximumRawGeometry,
    val orientation:Int,
    val focalMm:Float,
)

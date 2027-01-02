// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/** Applies only to an ordinary RAW_SENSOR still from the calibrated source.
 * Camera2 defines RAW_BINNING_FACTOR_USED only for UHR + REMOSAIC; other
 * hardware delivers regular Bayer. Some HALs nevertheless report true.
 * Do not infer the mosaic from image resolution, device name or green pixels. */
internal fun contradictoryOrdinaryBinningFlag(
    reported:Boolean?, defaultPixelMode:Boolean, knownRawBayer:Boolean,
    hasUhr:Boolean, hasRemosaic:Boolean, factorWidth:Int?, factorHeight:Int?,
):Boolean = reported==true && defaultPixelMode && knownRawBayer &&
    !hasUhr && !hasRemosaic &&
    ((factorWidth==null && factorHeight==null) || (factorWidth==1 && factorHeight==1))

/** Some platform versions assert on missing/contradictory OEM calibration in
 * DngCreator's constructor. Catch that specific boundary, not arbitrary Errors
 * in the capture pipeline; never turn a rejected original into a success. */
internal fun calibratedDngCreator(c:android.hardware.camera2.CameraCharacteristics,
    r:android.hardware.camera2.CaptureResult):android.hardware.camera2.DngCreator =
    try { android.hardware.camera2.DngCreator(c,r) }
    catch (error:AssertionError) { throw java.io.IOException("dng_metadata",error) }

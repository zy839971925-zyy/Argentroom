// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.argentroom.app.R
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

internal enum class CameraPixelPrecision { FINDER, RECEIPT, NATIVE_SENSOR, SHORTCUT }

/** A cropped photo can contain useful samples even below the resolution of a
 * one-decimal MP readout. Never describe 30,000 available pixels as 0.0 MP. */
@Composable
internal fun cameraPixelQuantity(pixels: Long, precision: CameraPixelPrecision): String {
    val locale = LocalConfiguration.current.locales[0]
    val asPixels = pixels < 100_000L
    val fine = precision == CameraPixelPrecision.SHORTCUT && pixels < 1_000_000L
    // Zoom often changes the pixel count every frame. Keep one formatter per
    // locale/precision band in this composable; never retain it across screens.
    val formatter = remember(locale, asPixels, precision, fine) {
        if (asPixels) NumberFormat.getIntegerInstance(locale) else megapixelFormatter(precision, fine, locale)
    }
    val digits = remember(pixels, formatter) {
        if (asPixels) formatter.format(pixels) else formatter.format(BigDecimal.valueOf(pixels, 6))
    }
    return stringResource(if (asPixels) R.string.camera_pixel_count_unit else R.string.camera_megapixel_count_unit, digits)
}

private fun megapixelFormatter(precision: CameraPixelPrecision, fine: Boolean, locale: Locale): NumberFormat =
    NumberFormat.getNumberInstance(locale).apply {
        // A displayed upper bound must not be rounded below the real bound.
        // A native sensor count / shortcut is an approximate descriptive quantity.
        roundingMode = when (precision) {
            CameraPixelPrecision.FINDER, CameraPixelPrecision.RECEIPT -> RoundingMode.CEILING
            CameraPixelPrecision.NATIVE_SENSOR, CameraPixelPrecision.SHORTCUT -> RoundingMode.HALF_EVEN
        }
        minimumFractionDigits = if (precision == CameraPixelPrecision.FINDER || precision == CameraPixelPrecision.NATIVE_SENSOR) 1 else 0
        maximumFractionDigits = if (fine) 3 else 1
    }

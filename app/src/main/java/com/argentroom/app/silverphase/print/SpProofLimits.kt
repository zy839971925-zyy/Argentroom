// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.silverphase

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Counts are over opaque pixels. A pixel can touch both ends of the 8-bit range. */
internal data class ProofCodes(val pixels: Int, val high: Int, val low: Int)

private data class Limits(val codes: ProofCodes, val overlay: ImageBitmap)

/**
 * Replace a private copy with a display-only hatch mask. Never modify the
 * contact image, touch the source or schedule another film simulation.
 */
internal fun writeProofHatch(copy: IntArray, width: Int): ProofCodes {
    require(width > 0 && copy.size % width == 0)
    val amber = SpStyle.accent
    val ice = SpStyle.lensRimCool
    val highs = intArrayOf(amber.copy(.96f).toArgb(), amber.copy(.25f).toArgb())
    val lows = intArrayOf(ice.copy(.96f).toArgb(), ice.copy(.25f).toArgb())
    var pixels = 0
    var high = 0
    var low = 0
    for (i in copy.indices) {
        val c = copy[i]
        copy[i] = 0
        if (c ushr 24 != 255) continue
        pixels++
        val r = (c ushr 16) and 255
        val g = (c ushr 8) and 255
        val b = c and 255
        val top = r == 255 || g == 255 || b == 255
        val bottom = r == 0 || g == 0 || b == 0
        if (!top && !bottom) continue
        if (top) high++
        if (bottom) low++
        val x = i % width
        val y = i / width
        copy[i] = when {
            top && bottom -> if ((x + y) and 2 == 0) highs[0] else lows[0]
            top -> highs[if ((x + y) and 7 < 3) 0 else 1]
            else -> lows[if ((x - y) and 7 < 3) 0 else 1]
        }
    }
    return ProofCodes(pixels, high, low)
}

private fun inspect(image: ImageBitmap): Limits? {
    val w = image.width
    val h = image.height
    // Proofs are nominally 240 px; tolerate a frame, never a full-resolution image.
    if (w !in 1..512 || h !in 1..512) return null
    val pixels = IntArray(w * h)
    image.readPixels(pixels)
    val codes = writeProofHatch(pixels, w)
    if (codes.pixels == 0) return null
    val mask = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    return Limits(codes, mask.asImageBitmap())
}

/** Place immediately above a proof, inside its clip and below the divider. */
@Composable
internal fun ProofHatch(mask: ImageBitmap?) {
    if (mask != null) Image(mask, null, Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
}

@Composable
internal fun SpProofLimits(
    first: ImageBitmap?,
    second: ImageBitmap? = null,
    draw: @Composable (ImageBitmap?, ImageBitmap?) -> Unit,
) {
    var show by remember { mutableStateOf(false) }
    // Reset synchronously: a previous 4 EV overlay must never sit over a 1 EV image.
    var readings by remember(first, second, show) { mutableStateOf<List<Limits>?>(null) }
    if (show && first != null) {
        LaunchedEffect(first, second) {
            readings = withContext(Dispatchers.Default) {
                val inputs = listOfNotNull(first, second)
                try {
                    val pair = inputs.mapNotNull { inspect(it) }
                    if (pair.size == inputs.size) pair else emptyList()
                } catch (_: RuntimeException) {
                    emptyList() // hardware/recycled bitmap: never guess the values
                } catch (_: OutOfMemoryError) {
                    emptyList() // these masks must remain optional
                }
            }
        }
    }
    val visible = readings
    draw(visible?.getOrNull(0)?.overlay, visible?.getOrNull(1)?.overlay)
    if (first == null) return
    SpFlag(stringResource(R.string.lab_limit_inspect), show) { show = it }
    if (!show) return
    if (visible == null || visible.isEmpty()) {
        SpHelp(stringResource(if (visible == null) R.string.lab_limit_reading else R.string.lab_limit_unavailable))
        return
    }
    val locale = LocalConfiguration.current.locales[0]
    val fmt = remember(locale) { NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 1 } }
    Row(Modifier.fillMaxWidth().testTag("proof.limits"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (reading in visible) {
            val n = reading.codes
            fun fraction(k: Int) = if (k > 0 && k * 1000 < n.pixels) "<" + fmt.format(.001)
                                  else fmt.format(k / n.pixels.toDouble())
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.lab_limit_high, fraction(n.high)), style = SpDesign.label, color = SpStyle.accent)
                Text(stringResource(R.string.lab_limit_low, fraction(n.low)), style = SpDesign.label, color = SpStyle.primary)
            }
        }
    }
    SpHelp(stringResource(R.string.lab_limit_note))
}

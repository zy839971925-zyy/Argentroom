/*
 * Argentroom for Android — preview histogram. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Histogram overlay, sampling, clip detection and drawing. Split out of Viewer.kt (#273).
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.render.*
import com.argentroom.app.ui.*
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CoroutineDispatcher
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A compact, translucent histogram overlaid on the TOP EDGE of the live preview
 * (Lightroom-mobile style). Sampling and binning run off-main. Only sampling holds a read lease.
 * Replacing the bitmap resets the remembered bins synchronously, and retirement defers recycle
 * until any already-running reader releases its lease.
 */
@Composable
fun PreviewHistogramOverlay(bitmap: Bitmap, modifier: Modifier = Modifier) {
    // Keying state by identity prevents the previous frame's bins from being displayed while the
    // new frame is sampled. LaunchedEffect cancellation also rejects any late old-frame result.
    var hist by remember(bitmap) { mutableStateOf<Histogram?>(null) }
    val dispatchers = rememberAppDispatchers()
    LaunchedEffect(bitmap) {
        hist = try {
            computeHistogram(bitmap, dispatchers.default)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Diag.w("preview histogram unavailable: ${failure.message}")
            null
        }
    }
    val h = hist ?: return
    val clipHigh = remember(h) { h.highlightsClipped() }
    val clipLow = remember(h) { h.shadowsClipped() }
    val histogramDesc = when {
        clipHigh && clipLow -> stringResource(R.string.tool_viewer_histogram_desc_clipped_both)
        clipHigh -> stringResource(R.string.tool_viewer_histogram_desc_clipped_high)
        clipLow -> stringResource(R.string.tool_viewer_histogram_desc_clipped_low)
        else -> stringResource(R.string.tool_viewer_histogram_desc)
    }
    Box(
        modifier = modifier
            .fillMaxWidth(0.6f)
            .height(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(SpektraBrand.scrim.copy(alpha = 0.42f))
            .semantics { contentDescription = histogramDesc },
    ) {
        Canvas(Modifier.fillMaxSize().padding(4.dp)) { drawHistogram(h, clipLow, clipHigh) }
    }
}

/** Per-channel 256-bin counts plus the per-channel maximum used for scaling. */
class Histogram(
    val r: IntArray,
    val g: IntArray,
    val b: IntArray,
    val luma: IntArray,
    val peak: Int,
)

/**
 * How much of the frame has to sit pinned at an end of the scale before it is called clipped.
 *
 * A photograph of a street lamp at night has a handful of genuinely blown pixels and is not a
 * clipped photograph; a marker that lit for those would light on almost every frame and mean
 * nothing. A thousandth of the frame is the point where it is worth knowing about.
 */
private const val CLIP_FRACTION = 0.001f

/** Is any channel pinned at the top of the scale across more than [CLIP_FRACTION] of the frame? */
internal fun Histogram.highlightsClipped(): Boolean = clipped(255)

/** ...and at the bottom. */
internal fun Histogram.shadowsClipped(): Boolean = clipped(0)

private fun Histogram.clipped(bin: Int): Boolean {
    // luma is a full-frame channel, so its bin total is the sampled pixel count.
    var total = 0L
    for (v in luma) total += v
    if (total <= 0L) return false
    val worst = maxOf(r[bin], g[bin], b[bin])
    return worst.toFloat() / total.toFloat() > CLIP_FRACTION
}

/** Capture once while leased, bin later without touching the bitmap. */
internal class HistogramSamples private constructor(size: Int) {
    internal val pixels = IntArray(size)

    internal constructor(pixels: IntArray) : this(pixels.size) {
        pixels.copyInto(this.pixels)
    }

    companion object {
        private const val BUDGET = 200_000

        /**
         * One sample per 2D cell. A fixed seed jitters positions inside cells to avoid
         * locking onto fine grids. The same preview always produces the same bins.
         * Applying the pixel-count ratio to both axes squared the decimation, leaving
         * just 1,700 samples on a 24 MP image.
         */
        internal fun capture(
            width: Int,
            height: Int,
            readRow: (Int, IntArray) -> Unit,
        ): HistogramSamples {
            val row = IntArray(width)
            val total = width.toLong() * height
            if (total <= BUDGET) {
                val result = HistogramSamples(total.toInt())
                for (y in 0 until height) {
                    readRow(y, row)
                    row.copyInto(result.pixels, y * width)
                }
                return result
            }
            // Start with nearly square cells. On small previews, prefer reading
            // some extra rows so horizontal patterns are also well represented.
            val targetRows = max(
                sqrt(BUDGET.toDouble() * height / width).roundToInt(),
                6 * BUDGET / width,
            ).coerceIn(1, minOf(height, BUDGET))
            val columns = minOf(width, (BUDGET + targetRows - 1) / targetRows)
            val rows = minOf(height, BUDGET / columns)
            val edges = IntArray(columns + 1) { (it.toLong() * width / columns).toInt() }
            val result = HistogramSamples(rows * columns)
            val jitter = HistogramJitter()
            var start = 0
            var index = 0
            for (j in 1..rows) {
                val end = (j.toLong() * height / rows).toInt()
                readRow(jitter.between(start, end), row)
                for (i in 0 until columns) {
                    result.pixels[index++] = row[jitter.between(edges[i], edges[i + 1])]
                }
                start = end
            }
            return result
        }
    }
}

/** Local xorshift state, independent of the engine’s grain seeds and worker order. */
private class HistogramJitter {
    private var state = 0x53c41e37

    fun between(start: Int, end: Int): Int {
        if (end - start == 1) return start
        var x = state
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        state = x
        return start + (((x ushr 1).toLong() * (end - start)) ushr 31).toInt()
    }
}

/**
 * Sample a bitmap on a stratified grid into 256-bin RGB + luma histograms. The entire
 * Bitmap access runs on the injected default dispatcher and is protected from deterministic recycle by a read
 * lease. A frame retired before the worker acquires it produces no histogram.
 */
suspend fun computeHistogram(bmp: Bitmap, default: CoroutineDispatcher): Histogram? = withContext(default) {
    val lease = previewBitmapReadLeases.acquire(bmp) ?: return@withContext null
    val samples = lease.use {
        withEncodedBitmapRows(it.value) { encoded ->
            HistogramSamples.capture(bmp.width, bmp.height) { y, into ->
                ensureActive()
                encoded.read(y, into)
            }
        }
    }
    ensureActive()
    computeHistogram(samples)
}

/** Bin a Bitmap-independent sample captured by [HistogramSamples.capture]. */
internal fun computeHistogram(samples: HistogramSamples): Histogram {
    val r = IntArray(256); val g = IntArray(256); val b = IntArray(256); val l = IntArray(256)
    for (c in samples.pixels) {
        val rr = (c shr 16) and 0xFF
        val gg = (c shr 8) and 0xFF
        val bb = c and 0xFF
        r[rr]++; g[gg]++; b[bb]++
        val y = ((rr * 54 + gg * 183 + bb * 19) shr 8).coerceIn(0, 255)
        l[y]++
    }
    var peak = 1
    for (i in 0 until 256) {
        peak = max(peak, max(max(r[i], g[i]), max(b[i], l[i])))
    }
    return Histogram(r, g, b, l, peak)
}

/**
 * [clipLow] / [clipHigh] light the corner wedges. They are computed from the SAME bins this
 * draws, so the marker is exactly as current as the histogram under it — during a drag both
 * describe the draft render, and both sharpen together on the settle pass. It cannot disagree
 * with the shape it sits on, which is the only consistency that matters here.
 */
private fun DrawScope.drawHistogram(hist: Histogram, clipLow: Boolean, clipHigh: Boolean) {
    val w = size.width
    val h = size.height
    val binW = w / 256f
    // log scale compresses the spikes so the shape is readable.
    val logPeak = kotlin.math.ln(1f + hist.peak.toFloat())
    fun y(v: Int): Float = h - (kotlin.math.ln(1f + v.toFloat()) / logPeak) * h

    fun drawChannel(data: IntArray, color: Color) {
        for (i in 0 until 256) {
            val x = i * binW
            val top = y(data[i])
            drawLine(color, Offset(x, h), Offset(x, top), strokeWidth = binW.coerceAtLeast(1f))
        }
    }
    // luma backdrop, then additive-ish RGB on top
    drawChannel(hist.luma, SpektraBrand.histLuma)
    drawChannel(hist.r, SpektraBrand.histRed)
    drawChannel(hist.g, SpektraBrand.histGreen)
    drawChannel(hist.b, SpektraBrand.histBlue)

    // Corner wedges, in the padding OUTSIDE the plot, so they cannot be mistaken for data.
    // Blown highlights are the ones that cost you a print, so that corner is the loud one.
    val wedge = h * 0.30f
    if (clipLow) {
        drawPath(
            Path().apply {
                moveTo(0f, 0f); lineTo(wedge, 0f); lineTo(0f, wedge); close()
            },
            SpektraBrand.clipShadows,
        )
    }
    if (clipHigh) {
        drawPath(
            Path().apply {
                moveTo(w, 0f); lineTo(w - wedge, 0f); lineTo(w, wedge); close()
            },
            SpektraBrand.clipHighlights,
        )
    }
}

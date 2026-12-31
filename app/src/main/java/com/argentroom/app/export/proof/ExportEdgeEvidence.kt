// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.export

import android.graphics.Bitmap
import com.argentroom.app.diagnostics.DiagLog
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.LinearImage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Export-only, local diagnostics. The upper eight rows and the next eight rows
 * are counted, not copied to the report. At most one scratch row, no image or
 * source identity, no thresholds used to reject or change a valid export.
 *
 * Float counts are in the supplied engine space / CCTF domain. Android's
 * Bitmap.getPixels returns unpremultiplied sRGB ints; those counts cannot
 * be directly differenced against all wide-gamut/linear float records.
 * Bright borders, skies and grain can legitimately produce white pixels.
 */
internal object ExportEdgeEvidence {
    // A local process counter only, not a source ID or a device fingerprint.
    // It also identifies restored payloads (native renderId=0) independently.
    private val sequence = AtomicLong(0)
    fun newTraceId(): Long = sequence.incrementAndGet()
    private const val ROWS = 8
    private const val MAX_WIDTH = 32_768
    private const val WHITE_FLOAT = 249.5f / 255f
    enum class Stage { DECODED, RENDERED, GRADED, PACKED, PHOTO, FINAL_BITMAP }

    data class Rail(val pixels: Int, val nearWhite: Int, val nonFinite: Int,
                    val nonOpaque: Int, val maxWhiteRun: Int) {
        fun compact() = "n${pixels}/w${nearWhite}/f${nonFinite}/a${nonOpaque}/run${maxWhiteRun}"
    }
    data class Evidence(val width: Int, val height: Int, val top: Rail, val next: Rail)

    private class Counts {
        private var n = 0
        private var white = 0
        private var finiteErrors = 0
        private var alphaErrors = 0
        private var run = 0
        private var maxRun = 0
        fun pixel(nearWhite: Boolean, nonFinite: Boolean = false, nonOpaque: Boolean = false) {
            n++
            if (nonFinite) finiteErrors++
            if (nonOpaque) alphaErrors++
            if (nearWhite) {
                white++
                run++
                maxRun = maxOf(maxRun, run)
            } else run = 0
        }
        fun endRow() { run = 0 }
        fun result() = Rail(n, white, finiteErrors, alphaErrors, maxRun)
    }

    fun scanFloat(data: ByteBuffer, width: Int, height: Int): Evidence? {
        if (width !in 1..MAX_WIDTH || height <= 0 ||
            width.toLong() * height > data.remaining() / 12L) return null
        val source = data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        val row = FloatArray(width * 3)
        val top = Counts()
        val next = Counts()
        for (y in 0 until minOf(height, ROWS * 2)) {
            source.get(row)
            val counts = if (y < ROWS) top else next
            for (x in 0 until width) {
                val r = row[3*x]; val g = row[3*x+1]; val b = row[3*x+2]
                val finite = r.isFinite() && g.isFinite() && b.isFinite()
                counts.pixel(finite && r >= WHITE_FLOAT && g >= WHITE_FLOAT && b >= WHITE_FLOAT, !finite)
            }
            counts.endRow()
        }
        return Evidence(width, height, top.result(), next.result())
    }

    fun scanBitmap(bitmap: Bitmap): Evidence? {
        if (bitmap.isRecycled) return null
        return scanBitmap(bitmap, 0, 0, bitmap.width, bitmap.height)
    }

    /** The same sRGB/opacity counters, at the top of an explicitly known region. */
    fun scanBitmap(bitmap: Bitmap, left: Int, upper: Int, width: Int, height: Int): Evidence? {
        if (bitmap.isRecycled || width !in 1..MAX_WIDTH || height <= 0 ||
            left < 0 || upper < 0 || width > bitmap.width - left ||
            height > bitmap.height - upper) return null
        val row = IntArray(width)
        val top = Counts()
        val next = Counts()
        for (y in 0 until minOf(height, ROWS * 2)) {
            bitmap.getPixels(row, 0, width, left, upper + y, width, 1)
            val counts = if (y < ROWS) top else next
            for (pixel in row) {
                val opaque = (pixel ushr 24) == 255
                counts.pixel(opaque && ((pixel ushr 16) and 255) >= 250 &&
                    ((pixel ushr 8) and 255) >= 250 && (pixel and 255) >= 250, nonOpaque = !opaque)
            }
            counts.endRow()
        }
        return Evidence(width, height, top.result(), next.result())
    }

    private fun report(traceId: Long, renderId: Long, stage: Stage, domain: String, observed: Evidence?) {
        // renderId=0 means restored/external bytes, not a fresh GPU/CPU result.
        DiagLog.log('I',  "export-edge trace=$traceId render=$renderId stage=$stage domain=$domain " +
            (observed?.let {
                "size=${it.width}x${it.height} top=${it.top.compact()} next=${it.next.compact()}"
            } ?: "unavailable"))
    }

    fun logDecoded(traceId: Long, renderId: Long, image: LinearImage) {
        // Same decoder input retained by the completed native render. Neither
        // this observer nor the subsequent grade owns or mutates its bytes.
        runCatching {
            val evidence = runCatching {
                image.acquireDataLease().use { scanFloat(it.data,image.width,image.height) }
            }.getOrNull()
            report(traceId,renderId,Stage.DECODED,"scene-linear",evidence)
        }
    }

    fun logFloat(
        traceId: Long, renderId: Long, stage: Stage, data: ByteBuffer, width: Int, height: Int, space: ColorSpace,
        cctf: Boolean,
    ) {
        // Diagnostics must not prevent publication or change buffer position/order.
        runCatching {
            val evidence = runCatching { scanFloat(data,width,height) }.getOrNull()
            report(traceId,renderId,stage,"float/${space.name}/cctf$cctf",evidence)
        }
    }

    fun logBitmap(traceId: Long, renderId: Long, stage: Stage, bitmap: Bitmap) {
        runCatching {
            val evidence = runCatching { scanBitmap(bitmap) }.getOrNull()
            report(traceId,renderId,stage,"argb8/srgb",evidence)
        }
    }
}

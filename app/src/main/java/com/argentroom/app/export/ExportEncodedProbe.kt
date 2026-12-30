// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import com.argentroom.app.diagnostics.DiagLog
import com.argentroom.app.look.BorderRect
import com.argentroom.app.render.JvmMemoryReservation
import com.argentroom.app.render.MemoryBudgetDeniedException
import com.argentroom.engine.MemoryBudgetStage
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Explicit one-shot opt-in to post-codec inspection of an already published SDR
 * JPEG or 8-bit PNG. Ordinary exports never open a second decoder. The original
 * encoder, staged bytes, verified gallery transaction, and cache identity do
 * not change. This is local evidence, not a whiteness rejection criterion.
 */
internal object ExportEncodedProbe {
    private val sequence = AtomicLong(0)
    private val pending = MutableStateFlow<Long?>(null)
    val pendingRequest: StateFlow<Long?> = pending.asStateFlow()

    fun arm() { pending.value = sequence.incrementAndGet() }
    fun disarm() { pending.value = null }

    private fun supports(format: ExportFormat) = format == ExportFormat.JPEG || format == ExportFormat.PNG

    /** Freeze at export start: a cancelled/re-armed request cannot be consumed by an older export. */
    fun requestFor(format: ExportFormat): Long? = pending.value.takeIf { supports(format) }

    private const val RAIL_ROWS = 16
    private const val MAX_EDGE = 32_768
    private const val MAX_PIXELS = 64_000_000L
    private const val MAX_ENCODED_BYTES = 64L * 1024 * 1024

    // This is conservative memory admission, not an assertion about private
    // OEM codec allocations. Bound both compressed input and uncompressed
    // dimensions; reserve for codec working buffers as well as the tiny strips.
    internal fun estimateBytes(w: Int, h: Int, length: Long): Long? {
        if (w !in 1..MAX_EDGE || h !in 1..MAX_EDGE ||
            length !in 1L..MAX_ENCODED_BYTES || w.toLong() * h > MAX_PIXELS) return null
        return length + w.toLong() * h * 8L + w.toLong() * (4L * RAIL_ROWS + 4L) + 4L * 1024 * 1024
    }

    internal data class Report(
        val status: String,
        val framed: Boolean,
        val beforePhoto: ExportEdgeEvidence.Evidence? = null,
        val afterCanvas: ExportEdgeEvidence.Evidence? = null,
        val afterPhoto: ExportEdgeEvidence.Evidence? = null,
    ) {
        private fun compactRail(e: ExportEdgeEvidence.Evidence?): String =
            e?.let { "w${it.width}/top${it.top.compact()}/next${it.next.compact()}" } ?: "unavailable"

        // No path, source name, individual pixel, coordinates, URI, EXIF, or
        // content digest. Labels distinguish the canvas from the photo interior.
        fun compact() = "status=$status framed=$framed domain=argb8/srgb " +
            "bitmap-photo=${compactRail(beforePhoto)} encoded-canvas=${compactRail(afterCanvas)} " +
            "encoded-photo=${compactRail(afterPhoto)}"
    }

    private fun validPhoto(rect: BorderRect, w: Int, h: Int): Boolean =
        rect.left >= 0 && rect.top >= 0 && rect.right <= w && rect.bottom <= h &&
            rect.right > rect.left && rect.bottom > rect.top

    /**
     * The private stage has already passed publication verification. Open read
     * only; never read the source photograph or the public MediaStore URI.
     * Decode at most two regions, each <= 16 full-width rows, at original scale.
     * If a device/codec cannot do region decode, report unavailable (no full
     * decode fallback). Keep the publication successful even if this fails.
     */
    internal fun inspect(
        bitmap: Bitmap,
        stage: File,
        length: Long,
        photo: BorderRect?,
        reserve: (Long) -> AutoCloseable = { JvmMemoryReservation.acquire(it, MemoryBudgetStage.DECODE) },
    ): Report {
        val framed = photo != null
        if (bitmap.isRecycled) return Report("bounds", framed)
        val w = bitmap.width
        val h = bitmap.height
        val bytes = estimateBytes(w, h, length) ?: return Report("bounds", framed)
        if ((photo != null && !validPhoto(photo, w, h)) || stage.length() != length) return Report("bounds", framed)
        // Catch diagnostic failures with fixed, non-identifying status codes.
        // Do not append any exception text that could contain a local path.
        return try {
            reserve(bytes).use {
                val before = photo?.let {
                    ExportEdgeEvidence.scanBitmap(bitmap, it.left, it.top, it.width, it.height)
                }
                ParcelFileDescriptor.open(stage, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    @Suppress("DEPRECATION")
                    val decoder = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(fd)
                    else BitmapRegionDecoder.newInstance(fd.fileDescriptor, false)
                    if (decoder == null) return Report("decoder", framed, before)
                    try {
                        if (decoder.width != w || decoder.height != h) return Report("dimensions", framed, before)
                        fun read(rect: BorderRect): ExportEdgeEvidence.Evidence? {
                            val rail = Rect(rect.left, rect.top, rect.right, rect.top + minOf(rect.height, RAIL_ROWS))
                            val decoded = decoder.decodeRegion(rail, BitmapFactory.Options().apply {
                                inScaled = false
                                inSampleSize = 1
                                inPreferredConfig = Bitmap.Config.ARGB_8888
                                if (Build.VERSION.SDK_INT >= 26) inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                            }) ?: return null
                            return try {
                                if (decoded.width != rail.width() || decoded.height != rail.height()) null
                                else ExportEdgeEvidence.scanBitmap(decoded)
                            } finally { decoded.recycle() }
                        }
                        val canvas = read(BorderRect(0, 0, w, h))
                        val inside = photo?.let { read(it) }
                        Report(if (canvas != null && (!framed || (before != null && inside != null))) "ok" else "decoder",
                            framed, before, canvas, inside)
                    } finally { decoder.recycle() }
                }
            }
        } catch (_: MemoryBudgetDeniedException) {
            Report("memory", framed)
        } catch (_: Throwable) {
            // Optional observer after successful publication, not an export path.
            Report("unavailable", framed)
        }
    }

    fun afterPublication(
        format: ExportFormat,
        bitmap: Bitmap,
        stage: File,
        length: Long,
        photo: BorderRect?,
        traceId: Long?,
        renderId: Long?,
        request: Long?,
        isCancelled: () -> Boolean,
    ) {
        if (request == null || !supports(format) || traceId == null || renderId == null || isCancelled() ||
            !pending.compareAndSet(request, null)) return
        // Only this completed, eligible export consumes the opt-in. The first
        // gate is a state read; no extra file/bitmap work on normal exports.
        runCatching {
            val start = System.nanoTime()
            val result = inspect(bitmap, stage, length, photo)
            val elapsed = (System.nanoTime() - start) / 1_000_000L
            DiagLog.log('I', "export-edge-probe trace=$traceId render=$renderId format=${format.name} " +
                "${result.compact()} ms=$elapsed")
        }
    }
}

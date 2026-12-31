/*
 * Argentroom for Android — Saturation / Vibrance (Oklab post-engine grade). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * A creative chroma grade applied to the engine's OUTPUT buffer (display-referred RGB), in place,
 * once, right after simulate — so it shows live in preview and on export identically. Forum pain #3
 * ("too punchy; I want less saturation") needs a plain Saturation/Vibrance control; the couplers'
 * 3×3 inter-layer matrix is the wrong UI for it. This is a Tier-2 post-op: no engine/spektra-core/cpp
 * is touched, so the 26-test parity suite is unaffected, and default (0,0) is a strict no-op.
 *
 * Method (per the design in docs/USER_DRIVEN_SOLUTIONS.md §3.2): decode the output CCTF → linear →
 * Oklab (Ottosson); scale chroma C while preserving lightness L and hue; back to linear → re-encode.
 *   • Saturation: uniform   C' = C·(1+sat)         (sat ∈ [-1,1]; -1 = grayscale, +1 = 2×).
 *   • Vibrance:   low-chroma-weighted  C' = C·(1+vib·exp(-C/C0)), C0≈0.12 (boosts muted colors, keeps
 *     already-saturated ones from clipping). The two compose: f = (1+sat)·(1+vib·exp(-C/C0)).
 *
 * Correctness across output spaces: Ottosson's linear-RGB→LMS matrix rows each sum to 1, so a neutral
 * (v,v,v) maps to a=b=0 in Oklab for ANY RGB primaries — grays stay neutral without per-space color
 * matrices. The chroma axis is perceptually exact only for the sRGB family (the default + dominant
 * output); for wide spaces it's a faithful, hue-preserving creative control (not colorimetrically
 * exact — which the design accepts). [cctfEncoded] mirrors io.outputCctfEncoding: when false the
 * engine emitted linear already, so the CCTF round-trip is skipped.
 */
package com.argentroom.app.look

import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.engine.ColorSpace
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

object ColorGrade {

    /** True when [saturation] or [vibrance] (each [-100,100]) would change the image. */
    fun isActive(saturation: Float, vibrance: Float): Boolean = saturation != 0f || vibrance != 0f

    /**
     * Apply gamut compression + Saturation/Vibrance in place to the engine output [data] (interleaved
     * float32 RGB, the SimResult buffer), encoded in [cs] per [cctfEncoded]. Both share one CCTF
     * round-trip: decode → (gamut compress) → (Oklab chroma scale) → encode. No-op (zero per-pixel
     * cost) when [gamutCompress] is 0 and [saturation]/[vibrance] are both 0.
     */
    fun applyInPlace(
        data: ByteBuffer,
        w: Int,
        h: Int,
        cs: ColorSpace,
        cctfEncoded: Boolean,
        saturation: Float,
        vibrance: Float,
        gamutCompress: Float = 0f,
        filmicLc: Boolean = false,
    ) {
        val chroma = isActive(saturation, vibrance)
        val gamut = GamutCompress.isActive(gamutCompress)
        val look = filmicLc && FilmicLcStandard.supports(cs, cctfEncoded)
        if (!chroma && !gamut && !look) return
        gradeRange(
            data, cs, cctfEncoded, saturation, vibrance, gamutCompress, chroma, gamut, look,
            0, w * h, BAND_PIXELS, job = null,
        )
    }

    /** Small images stay on their caller. Large edits share at most three existing CPU workers. */
    internal fun exportLanes(pixels: Int, processors: Int): Int = when {
        pixels < 2_000_000 || processors < 3 -> 1
        processors < 6 -> 2
        else -> 3
    }

    /**
     * Solely for private, discardable export pixels on a background dispatcher. A cancelled
     * export can leave completed bands in [data]. Structured children must all finish before
     * the owner can touch the image again, start mask work, or close the data lease.
     *
     * Each lane has an independent view, RGB triple and band. Split the previous 64 Ki-pixel
     * band budget across them, not one budget per CPU. Do not split any RGB triple.
     */
    internal suspend fun applyForExport(
        data: ByteBuffer,
        w: Int,
        h: Int,
        cs: ColorSpace,
        cctfEncoded: Boolean,
        saturation: Float,
        vibrance: Float,
        gamutCompress: Float,
        dispatcher: CoroutineDispatcher,
        lanes: Int? = null,
        filmicLc: Boolean = false,
    ) {
        val chroma = isActive(saturation, vibrance)
        val gamut = GamutCompress.isActive(gamutCompress)
        val look = filmicLc && FilmicLcStandard.supports(cs, cctfEncoded)
        if (!chroma && !gamut && !look) return
        require(w > 0 && h > 0 && w.toLong() * h <= data.remaining() / (3 * Float.SIZE_BYTES))
        val n = w * h
        val workers = lanes ?: exportLanes(n, Runtime.getRuntime().availableProcessors())
        require(workers in 1..3 && workers <= n)
        currentCoroutineContext().ensureActive()
        if (workers == 1) {
            gradeRange(
                data.duplicate(), cs, cctfEncoded, saturation, vibrance, gamutCompress, chroma, gamut, look,
                0, n, BAND_PIXELS, currentCoroutineContext().job,
            )
            return
        }
        coroutineScope {
            List(workers) { lane ->
                val start = (n.toLong() * lane / workers).toInt()
                val end = (n.toLong() * (lane + 1) / workers).toInt()
                val view = data.duplicate()
                async(dispatcher) {
                    gradeRange(
                        view, cs, cctfEncoded, saturation, vibrance, gamutCompress, chroma, gamut, look,
                        start, end, BAND_PIXELS / workers, coroutineContext.job,
                    )
                }
            }.awaitAll()
        }
    }

    private fun gradeRange(
        data: ByteBuffer,
        cs: ColorSpace,
        cctfEncoded: Boolean,
        saturation: Float,
        vibrance: Float,
        gamutCompress: Float,
        chroma: Boolean,
        gamut: Boolean,
        filmicLc: Boolean,
        from: Int,
        n: Int,
        scratchPixels: Int,
        job: Job?,
    ) {
        val sat = saturation / 100f
        val vib = vibrance / 100f
        val f = data.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val rgb = FloatArray(3)  // reused per pixel for the gamut-compress triple (no per-pixel alloc)
        // perf r5: one bulk read and one bulk write per band instead of six bounds-checked
        // absolute FloatBuffer get/put calls per pixel (perf-lab §16.9 measured per-element
        // buffer ops at ~half the loop's cost). The per-element arithmetic is unchanged, so the
        // output is bit-identical (PerfR5Test pins that against the per-pixel loop).
        val bandPixels = minOf(n - from, scratchPixels)
        val band = FloatArray(bandPixels * 3)
        var start = from
        while (start < n) {
            job?.ensureActive()
            val count = minOf(bandPixels, n - start)
            val base = start * 3
            f.position(base)
            f.get(band, 0, count * 3)
            // The community look works on encoded codes. On its own it must
            // not pay for, or round through, a linear-light conversion.
            var k = 0
            val end = if (chroma || gamut) count * 3 else 0
            while (k < end) {
                // display → linear (in the output space's primaries)
                var rl = OutputCctf.decode(cs, band[k], cctfEncoded)
                var gl = OutputCctf.decode(cs, band[k + 1], cctfEncoded)
                var bl = OutputCctf.decode(cs, band[k + 2], cctfEncoded)

                // Gamut compression first: pull the most-saturated colors toward neutral (softens clip).
                if (gamut) {
                    rgb[0] = rl; rgb[1] = gl; rgb[2] = bl
                    GamutCompress.apply(rgb, gamutCompress)
                    rl = rgb[0]; gl = rgb[1]; bl = rgb[2]
                }

                var r2 = rl; var g2 = gl; var b2 = bl
                if (chroma) {
                    // Oklab chroma grade (shared with the per-mask Saturation op): scale C by
                    // (1+sat)·(1+vib·exp(-C/C0)), preserving lightness + hue. Neutral → a=b=0 (rows sum to 1).
                    rgb[0] = rl; rgb[1] = gl; rgb[2] = bl
                    Oklab.scaleChromaLinear(rgb, sat, vib)
                    r2 = rgb[0]; g2 = rgb[1]; b2 = rgb[2]
                }

                // linear → display, clamp back into the encoded [0,1] range
                band[k] = OutputCctf.encode(cs, r2, cctfEncoded)
                band[k + 1] = OutputCctf.encode(cs, g2, cctfEncoded)
                band[k + 2] = OutputCctf.encode(cs, b2, cctfEncoded)
                k += 3
            }
            if (filmicLc) FilmicLcStandard.apply(band, count * 3)
            job?.ensureActive()
            f.position(base)
            f.put(band, 0, count * 3)
            start += count
        }
    }

    /** Pixels per bulk band: 64 Ki px = 768 KiB of managed scratch, independent of image size. */
    private const val BAND_PIXELS = 64 * 1024
}

/*
 * Argentroom for Android — scene-referred highlight tap for the Ultra HDR gain map. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.render

import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Scene-linear luminance of the export's source, sampled on the gain map's grid.
 *
 * Why: the film render is display-referred and, with the engine's default output handling
 * (LEGACY_CLIP), clipped to [0,1], and a print look's shoulder rolls highlights off below white
 * anyway. So the render alone almost never carries values above SDR white and the render-derived
 * gain map (#140) comes out flat: an "Ultra HDR" file with no HDR in it. The highlight detail the
 * film compressed is still in the SCENE (a RAW decode keeps it above 1.0). rawr's gain map taps
 * the scene the same way (exposure-matched scene light in the highlights); this is the same idea
 * on our pipeline, kept in the highlights only so the SDR film look is untouched below them.
 *
 * Geometry: the engine renders the source cut to its crop box (io.crop) and may resample it to
 * the output size, so map cell (mx, my) covers the same normalized area of that box. Each cell
 * averages a 2x2 grid of source samples, enough for a quarter-resolution, low-frequency map.
 */
internal class SceneLuma(val width: Int, val height: Int, val y: FloatArray)

internal object SceneHighlightTap {
    // Linear ProPhoto (ROMM, D50) RGB -> Y.
    private const val KR = 0.2880402f
    private const val KG = 0.7118741f
    private const val KB = 0.0000857f

    /**
     * Sample [src] (interleaved linear ProPhoto RGB, [srcW]x[srcH]) inside [box] onto a
     * [mapW]x[mapH] grid. [box] null means the whole frame.
     */
    fun capture(
        src: FloatBuffer,
        srcW: Int,
        srcH: Int,
        box: CropBox?,
        mapW: Int,
        mapH: Int,
    ): SceneLuma {
        require(srcW > 0 && srcH > 0 && mapW > 0 && mapH > 0) { "scene tap needs non-empty sizes" }
        val bx0 = box?.x0 ?: 0
        val by0 = box?.y0 ?: 0
        val bw = (box?.width ?: srcW).coerceIn(1, srcW - bx0)
        val bh = (box?.height ?: srcH).coerceIn(1, srcH - by0)
        val out = FloatArray(mapW * mapH)
        // Evaluate each normalized coordinate once per axis, not once per channel
        // or cell. Keep the original Float operation order at half-pixel boundaries.
        fun position(cell: Int, half: Int, size: Int, extent: Int): Int {
            val f = (cell + (half + 0.5f) / 2f) / size
            return min(extent - 1, (f * extent).toInt())
        }
        val offsets = IntArray(mapW * 2) { i -> (bx0 + position(i / 2, i % 2, mapW, bw)) * 3 }
        for (my in 0 until mapH) {
            val top = (by0 + position(my, 0, mapH, bh)) * srcW * 3
            val bottom = (by0 + position(my, 1, mapH, bh)) * srcW * 3
            for (mx in 0 until mapW) {
                var sum = 0f
                var n = 0
                for (sy in 0 until 2) {
                    val row = if (sy == 0) top else bottom
                    for (sx in 0 until 2) {
                        val o = row + offsets[2 * mx + sx]
                        val lum = KR * src.get(o) + KG * src.get(o + 1) + KB * src.get(o + 2)
                        if (lum.isFinite()) {
                            sum += max(0f, lum)
                            n++
                        }
                    }
                }
                out[my * mapW + mx] = if (n == 0) 0f else sum / n
            }
        }
        return SceneLuma(mapW, mapH, out)
    }

    /**
     * The film's halation glow applied to the scene tap (rawr's "glow factor").
     *
     * Why: the scene tap restores a bright source above SDR white, but the halo the film drew
     * around it is in the render only, at SDR level. On an HDR display the source then brightens
     * while its halo does not, so the glow -- the look's signature -- reads weaker than on SDR.
     * For conventional stocks use the engine's Gaussian bounce model (model/diffusion.cpp
     * step 3: a decaying sum of Gaussians at sigma*sqrt(k), added with strength `a`, then divided by
     * 1+a when renormalized) puts the halo into the scene light too, so it is lifted with its
     * source. On the low-resolution map grid and on luminance only: an approximation of the
     * render's halo, not a copy of it, which is all a low-frequency gain map can carry.
     *
     * [strength] is the luminance-weighted a_tot, [sigmaCells] the first-bounce sigma in map
     * cells. Returns [scene] unchanged when there is nothing to apply.
     */
    fun withHalationGlow(
        scene: SceneLuma,
        strength: Float,
        sigmaCells: Float,
        bounces: Int,
        decay: Float,
        renormalize: Boolean,
    ): SceneLuma {
        if (!(strength > 0f) || !(sigmaCells > 0f) || bounces < 1) return scene
        val w = scene.width
        val h = scene.height
        val weights = FloatArray(bounces) { k -> decay.toDouble().pow(k).toFloat() }
        val wsum = weights.sum()
        val glow = FloatArray(w * h)
        val tmp = FloatArray(w * h)
        val blurred = FloatArray(w * h)
        for (k in 0 until bounces) {
            val sigma = sigmaCells * sqrt((k + 1).toFloat())
            val layer = blurSeparable(scene.y, tmp, blurred, w, h, sigma)
            val wk = weights[k] / wsum
            for (i in glow.indices) glow[i] += wk * layer[i]
        }
        val norm = if (renormalize) 1f / (1f + strength) else 1f
        // Accumulation is complete. This private plane can become the result; never
        // overwrite the input, which may also be in a reusable render payload.
        for (i in glow.indices) glow[i] = (scene.y[i] + strength * glow[i]) * norm
        return SceneLuma(w, h, glow)
    }

    // See tools/quality/verify_hdr_projection.py. The native signed four-lobe
    // mixtures must NOT be copied directly into coarse, rounded box passes:
    // negative rings would be possible. Integrate over neutral luminance,
    // constrain mass to one and use two non-negative, low-frequency lobes.
    private const val BACKING_NEAR_WEIGHT = 0.71923f

    internal fun withBackingGlow(
        scene: SceneLuma,
        reflected: Float,
        depthCells: Float,
        renormalize: Boolean,
    ): SceneLuma {
        if (!(reflected > 0f && depthCells > 0f) || !reflected.isFinite() || !depthCells.isFinite()) return scene
        val w = scene.width
        val h = scene.height
        val tmp = FloatArray(w * h)
        val work = FloatArray(w * h)
        val out = FloatArray(w * h)
        // A corrupt physical scale or microscopic crop must not turn a
        // gain-map pass into an unbounded loop. Even the nearer lobe here
        // would cover 16 whole frames per sigma. Ordinary crops are exact.
        val depth = min(depthCells, 8f * max(w, h))
        val direct = if (renormalize) 1f - reflected else 1f
        val nearWeight = reflected * BACKING_NEAR_WEIGHT
        val farWeight = reflected - nearWeight
        // The source may be cached. Accumulate the first contribution
        // before reusing both work planes; return only our private result.
        val near = blurSeparable(scene.y, tmp, work, w, h, 2f * depth)
        for (i in out.indices) out[i] = scene.y[i] * direct + nearWeight * near[i]
        val far = blurSeparable(scene.y, tmp, work, w, h, 5f * depth)
        for (i in out.indices) out[i] = max(0f, out[i] + farWeight * far[i])
        return SceneLuma(w, h, out)
    }

    /**
     * Clamp-to-edge Gaussian approximated by three successive box blurs per axis (the box sizes
     * from Kutskir's "boxes for gauss", matching sigma's variance), each a running sum: cost is
     * independent of sigma. Exactness does not matter here -- the result feeds a quarter-resolution,
     * 8-bit gain map -- but cost does: this runs over a ~3 Mcell map for a 50 MP export, once per
     * bounce, and a direct 3-sigma kernel took ~0.4 s for that on a desktop JVM.
     */
    private fun blurSeparable(
        src: FloatArray,
        tmp: FloatArray,
        dst: FloatArray,
        w: Int,
        h: Int,
        sigma: Float,
    ): FloatArray {
        val boxes = boxesForGauss(sigma)
        val passes = boxes.count { it > 0 }
        if (passes == 0) return src
        // Ping-pong the same two planes on both axes. Skip radius-zero identity
        // passes. Choose the first writer so every completed row ends in tmp.
        val first = if (passes % 2 == 0) dst else tmp
        for (y in 0 until h) {
            val row = y * w
            var from = src
            var to = first
            for (r in boxes) {
                if (r <= 0) continue
                boxLine(from, to, row, w, r)
                from = to
                to = if (to === tmp) dst else tmp
            }
        }
        // A running sum per column, swept row by row for sequential access.
        var a = tmp
        var b = dst
        val acc = FloatArray(w)
        for (r in boxes) {
            if (r <= 0) continue
            val inv = 1f / (2 * r + 1)
            java.util.Arrays.fill(acc, 0f)
            if (r >= h) {
                // Very short crops: collapse repeated clamped samples.
                val end = (h - 1) * w
                for (x in 0 until w) acc[x] = a[x] * (r + 1) + a[end + x] * (r + 1 - h)
                for (k in 1 until h) {
                    val o = k * w
                    for (x in 0 until w) acc[x] += a[o + x]
                }
            } else {
                for (k in -r..r) {
                    val o = k.coerceIn(0, h - 1) * w
                    for (x in 0 until w) acc[x] += a[o + x]
                }
            }
            for (y in 0 until h) {
                val o = y * w
                val add = min(y + r + 1, h - 1) * w
                val sub = max(y - r, 0) * w
                for (x in 0 until w) {
                    b[o + x] = acc[x] * inv
                    acc[x] += a[add + x] - a[sub + x]
                }
            }
            val t = a; a = b; b = t
        }
        return a
    }

    /** Half-widths of three boxes whose successive convolution has variance sigma^2. */
    private fun boxesForGauss(sigma: Float): IntArray {
        val n = 3
        val wIdeal = sqrt(12.0 * sigma * sigma / n + 1.0)
        var wl = wIdeal.toInt()
        if (wl % 2 == 0) wl--
        if (wl < 1) wl = 1
        val wu = wl + 2
        val mIdeal = (12.0 * sigma * sigma - n * wl * wl - 4.0 * n * wl - 3.0 * n) / (-4.0 * wl - 4.0)
        val m = Math.round(mIdeal).toInt()
        return IntArray(n) { i -> ((if (i < m) wl else wu) - 1) / 2 }
    }

    /** Mean over [i - r, i + r] with clamp-to-edge, by running sum. */
    private fun boxLine(src: FloatArray, dst: FloatArray, row: Int, len: Int, r: Int) {
        val inv = 1f / (2 * r + 1)
        var acc = 0f
        if (r >= len) {
            acc = src[row] * (r + 1) + src[row + len - 1] * (r + 1 - len)
            for (k in 1 until len) acc += src[row + k]
        } else {
            for (k in -r..r) acc += src[row + k.coerceIn(0, len - 1)]
        }
        for (i in 0 until len) {
            dst[row + i] = acc * inv
            acc += src[row + min(i + r + 1, len - 1)] - src[row + max(i - r, 0)]
        }
    }
}

/*
 * Argentroom for Android · exact scene and highlight ranks for Ultra HDR. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.export

import kotlin.math.min

/**
 * The two order statistics in Scene HDR. One scratch per computation, never shared across renders.
 *
 * Only nonnegative values reach either ranking. Their IEEE 754 bit patterns have the same order
 * as the numbers (both zeros map to +0; neither caller produces -0). Choose the bucket containing
 * the original sorted index, then refine **only** that bucket. Three scans resolve every bit,
 * not a quantized estimate. Scratch is 8 KiB, independent of the number of cells or channels.
 * Both input arrays are read-only for the duration of selection.
 */
internal class HdrRanks {
    private val bins = IntArray(1 shl DIGIT)

    /** Match the old upper median, including repeated values and the minimum match population. */
    fun exposure(sdrY: FloatArray, sceneY: FloatArray): Float? =
        select(sdrY.size, minCount = MIN_MATCH_CELLS, rank = { count -> count / 2 }) { index ->
            val y = sdrY[index]
            val scene = sceneY[index]
            if (y in MATCH_LO..MATCH_HI && scene > 1e-5f) y / scene else SKIP
        }

    /** Keep the original Float multiplication and truncation, and count only gained samples. */
    fun highlight(logs: FloatArray): Float =
        select(logs.size, minCount = 1, rank = { count ->
            min(count - 1, (count * HIGHLIGHT_PERCENTILE).toInt())
        }) { index ->
            val value = logs[index]
            if (value > 0.001f) value else SKIP
        } ?: 0f

    private inline fun select(
        size: Int,
        minCount: Int,
        rank: (Int) -> Int,
        sample: (Int) -> Float,
    ): Float? {
        var prefix = 0
        var mask = 0
        var target = 0
        var shift = 2 * DIGIT
        while (shift >= 0) {
            bins.fill(0)
            var count = 0
            var lowest = Int.MAX_VALUE
            var highest = 0
            for (index in 0 until size) {
                val value = sample(index)
                if (!(value >= 0f)) continue
                val bits = value.toRawBits() and Int.MAX_VALUE
                if (bits and mask != prefix) continue
                bins[(bits ushr shift) and BUCKET_MASK]++
                count++
                if (bits < lowest) lowest = bits
                if (bits > highest) highest = bits
            }
            if (mask == 0) {
                if (count < minCount) return null
                target = rank(count)
            }
            check(target in 0 until count)
            if (lowest == highest) return Float.fromBits(lowest)
            var bucket = 0
            while (target >= bins[bucket]) {
                target -= bins[bucket]
                bucket++
            }
            prefix = prefix or (bucket shl shift)
            mask = mask or (BUCKET_MASK shl shift)
            shift -= DIGIT
        }
        return Float.fromBits(prefix)
    }

    private companion object {
        const val MATCH_LO = 0.10f
        const val MATCH_HI = 0.50f
        const val MIN_MATCH_CELLS = 64
        const val HIGHLIGHT_PERCENTILE = 0.999f
        const val DIGIT = 11
        const val BUCKET_MASK = (1 shl DIGIT) - 1
        const val SKIP = -1f
    }
}

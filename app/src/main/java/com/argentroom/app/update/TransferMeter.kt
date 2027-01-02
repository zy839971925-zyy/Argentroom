// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.update

/** A transfer-local, monotonic measurement of bytes written, not Content-Length or percent.
 * Publish at most twice a second, except for completion. No UI/network polling. */
internal class TransferMeter(
    private val total: Long,
    private val nanos: () -> Long = System::nanoTime,
) {
    data class Sample(
        val received: Long, val total: Long, val bytesPerSecond: Long?,
        /** Monotonic for this transfer, including across a full HTTP restart. */
        val ordinal: Long,
    ) {
        val fraction: Float get() = confirmedTransferFraction(received,total)
    }

    private var lastAt = nanos()
    private var lastBytes = 0L
    private var seenBytes = 0L
    private var lastActivity = lastAt
    private var idlePublished = false
    private var ordinal = 0L

    init { require(total > 0) }

    @Synchronized
    fun restart(): Sample {
        lastAt = nanos()
        lastActivity = lastAt
        seenBytes = 0
        lastBytes = 0
        idlePublished = false
        return Sample(0, total, null, ++ordinal)
    }

    @Synchronized
    fun record(bytes: Long): Sample? {
        if (bytes !in seenBytes..total || bytes == seenBytes) return null
        val now = nanos()
        seenBytes = bytes
        lastActivity = now
        idlePublished = false
        val elapsed = now - lastAt
        if (elapsed < 500_000_000L && bytes != total) return null
        val rate = if (elapsed >= 100_000_000L)
            ((bytes - lastBytes).toDouble() * 1_000_000_000.0 / elapsed).toLong().coerceAtLeast(0) else null
        lastAt = now
        lastBytes = bytes
        return Sample(bytes, total, rate, ++ordinal)
    }

    /** A stalled socket must not leave the last rate on screen indefinitely. */
    @Synchronized
    fun pollIdle(): Sample? {
        val now = nanos()
        if (idlePublished || seenBytes == total || now - lastActivity < 1_500_000_000L) return null
        idlePublished = true
        lastAt = now
        lastBytes = seenBytes
        return Sample(seenBytes, total, 0L, ++ordinal)
    }
}


/** Float conversion must never round the indicator *above* confirmed bytes
 * (a one-byte-short 64 MiB APK otherwise becomes exactly 1f). */
internal fun confirmedTransferFraction(received:Long,total:Long):Float {
    if(total<=0L)return 0f
    val bounded=received.coerceIn(0L,total)
    if(bounded==total)return 1f
    val exact=bounded.toDouble()/total
    val rounded=exact.toFloat().coerceAtMost(Math.nextDown(1f))
    return if(rounded.toDouble()>exact)Math.nextDown(rounded)else rounded
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.update

/** A transfer-local, monotonic measurement of bytes written, not Content-Length or percent.
 * Publish at most twice a second, except for completion. No UI/network polling. */
internal class TransferMeter(
    private val total: Long,
    private val nanos: () -> Long = System::nanoTime,
) {
    data class Sample(val received: Long, val total: Long, val bytesPerSecond: Long?) {
        val fraction: Float get() = (received.toDouble() / total).toFloat()
    }

    private var lastAt = nanos()
    private var lastBytes = 0L
    private var seenBytes = 0L
    private var lastActivity = lastAt
    private var idlePublished = false

    init { require(total > 0) }

    @Synchronized
    fun restart(): Sample {
        lastAt = nanos()
        lastActivity = lastAt
        seenBytes = 0
        lastBytes = 0
        idlePublished = false
        return Sample(0, total, null)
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
        return Sample(bytes, total, rate)
    }

    /** A stalled socket must not leave the last rate on screen indefinitely. */
    @Synchronized
    fun pollIdle(): Sample? {
        val now = nanos()
        if (idlePublished || seenBytes == total || now - lastActivity < 1_500_000_000L) return null
        idlePublished = true
        lastAt = now
        lastBytes = seenBytes
        return Sample(seenBytes, total, 0L)
    }
}

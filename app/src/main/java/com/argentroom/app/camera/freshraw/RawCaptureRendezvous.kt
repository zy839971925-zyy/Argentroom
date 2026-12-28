// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Isolated CameraX in-memory RAW proof. An armed shutter may use only the
 * exact sensor timestamp from the same live session, not the latest preview.
 * The caller must arm before issuing the one still request and own the image
 * until match/cancel. Neither images nor prolonged preview histories are held.
 */
internal class RawCaptureRendezvous<S : Any, V : Any>(
    private val clock: () -> Long = System::nanoTime,
    private val previewCapacity: Int = 32,
    private val stillCapacity: Int = 8,
) {
    init {
        require(previewCapacity in 1..128 && stillCapacity in 1..32)
    }

    class Ticket<S : Any> internal constructor(
        internal val session: S,
        internal val afterFrame: Long?,
        internal val startNs: Long,
        internal val ttlNs: Long,
    )

    enum class Refusal { INVALID_TIMESTAMP, CLOSED, AMBIGUOUS, EVICTED, EXPIRED, TIMEOUT, INTERRUPTED }

    sealed interface Match<out V> {
        data class Exact<V>(val timestamp: Long, val frame: Long, val result: V) : Match<V>
        data class Unavailable(val reason: Refusal) : Match<Nothing>
    }

    private data class Entry<V : Any>(val frame: Long, val result: V, var ambiguous: Boolean = false)

    private class Active<S : Any, V : Any>(val ticket: Ticket<S>) {
        val preview = LinkedHashMap<Long, Entry<V>>()
        val still = LinkedHashMap<Long, Entry<V>>()
        // Once an old timestamp has been evicted, never accept it from a
        // delayed duplicate. Only a still result already retained may match.
        var evictedThrough = 0L
    }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var active: Active<S, V>? = null

    private fun elapsed(now: Long, start: Long) = now - start

    fun arm(session: S, afterFrame: Long? = null, ttlMs: Long = 15_000): Ticket<S>? = lock.withLock {
        require(ttlMs in 1..15_000 && (afterFrame == null || afterFrame >= 0))
        val now = clock()
        active?.let {
            if (elapsed(now, it.ticket.startNs) in 0 until it.ticket.ttlNs) return null
        }
        val ticket = Ticket(session, afterFrame, now, TimeUnit.MILLISECONDS.toNanos(ttlMs))
        active = Active(ticket)
        changed.signalAll()
        ticket
    }

    fun offer(session: S, timestamp: Long, frame: Long, receivedNs: Long, stillIntent: Boolean,
              result: V, expectedTicket: Ticket<S>? = null) =
        lock.withLock {
            val a = active ?: return@withLock
            if ((expectedTicket != null && a.ticket !== expectedTicket) ||
                a.ticket.session !== session || timestamp <= 0 || frame < 0 ||
                (a.ticket.afterFrame != null && frame <= a.ticket.afterFrame) ||
                elapsed(receivedNs, a.ticket.startNs) !in 0 until a.ticket.ttlNs
            ) return@withLock
            val existing = a.still[timestamp] ?: a.preview[timestamp]
            if (existing != null) {
                // Complete results are immutable by API. Only a repeated
                // delivery of that exact object is an identical observation.
                if (existing.frame != frame || existing.result !== result) existing.ambiguous = true
                changed.signalAll()
                return@withLock
            }
            if (timestamp <= a.evictedThrough) return@withLock
            val map = if (stillIntent) a.still else a.preview
            val cap = if (stillIntent) stillCapacity else previewCapacity
            map[timestamp] = Entry(frame, result)
            while (map.size > cap) {
                val first = map.entries.first().key
                map.remove(first)
                a.evictedThrough = maxOf(a.evictedThrough, first)
            }
            changed.signalAll()
        }

    // Only on the worker which holds the RAW ImageProxy, never the camera
    // callback or UI thread. A timeout closes the ticket instead of guessing.
    fun await(ticket: Ticket<S>, timestamp: Long, maxWaitMs: Long = 400): Match<V> = lock.withLock {
        require(maxWaitMs in 0..1_000)
        fun unavailable(reason: Refusal): Match.Unavailable {
            closeUnderLock(ticket)
            return Match.Unavailable(reason)
        }
        if (timestamp <= 0) return unavailable(Refusal.INVALID_TIMESTAMP)
        val waitStart = clock()
        val maxWait = TimeUnit.MILLISECONDS.toNanos(maxWaitMs)
        while (true) {
            val a = active
            if (a == null || a.ticket !== ticket) return Match.Unavailable(Refusal.CLOSED)
            val now = clock()
            val lifetime = elapsed(now, ticket.startNs)
            if (lifetime !in 0 until ticket.ttlNs) return unavailable(Refusal.EXPIRED)
            val entry = a.still[timestamp] ?: a.preview[timestamp]
            if (entry != null) {
                if (entry.ambiguous) return unavailable(Refusal.AMBIGUOUS)
                closeUnderLock(ticket)
                return Match.Exact(timestamp, entry.frame, entry.result)
            }
            if (timestamp <= a.evictedThrough) return unavailable(Refusal.EVICTED)
            val remaining = minOf(maxWait - elapsed(now, waitStart), ticket.ttlNs - lifetime)
            if (remaining <= 0) return unavailable(Refusal.TIMEOUT)
            try {
                changed.awaitNanos(remaining)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return unavailable(Refusal.INTERRUPTED)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        Match.Unavailable(Refusal.CLOSED)
    }

    fun close(ticket: Ticket<S>) = lock.withLock { closeUnderLock(ticket) }

    /** On actual camera session closure. A stale session cannot close the new one. */
    fun closeSession(session: S) = lock.withLock {
        active?.takeIf { it.ticket.session === session }?.let { closeUnderLock(it.ticket) }
    }

    private fun closeUnderLock(ticket: Ticket<S>) {
        if (active?.ticket === ticket) {
            active = null
            changed.signalAll()
        }
    }

    internal fun retainedResultCountForTest(): Int = lock.withLock {
        active?.let { it.still.size + it.preview.size } ?: 0
    }
}

/*
 * Argentroom for Android — the in-flight idle pre-render, joinable by an export (#270). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The idle pre-render (#179) used to run inside the editor's LaunchedEffect, which an export
 * start cancels so the two never compete for the same cores. But a pre-render that is already
 * most of the way through rendering THIS edit is exactly the work the export is about to
 * redo: an SM-S948W trace showed the export tap throwing a nearly finished 12 MP render away
 * and starting the decode and engine from scratch.
 *
 * So the render now runs as a job this object owns, detached from the effect. The effect
 * cancels it on an ordinary key change (an edit, a new photo), as before. When an export starts
 * it leaves the job alone, and the export settles it: the same edit is JOINED, and the export
 * takes fresh output if claimed before storage, otherwise reads the stored payload.
 * Other unclaimed flights are cancelled and drained before exporting.
 */
package com.argentroom.app.render

import com.argentroom.app.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PrerenderFlight(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ProcessDispatchers.default),
    private val mayStart: () -> Boolean = { true },
) {
    private class Flight(val key: String, val deferred: Deferred<Boolean>) {
        var claimedByExport = false
        var receiver: Delivery? = null
    }

    // One per foreground request. No completed-result cache. Only the fresh JNI
    // simulate(EXPORT) owner may offer, before acquiring any reader or starting IO.
    class Delivery(private val expected: ColorSpace?, val budget: () -> Long) : AutoCloseable {
        private var result: SimResult? = null
        var scene: SceneLuma? = null
            private set
        var renderId = 0L
            private set

        internal fun accept(fresh: SimResult, tap: SceneLuma?, budget: Long): Boolean {
            if (renderId != 0L || fresh.renderId <= 0L || fresh.colorSpace != expected ||
                fresh.width.toLong() * fresh.height > budget / 12L) return false
            scene = tap
            renderId = fresh.renderId
            result = fresh
            return true
        }

        // Only after settle has drained the producer, including on cancellation.
        fun take(): SimResult? = result.also { result = null }
        override fun close() {
            take()?.close()
            scene = null
        }
    }

    private val lock = Any()
    private val renderSlot = Mutex()
    private val outstanding = mutableSetOf<Deferred<Boolean>>()
    private var current: Flight? = null

    /**
     * Starts [render] for [key] as the one tracked flight, cancelling any earlier one. The
     * result is true when the payload was stored or delivered. The caller awaits it, and on its own
     * cancellation decides whether the flight lives on for an export to join.
     */
    fun launch(key: String, render: suspend () -> Boolean): Deferred<Boolean> =
        launchFresh(key) { render() }

    fun launchFresh(
        key: String,
        render: suspend (offer: (SimResult, SceneLuma?) -> Boolean) -> Boolean,
    ): Deferred<Boolean> {
        lateinit var deferred: Deferred<Boolean>
        val previous = synchronized(lock) {
            // An export may start while an idle task is probing memory, after the last
            // Main-thread check. Never add a speculative flight after that export settled.
            if (!mayStart() || current?.claimedByExport == true) return CompletableDeferred(false)
            val old = current
            deferred = scope.async(start = CoroutineStart.LAZY) {
                // Cancellation of a JNI render is a request; its finally blocks may still
                // hold hundreds of MiB. Only one speculative allocation may be live.
                renderSlot.withLock {
                    render { result, scene ->
                        val receiver = synchronized(lock) {
                            current?.takeIf { it.deferred === deferred }?.receiver
                        }
                        if (receiver == null) false else {
                            val bytes = receiver.budget() // Android memory probe outside lock
                            synchronized(lock) {
                                current?.deferred === deferred && deferred.isActive &&
                                    receiver.accept(result, scene, bytes)
                            }
                        }
                    }
                }
            }
            outstanding.add(deferred)
            current = Flight(key, deferred)
            old
        }
        previous?.deferred?.cancel()
        deferred.invokeOnCompletion {
            synchronized(lock) {
                outstanding.remove(deferred)
                if (current?.deferred === deferred) current = null
            }
        }
        deferred.start()
        return deferred
    }

    /**
     * Called by an export before it reads the payload store. A flight for [key] is joined, so
     * the payload it is writing is there to read; any other flight (or every flight, for a null
     * key or a verified [encodedHit]) is cancelled and waited out. An already encoded image
     * needs no float payload, even when that payload has the same key. Returns true
     * when a flight for [key] was joined. A cancelled export cancels the flight it was joining.
     */
    suspend fun settle(key: String?, encodedHit: Boolean = false, receiver: Delivery? = null): Boolean {
        val (join, pending, priorClaim) = synchronized(lock) {
            if (outstanding.isEmpty()) return false
            // Claim ownership atomically with a policy-driven cancellation.
            // Once a user export joins the same edit, energy policy may not
            // cancel that actual requested work.
            val matched = current?.takeIf { !encodedHit && key != null && it.key == key }
            val prior = current?.takeIf { it.claimedByExport }?.deferred
            if (matched != null && prior == null) {
                matched.claimedByExport = true
                matched.receiver = receiver
            }
            Triple(matched?.deferred, outstanding.toList(), prior)
        }
        // A just-cancelled successor may have disappeared while its predecessor still
        // drains. Join every owner, not only the newest key, before admitting the export.
        pending.forEach { if (it !== join && it !== priorClaim) it.cancel() }
        try {
            pending.joinAll()
        } catch (cancelled: CancellationException) {
            // The export was cancelled while joining. The editor effect has already left this
            // flight to it, so nothing else would stop the render: cancel it here and wait for
            // its cleanup, so a cancelled export leaves no full-resolution render behind.
            pending.forEach { if (it !== priorClaim) it.cancel() }
            withContext(NonCancellable) { pending.joinAll() }
            throw cancelled
        }
        return join != null
    }

    /** Cancel only the current unclaimed speculative flight. The process
     * export runtime can already own the slot before settle() claims it. Never
     * cancel an actual export or a replacement flight under a stale monitor. */
    fun cancelSpeculation(expected: Deferred<Boolean>): Boolean {
        val safe = synchronized(lock) {
            val f = current
            if (f == null || f.deferred !== expected || f.claimedByExport || !mayStart()) false
            else { current = null; true }
        }
        if (safe) expected.cancel()
        return safe
    }

    /** The key in flight, for tests and diagnostics. */
    fun inFlightKey(): String? = synchronized(lock) { current?.key }
}

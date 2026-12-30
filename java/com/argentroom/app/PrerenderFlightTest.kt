/*
 * Argentroom for Android — the export joins or cancels the in-flight pre-render (#270). GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.render.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrerenderFlightTest {
    private fun flight() = PrerenderFlight(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    @Test
    fun exportOfTheSameEditJoinsTheFlightAndSeesItsResult() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stored = AtomicBoolean(false)
        val render = f.launch("edit-a") {
            started.complete(Unit)
            release.await()
            stored.set(true)
            true
        }
        withTimeout(5_000) { started.await() }
        // UNDISPATCHED: settle runs until it suspends in join() before the render is released,
        // so the render cannot finish (and stop being tracked) before settle has seen it.
        val settling = async(start = CoroutineStart.UNDISPATCHED) { f.settle("edit-a") }
        assertFalse("settle must wait for the render", settling.isCompleted)
        release.complete(Unit)
        assertTrue("the same key is joined", withTimeout(5_000) { settling.await() })
        assertTrue("the payload was stored before settle returned", stored.get())
        assertFalse(render.isCancelled)
        assertNull("a finished flight is no longer tracked", f.inFlightKey())
    }

    @Test
    fun exportOfAnotherEditCancelsTheFlightAndWaitsItOut() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val render = f.launch("edit-a") {
            started.complete(Unit)
            awaitCancellation()
        }
        withTimeout(5_000) { started.await() }
        assertFalse("a different key is not joined", withTimeout(5_000) { f.settle("edit-b") })
        assertTrue(render.isCancelled)
        assertTrue("the flight is over before the export renders", render.isCompleted)
    }

    @Test
    fun validatedEncodedHitCancelsEvenAMatchingFlightAndWaitsForCleanup() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val cleaned = AtomicBoolean(false)
        val render = f.launch("edit-a") {
            try {
                started.complete(Unit)
                awaitCancellation()
            } finally {
                cleaned.set(true)
            }
        }
        withTimeout(5_000) { started.await() }
        assertFalse(withTimeout(5_000) { f.settle("edit-a", encodedHit = true) })
        assertTrue(render.isCancelled)
        assertTrue(cleaned.get())
        assertNull(f.inFlightKey())
    }

    @Test
    fun aNullKeyCancelsAnyFlight() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val render = f.launch("edit-a") {
            started.complete(Unit)
            awaitCancellation()
        }
        withTimeout(5_000) { started.await() }
        assertFalse(withTimeout(5_000) { f.settle(null) })
        assertTrue(render.isCancelled)
    }

    @Test
    fun aNewFlightCancelsTheOldOne() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val first = f.launch("edit-a") {
            started.complete(Unit)
            awaitCancellation()
        }
        withTimeout(5_000) { started.await() }
        val second = f.launch("edit-b") { true }
        assertTrue(withTimeout(5_000) { second.await() })
        withTimeout(5_000) { first.join() }
        assertTrue(first.isCancelled)
    }

    @Test
    fun replacementWaitsUntilNativeCleanupHasReleasedItsSlot() = runBlocking {
        val f = flight()
        val active = CompletableDeferred<Unit>()
        val cleaning = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = f.launch("old") {
            try {
                active.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    cleaning.complete(Unit)
                    release.await()
                }
            }
        }
        withTimeout(5_000) { active.await() }
        val successor = f.launch("new") { release.isCompleted }
        try {
            withTimeout(5_000) { cleaning.await() }
            assertFalse(successor.isCompleted)
        } finally {
            release.complete(Unit)
        }
        assertTrue(withTimeout(5_000) { successor.await() })
        withTimeout(5_000) { old.join() }
        assertTrue(old.isCancelled)
    }

    @Test
    fun settlingCancelledSuccessorStillWaitsForItsPredecessor() = runBlocking {
        val f = flight()
        val active = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = f.launch("old") {
            try {
                active.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { release.await() }
            }
        }
        withTimeout(5_000) { active.await() }
        val successor = f.launch("new") { error("slot must still be occupied") }
        withTimeout(5_000) { successor.cancelAndJoin() }
        val settling = async(start = CoroutineStart.UNDISPATCHED) { f.settle(null) }
        try {
            assertFalse(settling.isCompleted)
        } finally {
            release.complete(Unit)
        }
        assertFalse(withTimeout(5_000) { settling.await() })
        assertTrue(old.isCompleted)
    }

    @Test
    fun aNewIdleProbeIsRejectedWhileAnExportOwnsTheSlot() = runBlocking {
        val slot = AtomicBoolean(false)
        val f = PrerenderFlight(mayStart = slot::get)
        assertFalse(f.launch("old") { error("must not start under an active export") }.await())
        assertNull(f.inFlightKey())
        slot.set(true)
        assertTrue(f.launch("new") { true }.await())
    }

    @Test
    fun aCancelledExportCancelsTheFlightItWasJoining() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val render = f.launch("edit-a") {
            started.complete(Unit)
            awaitCancellation()
        }
        withTimeout(5_000) { started.await() }
        val export = launch(start = CoroutineStart.UNDISPATCHED) { f.settle("edit-a") }
        assertFalse(render.isCancelled)
        withTimeout(5_000) { export.cancelAndJoin() }
        assertTrue("the joined render is cancelled with the export", render.isCancelled)
        assertTrue("and has finished its cleanup", render.isCompleted)
    }

    @Test
    fun liveThermalCancellationOnlyCancelsTheUnclaimedCurrentSpeculation() = runBlocking {
        val f = flight()
        val started = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        val current = f.launch("edit") {
            try { started.complete(Unit); awaitCancellation() } finally { released.complete(Unit) }
        }
        withTimeout(5_000) { started.await() }
        assertTrue(f.cancelSpeculation(current))
        withTimeout(5_000) { current.join(); released.await() }
        assertTrue(current.isCancelled)
        assertFalse(f.cancelSpeculation(current))
        val next = f.launch("new") { true }
        assertFalse(f.cancelSpeculation(current))
        assertTrue(next.await())
    }

    @Test
    fun joinedExportAndPendingExportOwnershipDefeatEnergyCancellation() = runBlocking {
        val allowed = AtomicBoolean(true)
        val f = PrerenderFlight(mayStart = allowed::get)
        val begun = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val speculative = f.launch("same") { begun.complete(Unit); release.await(); true }
        withTimeout(5_000) { begun.await() }
        // An export may own the runtime slot just before settle is called.
        allowed.set(false)
        assertFalse(f.cancelSpeculation(speculative))
        allowed.set(true)
        val joined = async(start = CoroutineStart.UNDISPATCHED) { f.settle("same") }
        // Even if the runtime signal is briefly different, explicit claim wins.
        assertFalse(f.cancelSpeculation(speculative))
        release.complete(Unit)
        assertTrue(withTimeout(5_000) { joined.await() })
        assertFalse(speculative.isCancelled)
    }

    @Test
    fun settleWithNothingInFlightReturnsAtOnce() = runBlocking {
        assertEquals(false, flight().settle("edit-a"))
    }
}

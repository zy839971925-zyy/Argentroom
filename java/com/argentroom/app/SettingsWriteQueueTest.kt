// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.settings.SettingsWriteQueue
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Run against the real single-writer implementation, without Android or virtual time. */
class SettingsWriteQueueTest {
    @Test fun acknowledgementNeverPrecedesDiskAndNonIdempotentEditIsNotReplayed() = runBlocking {
        val file = Files.createTempFile("argent-settings", ".txt")
        val attempts = AtomicInteger()
        val writtenOnce = CompletableDeferred<Unit>()
        val allowRetry = CompletableDeferred<Unit>()
        val q = SettingsWriteQueue({ 1L to "2" }, { snapshot ->
            Files.writeString(file, snapshot)
            if (attempts.incrementAndGet() == 1) {
                writtenOnce.complete(Unit)
                allowRetry.await()
                throw IOException("failure after durable write")
            }
        }, { fail("unexpected terminal error") }, listOf(1))
        val job = q.start(this)
        try {
            q.changed(); withTimeout(2_000) { writtenOnce.await() }
            assertFalse(q.isDurable(1))
            assertFalse(q.flush(1, 0))
            allowRetry.complete(Unit)
            assertTrue(q.flush(1, 2_000))
            assertEquals(2, attempts.get())
            assertEquals("2", Files.readString(file))
        } finally { job.cancelAndJoin(); Files.deleteIfExists(file) }
    }

    @Test fun terminalIoIsBoundedAndExplicitRetryPersistsLatest() = runBlocking {
        var canWrite = false
        var sequence = 1L
        var persisted = -1L
        val attempts = AtomicInteger()
        val q = SettingsWriteQueue({ sequence to sequence }, { snapshot ->
            attempts.incrementAndGet()
            if (!canWrite) throw IOException("full disk")
            persisted = snapshot
        }, {}, listOf(1, 1))
        val job = q.start(this)
        try {
            q.changed(); withTimeout(2_000) { q.writeFailed.first { it } }
            assertEquals(3, attempts.get()); assertFalse(q.isDurable(1))
            delay(30); assertEquals(3, attempts.get())
            sequence = 2; canWrite = true
            assertTrue(q.flush(2, 2_000)); assertEquals(2L, persisted)
            assertFalse(q.writeFailed.value)
        } finally { job.cancelAndJoin() }
    }

    @Test fun concurrentEditsAreNotOvertakenByOlderAck() = runBlocking {
        var sequence = 1L
        val inFlight = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val revisions = mutableListOf<Long>()
        val q = SettingsWriteQueue({ sequence to sequence }, { value ->
            if (value == 1L) { inFlight.complete(Unit); resume.await() }
            revisions += value
        }, { fail("unexpected failure") })
        val job = q.start(this)
        try {
            q.changed(); withTimeout(2_000) { inFlight.await() }
            for (n in 2L..200L) { sequence = n; q.changed() }
            assertFalse(q.isDurable(200)); resume.complete(Unit)
            assertTrue(q.flush(200, 2_000)); assertEquals(listOf(1L, 200L), revisions)
        } finally { job.cancelAndJoin() }
    }

    @Test fun unreadableBaseNeverOverwritesOldPreferencesAndCancelDoesNotAcknowledge() = runBlocking {
        var readable = false
        val began = CompletableDeferred<Unit>()
        val q = SettingsWriteQueue({ if (readable) 1L to "safe" else null }, {
            began.complete(Unit); awaitCancellation()
        }, {}, emptyList())
        val job = q.start(this)
        try {
            q.changed(); withTimeout(2_000) { q.writeFailed.first { it } }
            assertFalse(began.isCompleted); assertFalse(q.isDurable(1))
            readable = true; q.changed(); withTimeout(2_000) { began.await() }
            job.cancelAndJoin(); assertFalse(q.isDurable(1))
        } finally { job.cancelAndJoin() }
    }
}

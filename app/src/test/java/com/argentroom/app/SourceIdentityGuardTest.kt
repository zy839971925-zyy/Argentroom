/* Argentroom for Android · source identity across provider changes. GPLv3. */
package com.argentroom.app

import com.argentroom.app.export.*
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceIdentityGuardTest {
    private val uri = "content://media/external/images/media/8"
    private val source = ByteArray(384 * 1024) { (it * 29 + 13).toByte() }
    private val replacement = source.copyOf().also { it[it.size / 2] = 31 }
    private val revision = SourceMediaRevision("primary", "epoch-1", 11)
    private val stable = SourceStat(source.size.toLong(), 123, 2, 7, 123, 12, 999, revision)
    private val memo = SourceDigestMemo()

    private fun expected(bytes: ByteArray) = ExportCacheKey.digestSource { bytes.inputStream() }!!

    @Test fun confirmedVersionedRowReadsOnlyTheEdgesAgain() {
        var read = 0
        fun open() = object : ByteArrayInputStream(source) {
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, len).also { if (it > 0) read += it }
        }
        val known = memo.confirmed(uri, { stable }, ::open)
        assertEquals(expected(source), known)
        read = 0
        assertEquals(known, memo.confirmed(uri, { stable }, ::open))
        assertEquals(2 * 64 * 1024, read)
        assertEquals(1, memo.fullDigests)
    }

    @Test fun identicalEdgesInTheSameUriAreNotAProofForAnOpaqueProvider() {
        for (weak in listOf(
            stable.copy(revision = null), stable.copy(changeNanos = 0),
            stable.copy(revision = revision.copy(epoch = "")),
            stable.copy(revision = revision.copy(volume = "")),
            stable.copy(revision = revision.copy(generation = 0)),
        )) {
            val before = memo.confirmed(uri, { weak }, { source.inputStream() })!!
            val after = memo.confirmed(uri, { weak }, { replacement.inputStream() })!!
            assertEquals(expected(replacement), after)
            assertNotEquals(before, after)
            assertThrows(ExportSourceChangedException::class.java) { requireSameExportSource(before, after) }
        }
    }

    @Test fun eachOwnerOrRevisionComponentInvalidatesTheSampledShortcut() {
        for (next in listOf(
            stable.copy(revision = revision.copy(volume = "card")),
            stable.copy(revision = revision.copy(epoch = "rebuilt")),
            stable.copy(revision = revision.copy(generation = 12)),
            stable.copy(device = 3), stable.copy(inode = 8), stable.copy(changeNanos = 1000),
        )) {
            assertEquals(expected(source), memo.confirmed(uri, { stable }, { source.inputStream() }))
            val after = memo.confirmed(uri, { next }, { replacement.inputStream() })
            assertEquals(expected(replacement), after)
        }
    }

    @Test fun missingDescriptorOrGrantNeverAdmitsReusableEntries() {
        for (invalid in listOf(null, stable.copy(length = 0), stable.copy(device = 0), stable.copy(inode = 0))) {
            assertNull(memo.confirmed(uri, { invalid }, { error("do not open unknown source") }))
        }
        val known = memo.confirmed(uri, { stable }, { source.inputStream() })!!
        val denied = memo.confirmed(uri, { throw SecurityException(uri) }, { error("denied") })
        val error = assertThrows(ExportSourceChangedException::class.java) {
            requireSameExportSource(known, denied)
        }
        assertFalse(error.message.orEmpty().contains(uri))
        assertFalse(error.message.orEmpty().contains(known.first))
        assertEquals(expected(replacement), memo.confirmed(uri, { stable }, { replacement.inputStream() }))
        assertEquals(2, memo.fullDigests)
    }

    @Test fun shortOrMisreportedStreamIsNotAnIdentity() {
        val noHint = stable.copy(revision = null)
        assertNull(memo.confirmed(uri, { noHint }, { source.inputStream(0, 5) }))
        assertNull(memo.confirmed(uri, { noHint.copy(length = 12) }, { source.inputStream() }))
        assertNull(memo.confirmed(uri, { stable }, { null }))
        assertNull(memo.confirmed(uri, { stable }, { throw SecurityException(uri) }))
    }

    @Test fun interruptedFingerprintClosesTheReaderBeforeUsingPreviousBytes() {
        val before = memo.confirmed(uri, { stable }, { source.inputStream() })!!
        var closed = false
        var calls = 0
        val reader = object : ByteArrayInputStream(source) {
            override fun close() { closed = true; super.close() }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                calls++
                return super.read(b, off, 1)
            }
        }
        assertThrows(CancellationException::class.java) {
            memo.confirmed(uri, { stable }, { reader }) { calls >= 8 }
        }
        assertTrue(closed)
        assertEquals(8, calls)
        assertEquals(1, memo.fullDigests)
        requireSameExportSource(before, memo.confirmed(uri, { stable }, { source.inputStream() }))
    }

    @Test fun cancellationAfterStatOrWhileReadingAnUnversionedSourceIsNotACommit() {
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            memo.confirmed(uri, { cancelled = true; null }, { error("not reached") }) { cancelled }
        }
        cancelled = false
        var closed = false
        val reader = object : ByteArrayInputStream(source) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                cancelled = true
                return super.read(b, off, len)
            }
            override fun close() { closed = true; super.close() }
        }
        assertThrows(CancellationException::class.java) {
            memo.confirmed(uri, { stable.copy(revision = null) }, { reader }) { cancelled }
        }
        assertTrue(closed)
    }

    @Test fun changingTheGrantDuringAHitPreventsUsingOldBytes() {
        val known = memo.confirmed(uri, { stable }, { source.inputStream() })!!
        var calls = 0
        val after = memo.confirmed(uri, {
            if (++calls == 1) stable else throw SecurityException(uri)
        }, { source.inputStream() })
        assertNull(after)
        assertThrows(ExportSourceChangedException::class.java) { requireSameExportSource(known, after) }
    }

    @Test fun replacementDuringHashingCannotPublishAKeyForEitherPhoto() {
        val executor = Executors.newFixedThreadPool(2)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val stat = AtomicReference(stable)
        val opens = AtomicInteger()
        try {
            val old = executor.submit<Pair<String, Long>?> {
                memo.confirmed(uri, { stat.get() }, {
                    if (opens.incrementAndGet() == 2) {
                        started.countDown()
                        if (!resume.await(10, TimeUnit.SECONDS)) throw CancellationException()
                    }
                    source.inputStream()
                })
            }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            stat.set(stable.copy(revision = revision.copy(generation = 12)))
            val fresh = executor.submit<Pair<String, Long>?> {
                memo.confirmed(uri, { stat.get() }, { replacement.inputStream() })
            }.get(10, TimeUnit.SECONDS)
            assertEquals(expected(replacement), fresh)
            resume.countDown()
            assertNull(old.get(10, TimeUnit.SECONDS))
            assertEquals(fresh, memo.confirmed(uri, { stat.get() }, { replacement.inputStream() }))
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun firstAndLastReadDisagreementNeverAdmitsAFullDigest() {
        var count = 0
        val swapped = source.copyOf().also { it[0] = 55 }
        fun open(): InputStream = (if (++count == 3) swapped else source).inputStream()
        assertNull(memo.confirmed(uri, { stable }, ::open))
        assertEquals(expected(swapped), memo.confirmed(uri, { stable }, { swapped.inputStream() }))
    }
}

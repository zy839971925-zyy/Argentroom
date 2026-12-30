// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class RawCaptureRendezvousTest {
    private data class Metadata(val exposureNs: Long, val iso: Int)
    private val first = Metadata(10_000_000, 100)
    private val second = Metadata(40_000_000, 800)
    private fun raw()=RawCaptureRendezvous<Any,Metadata>()
    private fun no(reason:RawCaptureRendezvous.Refusal)=RawCaptureRendezvous.Match.Unavailable(reason)

    @Test fun exactSensorTimestampNotClosestPreview() {
        val r=raw(); val session=Any(); val t=r.arm(session)!!
        r.offer(session,99,1,System.nanoTime(),false,first)
        r.offer(session,100,2,System.nanoTime(),true,second)
        r.offer(session,101,3,System.nanoTime(),false,first)
        assertEquals(RawCaptureRendezvous.Match.Exact(100,2,second),r.await(t,100,0))
        assertEquals(0,r.retainedResultCountForTest())
        assertEquals(no(RawCaptureRendezvous.Refusal.CLOSED),r.await(t,99,0))
    }

    @Test fun missingExactTimestampNeverUsesNearest() {
        val r=raw();val s=Any();val t=r.arm(s)!!
        r.offer(s,999,2,System.nanoTime(),true,first)
        assertEquals(no(RawCaptureRendezvous.Refusal.TIMEOUT),r.await(t,1000,0))
        assertEquals(0,r.retainedResultCountForTest())
    }

    @Test fun oldSessionAndFrameFloorCannotMatch() {
        val r=raw();val old=Any();val current=Any();val t=r.arm(current,afterFrame=30)!!
        r.offer(old,100,31,System.nanoTime(),true,first)
        r.offer(current,100,30,System.nanoTime(),true,first)
        r.offer(current,100,31,System.nanoTime(),true,second)
        assertEquals(RawCaptureRendezvous.Match.Exact(100,31,second),r.await(t,100,0))
    }

    @Test fun duplicateDifferentResultIsAmbiguousEvenSameFrame() {
        val r=raw();val s=Any();val t=r.arm(s)!!
        r.offer(s,100,2,System.nanoTime(),true,first)
        r.offer(s,100,2,System.nanoTime(),true,first.copy())
        assertEquals(no(RawCaptureRendezvous.Refusal.AMBIGUOUS),r.await(t,100,0))
    }

    @Test fun duplicateIdenticalObjectIsIdempotent() {
        val r=raw();val s=Any();val t=r.arm(s)!!
        repeat(2){r.offer(s,100,2,System.nanoTime(),true,first)}
        assertEquals(RawCaptureRendezvous.Match.Exact(100,2,first),r.await(t,100,0))
    }

    @Test fun boundedPreviewEvictionKeepsActualStill() {
        val r=RawCaptureRendezvous<Any,Metadata>(previewCapacity=3,stillCapacity=2)
        val s=Any();val t=r.arm(s)!!
        r.offer(s,10,1,System.nanoTime(),true,second)
        repeat(100){r.offer(s,11L+it,2L+it,System.nanoTime(),false,first)}
        assertTrue(r.retainedResultCountForTest()<=5)
        assertEquals(RawCaptureRendezvous.Match.Exact(10,1,second),r.await(t,10,0))
    }

    @Test fun evictedTimestampCannotBeReinsertedByStaleDuplicate() {
        val r=RawCaptureRendezvous<Any,Metadata>(previewCapacity=2,stillCapacity=1)
        val s=Any();val t=r.arm(s)!!
        repeat(4){r.offer(s,10L+it,1L+it,System.nanoTime(),false,first)}
        r.offer(s,10,1,System.nanoTime(),true,second)
        assertEquals(no(RawCaptureRendezvous.Refusal.EVICTED),r.await(t,10,0))
    }

    @Test fun consecutiveShuttersCannotReuseMetadataOrCloseEachOther() {
        val r=raw();val session=Any();val a=r.arm(session,afterFrame=0)!!
        assertNull(r.arm(session))
        r.offer(session,10,1,System.nanoTime(),true,first)
        assertEquals(first,(r.await(a,10,0) as RawCaptureRendezvous.Match.Exact).result)
        val b=r.arm(session,afterFrame=1)!!
        r.close(a)
        r.offer(session,10,1,System.nanoTime(),true,first)
        r.offer(session,20,2,System.nanoTime(),true,second)
        assertEquals(second,(r.await(b,20,0) as RawCaptureRendezvous.Match.Exact).result)
    }

    @Test fun oldObserverTicketCannotOfferIntoNextShutterOfSameSession() {
        val r=raw();val s=Any();val firstTicket=r.arm(s)!!
        r.close(firstTicket)
        val next=r.arm(s)!!
        // The old callback reached the worker after the new arm; even same
        // physical session and timestamp cannot replace newly bound metadata.
        r.offer(s,120,2,System.nanoTime(),true,first,expectedTicket=firstTicket)
        r.offer(s,120,2,System.nanoTime(),true,second,expectedTicket=next)
        assertEquals(RawCaptureRendezvous.Match.Exact(120,2,second),r.await(next,120,0))
    }

    @Test fun expiredTicketCannotLeakIntoNewSession() {
        val clock=AtomicLong(1000)
        val r=RawCaptureRendezvous<Any,Metadata>(clock::get)
        val old=Any();val s=Any();val a=r.arm(old,ttlMs=1)!!
        clock.addAndGet(2_000_000)
        r.offer(old,100,2,clock.get(),true,first)
        assertEquals(no(RawCaptureRendezvous.Refusal.EXPIRED),r.await(a,100,0))
        val b=r.arm(s)!!;r.closeSession(old)
        r.offer(s,100,2,clock.get(),true,second)
        assertEquals(second,(r.await(b,100,0) as RawCaptureRendezvous.Match.Exact).result)
    }

    @Test fun actualCallbackCanArriveAfterImage() {
        val r=raw();val s=Any();val t=r.arm(s)!!
        val ready=CountDownLatch(1)
        val got=AtomicReference<RawCaptureRendezvous.Match<Metadata>>()
        val wait=thread{ready.countDown();got.set(r.await(t,20,600))}
        assertTrue(ready.await(1,TimeUnit.SECONDS))
        r.offer(s,20,2,System.nanoTime(),true,second)
        wait.join(1_500)
        assertFalse(wait.isAlive)
        assertEquals(RawCaptureRendezvous.Match.Exact(20,2,second),got.get())
    }

    @Test fun cancellationAndInterruptWakeWaitersWithoutLeaking() {
        val r=raw();val s=Any();val a=r.arm(s)!!
        val started=CountDownLatch(1);val result=AtomicReference<RawCaptureRendezvous.Match<Metadata>>()
        val t=thread{started.countDown();result.set(r.await(a,100,1000))}
        assertTrue(started.await(1,TimeUnit.SECONDS));r.close(a);t.join(1500)
        assertEquals(no(RawCaptureRendezvous.Refusal.CLOSED),result.get())
        assertEquals(0,r.retainedResultCountForTest())
        val b=r.arm(s)!!;val ready=CountDownLatch(1);val interrupted=AtomicBoolean(false)
        val t2=thread{ready.countDown();result.set(r.await(b,100,1000));interrupted.set(Thread.currentThread().isInterrupted)}
        assertTrue(ready.await(1,TimeUnit.SECONDS));t2.interrupt();t2.join(1500)
        assertEquals(no(RawCaptureRendezvous.Refusal.INTERRUPTED),result.get())
        assertTrue(interrupted.get());assertEquals(0,r.retainedResultCountForTest())
    }

    @Test fun exactlyOneTerminalAcrossConcurrentRawErrorRace() {
        repeat(200) {
            val gate=FreshCaptureCallbackGate()
            val go=CountDownLatch(1);val raw=AtomicBoolean();val error=AtomicBoolean()
            val a=thread{go.await();raw.set(gate.beginRaw())}
            val b=thread{go.await();error.set(gate.failBeforeRaw())}
            go.countDown();a.join();b.join()
            assertTrue(raw.get() xor error.get())
            assertEquals(raw.get(),gate.completeRaw())
            assertFalse(gate.beginRaw());assertFalse(gate.completeRaw());assertFalse(gate.failBeforeRaw())
            assertTrue(gate.beginCompanion());assertFalse(gate.beginCompanion())
        }
    }

    private fun directory(block:(File)->Unit) {
        val dir=Files.createTempDirectory("fresh-dng-proof").toFile().canonicalFile
        try {block(dir)} finally{dir.deleteRecursively()}
    }
    // Synthetic header for staging mechanics only; NOT a real RAW image.
    private val fixture=byteArrayOf(0x49,0x49,42,0,8,0,0,0,1,2,3,4,5)
    private fun hex(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}

    @Test fun privateCompleteIsDurableDigestAndNeverOverwritesOriginal()=directory{dir->
        val original=File(dir,"user-original.dng")
        original.writeBytes(byteArrayOf(22,33,44))
        val completed=FreshDngStageWriter.write(dir){it.write(fixture)} as FreshDngStage.Complete
        assertEquals(fixture.size.toLong(),completed.bytes)
        assertEquals(hex(fixture),completed.sha256)
        assertArrayEquals(fixture,completed.file.readBytes())
        assertTrue(completed.file.name.endsWith(".part"))
        assertArrayEquals(byteArrayOf(22,33,44),original.readBytes())
        val another=FreshDngStageWriter.write(dir){it.write(fixture)} as FreshDngStage.Complete
        assertNotEquals(completed.file,another.file)
    }

    @Test fun failureAfterBytesRetainsOnlyIncompleteOwnedStage()=directory{dir->
        val failure=FreshDngStageWriter.write(dir){out->out.write(fixture);throw IOException("simulated")}
        assertTrue(failure is FreshDngStage.Incomplete)
        val incomplete=failure as FreshDngStage.Incomplete
        assertArrayEquals(fixture,incomplete.file!!.readBytes())
        assertTrue(incomplete.file!!.name.endsWith(".part"))
    }

    @Test fun lowCapAndInvalidHeaderNeverBecomeComplete()=directory{dir->
        assertTrue(FreshDngStageWriter.write(dir,maxBytes=8){it.write(fixture)} is FreshDngStage.Incomplete)
        assertTrue(FreshDngStageWriter.write(dir){it.write(ByteArray(48))} is FreshDngStage.Incomplete)
    }

    @Test fun cancellationBeforeAndDuringWriteVsAfterSuccessfulEncoding()=directory{dir->
        val flag=AtomicBoolean(true)
        val before=FreshDngStageWriter.write(dir,cancelled=flag::get){fail("must not call encoder")}
        assertTrue(before is FreshDngStage.Incomplete);assertNull((before as FreshDngStage.Incomplete).file)
        flag.set(false)
        val during=FreshDngStageWriter.write(dir,cancelled=flag::get){out->
            out.write(fixture,0,8);flag.set(true);out.write(fixture,8,fixture.size-8)
        }
        assertTrue(during is FreshDngStage.Incomplete)
        assertEquals(8L,(during as FreshDngStage.Incomplete).file!!.length())
        flag.set(false)
        val after=FreshDngStageWriter.write(dir,cancelled=flag::get){out->out.write(fixture);flag.set(true)}
        assertTrue(after is FreshDngStage.Complete) // private, not a permission to publish
        assertArrayEquals(fixture,(after as FreshDngStage.Complete).file.readBytes())
    }

    @Test fun separateShotMetadataAndStageIdentity()=directory{dir->
        val r=raw();val s=Any()
        fun shot(ts:Long,frame:Long,m:Metadata):FreshDngStage.Complete{
            val ticket=r.arm(s,afterFrame=frame-1)!!
            r.offer(s,ts,frame,System.nanoTime(),true,m)
            val actual=(r.await(ticket,ts,0) as RawCaptureRendezvous.Match.Exact).result
            // The actual production adapter constructs a new native DngCreator
            // at this exact boundary. This host fake verifies ownership only.
            return FreshDngStageWriter.write(dir){out->
                out.write(fixture);out.write("${actual.exposureNs}:${actual.iso}".toByteArray())
            } as FreshDngStage.Complete
        }
        val a=shot(10,1,first);val b=shot(20,2,second)
        assertNotEquals(a.sha256,b.sha256);assertNotEquals(a.file,b.file)
        assertTrue(String(a.file.readBytes()).contains("10000000:100"))
        assertTrue(String(b.file.readBytes()).contains("40000000:800"))
    }
}

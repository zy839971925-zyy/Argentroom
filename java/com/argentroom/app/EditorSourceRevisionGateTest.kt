// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.export.ExportSourceChangedException
import com.argentroom.app.source.EditorSourceRevisionGate
import com.argentroom.app.source.SourceKind
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class EditorSourceRevisionGateTest {
    private val uri="content://fixture/photo"
    private val a="a".repeat(64) to 100L
    private val b="b".repeat(64) to 100L
    private fun EditorSourceRevisionGate.open()=checkNotNull(begin(uri,SourceKind.PHOTO))

    @Test fun failedOrOnlyStartedDecodeDoesNotPin(){
        val gate=EditorSourceRevisionGate()
        gate.open().checkBefore(a)
        assertNull(gate.expected(uri,SourceKind.PHOTO))
        gate.open().apply{checkBefore(b);confirm(b)}
        assertEquals(b,gate.expected(uri,SourceKind.PHOTO))
    }
    @Test fun confirmedSourceCannotSilentlyFollowDifferentOrMissingBytes(){
        val gate=EditorSourceRevisionGate()
        gate.open().apply{checkBefore(a);confirm(a)}
        repeat(1000){gate.open().apply{checkBefore(a);confirm(a)}}
        for(changed in listOf(b,null,a.first to 101L)){
            assertThrows(ExportSourceChangedException::class.java){gate.open().checkBefore(changed)}
            assertThrows(ExportSourceChangedException::class.java){gate.open().confirm(changed)}
        }
        assertEquals(a,gate.expected(uri,SourceKind.PHOTO))
        gate.open().apply{checkBefore(a);confirm(a)} // exact original restored
    }
    @Test fun unconfirmableInitialSourceStaysAnExplicitlyUnverifiedCompatibilityCase(){
        val gate=EditorSourceRevisionGate()
        gate.open().apply{checkBefore(null);confirm(null)}
        // Later metadata is not proof of the pixels originally presented.
        gate.open().apply{checkBefore(a);confirm(a)}
        assertNull(gate.expected(uri,SourceKind.PHOTO))
        gate.open().apply{checkBefore(b);confirm(b)}
        assertNull(gate.expected(uri,SourceKind.PHOTO))
    }
    @Test fun retirementAndKindChangeInvalidateOldWorkEvenForTheSameUri(){
        val gate=EditorSourceRevisionGate()
        val old=gate.open().also{it.confirm(a)}
        gate.retire()
        assertNull(gate.expected(uri,SourceKind.PHOTO))
        assertThrows(CancellationException::class.java){old.confirm(a)}
        val fresh=gate.open().also{it.confirm(b)}
        assertEquals(b,gate.expected(uri,SourceKind.PHOTO))
        checkNotNull(gate.begin(uri,SourceKind.RAW)).confirm(a)
        assertThrows(CancellationException::class.java){fresh.checkBefore(b)}
        assertNull(gate.expected(uri,SourceKind.PHOTO))
        assertEquals(a,gate.expected(uri,SourceKind.RAW))
        assertNull(gate.begin(null,SourceKind.DEMO))
        assertNull(gate.expected(uri,SourceKind.RAW))
    }
    @Test fun concurrentInitialDecodesCanOnlyConfirmOneByteRevision(){
        repeat(100){
            val gate=EditorSourceRevisionGate()
            val t1=gate.open();val t2=gate.open()
            t1.checkBefore(a);t2.checkBefore(b)
            val start=CountDownLatch(1)
            val won=AtomicInteger();val refused=AtomicInteger()
            val pair=listOf(t1 to a,t2 to b).map{(ticket,digest)->Thread{
                start.await()
                try{ticket.confirm(digest);won.incrementAndGet()}
                catch(_:ExportSourceChangedException){refused.incrementAndGet()}
            }.apply{start()}}
            start.countDown();pair.forEach{it.join()}
            assertEquals(1,won.get());assertEquals(1,refused.get())
            assertTrue(gate.expected(uri,SourceKind.PHOTO) in listOf(a,b))
        }
    }
}

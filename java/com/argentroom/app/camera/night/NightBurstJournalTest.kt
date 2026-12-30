// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import com.argentroom.app.camera.maxraw.RawBarrier
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Actual filesystem transactions on synthetic opaque bytes. RAW content
 * and DNG decoder parity have their separate real-public-file evidence. */
class NightBurstJournalTest {
    private val plan=NightBurstPlan(3,256,256,"8",11f,6,"0")
    private fun facts(t:Long)=NightExposureFrame(t,10_000_000,800,33_333_333,
        0f.toBits(),11f.toBits(),listOf(2f,1f,1f,2f).map(Float::toBits),List(18){if(it%2==0)0 else 1},true,true)
    private fun sha(a:ByteArray)=MessageDigest.getInstance("SHA-256").digest(a).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun original(journal:NightBurstJournal,index:Int,t:Long):NightBurstOriginal {
        val data=ByteArray((plan.pixels*2+100).toInt()){(it+index*19).toByte()}
        val file=journal.frame(index);assertTrue(file.createNewFile());file.writeBytes(data)
        return NightBurstOriginal(index,file,sha(data),data.size.toLong(),facts(t))
    }
    private fun withJournal(block:(NightBurstJournal)->Unit){
        val dir=Files.createTempDirectory("argent-night-proof").toFile()
        try{val journal=NightBurstJournal(dir,plan);journal.begin();block(journal)}
        finally{dir.deleteRecursively()}
    }
    @Test fun sameFrameExposureAndMonotonicIdentityRequired(){
        withJournal{j->
            val s=NightBurstSequence(plan)
            assertFalse(s.lock(facts(100).copy(aeLocked=false)))
            assertTrue(s.lock(facts(100)))
            assertFalse(s.lock(facts(100)))
            val one=original(j,0,101)
            assertFalse(s.accept(1,one.facts,one))
            assertTrue(s.accept(0,one.facts,one))
            assertFalse(s.accept(1,one.facts,one.copy(index=1)))
            val two=original(j,1,102)
            assertFalse(s.accept(1,two.facts.copy(iso=801),two.copy(facts=two.facts.copy(iso=801))))
            assertFalse(s.accept(1,two.facts.copy(gains=listOf(1,1,1,1)),two.copy(facts=two.facts.copy(gains=listOf(1,1,1,1)))))
            assertTrue(s.accept(1,two.facts,two))
            val three=original(j,2,103)
            assertTrue(s.accept(2,three.facts,three));assertEquals(3,s.complete()!!.size)
            s.abort();assertNull(s.complete());assertEquals(3,s.originals().size)
        }
    }
    @Test fun completeRecoveryRehashesEveryOriginal(){
        withJournal{j->
            val sources=(0 until 3).map{i->original(j,i,101L+i).also(j::seal)}
            assertNull(j.recoveredComplete())
            j.finish(sources,facts(100))
            val reopened=NightBurstJournal(j.directory,plan)
            assertEquals(sources,reopened.recoveredComplete())
            java.io.RandomAccessFile(j.frame(1),"rw").use{f->f.seek(71);f.writeByte(77)}
            assertNull(reopened.recoveredComplete())
            assertEquals(listOf(0,2),reopened.recoveredRetainedFiles().map{it.index})
            assertTrue("Damaged file is not automatically erased",j.frame(1).exists())
        }
    }
    @Test fun partialAndUnknown3aRetainPrivateSourceButCannotComplete(){
        withJournal{j->
            val a=original(j,0,101);j.seal(a)
            val b=original(j,1,102)
            j.retain(NightBurstRetained(b.index,b.file,b.sha256,b.bytes))
            val reopened=NightBurstJournal(j.directory,plan)
            assertEquals(listOf(0),reopened.recoveredOriginals().map{it.index})
            assertEquals(listOf(0,1),reopened.recoveredRetainedFiles().map{it.index})
            assertNull(reopened.recoveredComplete())
            assertTrue(runCatching{reopened.finish(listOf(a,b,a),facts(100))}.isFailure)
            // Unknown leftover bytes are not claimed as a verified input.
            j.frame(2).writeBytes(ByteArray(99))
            assertEquals(2,reopened.recoveredRetainedFiles().size)
            assertTrue(j.frame(2).exists())
        }
    }
    @Test fun noOverwriteOfSourceOrReceipt(){
        withJournal{j->
            val a=original(j,0,101);j.seal(a)
            val before=j.frame(0).readBytes()
            assertTrue(runCatching{j.seal(a.copy(sha256="0".repeat(64)))}.isFailure)
            assertArrayEquals(before,j.frame(0).readBytes())
            assertEquals(a,j.recoveredOriginals().single())
            assertTrue(j.directory.listFiles()!!.none{it.name.endsWith(".part")})
        }
    }
    @Test fun sequentialNativeBarrierDoesNotReleaseAfterIntermediateWrite(){
        val gate=RawBarrier();gate.beginOpen();gate.connected()
        gate.write(finalFrame=false);assertTrue(gate.writing);assertFalse(gate.stopping)
        assertFalse(gate.takeCompletion());gate.written();assertFalse(gate.takeCompletion())
        gate.write(finalFrame=false);gate.stop()
        // Device close can race the writer; both owners must release.
        gate.closed();assertFalse(gate.takeCompletion());gate.written()
        assertTrue(gate.takeCompletion());assertFalse(gate.takeCompletion())
    }
    @Test fun ordinaryNativeBarrierStillStopsAtSingleWrite(){
        val gate=RawBarrier();gate.beginOpen();gate.connected();gate.write()
        assertTrue(gate.stopping);gate.closed();assertFalse(gate.takeCompletion());gate.written();assertTrue(gate.takeCompletion())
    }
    @Test fun interruptedBetweenDngAndFrameReceiptRecoversOnlyPrivateBytes(){
        withJournal{j->
            val data=ByteArray((plan.pixels*2+100).toInt()){(it*3).toByte()}
            val stage=com.argentroom.app.camera.maxraw.MaxRawStaging(j.frame(0))
            stage.begin();stage.part.writeBytes(data)
            java.io.RandomAccessFile(stage.part,"rw").use{it.fd.sync()}
            stage.sealVerified(com.argentroom.app.camera.maxraw.RawSize(plan.width,plan.height),sha(data))
            assertEquals(j.frame(0),stage.publish(keepProof=true))
            assertTrue(stage.exists())
            val reopened=NightBurstJournal(j.directory,plan)
            val kept=reopened.recoveredRetainedFiles().single()
            assertEquals(sha(data),kept.sha256);assertArrayEquals(data,kept.file.readBytes())
            assertFalse(stage.exists());assertTrue(reopened.recoveredOriginals().isEmpty());assertNull(reopened.recoveredComplete())
        }
    }
    @Test fun linkedCompletionMustSyncAndBindReceiptBytesAndLock(){
        withJournal{j->
            val src=(0 until 3).map{i->original(j,i,101L+i).also(j::seal)}
            val fail=NightBurstJournal(j.directory,plan){throw java.io.IOException("injected fsync")}
            assertTrue(runCatching{fail.finish(src,facts(100))}.isFailure)
            assertNull(fail.recoveredComplete())
            val healthy=NightBurstJournal(j.directory,plan)
            assertEquals(src,healthy.recoveredComplete()) // actual re-sync and complete revalidation
            val rec=File(j.directory,"frame-01.properties")
            val p=java.util.Properties().apply{rec.inputStream().use{load(it)}}
            p.setProperty("duration","33000000");rec.outputStream().use{p.store(it,null)}
            assertEquals(3,healthy.recoveredOriginals().size)
            assertNull(healthy.recoveredComplete()) // metadata changed, not source pixels
        }
    }
    @Test fun frozenShutterSurvivesRestartAndCorruptRecipeCannotHideRealFrames(){
        val dir=Files.createTempDirectory("argent-night-recipe").toFile()
        try{
            val shutter="film=velvia\ngeometry=3.4\nseed=828".toByteArray()
            val journal=NightBurstJournal(dir,plan,shutter,"Argentroom_20261228_130000_001")
            journal.begin()
            val source=original(journal,0,101).also(journal::seal)
            val reopened=NightBurstJournal.open(dir)!!
            assertEquals(plan,reopened.plan);assertEquals(journal.captureStem,reopened.captureStem)
            assertArrayEquals(shutter,reopened.verifiedShutterFile()!!.readBytes())
            assertEquals(source.sha256,reopened.recoveredRetainedFiles().single().sha256)
            reopened.frozenShutter.writeText("film=changed")
            val afterDamage=NightBurstJournal.open(dir)!!
            assertNull(afterDamage.verifiedShutterFile())
            assertEquals(source.sha256,afterDamage.recoveredRetainedFiles().single().sha256)
            assertTrue(source.file.isFile)
        }finally{dir.deleteRecursively()}
    }
    @Test fun derivativeRequiresExactCompletedSourceGroupAndSeparateReceipt(){
        withJournal{j->
            val sources=(0 until 3).map{i->original(j,i,101L+i).also(j::seal)}
            val data=ByteArray((plan.pixels*2+299).toInt()){(it*17).toByte()}
            val file=File(j.directory,"merged-v2.dng").also{it.writeBytes(data)}
            val receipt=NightDngContract.NativeReceipt(sources.map{it.sha256},1,plan.width,plan.height,
                10_000L,plan.pixels/4,listOf(1 to 2,0 to 0,-1 to 0),sha(data))
            val derived=NightDngContract.Derived(file,sha(data),receipt.originals,1,plan.width,plan.height,2)
            // These are synthetic opaque storage bytes, not an imaging oracle.
            assertTrue(runCatching{j.recordDerivative(derived,receipt)}.isFailure)
            assertNull(j.recoveredDerivative())
            j.finish(sources,facts(100))
            assertTrue(runCatching{j.recordDerivative(derived,receipt.copy(originals=receipt.originals.reversed()))}.isFailure)
            assertTrue(runCatching{j.recordDerivative(derived,receipt.copy(shiftCells=listOf(1 to 2,1 to 0,-1 to 0)))}.isFailure)
            j.recordDerivative(derived,receipt)
            val reopened=NightBurstJournal.open(j.directory)!!
            assertEquals(derived,reopened.recoveredDerivative())
            assertTrue(runCatching{reopened.recordDerivative(derived,receipt)}.isFailure)
            assertArrayEquals(data,file.readBytes())
            file.appendText("corrupt")
            assertNull(reopened.recoveredDerivative())
            assertEquals(sources,reopened.recoveredOriginals())
            assertTrue(file.exists())
        }
    }
    @Test fun cancellationWhileHashingDoesNotPublishPartialProofOrDeleteOriginal(){
        withJournal{j->
            val source=original(j,0,101).also(j::seal)
            val before=source.file.readBytes()
            var checks=0
            assertTrue(runCatching{j.recoveredRetainedFiles{if(++checks>=2)throw InterruptedException("cancel")}}.isFailure)
            assertArrayEquals(before,source.file.readBytes())
            assertEquals(source.sha256,j.recoveredRetainedFiles().single().sha256)
            assertNull(j.recoveredDerivative())
        }
    }

}

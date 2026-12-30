// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** Actual immutable UI handoff; synthetic camera-id observations, not a HAL test. */
class FinderOpticsHandoffTest {
    private class Queue {
        private val callbacks=ArrayDeque<()->Unit>()
        var highWater=0;private set
        @Synchronized fun post(block:()->Unit):Boolean {
            callbacks.addLast(block)
            highWater=maxOf(highWater,callbacks.size)
            return true
        }
        @Synchronized private fun poll()=callbacks.pollFirst()
        fun drain(){while(true)(poll()?:return).invoke()}
    }
    private fun frame(id:String?,zoom:Float=1f,receipt:String?=null,parent:String="public-group",
        focal:Float?=5.56f,index:Int?=0)=CameraOpticsObservation(id,focal,zoom,index,receipt,parent)

    @Test fun pausedMainReceivesNewestWhileShutterHasImmediateWitness(){
        val queue=Queue();val seen=mutableListOf<FinderOpticsWitness>()
        val stream=FinderOpticsHandoff(19L,null,queue::post,seen::add)
        assertNull(stream.latest())
        for(i in 1..1000)assertTrue(stream.offer(frame("primary",1f+i/1000f,index=i)))
        val final=frame("primary",2f,index=1000)
        assertEquals(FinderOpticsWitness(19L,final,0L),stream.latest())
        assertEquals(1,queue.highWater);assertTrue(seen.isEmpty())
        queue.drain()
        assertEquals(listOf(FinderOpticsWitness(19L,final,0L)),seen)
        repeat(30){assertTrue(stream.offer(final))}
        queue.drain();assertEquals(1,seen.size)
        val latest=frame("primary",2.1f,index=-3)
        assertTrue(stream.offer(latest))
        assertEquals(latest,stream.latest()?.observation)
        queue.drain();assertEquals(latest,seen.last().observation)
        assertEquals(1,queue.highWater)
    }

    @Test fun rapidPhysicalRoundTripPreservesInvalidationWithoutInventingUnknown(){
        val queue=Queue();val seen=mutableListOf<FinderOpticsWitness>()
        val stream=FinderOpticsHandoff(34L,null,queue::post,seen::add)
        stream.offer(frame("primary"));queue.drain()
        stream.offer(frame(null,focal=null))
        assertEquals(0L,stream.latest()?.physicalTransitions)
        stream.offer(frame("tele",3.15f,focal=17.1f))
        stream.offer(frame(null,3f,index=null,focal=null))
        stream.offer(frame("primary",1f))
        assertEquals(2L,stream.latest()?.physicalTransitions)
        stream.offer(frame(null,1f,focal=null))
        assertEquals(2L,stream.latest()?.physicalTransitions)
        queue.drain()
        assertEquals(2,seen.size)
        assertNull(seen.last().observation.physicalId)
        assertEquals(2L,seen.last().physicalTransitions)
        stream.offer(frame("primary"));queue.drain()
        assertEquals(2L,seen.last().physicalTransitions)
    }

    @Test fun pinnedIdentityDoesNotConfuseLogicalActiveWithPhysicalOutput(){
        val queue=Queue();val seen=mutableListOf<FinderOpticsWitness>()
        val stream=FinderOpticsHandoff(7L,"wide",queue::post,seen::add)
        stream.offer(frame("wide",receipt="wide"))
        stream.offer(frame("primary",receipt="primary"))
        stream.offer(frame("wide",receipt=null))
        stream.offer(frame("wide",receipt="wide"))
        assertEquals(0L,stream.latest()?.physicalTransitions)
        queue.drain();assertEquals(1,seen.size)
        assertEquals("wide",seen.single().observation.physicalOutputResultId)
        assertEquals(0L,seen.single().physicalTransitions)
    }

    @Test fun closedGenerationRejectsConcurrentLateCallbackAndCannotPublish(){
        val queue=Queue();val seen=mutableListOf<FinderOpticsWitness>()
        val old=FinderOpticsHandoff(6L,null,queue::post,seen::add)
        val secondReady=CountDownLatch(1);val resumeLate=CountDownLatch(1)
        val worker=Executors.newSingleThreadExecutor()
        try{
            val future=worker.submit<Boolean>{
                assertTrue(old.offer(frame("primary")));secondReady.countDown()
                assertTrue(resumeLate.await(5,TimeUnit.SECONDS))
                old.offer(frame("tele",3f))
            }
            assertTrue(secondReady.await(5,TimeUnit.SECONDS))
            old.close();assertNull(old.latest())
            val next=FinderOpticsHandoff(7L,"wide",queue::post,seen::add)
            val final=frame("wide",.646f,receipt="wide",focal=1.6f)
            assertTrue(next.offer(final))
            resumeLate.countDown();assertFalse(future.get(5,TimeUnit.SECONDS))
            queue.drain();assertEquals(listOf(FinderOpticsWitness(7L,final,0L)),seen)
            next.close();assertNull(next.latest())
        }finally{resumeLate.countDown();worker.shutdownNow()}
    }

    @Test fun fourProducersCannotFloodOrRewindTheFinalObservation(){
        val queue=Queue();val seen=mutableListOf<FinderOpticsWitness>()
        val stream=FinderOpticsHandoff(23L,null,queue::post,seen::add)
        val pool=Executors.newFixedThreadPool(4)
        try{
            val tasks=(0..3).map{w->pool.submit{
                repeat(2500){assertTrue(stream.offer(frame("primary",1f+(w*2500+it)/10000f)))}
            }}
            tasks.forEach{it.get(10,TimeUnit.SECONDS)}
            val final=frame("primary",2.125f,index=2)
            assertTrue(stream.offer(final));assertEquals(final,stream.latest()?.observation)
            queue.drain();assertEquals(listOf(FinderOpticsWitness(23L,final,0L)),seen)
            assertEquals(1,queue.highWater)
        }finally{pool.shutdownNow()}
    }

    @Test fun failedUiPostingNeverErasesActualEvidenceAndCanRetryIdenticalSample(){
        val queue=Queue();val seen=mutableListOf<FinderOpticsWitness>();var fail=true
        val stream=FinderOpticsHandoff(51L,null,{block->!fail&&queue.post(block)},seen::add)
        val sample=frame("main",1.4f,index=-2)
        assertFalse(stream.offer(sample));assertEquals(sample,stream.latest()?.observation)
        fail=false
        assertTrue(stream.offer(sample));queue.drain()
        assertEquals(listOf(FinderOpticsWitness(51L,sample,0L)),seen)
        stream.close()
        assertFalse(stream.offer(sample));assertNull(stream.latest())
    }
}

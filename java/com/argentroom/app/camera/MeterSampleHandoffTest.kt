// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class MeterSampleHandoffTest {
    private class Queue {
        private val callbacks = ArrayDeque<() -> Unit>()
        var highWater = 0; private set
        @Synchronized fun post(block: () -> Unit): Boolean {
            callbacks.addLast(block)
            highWater = maxOf(highWater,callbacks.size)
            return true
        }
        @Synchronized private fun poll(): (() -> Unit)? = callbacks.pollFirst()
        fun drain() { while (true) (poll() ?: return).invoke() }
    }

    @Test fun aBlockedMainThreadKeepsOnlyTheLatestSample() {
        val queue=Queue();val delivered=mutableListOf<Int>()
        val stream=MeterSampleHandoff(queue::post,delivered::add)
        assertNull(stream.beginSample())
        stream.setVisible(true)
        val ticket=stream.beginSample()!!
        for (i in 1..1000) assertTrue(stream.offer(ticket,i))
        assertEquals(1,queue.highWater);assertTrue(delivered.isEmpty())
        queue.drain();assertEquals(listOf(1000),delivered)
        assertTrue(stream.offer(ticket,1001));queue.drain();assertEquals(listOf(1000,1001),delivered)
    }

    @Test fun hiddenAndReopenedMonitorRejectsOldCaptureAndQueuedFrame() {
        val queue=Queue();val delivered=mutableListOf<Int>()
        val stream=MeterSampleHandoff(queue::post,delivered::add)
        stream.setVisible(true);val old=stream.beginSample()!!
        assertTrue(stream.offer(old,1))
        stream.setVisible(false);assertNull(stream.beginSample())
        stream.setVisible(true);val fresh=stream.beginSample()!!
        assertNotEquals(old,fresh);assertFalse(stream.offer(old,2))
        assertTrue(stream.offer(fresh,3));queue.drain()
        assertEquals(listOf(3),delivered);assertEquals(1,queue.highWater)
    }

    @Test fun replacingLensOrStoppingCameraRevokesAllOldCallbacks() {
        val queue=Queue();val delivered=mutableListOf<Int>()
        val old=MeterSampleHandoff(queue::post,delivered::add)
        old.setVisible(true);val oldTicket=old.beginSample()!!
        assertTrue(old.offer(oldTicket,1));old.close()
        old.setVisible(true);assertNull(old.beginSample());assertFalse(old.offer(oldTicket,2))
        val replacement=MeterSampleHandoff(queue::post,delivered::add)
        replacement.setVisible(true);assertTrue(replacement.offer(replacement.beginSample()!!,3))
        queue.drain();assertEquals(listOf(3),delivered)
    }

    @Test fun parallelProducerPressureRemainsBoundedAndLatestWins() {
        val queue=Queue();val delivered=mutableListOf<Int>()
        val stream=MeterSampleHandoff(queue::post,delivered::add)
        stream.setVisible(true);val ticket=stream.beginSample()!!
        val workers=Executors.newFixedThreadPool(4)
        try {
            val futures=(0 until 4).map { worker -> workers.submit {
                repeat(2500){assertTrue(stream.offer(ticket,worker*2500+it))}
            } }
            futures.forEach { it.get(10,TimeUnit.SECONDS) }
            assertTrue(stream.offer(ticket,10001));queue.drain()
            assertEquals(listOf(10001),delivered);assertEquals(1,queue.highWater)
        } finally { workers.shutdownNow() }
    }

    @Test fun failedUiPostDoesNotStrandFutureDelivery() {
        val queue=Queue();var fail=true;val delivered=mutableListOf<Int>()
        val stream=MeterSampleHandoff<Int>({ runnable -> if(fail) false else queue.post(runnable) },delivered::add)
        stream.setVisible(true);val ticket=stream.beginSample()!!
        assertFalse(stream.offer(ticket,1));fail=false
        assertTrue(stream.offer(ticket,2));queue.drain();assertEquals(listOf(2),delivered)
    }
}

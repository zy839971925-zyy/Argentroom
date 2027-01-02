// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.update.*
import org.junit.Assert.*
import org.junit.Test

class UpdateTransferPublicationTest {
    @Test fun delayedIdleCannotResurrectDiscardedPrefixOrOverwriteNewTransferRate() {
        var now=0L
        val meter=TransferMeter(100,{now})
        val publication=ActiveTransferProgress(UpdateStage.Downloading(0f,total=100))
        val delivered=mutableListOf<UpdateStage.Downloading>()
        fun publish(s:TransferMeter.Sample)=publication.record(s){delivered+=it}
        now=500_000_000L;val first=requireNotNull(meter.record(80))
        publish(first)
        now=2_000_000_000L;val delayedIdle=requireNotNull(meter.pollIdle())
        now=2_001_000_000L;val reset=meter.restart()
        publish(reset)
        now=2_501_000_000L;val fresh=requireNotNull(meter.record(20))
        publish(fresh)
        // An unrelated I/O/main scheduling order, not a new download.
        publish(delayedIdle);publish(first);publish(reset)
        assertEquals(listOf(80L,0L,20L),delivered.map{it.received})
        assertEquals(40L,delivered.last().bytesPerSecond)
        publication.reveal{assertSame(delivered.last(),it)}
    }

    @Test fun freshLowerProgressCanArriveBeforeItsResetNotification() {
        var now=0L
        val meter=TransferMeter(100,{now})
        val publication=ActiveTransferProgress(UpdateStage.Downloading(0f,total=100))
        now=500_000_000L;val old=requireNotNull(meter.record(90))
        publication.record(old){}
        now=1_000_000_000L;val reset=meter.restart()
        now=1_500_000_000L;val fresh=requireNotNull(meter.record(5))
        val received=mutableListOf<Long>()
        publication.record(fresh){received+=it.received}
        publication.record(reset){received+=it.received}
        assertEquals(listOf(5L),received)
        publication.reveal{assertEquals(5L,it.received)}
        // A different asset's sample is never part of this transfer.
        val foreign=TransferMeter(101,{now})
        repeat(4) { i ->
            now+=500_000_000L
            val sample=requireNotNull(foreign.record((i+1L)*8))
            publication.record(sample){fail("foreign transfer published")}
        }
    }

    @Test fun hiddenProgressAndOpeningAreOrderedAndNoLostSampleIsRequiredToWakeTheUi() {
        var now=0L
        val meter=TransferMeter(100,{now})
        val publication=ActiveTransferProgress(UpdateStage.Downloading(0f,total=100))
        now=500_000_000L
        publication.record(requireNotNull(meter.record(50))){} // dialog closed
        var shown=0L
        publication.reveal{shown=it.received}
        assertEquals(50L,shown)
        now=2_000_000_000L
        val idle=requireNotNull(meter.pollIdle())
        publication.record(idle){shown=it.received;assertEquals(0L,it.bytesPerSecond)}
        assertEquals(50L,shown)
        publication.reveal { assertEquals(50L,it.received);assertEquals(0L,it.bytesPerSecond) }
    }
}

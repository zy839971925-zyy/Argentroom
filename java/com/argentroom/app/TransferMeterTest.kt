// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.update.TransferMeter
import com.argentroom.app.update.confirmedTransferFraction
import org.junit.Assert.*
import org.junit.Test

class TransferMeterTest {
    @Test fun stallReportsZeroAndResumedBytesResumeRate() {
        var now = 0L
        val meter = TransferMeter(1000, { now })
        now = 500_000_000
        assertEquals(200L, requireNotNull(meter.record(100)).bytesPerSecond)
        now = 2_000_000_000
        assertEquals(0L, requireNotNull(meter.pollIdle()).bytesPerSecond)
        assertNull(meter.pollIdle())
        now = 2_500_000_000
        assertEquals(200L, requireNotNull(meter.record(200)).bytesPerSecond)
    }

    @Test fun realByteDeltasMeasuredEvenWithoutPercentChange() {
        var now = 0L
        val meter = TransferMeter(100_000_000, { now })
        now = 100_000_000
        assertNull(meter.record(50_000))
        now = 500_000_000
        val first = requireNotNull(meter.record(250_000))
        assertEquals(500_000L, first.bytesPerSecond)
        now = 1_000_000_000
        val second = requireNotNull(meter.record(500_000))
        assertEquals(500_000L, second.bytesPerSecond)
        assertEquals((first.fraction * 100).toInt(), (second.fraction * 100).toInt())
        assertNull(meter.record(1))
        assertNull(meter.record(100_000_001))
        now = 1_020_000_000
        assertEquals(1f, requireNotNull(meter.record(100_000_000)).fraction, 0f)
    }

    @Test fun ordinalSurvivesRestartAndLastByteNeverRoundsUpToFull() {
        var now=0L
        val total=67_108_864L
        val meter=TransferMeter(total,{now})
        now=500_000_000L
        val almost=requireNotNull(meter.record(total-1))
        assertEquals(1f,((total-1).toDouble()/total).toFloat(),0f)
        assertTrue(almost.fraction<1f)
        assertTrue(almost.fraction.toDouble()<=(total-1).toDouble()/total)
        now=2_000_000_000L
        val idle=requireNotNull(meter.pollIdle())
        val reset=meter.restart()
        now=2_500_000_000L
        val final=requireNotNull(meter.record(total))
        assertTrue(almost.ordinal<idle.ordinal&&idle.ordinal<reset.ordinal&&reset.ordinal<final.ordinal)
        assertEquals(1f,final.fraction,0f)
        assertTrue(confirmedTransferFraction(Long.MAX_VALUE-1,Long.MAX_VALUE)<1f)
        for(bytes in 0L..10_000L) {
            val fraction=confirmedTransferFraction(bytes,10_001L)
            assertTrue(fraction.toDouble()<=bytes.toDouble()/10_001L)
        }
    }
}

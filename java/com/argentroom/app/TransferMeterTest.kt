// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.update.TransferMeter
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
}

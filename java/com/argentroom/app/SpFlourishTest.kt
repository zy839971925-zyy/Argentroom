// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.silverphase.SpFlourish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reveal cadence is honest: monotonic, complete at the end, bounded in length. */
class SpFlourishTest {
    @Test fun revealIsMonotonicAndCompletes() {
        val n = 14
        for (i in 0 until n) {
            var last = 0f
            for (step in 0..100) {
                val a = SpFlourish.revealAlpha(i, n, step / 100f)
                assertTrue("char $i went backwards at $step", a >= last)
                last = a
            }
            assertEquals(1f, SpFlourish.revealAlpha(i, n, 1f), 0f)
            assertEquals(0f, SpFlourish.revealAlpha(i, n, 0f), 0f)
        }
        // Earlier characters always lead later ones.
        assertTrue(SpFlourish.revealAlpha(0, n, .3f) >= SpFlourish.revealAlpha(n - 1, n, .3f))
    }

    @Test fun revealLengthIsCapped() {
        assertEquals(SpFlourish.REVEAL_BASE_MS, SpFlourish.revealMillis(0))
        assertEquals(SpFlourish.REVEAL_MAX_MS, SpFlourish.revealMillis(10_000))
    }
}

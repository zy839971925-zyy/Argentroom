// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.RenderStorageBudget as Budget
import org.junit.Assert.*
import org.junit.Test

class RenderStorageBudgetTest {
    @Test fun largeDimensionsCannotWrapIntoAdmissiblePositiveSizes() {
        assertNull(Budget.rgbBytes(Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(Budget.sceneBytes(Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(Budget.rgbBytes(0, 4))
        assertEquals(108L, Budget.rgbBytes(3,3))
        assertEquals(36L, Budget.sceneBytes(3,3))
        assertNull(Budget.rgbBytes(12_000, 9_000))
    }
    @Test fun floatRenderAndOptionalTapCannotSpendTheReservedStageSpace() {
        val bytes = requireNotNull(Budget.rgbBytes(8_000, 6_000))
        val exact = Budget.RESERVE_BYTES + 2 * bytes
        assertTrue(Budget.fits(bytes, exact)); assertFalse(Budget.fits(bytes, exact - 1))
        assertFalse(Budget.fits(bytes + requireNotNull(Budget.sceneBytes(2000,1500)), exact))
        assertFalse(Budget.fits(Budget.MAX_BYTES + 1, Long.MAX_VALUE))
        assertFalse(Budget.fits(1, Long.MIN_VALUE))
    }
}

/* Argentroom · safe phone sheet geometry. GPLv3. */
package com.argentroom.app

import androidx.compose.ui.unit.Density
import com.argentroom.app.silverphase.phonePanelLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCanvasFitTest {
    @Test fun sheetLeavesAUsefulPhotoWithoutGivingUpItsScrollableRow() {
        for (scale in listOf(1f, 1.5f, 2.625f, 4f)) with(Density(scale)) {
            fun limit(maximum: Int, room: Int) = phonePanelLimit(maximum * scale, room * scale) / scale
            assertEquals(520f, limit(520, 649), 0.001f) // unchanged on a tall phone
            assertEquals(301f, limit(432, 385), 0.001f) // large text with two-line status
            for (cap in listOf(1, 136, 176, 432, 520)) {
                var previous = 0f
                for (available in -10..950) {
                    val actual = limit(cap, available)
                    assertTrue("sheet moves monotonically as the keyboard folds", actual >= previous)
                    assertTrue(actual in minOf(cap, 129).toFloat()..cap.toFloat())
                    if (available >= 213) assertTrue(available - actual >= 84)
                    if (available >= 185) assertTrue(available - actual >= 56)
                    if (available >= 260) assertTrue(actual >= minOf(cap, 176))
                    previous = actual
                }
            }
        }
    }
}

/*
 * Argentroom for Android — tests for slider numeric-entry parsing. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Covers parseSliderInput (Sliders.kt): the pure parse/clamp/snap behind the
 * Lightroom-style "tap the number to type a value" affordance on EnhancedSlider.
 */
package com.argentroom.app

import com.argentroom.app.ui.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SliderInputTest {

    private val r = 0f..10f
    private val rNeg = -100f..100f

    @Test
    fun parsesPlainDecimal() {
        assertEquals(1.5f, parseSliderInput("1.5", r, 0f)!!, 1e-6f)
    }

    @Test
    fun toleratesWhitespacePlusAndComma() {
        assertEquals(3f, parseSliderInput("  +3 ", r, 0f)!!, 1e-6f)
        assertEquals(2.5f, parseSliderInput("2,5", r, 0f)!!, 1e-6f)
    }

    @Test
    fun acceptsNegativeWithinRange() {
        assertEquals(-4f, parseSliderInput("-4", rNeg, 0f)!!, 1e-6f)
    }

    @Test
    fun clampsToRange() {
        assertEquals(10f, parseSliderInput("99", r, 0f)!!, 1e-6f)
        assertEquals(0f, parseSliderInput("-99", r, 0f)!!, 1e-6f)
    }

    @Test
    fun snapsToStep() {
        assertEquals(2f, parseSliderInput("1.6", r, 1f)!!, 1e-6f)
        assertEquals(1f, parseSliderInput("1.2", r, 1f)!!, 1e-6f)
    }

    @Test
    fun phoneKeysHandleWideAndLocalizedDigitsButNeverGuessGrouping() {
        assertEquals(-1.25f, parseSliderInput(" －１．２５ ", rNeg, 0f, clamp = false))
        assertEquals(2.5f, parseSliderInput("＋２，５", rNeg, 0f))
        assertEquals(-1.25f, parseSliderInput("−١٫٢٥", rNeg, 0f))
        assertEquals(-1.5f, parseSliderInput("-1.5e0", rNeg, 0f))
        assertEquals(10f, parseSliderInput("10", r, 1f, clamp = false))
        for (text in listOf("+-2", "1 000", "1,2.5", "3,2,3", "0x2p2", "2f", "11", "-1", "1e300")) {
            assertNull(text, parseSliderInput(text, r, 1f, clamp = false))
        }
        assertEquals("-2.5", toggledNumber("＋2.5").text)
        assertEquals("1,5", toggledNumber(" −1,5 ").text)
        assertEquals("-", toggledNumber("").text)
        assertEquals("0,00", "-0,00".unsignedZero())
        assertEquals("-0,01", "-0,01".unsignedZero())
    }

    @Test
    fun rejectsNonNumbers() {
        assertNull(parseSliderInput("", r, 0f))
        assertNull(parseSliderInput("abc", r, 0f))
        assertNull(parseSliderInput("NaN", r, 0f))
        assertNull(parseSliderInput("Infinity", r, 0f))
    }
}

/* Phone editor gesture, ruler and material invariants. GPL-3.0-or-later. */
package com.argentroom.app

import com.argentroom.app.silverphase.SpRailGesture
import com.argentroom.app.silverphase.SpRulerScale
import com.argentroom.app.silverphase.SpStockSearch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.random.Random

class SpPhoneInteractionTest {
    private fun rail(rtl: Boolean = false) = SpRailGesture(350, 56, 7, rtl)
    private fun SpRailGesture.at(
        x: Float, y: Float = 25f, width: Int = 350, height: Int = 56,
        primary: Boolean = true, consumed: Boolean = false,
    ) = sample(x, y, width, height, primary, consumed)

    @Test fun releasePositionIncludingFastSwipeAndRtl() {
        for (rtl in listOf(false, true)) {
            val rail = rail(rtl)
            for (i in 0..6) assertEquals(if (rtl) 6 - i else i, rail.at(i * 50f))
            assertEquals(if (rtl) 6 else 0, rail.at(-4f))
            assertEquals(if (rtl) 0 else 6, rail.at(352f))
            assertEquals(3, rail.at(175f))
        }
    }

    @Test fun cancelledGestureCannotCommitOnReturn() {
        val cases: List<(SpRailGesture) -> Int?> = listOf(
            { it.at(5f, y = -100f) }, { it.at(5f, y = 180f) },
            { it.at(5f, primary = false) }, { it.at(5f, consumed = true) },
            { it.at(5f, width = 700) }, { it.at(5f, height = 112) }, { it.at(Float.NaN) },
        )
        for (cancel in cases) {
            val rail = rail()
            assertEquals(0, rail.at(5f))
            assertNull(cancel(rail))
            assertNull(rail.at(250f))
        }
        assertEquals(5, rail().at(250f))
    }

    @Test fun tickStreamMatchesSortedReference() {
        val random = Random(800)
        val values = listOf(.0001, .01, .1, 1.0 / 3, .5, 1.0, 2.5, 5.0, 100.0)
        repeat(2000) { i ->
            val step = values[i % values.size]
            val lo = random.nextDouble(-40.0, 0.0) * step
            val hi = if (i % 29 == 0) lo else lo + random.nextDouble(1.0, 120.0) * step
            val anchor = when (i % 5) {
                0 -> lo
                1 -> hi
                2 -> 0.0
                else -> lo + random.nextDouble(-1.0, 1.0) * (hi - lo)
            }
            val start = lo + random.nextDouble(-30.0, 90.0) * step
            val end = start + random.nextDouble(1.0, 56.0) * step
            val major = SpRulerScale.majorStep(step)
            val marks = listOf(lo, hi, anchor).filter { it in lo..hi }.distinct()
            val reference = mutableListOf<Pair<Double, Boolean>>()
            val first = ceil(maxOf(lo, start) / step - 1e-9).toInt()
            val last = floor(minOf(hi, end) / step + 1e-9).toInt()
            for (n in first..last) {
                val v = n * step
                if (marks.none { abs(it - v) < step * .45 }) {
                    reference += v to (abs(v / major - round(v / major)) < 1e-7)
                }
            }
            marks.filter { it in start..end }.forEach { reference += it to true }
            val actual = mutableListOf<Pair<Double, Boolean>>()
            SpRulerScale.forEachTick(start, end, lo, hi, step, anchor, major) { v, m -> actual += v to m }
            assertEquals(reference.sortedBy { it.first }, actual)
        }
    }

    @Test fun typedEntriesRemainFiniteAndInRange() {
        fun parse(s: String) = SpRulerScale.parseEntry(s, -1.5, 2.0)
        assertEquals(-1.5, parse(" −1,5 "))
        assertEquals(2.0, parse("2.00"))
        assertEquals(0.25, parse(".25"))
        assertEquals(-.75, parse("－０．７５"))
        assertNull(parse("0x1p-1"))
        for (text in listOf("", "-", "2.001", "-1,6", "NaN", "Infinity", "1.2.3")) assertNull(parse(text))
    }

    @Test fun multilingualSearchIncludesRatesAndKinds() {
        val pushed = SpStockSearch("kodak_portra_800_push1", "Kodak Portra 800 (Push 1)", "ISO 800 · EI 1600", false, false, false)
        val bw = SpStockSearch("kodak_tri_x_400", "Kodak Tri-X 400", "ISO 400", false, false, true)
        val reversal = SpStockSearch("fujifilm_velvia_100", "Fujifilm Velvia 100", "ISO 100", false, true, false)
        for (s in listOf("柯达 Portra800", "ＥＩ１６００ 负片", "ISO800", "Push 1", "   ")) {
            assertTrue(s, pushed.matches(SpStockSearch.tokens(s)))
        }
        assertTrue(bw.matches(SpStockSearch.tokens("黑白 trix")))
        assertTrue(reversal.matches(SpStockSearch.tokens("反转 富士 100")))
        assertFalse(bw.matches(SpStockSearch.tokens("富士")))
        assertFalse(reversal.matches(SpStockSearch.tokens("黑白")))
        assertFalse(pushed.matches(SpStockSearch.tokens("EI3200")))
        assertFalse(pushed.matches(SpStockSearch.tokens("---")))
    }

    @Test fun everyBundledMaterialCanBeFoundByDisplayNameAndStableId() {
        val asset = "src/main/assets/silverphase/stock_catalog.json"
        val file = File(asset).takeIf { it.exists() } ?: File("app/$asset")
        val stocks = JSONObject(file.readText()).getJSONArray("stocks")
        assertTrue(stocks.length() >= 34)
        repeat(stocks.length()) {
            val o = stocks.getJSONObject(it)
            val id = o.getString("id")
            val name = o.getString("name")
            val search = SpStockSearch(id, name, null, o.optString("stage") == "printing",
                o.optString("type") == "positive", o.optString("channelModel") == "bw")
            assertTrue(id, search.matches(SpStockSearch.tokens(id)))
            assertTrue(name, search.matches(SpStockSearch.tokens(name)))
        }
    }
}

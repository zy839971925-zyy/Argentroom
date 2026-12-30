/*
 * Argentroom for Android — unit tests for the slide/reversal predicate (slide-mode UX §6e). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * StockCatalog's catalog load needs an Android AssetManager, but the slide-detection rule itself is
 * pure (groupId == the reversal group), so it's checkable on the plain JVM via a constructed entry.
 * A second test reads the real catalog.json (org.json on the test classpath) so the const + rule
 * stay grounded in the shipped data — if the group were renamed, Slide mode would silently never fire.
 */
package com.argentroom.app

import com.argentroom.app.editor.*
import com.argentroom.app.look.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StockCatalogTest {

    private fun entry(group: String) = StockEntry(
        id = "x", displayName = "X", manufacturer = "", groupId = group, kind = "film",
        iso = 100, balance = null, summary = "", order = 0,
    )

    @Test
    fun reversalGroupIsSlide() {
        assertTrue(entry(StockCatalog.GROUP_COLOR_REVERSAL).isReversal())
        assertTrue(entry("color_reversal").isReversal())
    }

    @Test
    fun negativeAndPrintGroupsAreNotSlide() {
        assertFalse(entry("color_negative").isReversal())
        assertFalse(entry("motion_picture_negative").isReversal())
        assertFalse(entry("print_paper").isReversal())
        assertFalse(entry("").isReversal())
    }

    @Test
    fun outputCardReflectsExplicitOverrideAndScanPrecedence() {
        for (di in listOf(false, true)) {
            assertEquals(StockOutput.POSITIVE_SCAN, stockOutput(true, true, di))
            assertEquals(StockOutput.PRINT, stockOutput(true, false, di))
            assertEquals(StockOutput.DIRECT_SCAN, stockOutput(false, true, di))
        }
        assertEquals(StockOutput.DIGITAL_INTERMEDIATE, stockOutput(false, false, true))
        assertEquals(StockOutput.PRINT, stockOutput(false, false, false))
    }

    @Test
    fun showBoxSpeedAndRatedIndexWithoutChangingTheExposure() {
        assertEquals("ISO 800 · EI 1600", stockSpeedLabel("kodak_portra_800_push1", 800.0, "ISO"))
        assertEquals("ISO 800 · EI 3200",
            entry("color_negative").copy(id = "kodak_portra_800_push2", iso = 3200).specLine())
        assertEquals("EI 500", entry("motion_picture_negative").copy(iso = 500).specLine())
        assertEquals("ISO 800 · tungsten",
            entry("color_negative").copy(id = "cinestill_800t", iso = 800, balance = "tungsten").specLine())
        assertEquals("", entry("print_paper").copy(iso = null).specLine())
    }

    @Test
    fun phoneAndWideSpeedLabelsAgreeForEveryStock() {
        val engine = JSONObject(repoFile("engine/spektra-core/src/main/assets/spektra/catalog.json").readText())
            .getJSONObject("stocks")
        val phone = JSONObject(repoFile("app/src/main/assets/silverphase/stock_catalog.json").readText())
            .getJSONArray("stocks")
        assertEquals(engine.length(), phone.length())
        for (i in 0 until phone.length()) {
            val s = phone.getJSONObject(i)
            val id = s.getString("id")
            val wide = engine.getJSONObject(id)
            val label = if (s.isNull("nominalSpeed")) "" else
                stockSpeedLabel(id, s.getDouble("nominalSpeed"), s.getString("speedUnit"))
            val item = entry(wide.getString("group")).copy(
                id = id, iso = if (wide.isNull("iso")) null else wide.getInt("iso"),
            )
            assertEquals(id, label, item.specLine())
        }
    }

    @Test
    fun catalogActuallyUsesTheReversalGroupForSlideFilms() {
        val catalog = JSONObject(repoFile("engine/spektra-core/src/main/assets/spektra/catalog.json").readText())
        val groups = catalog.optJSONArray("groups")
        var hasGroup = false
        if (groups != null) for (i in 0 until groups.length()) {
            if (groups.getJSONObject(i).optString("id") == StockCatalog.GROUP_COLOR_REVERSAL) hasGroup = true
        }
        assertTrue("catalog.json missing group '${StockCatalog.GROUP_COLOR_REVERSAL}'", hasGroup)

        val stocks = catalog.getJSONObject("stocks")
        var reversalFilms = 0
        for (id in stocks.keys()) {
            val s = stocks.getJSONObject(id)
            if (s.optString("group") == StockCatalog.GROUP_COLOR_REVERSAL &&
                s.optString("kind", "film") == "film"
            ) reversalFilms++
        }
        assertTrue("expected >=1 reversal film in catalog.json", reversalFilms >= 1)
    }

    /** Locate a repo-relative file by walking up from the test working dir (repo root or app/). */
    private fun repoFile(rel: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val f = File(dir, rel)
            if (f.exists()) return f
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $rel from ${System.getProperty("user.dir")}")
    }
}

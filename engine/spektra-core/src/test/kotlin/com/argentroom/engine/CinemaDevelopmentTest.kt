package com.argentroom.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaDevelopmentTest {
    private val film = CinemaDevelopment.FILM
    private val paper = CinemaDevelopment.PRINT
    private val original = SpektraParams(film.stock, paper.stock)

    @Test fun timingSelectsExactlyTheLicensedColumnsAndNeverTouchesACanonicalId() {
        assertEquals("6:30", film.label(0))
        assertEquals("5:00", paper.label(0))
        assertEquals(listOf(240, 300, 390, 540, 720), film.seconds)
        assertEquals(listOf(120, 210, 300, 420, 540), paper.seconds)
        val pairs = mutableSetOf<Pair<String, String>>()
        for (f in film.seconds) for (p in paper.seconds) {
            val params = original.copy(filmDevelopmentSeconds = f, printDevelopmentSeconds = p)
            val render = params.withDevelopmentAssets()
            assertEquals(film.stock, params.filmProfile)
            assertEquals(paper.stock, params.printProfile)
            assertEquals(if (f == 390) "lab_double_x" else "lab_double_x_${f}s", render.filmProfile)
            assertEquals(if (p == 300) "lab_print_2302" else "lab_print_2302_${p}s", render.printProfile)
            assertEquals(f != 390, CinemaDevelopment.isProcess(render.filmProfile))
            assertEquals(p != 300, CinemaDevelopment.isProcess(render.printProfile))
            assertTrue(pairs.add(render.filmProfile to render.printProfile))
            assertSame(render, render.withDevelopmentAssets())
        }
        assertEquals(25, pairs.size)
    }

    @Test fun dormantUnknownAndLegacyTimesAreInert() {
        assertSame(original, original.withDevelopmentAssets())
        val old = original.copy(filmProfile = "kodak_double_x_5222", printProfile = "kodak_2383",
            filmDevelopmentSeconds = 240, printDevelopmentSeconds = 120)
        assertSame(old, old.withDevelopmentAssets())
        for (bad in listOf(Int.MIN_VALUE, -1, 0, 59, 241, 4096, Int.MAX_VALUE)) {
            val test = original.copy(filmDevelopmentSeconds = bad, printDevelopmentSeconds = bad)
            assertSame(test, test.withDevelopmentAssets())
        }
        assertFalse(CinemaDevelopment.isProcess("../lab_double_x_240s"))
        assertFalse(CinemaDevelopment.isProcess("lab_double_x_241s"))
        assertFalse(CinemaDevelopment.isProcess("lab_tri_x_r_60s"))
    }
}

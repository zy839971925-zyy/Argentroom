// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.CubeLut
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** Verifies bit-identical LUT parsing and benchmarks the zero-regex scanner against legacy split. */
class CubeLutParsePerfTest {
    private val whitespace = Regex("\\s+")

    private fun legacyParse(cube: String): CubeLut? = runCatching {
        var size = -1
        val vals = ArrayList<Float>(35937 * 3)
        for (raw in cube.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            when {
                line.startsWith("LUT_3D_SIZE") ->
                    size = line.substringAfter("LUT_3D_SIZE").trim().toInt()
                line.startsWith("TITLE") || line.startsWith("DOMAIN_") ||
                    line.startsWith("LUT_1D_SIZE") -> Unit
                else -> {
                    val p = line.split(whitespace)
                    if (p.size >= 3) {
                        vals.add(p[0].toFloat()); vals.add(p[1].toFloat()); vals.add(p[2].toFloat())
                    }
                }
            }
        }
        if (size < 2 || vals.size != size * size * size * 3) return null
        CubeLut(size, vals.toFloatArray())
    }.getOrNull()

    private fun buildCube(n: Int): String {
        val sb = StringBuilder(n * n * n * 28 + 128)
        sb.append("# Argentroom synthetic 3D LUT\n")
        sb.append("TITLE \"Bench\"\n")
        sb.append("DOMAIN_MIN 0.0 0.0 0.0\n")
        sb.append("DOMAIN_MAX 1.0 1.0 1.0\n")
        sb.append("LUT_3D_SIZE ").append(n).append('\n')
        val scale = 1f / (n - 1)
        for (r in 0 until n) {
            for (g in 0 until n) {
                for (b in 0 until n) {
                    sb.append(String.format(Locale.ROOT, "%.6f %.6f %.6f\n", b * scale, g * scale, r * scale))
                }
            }
        }
        return sb.toString()
    }

    @Test fun scannerMatchesLegacyBitForBitAndRejectsMalformedInputs() {
        val cube = buildCube(17)
        val expected = legacyParse(cube)
        val actual = CubeLut.parse(cube)
        assertNotNull(expected)
        assertNotNull(actual)
        assertEquals(expected!!.size, actual!!.size)
        assertArrayEquals(expected.rgb, actual.rgb, 0f)

        // CRLF + extra spaces/tabs
        val messy = "# c\r\n  LUT_3D_SIZE  2 \r\n\t0.0   0.5\t1.0\r\n" +
            List(7) { "0.1 0.2 0.3" }.joinToString("\r\n")
        assertNotNull(CubeLut.parse(messy))
        // Overflow row rejected
        assertNull(CubeLut.parse(messy + "\r\n0.4 0.5 0.6"))
        // Truncated rejected
        assertNull(CubeLut.parse("LUT_3D_SIZE 2\n0.0 0.0 0.0\n"))
    }

    @Test fun benchmark33CubedParseSpeedup() {
        val cube = buildCube(33)
        // Warmup
        repeat(2) {
            assertNotNull(legacyParse(cube))
            assertNotNull(CubeLut.parse(cube))
        }
        val t0 = System.nanoTime()
        repeat(5) { legacyParse(cube) }
        val legacyMs = (System.nanoTime() - t0) / 1e6 / 5.0

        val t1 = System.nanoTime()
        repeat(5) { CubeLut.parse(cube) }
        val fastMs = (System.nanoTime() - t1) / 1e6 / 5.0

        println("CubeLut.parse(33^3): legacy=${"%.2f".format(Locale.ROOT, legacyMs)}ms " +
            "fast=${"%.2f".format(Locale.ROOT, fastMs)}ms " +
            "speedup=${"%.2f".format(Locale.ROOT, legacyMs / fastMs.coerceAtLeast(0.01))}x")
        assertNotNull(CubeLut.parse(cube))
    }
}

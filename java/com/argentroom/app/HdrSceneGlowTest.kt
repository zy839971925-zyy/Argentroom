/*
 * Argentroom for Android — the HDR scene glow follows the halation the engine renders. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.export.HdrGainMap
import com.argentroom.app.render.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.HalationParams
import com.argentroom.engine.SpektraParams
import java.nio.FloatBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrSceneGlowTest {

    @Test
    fun `presets mirror the engine's digest_halation_params table`() {
        val vision3 = FilmHalationPreset.of("cine", "strong")!!
        assertEquals(50f, vision3.sigmaUm)
        assertEquals(Triple(0.015f, 0.005f, 0f), vision3.strength)
        val still = FilmHalationPreset.of("still", "weak")!!
        assertEquals(65f, still.sigmaUm)
        assertEquals(Triple(0.08f, 0.02f, 0f), still.strength)
        val stock = FilmHalationPreset.of("still", "no")!!
        assertTrue(stock.backReflection)
        assertEquals(Triple(0.30f, 0.03f, 0.003f), stock.strength)
        assertSame(stock, stock.forMode("profile"))
        assertSame(stock, stock.forMode("unknown"))
        val manual = stock.forMode("none")
        assertFalse(manual.backReflection)
        assertEquals(Triple(0.30f, 0.10f, 0.015f), manual.strength)
        assertEquals(65f, manual.sigmaUm)
    }

    @Test
    fun `an unknown tag means no halation, as in the engine`() {
        assertNull(FilmHalationPreset.of("", "strong"))
        assertNull(FilmHalationPreset.of("still", ""))
    }

    private val tap = SceneLuma(9, 9, FloatArray(81) { if (it == 40) 50f else 0.1f })

    private fun glow(params: SpektraParams, preset: FilmHalationPreset?) =
        withFilmHalationGlow(tap, params, preset, 4000, 4000, 4000, 4)

    @Test
    fun `no preset or halation off leaves the tap alone`() {
        val p = SpektraParams(filmProfile = "x", printProfile = "y")
        assertTrue(glow(p, null) === tap)
        val off = p.copy(
            filmRender = p.filmRender.copy(halation = HalationParams(active = false)),
        )
        assertTrue(glow(off, FilmHalationPreset.of("still", "no")) === tap)
    }

    @Test
    fun `a weaker antihalation layer spreads less light`() {
        val p = SpektraParams(filmProfile = "x", printProfile = "y")
        val strong = glow(p, FilmHalationPreset.of("still", "strong")).y[41]
        val manual = p.copy(filmRender = p.filmRender.copy(halation = HalationParams(antihalationMode = "none")))
        val none = glow(manual, FilmHalationPreset.of("still", "no")).y[41]
        assertTrue("$strong vs $none", none > strong)
        assertTrue(strong > 0.1f)
    }

    private val backing = FilmHalationPreset.of("still", "no")!!
    private val reference = SpektraParams(filmProfile = "cinestill_800t", printProfile = "kodak_2383")
    private val hal = HalationParams(active = true, halationAmount = 1f, halationSpatialScale = 1f)

    private fun projected(
        src: SceneLuma,
        h: HalationParams = hal,
        stock: FilmHalationPreset = backing,
        boxWidth: Int = 3500,
        drawWidth: Int = boxWidth,
    ): SceneLuma {
        val params = reference.copy(
            camera = reference.camera.copy(filmFormatMm = 35f),
            filmRender = reference.filmRender.copy(halation = h),
        )
        return withFilmHalationGlow(src, params, stock, 3500, boxWidth, drawWidth, 4)
    }

    @Test fun overridesUseGaussianBouncesAndDoNotMutateTheCachedStock() {
        val before = projected(tap)
        for (mode in listOf("strong", "weak")) {
            val expected = projected(tap, stock = FilmHalationPreset.of("still", mode)!!)
            val override = projected(tap, hal.copy(antihalationMode = mode))
            assertArrayEquals(expected.y, override.y, 0f)
        }
        for (mode in listOf("none", "strong", "weak")) {
            val noBounces = hal.copy(antihalationMode = mode, halationNBounces = 0)
            assertSame(tap, projected(tap, noBounces))
        }
        assertArrayEquals(before.y, projected(tap).y, 0f)
        assertArrayEquals(before.y, projected(tap, hal.copy(antihalationMode = "future")).y, 0f)
        assertArrayEquals(before.y, projected(tap, hal.copy(halationNBounces = 0)).y, 0f)
    }

    @Test fun disabledOrZeroBackingDoesNotAllocateOrAlterTheTap() {
        for (off in listOf(hal.copy(active = false), hal.copy(halationAmount = 0f),
            hal.copy(halationSpatialScale = 0f), hal.copy(halationAmount = Float.NaN),
            hal.copy(halationSpatialScale = Float.POSITIVE_INFINITY))) {
            assertSame(tap, projected(tap, off))
        }
    }

    @Test fun neutralLightIsConservedAndAdditiveStrengthUsesTheThreeFilmLayers() {
        val flat = SceneLuma(97, 67, FloatArray(97 * 67) { 2f })
        val original = flat.y.copyOf()
        for (amount in listOf(.1f, 1f, 4f)) {
            val normalized = projected(flat, hal.copy(halationAmount = amount))
            assertArrayEquals(original, normalized.y, .00002f)
            val additive = projected(flat, hal.copy(halationAmount = amount, halationRenormalize = false))
            val extra = amount * (.2880402f * .30f + .7118741f * .03f + .0000857f * .003f)
            assertArrayEquals(FloatArray(original.size) { 2f * (1f + extra) }, additive.y, .00002f)
        }
        assertArrayEquals(original, flat.y, 0f)
    }

    @Test fun backingRadiusFollowsPreCropPixelsAndSquareRootOfAmount() {
        val full = projected(tap)
        assertArrayEquals(full.y, projected(tap, boxWidth = 1750).y, 0f)
        val zoom = projected(tap, boxWidth = 1750, drawWidth = 3500)
        assertArrayEquals(zoom.y, projected(tap, hal.copy(halationSpatialScale = 2f)).y, 0f)
        // At a fixed field of view a fourfold strength makes the physical
        // blur twice as wide. Additive mode isolates the normalized PSF.
        val light = hal.copy(halationRenormalize = false)
        val wide = projected(tap, light.copy(halationSpatialScale = 2f))
        val bright = projected(tap, light.copy(halationAmount = 4f))
        for (i in tap.y.indices) {
            assertEquals(4f * (wide.y[i] - tap.y[i]), bright.y[i] - tap.y[i], .00001f)
        }
    }

    @Test fun neutralImpulseTracksTheNativeEncircledEnergyWithoutNegativeRings() {
        val size = 257
        val mid = size / 2
        val center = mid * size + mid
        val sample = SceneLuma(size, size, FloatArray(size * size).apply { this[center] = 1f })
        val radii = listOf(.5, 1.0, 1.83, 2.0, 3.0, 5.0, 8.0, 12.0)
        // Reference: exact continuous mixture in model/halation_psf.h,
        // projected into the ProPhoto scene Y of normalized white, amount 1.
        val target = listOf(0.058917, 0.084299, 0.226321, 0.270200, 0.541096, 0.805405, 0.923664, 0.987033)
        val energy = .2880402 * .30 / 1.30 + .7118741 * .03 / 1.03 + .0000857 * .003 / 1.003
        for (d in listOf(3, 6)) {
            val result = projected(sample, hal.copy(halationSpatialScale = d / 3f))
            assertTrue(result.y.all { it.isFinite() && it >= 0f })
            assertEquals(1.0, result.y.sumOf { it.toDouble() }, .00002)
            radii.forEachIndexed { index, radius ->
                val bound = (radius * d) * (radius * d)
                var enclosed = 0.0
                result.y.forEachIndexed { i, v ->
                    val x = i % size - mid
                    val y = i / size - mid
                    if (x * x + y * y <= bound) enclosed += v
                }
                val cdf = (enclosed - (1.0 - energy)) / energy
                assertEquals("depth $d, radius $radius", target[index], cdf, .05)
            }
        }
    }

    @Test fun wideSupportAtAnExtremeCropStaysBoundedAndDoesNotTintNeutralLight() {
        for ((w, h) in listOf(1 to 1, 1 to 35, 35 to 1, 5 to 3)) {
            val flat = SceneLuma(w, h, FloatArray(w * h) { 3f })
            val map = projected(flat, hal.copy(halationSpatialScale = 4f), boxWidth = 1, drawWidth = 4096)
            assertArrayEquals(flat.y, map.y, .00002f)
        }
    }

    @Test fun projectedHighlightsReachTheRgbGainMapButNotTheSdrPixelsOrMidtones() {
        val w = 96
        val h = 32
        val photo = FloatArray(w * h * 3) { i -> if (i / 3 % w in 36..59) .97f else .485f }
        val before = photo.copyOf()
        val measured = SceneLuma(w, h, FloatArray(w * h) { if (it % w in 36..59) 4f else .2f })
        val hdr = HdrGainMap.compute(
            rgb = FloatBuffer.wrap(photo),
            width = w,
            height = h,
            colorSpace = ColorSpace.SRGB,
            cctfEncoded = true,
            downsample = 1,
            ratioMaxCeiling = 8f,
            epsilonSdr = .015625f,
            epsilonHdr = .015625f,
            scene = projected(measured),
            multichannel = true,
        )
        assertArrayEquals(before, photo, 0f)
        assertEquals(3, hdr.channels)
        assertEquals(24 * h, hdr.sceneCells)
        assertTrue(hdr.ratioMax > 2f)
        for (i in hdr.alpha.indices) {
            val x = (i / 3) % w
            val value = hdr.alpha[i].toInt() and 255
            if (x in 36..59) assertTrue(value > 0) else assertEquals(0, value)
        }
    }
}

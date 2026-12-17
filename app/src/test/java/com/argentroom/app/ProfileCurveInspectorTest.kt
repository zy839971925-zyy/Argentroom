/* Argentroom · the profile probe must report the data actually on disk. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.argentroom.app.look.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
class ProfileCurveInspectorTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var inputMode: InputModeManager
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun read(id: String) = requireNotNull(loadProfileCurves(ctx, id)) { id }
    private fun tag(name: String) = compose.onNodeWithTag("curve.$name", useUnmergedTree = true)

    private fun mount(id: String, scale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) {
        val data = read(id)
        compose.setContent {
            inputMode = LocalInputModeManager.current
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, scale),
                    LocalLayoutDirection provides direction,
                    LocalSpReduceMotion provides (scale > 1f),
                ) {
                    Surface { CurveContent(data, data.profileName) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun set(name: String, value: Float) {
        tag(name).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(value))
        }
    }

    private fun checkText(name: String) {
        val lines = mutableListOf<TextLayoutResult>()
        tag(name).performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
        val layout = lines.single()
        assertFalse("$name · ${layout.layoutInput.text.text}: ${layout.size} / ${layout.lineCount} lines" +
            " [${layout.multiParagraph.width}×${layout.multiParagraph.height}, " +
            "height=${layout.didOverflowHeight}, width=${layout.didOverflowWidth}]", layout.hasVisualOverflow)
    }

    private fun proof(name: String) {
        if (System.getenv("ARGENTROOM_DESK_PROOFS") != "1") return
        val dir = File("build/reports/desk-proofs").also { it.mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        dir.resolve("curve-$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun staleGradeEditAndDevelopmentMismatchNeverBorrowTheSameLabel() {
        val asset = "lab_double_x_540s"
        val source = checkNotNull(read(asset).source)
        val body = ctx.assets.open("spektra/processes/$asset.json").bufferedReader().use { it.readText() }
        assertTrue(source.matches(asset, body, "B"))
        assertTrue(source.matches(asset, body.replace("\n", "\r\n"), "B"))
        assertFalse(source.matches(asset, body + " ", "B"))
        assertFalse(source.matches(asset, body, "C"))
        assertFalse(source.matches(asset, body, null))
        assertFalse(source.matches("lab_double_x", body, "B"))
        assertNotEquals(source.digest, read("lab_double_x_300s").source!!.digest)
        assertEquals("U", read("cinestill_800t").source!!.grade)
        assertEquals("C", read("lab_altitude_d").source!!.grade)
        assertEquals("D", read("lab_lumen_40").source!!.grade)
    }

    @Test fun traceTheActualRollWithoutConfusingAnUpstreamParentWithOriginalMeasurement() {
        mount("cinestill_800t")
        tag("confidence").assertDoesNotExist()
        val header = tag("source")
        header.performScrollTo().assertHasClickAction().performClick()
        tag("confidence").assertTextEquals(ctx.getString(R.string.curve_source_import))
        tag("reference").assertTextContains("VISION3 500T", substring = true)
        tag("signature").assertTextContains("CC-BY-SA-4.0", substring = true)
        tag("signature").performScrollTo().assertIsDisplayed()
        proof("origin")
        header.performScrollTo().performClick()
        tag("confidence").assertDoesNotExist()
    }

    @Test fun aProcessAndItsExactBindingRemainReadableInLargeRtlText() {
        mount("lab_double_x_540s", 1.7f, LayoutDirection.Rtl)
        tag("source").performScrollTo().performClick()
        tag("confidence").assertTextEquals(ctx.getString(R.string.curve_source_b))
        tag("reference").assertTextContains("5222", substring = true)
        tag("signature").assertTextContains("lab_double_x_540s", substring = true)
        proof("origin-rtl")
        for (key in listOf("origin", "confidence", "reference", "signature")) checkText(key)
    }


    @Test fun currentAssetsHaveConsistentAxesAndNoPathLookups() {
        val groups = listOf("profiles", "processes")
        var controls = 0
        for (group in groups) {
            val ids = requireNotNull(ctx.assets.list("spektra/$group"))
                .filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }
            assertTrue(ids.size >= if (group == "profiles") 138 else 8)
            for (id in ids) {
                val data = read(id)
                val source = requireNotNull(data.source) { "Missing binding for $id" }
                assertEquals(id, source.asset)
                if (data.stage == "filming" && !data.isMonochrome) {
                    val chart = requireNotNull(data.greenProof) { "Missing green fixture: $id" }
                    assertEquals(id, chart.asset)
                    assertEquals(id, data.profileType == "positive", chart.print == null)
                    assertEquals(id, 5, chart.source.size)
                    assertEquals(id, ColourIntent.entries.toList(), chart.paths.map { it.intent })
                    assertTrue(id, chart.paths.all {
                        it.chips.size == 5 && (it.angle != null) == (chart.common >= 3) &&
                            it.bounds in 0..(19 - chart.common) &&
                            it.available in chart.common..(19 - it.bounds) &&
                            (it.ownAngle != null) == (it.available >= 3) &&
                            (it.available != chart.common || it.angle == it.ownAngle)
                    })
                    controls++
                } else assertNull(id, data.greenProof)
                assertEquals(id, data.proofGrade ?: "U", source.grade)
                assertEquals(id, 64, source.digest.length)
                assertEquals(id, (380..780 step 5).map { it.toFloat() }, data.wavelengths)
                assertEquals(id, 81, data.logSensitivity?.size)
                assertEquals(id, 81, data.channelDensity?.size)
                assertEquals(id, 81, data.baseDensity?.size)
                assertNotNull(id, data.logExposure)
                assertEquals(id, data.logExposure?.size, data.densityCurves?.size)
                if (group == "processes") {
                    assertEquals("B", data.proofGrade)
                    assertTrue(data.isMonochrome)
                }
            }
        }
        assertEquals(103, controls)
        for (id in listOf("", "none", "../processes/lab_double_x_240s", "lab_2302.json", "a".repeat(129))) {
            assertNull(id, loadProfileCurves(ctx, id))
        }
        assertEquals(.69906034f, read("kodak_portra_400").baseDensity!![29], .000001f)
        assertEquals(DensityCoverage(53, 440, 700), read("kodak_royal_gold_100").densityCoverage())
        assertEquals(DensityCoverage(55, 425, 695), read("kodak_kodachrome_25").densityCoverage())
        val k25 = read("kodak_kodachrome_25")
        assertEquals(38, k25.slideLimitBands())
        assertEquals(0, read("kodak_kodachrome_64").slideLimitBands())
        assertEquals(0, k25.copy(stage = "printing").slideLimitBands())
        assertEquals(0, k25.copy(profileType = "negative").slideLimitBands())
        assertEquals(0, k25.copy(baseDensity = null).slideLimitBands())
        assertEquals(0, k25.copy(densityCurves = emptyList()).slideLimitBands())
        assertEquals(0, k25.copy(baseDensity = List(81) { Float.NaN }).slideLimitBands())
        val short = read("lab_double_x_240s")
        val long = read("lab_double_x_720s")
        assertFalse(short.densityCurves!!.zip(long.densityCurves!!).all { (a,b) -> a.contentEquals(b) })
    }

    @Test fun switchingTheLoupeChangesThePixelsButNeverRecomputesAOneChipStatistic() {
        val film = read("cinestill_800t")
        assertNull(GreenProofs.resolve(ctx, requireNotNull(film.source).copy(digest = "0".repeat(64))))
        mount("cinestill_800t")
        tag("green.medium").assertTextContains("2383", substring = true)
        tag("green").performScrollTo().performClick()
        tag("green.input.2").assertIsSelected()
        tag("green.count").assertTextContains("17/19", substring = true)
        tag("green.stat.CLASSIC").assertTextContains("-12.8°", substring = true)
            .assertTextContains("2/19", substring = true)
        tag("green.stat.BALANCED").assertTextContains("0/19", substring = true)
        fun checkPair(first: Int, last: Int) {
            val block = tag("green.pair.CLASSIC").performScrollTo()
            val bitmap = block.captureToImage().asAndroidBitmap()
            val y = bitmap.height / 2
            assertEquals(first, bitmap.getPixel(bitmap.width / 4, y) and 0xffffff)
            assertEquals(last, bitmap.getPixel(bitmap.width * 3 / 4, y) and 0xffffff)
        }
        checkPair(0x508b35, 0x647000)
        for (index in 0..4) tag("green.input.$index")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        tag("green.input.3").performScrollTo().performClick().assertIsSelected()
        checkPair(0x35a66e, 0x5c9769)
        tag("green.value.BALANCED").assertTextEquals("#5C976A")
        tag("green.stat.CLASSIC").assertTextContains("-12.8°", substring = true)
        tag("green.value.EXPERIMENT").performScrollTo()
        proof("green-pairs")
        tag("green.row.EXPERIMENT").performScrollTo()
        proof("green-stats")
        // After the touch interactions, move into keyboard navigation before requesting
        // focus on a clickable. Android excludes ordinary clickables in touch mode.
        compose.runOnIdle { assertTrue(inputMode.requestInputMode(InputMode.Keyboard)) }
        tag("green.input.0").performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .assertIsFocused()
        tag("green.input.0").performKeyInput { pressKey(Key.Enter) }
        tag("green.input.0").assertIsSelected()
        checkPair(0x767676, 0x727373)
        tag("green").performScrollTo().performClick()
        tag("green.chip").assertDoesNotExist()
    }

    @Test fun differentSampleBasesCanReverseDirectionWithoutChangingAPixelOrTheLoupe() {
        val sample = requireNotNull(read("fujifilm_c200").greenProof)
        val balanced = sample.paths.single { it.intent == ColourIntent.BALANCED }
        assertEquals(13, sample.common)
        assertEquals(18, balanced.available)
        assertEquals(-2.67622, requireNotNull(balanced.angle), 1e-6)
        assertEquals(2.012, requireNotNull(balanced.ownAngle), 1e-6)
        mount("fujifilm_c200")
        tag("green").performScrollTo().performClick()
        val classic = sample.paths.single { it.intent == ColourIntent.CLASSIC }
        assertEquals(classic.angle, classic.ownAngle)
        val swatch = tag("green.pair.BALANCED")
        fun image() = swatch.performScrollTo().captureToImage().asAndroidBitmap()
        fun stat(angle: String, n: Int) {
            tag("green.stat.BALANCED").assertTextContains(angle, substring = true)
                .assertTextContains("$n/19", substring = true)
                .assertTextContains("0/19", substring = true)
        }
        tag("green.input.3").performScrollTo().performClick()
        val before = image()
        stat("-2.7°", 13)
        tag("green.mode.shared").assertIsSelected().assertHeightIsAtLeast(48.dp)
        tag("green.mode.own").performScrollTo().assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        tag("green.count").assertTextEquals(ctx.getString(R.string.green_own_heading))
        stat("+2.0°", 18)
        tag("green.stat.CLASSIC").assertTextContains("13/19", substring = true)
        tag("green.row.EXPERIMENT").performScrollTo()
        proof("green-population")
        assertTrue(before.sameAs(image()))
        tag("green.input.3").assertIsSelected()
        compose.runOnIdle { assertTrue(inputMode.requestInputMode(InputMode.Keyboard)) }
        tag("green.mode.shared").performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .assertIsFocused()
        tag("green.mode.shared").performKeyInput { pressKey(Key.Enter) }
        tag("green.mode.shared").assertIsSelected()
        stat("-2.7°", 13)
    }

    @Test fun reversalHasNoPaperAndSmallSampleCountsStayVisibleInRtl() {
        assertNull(requireNotNull(read("fujifilm_provia_100f").greenProof).print)
        mount("lab_altitude_d", 1.7f, LayoutDirection.Rtl)
        tag("green").performScrollTo().performClick()
        tag("green.input.4").performScrollTo().performClick().assertIsSelected()
        tag("green.count").assertTextContains("3/19", substring = true)
        tag("green.stat.BALANCED").assertTextContains("+7.2°", substring = true)
        for (key in listOf("own", "shared")) {
            tag("green.mode.$key").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            checkText("green.mode.$key.label")
        }
        tag("green.mode.own").performScrollTo().performClick().assertIsSelected()
        proof("green-large-rtl")
        tag("green.stat.BALANCED").assertTextContains("+30.7°", substring = true)
            .assertTextContains("18/19", substring = true)
        tag("green.input.4").assertIsSelected()
        for (key in listOf("medium", "context", "chip", "pair", "count", "summary")) checkText("green.$key")
        for (path in ColourIntent.entries) {
            checkText("green.value.${path.name}")
            checkText("green.stat.${path.name}")
        }
    }

    @Test fun neitherSlopeNorTransmissionInventsMissingData() {
        val x = listOf(0f, 1f, 3f)
        val y = listOf(2f, 1f, .8f)
        assertEquals(0, nearestCurvePoint(x, -8f))
        assertEquals(1, nearestCurvePoint(x, 2f))
        assertEquals(2, nearestCurvePoint(x, 2.01f))
        assertEquals(-1f, characteristicSlope(x, y, 0)!!, .00001f)
        assertEquals(-.4f, characteristicSlope(x, y, 1)!!, .00001f)
        assertEquals(-.1f, characteristicSlope(x, y, 2)!!, .00001f)
        listOf(0, 1, 2).forEach { i ->
            assertNull(characteristicSlope(x, y.toMutableList().apply { this[i] = Float.NaN }, 1))
        }
        assertNull(baseThroughput(-.005f))
        assertNull(baseThroughput(Float.NaN))
        assertEquals(.1, baseThroughput(1f)!!, .00001)
    }

    @Test fun wavelengthLinksAllThreePlotsButExposureStaysIndependent() {
        mount("kodak_portra_400", 1.65f)
        tag("base.value.0").assertTextContains("0.699", substring = true)
        tag("base.value.0").assertTextContains("20%", substring = true)
        tag("sensitivity.band.665").performScrollTo().performClick()
        for (section in listOf("sensitivity", "spectral_density", "base")) tag("$section.x").assertTextEquals("665 nm")
        set("characteristic", -1f)
        tag("characteristic.value.1").assertTextContains("ΔD/Δlog E", substring = true)
        checkText("characteristic.value.1")
        checkText("characteristic.value.2")
        tag("sensitivity.x").assertTextEquals("665 nm")
        tag("characteristic").performScrollTo()
        proof("slope")
        set("base", 453f)
        tag("sensitivity.x").assertTextEquals("455 nm")
        tag("spectral_density.x").assertTextEquals("455 nm")
        tag("base.value.0").performScrollTo()
        proof("base")
        checkText("base.value.0")
    }

    @Test fun aGapInOneDyeIsNotAnInventedZeroOrAConnectedSample() {
        mount("kodak_royal_gold_100")
        tag("support").assertTextContains("440–700 nm", substring = true)
        set("spectral_density", 750f)
        tag("spectral_density.value.0").assertTextEquals("—")
        tag("spectral_density.value.1").assertTextEquals("-0.03")
        tag("spectral_density.value.2").assertTextEquals("0.000228")
        set("spectral_density", 380f)
        for (i in 0..2) tag("spectral_density.value.$i").assertTextEquals("—")
    }

    @Test fun rtlMirrorsTheChartButNotItsPhysicalWavelengths() {
        mount("kodak_2383", direction = LayoutDirection.Rtl)
        val plot = tag("sensitivity").performScrollTo()
        val chart = plot.fetchSemanticsNode()
        assertEquals(LayoutDirection.Rtl, chart.layoutInfo.layoutDirection)
        val bottom = chart.positionInRoot.y + chart.size.height
        fun tick(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true)
            .fetchSemanticsNodes().single { kotlin.math.abs(it.positionInRoot.y - bottom) < 1f }
        val low = tick("380")
        val high = tick("780")
        assertEquals(chart.positionInRoot.x, low.positionInRoot.x, 1f)
        assertEquals(chart.positionInRoot.x + chart.size.width, high.positionInRoot.x + high.size.width, 1f)
        plot.performTouchInput { click(Offset(1f, centerY)) }
        tag("sensitivity.x").assertTextEquals("380 nm")
        plot.performTouchInput { click(Offset(width - 1f, centerY)) }
        tag("sensitivity.x").assertTextEquals("780 nm")
    }

    @Test fun paperHasNoRebateAndAGestureChangesTheActualCursor() {
        mount("kodak_2383")
        tag("base").assertDoesNotExist()
        tag("sensitivity").performScrollTo().performTouchInput { click(center) }
        tag("spectral_density.x").assertTextEquals("580 nm")
        tag("sensitivity").performTouchInput { swipeRight(startX = width * .4f, endX = width * .9f) }
        tag("sensitivity.x").assertTextEquals("740 nm")
        tag("sensitivity").performSemanticsAction(SemanticsActions.RequestFocus)
        tag("sensitivity").performKeyInput { pressKey(Key.DirectionLeft) }
        tag("spectral_density.x").assertTextEquals("735 nm")
        proof("paper")
    }

    @Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @Test fun datedSilverDevelopmentSeriesHasOneReadoutNotThreeInventedDyes() {
        mount("lab_double_x_540s", 1.65f)
        tag("sensitivity.value.0").assertTextEquals("-1.015")
        tag("sensitivity.value.1").assertDoesNotExist()
        tag("spectral_density.value.1").assertDoesNotExist()
        set("sensitivity", 380f)
        tag("sensitivity.value.0").assertTextEquals("—")
        tag("sensitivity").performScrollTo()
        proof("silver")
    }

    @Test fun theLumenChartReadsActualPaperBaseAndFittedDensities() {
        val original = read("kodak_ultra_endura")
        val trial = read("lab_lumen_40")
        assertEquals("printing", trial.stage)
        assertEquals("D", trial.proofGrade)
        assertEquals(original.logExposure, trial.logExposure)
        assertEquals(59, trial.densityCoverage()?.count)
        assertEquals(original.densityCoverage(), trial.densityCoverage())
        val old = requireNotNull(original.baseDensity)
        val current = requireNotNull(trial.baseDensity)
        assertEquals(old.size, current.size)
        old.forEachIndexed { i, v ->
            if (v.isFinite()) assertEquals(.5f * v, current[i], .000002f)
            else assertTrue(!current[i].isFinite())
        }
        val curves = requireNotNull(trial.densityCurves)
        val gains = listOf(1f, 1.08f, .96f)
        val residual = DoubleArray(3)
        requireNotNull(original.densityCurves).forEachIndexed { n, row ->
            gains.forEachIndexed { k, gain ->
                // Lumen uses an equal-weight isotonic trace, not the
                // donor's small reversals in the extreme toe and shoulder.
                assertEquals(row[k] * gain, curves[n][k], .0016f)
                if (n > 0) assertTrue(curves[n][k] >= curves[n - 1][k])
                // The prefix residual must stay non-negative and the
                // residual at every strict step must return to zero.
                residual[k] += row[k].toDouble() * gain - curves[n][k]
                assertTrue(residual[k] > -.00005)
                if (n == curves.lastIndex || curves[n][k] < curves[n + 1][k]) {
                    assertEquals(0.0, residual[k], .00005)
                }
            }
        }
        mount("lab_lumen_40")
        compose.onNodeWithText(
            ctx.getString(R.string.curve_light, "TH-KG3"), substring = true,
        ).assertIsDisplayed()
        tag("support").performScrollTo().assertIsDisplayed()
        proof("lumen")
    }

    @Test fun prismMarksOnlyTheEstimatedDyeBandsAndKeepsTheWavelengthLinked() {
        assertTrue(read("lab_prism_64").inferredViolet)
        assertTrue(!read("kodak_kodachrome_64").inferredViolet)
        mount("lab_prism_64")
        tag("violet.note").performScrollTo().assertIsDisplayed()
        tag("spectral_density.band.410").performScrollTo().performClick()
        tag("sensitivity.x").assertTextEquals("410 nm")
        tag("spectral_density.x").assertTextEquals("410 nm")
        tag("spectral_density.band.425").assertDoesNotExist()
    }
}

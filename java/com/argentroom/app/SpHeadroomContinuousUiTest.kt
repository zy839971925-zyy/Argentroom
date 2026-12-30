/* 800T reconstruction headroom: UI -> saved recipe -> native parameters. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.HalationSection
import com.argentroom.app.look.*
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.LocalSliderInteraction
import com.argentroom.app.ui.SliderInteraction
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
class SpHeadroomContinuousUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val state = ParamsState().apply {
        filmProfile = CINESTILL_800T
        halationActive = true
        halHalationAmount = 1f
    }
    private val node get() = compose.onNodeWithTag("ar_800t_headroom_ruler")
    private val events = mutableListOf<Boolean>()
    private val fakeHost = object : SpEditorHost {
        override val state get() = this@SpHeadroomContinuousUiTest.state
        override val enabled = true
        override val isRaw = false
        override val imageAspect = 1.5f
        override val filmId get() = state.filmProfile
        override val printId get() = state.printProfile
        override val scanFilm get() = state.scanFilm
        override fun setFilm(stock: SpStock) = error("Headroom must not select a new stock")
        override fun setPaper(stock: SpStock?) = error("Headroom must not select a new paper")
        override fun interaction(active: Boolean) { events += active }
        @Composable override fun ColumnScope.cropControls() = Unit
    }

    private fun mount(panel: @Composable ColumnScope.() -> Unit) {
        SpText.bind(RuntimeEnvironment.getApplication().resources)
        val tracking = SliderInteraction(onChange = { events += true }, onFinished = { events += false })
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true, LocalSliderInteraction provides tracking) {
                    Column(Modifier.verticalScroll(rememberScrollState()), content = panel)
                }
            }
        }
    }

    private fun assertContinuousContract() {
        val range = node.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0, range.steps)
        assertEquals(0f..8f, range.range)
        val exact = 2.374819f
        node.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(exact)) }
        compose.runOnIdle {
            assertEquals(exact, state.halationHeadroomEv)
            val restored = ParamsState()
            Presets.decode(Presets.encode(state), restored)
            assertEquals(exact, restored.toParams().filmRender.halation.headroomEv)
            assertEquals(listOf(true, false), events)
        }
        node.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(100f)) }
        compose.runOnIdle { assertEquals(8f, state.halationHeadroomEv) }
        node.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0f)) }
        compose.runOnIdle {
            val restored = ParamsState()
            Presets.decode(Presets.encode(state), restored)
            assertEquals(0f, restored.halationHeadroomEv)
        }
        node.performSemanticsAction(SemanticsActions.SetProgress) { assertFalse(it(Float.NaN)) }
        assertTrue(node.fetchSemanticsNode().config[SemanticsActions.CustomActions].single().action())
        compose.runOnIdle { assertEquals(SILVERPHASE_HEADROOM_EV, state.halationHeadroomEv) }
    }

    @Test fun simplePanelUsesTheSameContinuousRecipeAndKeepsAZero() {
        mount { SpSimpleTexture(fakeHost) }
        assertContinuousContract()
    }

    @Test fun processPanelUsesTheSameContinuousRecipeAndKeepsAZero() {
        val ui = SpUiKeys().apply { filmSection = SpFilmSection.HALATION }
        mount { SpProcessControls(SpStage.FILM, fakeHost, ui) }
        assertContinuousContract()
    }

    @Test fun mainPanelUsesTheSameContinuousRecipeAndKeepsAZero() {
        mount { HalationSection(state) }
        assertContinuousContract()
    }

    private fun prepareDisabledRadius() {
        state.halHalationAmount = 1.7f
        state.halHalationSpatialScale = 0f
        state.halationHeadroomEv = 2.374819f
        state.halScatterAmount = .7f
    }

    private fun assertDisabledRadiusThenExplicitRestore() {
        val res = RuntimeEnvironment.getApplication().resources
        node.assertIsNotEnabled()
        assertNull(node.fetchSemanticsNode().config.getOrNull(SemanticsActions.SetProgress))
        compose.onNodeWithText(res.getString(R.string.sp_800t_radius_zero)).assertExists()
        compose.runOnIdle {
            assertEquals(0f, state.halHalationSpatialScale, 0f)
            assertEquals(2.374819f, state.halationHeadroomEv, 0f)
            assertTrue(events.isEmpty())
        }
        compose.onNodeWithText(res.getString(R.string.sp_800t_restore)).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1f, state.halHalationSpatialScale, 0f)
            assertEquals(1.7f, state.halHalationAmount, 0f)
            assertEquals(.7f, state.halScatterAmount, 0f)
            assertEquals(2.374819f, state.halationHeadroomEv, 0f)
        }
        node.assertIsEnabled()
        assertEquals(0, node.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].steps)
        val unquantized = 3.719835f
        node.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(unquantized)) }
        compose.runOnIdle { assertEquals(unquantized, state.toParams().filmRender.halation.headroomEv, 0f) }
        compose.runOnIdle { state.halHalationSpatialScale = .125f }
        node.assertIsEnabled()
        compose.onNodeWithText(res.getString(R.string.sp_800t_headroom_attenuated)).assertExists()
        compose.runOnIdle { assertEquals(unquantized, state.halationHeadroomEv, 0f) }
    }

    @Test fun simpleZeroRadiusHonestDisabledControlThenExplicitRestore() {
        prepareDisabledRadius()
        mount { SpSimpleTexture(fakeHost) }
        assertDisabledRadiusThenExplicitRestore()
    }

    @Test fun processZeroRadiusHonestDisabledControlThenExplicitRestore() {
        prepareDisabledRadius()
        val ui = SpUiKeys().apply { filmSection = SpFilmSection.HALATION }
        mount { SpProcessControls(SpStage.FILM, fakeHost, ui) }
        assertDisabledRadiusThenExplicitRestore()
    }

    @Test fun mainZeroRadiusHonestDisabledControlThenExplicitRestore() {
        prepareDisabledRadius()
        mount { HalationSection(state) }
        assertDisabledRadiusThenExplicitRestore()
    }

    @Test fun dragBetweenMarksDoesNotSnapOnRelease() {
        mount { SpSimpleTexture(fakeHost) }
        node.performScrollTo().performTouchInput {
            down(center)
            moveBy(Offset(-36.7f, 0f))
            moveBy(Offset(-13.4f, 0f))
            up()
        }
        compose.runOnIdle {
            val v = state.halationHeadroomEv
            assertTrue(v > 4f && v < 5.5f)
            assertTrue(kotlin.math.abs(v * 100f - kotlin.math.round(v * 100f)) > .002f)
            assertEquals(listOf(true, false), events)
        }
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun fixedIndexIsTwoPixelsAtMdpiButWholeRulerStillAcceptsAnOffCenterDrag() {
        mount { SpSimpleTexture(fakeHost) }
        val dial = node.performScrollTo()
        val rect = dial.fetchSemanticsNode().boundsInRoot
        assertTrue("Full 48dp touch strip", rect.height >= 48f)
        val image = dial.captureToImage().asAndroidBitmap()
        try {
            val mid = image.width / 2f
            // 8px above the baseline cuts through the old round thumb's widest band.
            for (up in listOf(8, 15, 23)) {
                val xs = (0 until image.width).filter { x ->
                    val c = image.getPixel(x, image.height - up)
                    android.graphics.Color.red(c) - android.graphics.Color.blue(c) > 90
                }
                assertTrue("Expected one centred 2dp stroke at y=$up, got $xs", xs.size in 1..3)
                assertTrue(kotlin.math.abs(xs.average() + .5 - mid) <= .51)
            }
        } finally { image.recycle() }
        val original = state.halationHeadroomEv
        dial.performTouchInput {
            down(Offset(width * .80f, height * .25f))
            moveBy(Offset(-28f, 0f))
            moveBy(Offset(-13f, 0f))
            up()
        }
        compose.runOnIdle { assertTrue(state.halationHeadroomEv > original) }
    }

    @Test fun numericEntryParserRetainsPrecisionBeyondTheReadout() {
        val tiny = .0000124581f
        val plain = tiny.toString().toBigDecimal().toPlainString()
        assertEquals("0.0000124581", plain)
        val parsed = checkNotNull(SpRulerScale.parseEntry(plain, 0.0, 8.0))
        assertEquals(tiny, parsed.toFloat())
        assertEquals(tiny, checkNotNull(SpRulerScale.parseEntry("０，００００１２４５８１", 0.0, 8.0)).toFloat())
        assertNull(SpRulerScale.parseEntry("8.1", 0.0, 8.0))
    }

    @Test fun otherStocksHaveNo800tRuler() {
        state.filmProfile = "kodak_vision3_500t"
        mount { SpSimpleTexture(fakeHost) }
        node.assertDoesNotExist()
    }
}

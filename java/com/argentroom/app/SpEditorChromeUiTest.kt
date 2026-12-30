/* Argentroom — real phone controls, accessible shortcuts and cancellation. GPL-3.0-or-later. */
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.CompareSlider
import com.argentroom.app.editor.PreviewRegion
import com.argentroom.app.editor.EditorWorkspace
import com.argentroom.app.editor.LocalEditorWorkspace
import com.argentroom.app.editor.onDesk
import com.argentroom.app.library.ZoomableImage
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
class SpEditorChromeUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val resources get() = RuntimeEnvironment.getApplication().resources
    private fun action(id: Int) = compose.onNodeWithContentDescription(resources.getString(id))

    @Before fun bind() = SpText.bind(resources)

    @Test @Config(qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
    fun historyAndCompareHaveDistinct48DpActionsEvenAt320() {
        val history = mutableListOf<String>()
        val peeks = mutableListOf<Boolean>()
        var comparing by mutableStateOf(false)
        var visible by mutableStateOf(true)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSpReduceMotion provides true,
                    LocalEditorWorkspace provides EditorWorkspace(true, true) {},
                ) {
                    if (visible) SpEditorTopBar(
                        onBack = {}, exportVisible = true, exportEnabled = true, onExport = {},
                        onMenu = {}, onMenuOrigin = {}, onExportOrigin = {},
                        actions = SpQuickActions(
                            canUndo = true, canRedo = false, compareEnabled = true, comparing = comparing,
                            onUndo = { history += "undo" }, onRedo = { history += "redo" },
                            onHistory = { history += "timeline" }, onCompare = { comparing = !comparing },
                            onPeekOriginal = { peeks += it },
                        ),
                    )
                }
            }
        }
        // Room for the 6 core actions only: the switch is available in More.
        action(R.string.desk_use_pro).assertDoesNotExist()
        val buttons = listOf(R.string.sp_back_to_library, R.string.sp_undo, R.string.sp_redo,
            R.string.sp_compare_original, R.string.sp_export, R.string.sp_menu)
        val bounds = buttons.map { action(it).assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot }
        val minTouch = with(compose.density) { 48.dp.toPx() } - .5f
        assertTrue(bounds.all { it.width >= minTouch && it.height >= minTouch })
        assertTrue(bounds.zipWithNext().none { it.first.overlaps(it.second) })
        action(R.string.sp_undo).performClick().performSemanticsAction(SemanticsActions.OnLongClick)
        action(R.string.sp_redo).assertIsNotEnabled()
        assertEquals(listOf("undo", "timeline"), history)
        val compare = action(R.string.sp_compare_original)
        compare.assertIsOff().performClick().assertIsOn()
        // A screen-reader long click has no Release and must not leave the original latched.
        compare.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.runOnIdle { assertEquals(listOf(true, false), peeks); peeks.clear() }
        compare.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(900)
        compose.runOnIdle { assertEquals(listOf(true), peeks); visible = false }
        compose.waitForIdle()
        assertEquals(listOf(true, false), peeks)
        assertTrue("A hold cannot toggle split compare", comparing)
    }

    @Test fun workspaceSwitchKeepsTheOriginalHiddenCursorEvenAtLargeType() {
        val cursor = SpStage.DEVELOPMENT
        var simple by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var changes = 0
        val selected = mutableListOf<SpStage>()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSpReduceMotion provides true,
                    LocalDensity provides Density(1f, 2f),
                    LocalEditorWorkspace provides EditorWorkspace(simple, enabled) { changes++; simple = !simple },
                ) {
                    androidx.compose.foundation.layout.Column {
                        SpEditorTopBar(
                            onBack = {}, exportVisible = true, exportEnabled = true, onExport = {},
                            onMenu = {}, onMenuOrigin = {}, onExportOrigin = {},
                        )
                        androidx.compose.runtime.key(simple) {
                            SpProcessTabs(cursor.onDesk(simple), true, true, { selected += it })
                        }
                    }
                }
            }
        }
        action(R.string.sp_stage_development).assertIsSelected()
        action(R.string.desk_use_simple).assertIsDisplayed().performClick()
        action(R.string.sp_stage_development).assertDoesNotExist()
        action(R.string.sp_stage_film).assertIsSelected()
        action(R.string.desk_light).performClick()
        action(R.string.desk_color).performClick()
        compose.runOnIdle {
            assertEquals(listOf(SpStage.CAMERA, SpStage.OUTPUT), selected)
            enabled = false
        }
        action(R.string.desk_use_pro).assertIsNotEnabled()
        compose.runOnIdle { enabled = true }
        action(R.string.desk_use_pro).performClick()
        action(R.string.sp_stage_development).assertIsSelected()
        assertEquals(2, changes)
    }

    @Test fun fixedSimpleRailUsesTheVisibleOrderRatherThanTheUnderlyingOrdinal() {
        val selected = mutableListOf<SpStage>()
        compose.setContent {
            CompositionLocalProvider(LocalEditorWorkspace provides EditorWorkspace(true, true) {}) {
                SpProcessTabs(SpStage.CAMERA, true, true, { selected += it }, Modifier.testTag("rail"))
            }
        }
        action(R.string.desk_light).assertIsSelected()
        action(R.string.sp_stage_camera).assertDoesNotExist()
        action(R.string.sp_stage_print).assertDoesNotExist()
        val rail = compose.onNodeWithTag("rail")
        for (i in 0..4) rail.performTouchInput {
            click(androidx.compose.ui.geometry.Offset((i + .5f) * width / 5, centerY))
        }
        assertEquals(listOf(SpStage.FILM, SpStage.CAMERA, SpStage.OUTPUT, SpStage.GEOMETRY, SpStage.FILM_EDGE), selected)
    }

    @Test fun fixedRailCommitsOnceAndDoesNotSelectOnCancel() {
        val selected = mutableListOf<SpStage>()
        compose.setContent {
            SpProcessTabs(SpStage.FILM, true, false, { selected += it }, Modifier.testTag("rail"))
        }
        action(R.string.sp_stage_film).assertIsSelected()
        val rail = compose.onNodeWithTag("rail")
        rail.performTouchInput { down(centerLeft); moveTo(center); cancel() }
        compose.runOnIdle { assertTrue(selected.isEmpty()) }
        rail.performTouchInput { down(center); moveTo(centerRight); up() }
        compose.runOnIdle { assertEquals(listOf(SpStage.FILM_EDGE), selected) }
        action(R.string.sp_stage_geometry).performClick()
        compose.runOnIdle { assertEquals(listOf(SpStage.FILM_EDGE, SpStage.GEOMETRY), selected) }
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun largeTextRailCanReachEveryStageWithFullSemantics() {
        var selected by mutableStateOf<SpStage?>(SpStage.FILM)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f), LocalSpReduceMotion provides true) {
                SpProcessTabs(selected, true, true, { selected = it })
            }
        }
        for (stage in SpStage.entries) {
            val tab = action(stage.titleRes)
            tab.performScrollTo().assertIsDisplayed().assertHasClickAction().performClick()
            tab.assertIsSelected()
            val bounds = tab.fetchSemanticsNode().touchBoundsInRoot
            assertTrue(bounds.width >= with(compose.density) { 48.dp.toPx() } - .5f)
            assertEquals(stage, selected)
        }
    }

    @Test fun peekingSurvivesRecompositionAndEndsOnDisable() {
        var enabled by mutableStateOf(true)
        var generation by mutableStateOf(0)
        val events = mutableListOf<Pair<Int, Boolean>>()
        compose.setContent {
            val captured = generation
            Box(Modifier.size(280.dp).testTag("canvas").spHoldToCompare(enabled) { events += captured to it })
        }
        val canvas = compose.onNodeWithTag("canvas")
        canvas.performTouchInput { down(center); moveTo(topLeft); up() }
        compose.mainClock.advanceTimeBy(320)
        assertTrue(events.isEmpty())
        canvas.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(320)
        compose.runOnIdle { assertEquals(listOf(0 to true), events); generation = 1 }
        compose.runOnIdle { enabled = false }
        compose.waitForIdle()
        assertEquals(listOf(0 to true, 1 to false), events)
        canvas.performTouchInput { up() }
        assertEquals(2, events.size)
    }

    @Test fun originalHoldEndsWithoutAlsoHidingTheEditor() {
        val before = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        val after = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        val events = mutableListOf<Boolean>()
        var held by mutableStateOf(false)
        var toggles = 0
        compose.setContent {
            Box(Modifier.size(280.dp).testTag("plate").spHoldToCompare(true) {
                held = it
                events += it
            }) {
                ZoomableImage(
                    bitmap = after, peek = before, forcePeek = held,
                    modifier = Modifier.fillMaxSize(), onPointPicked = { _, _ -> toggles++ },
                )
            }
        }
        val plate = compose.onNodeWithTag("plate")
        // After our 250 ms timer but before Compose's long press, lifting
        // must not reach the nested tap-to-hide recognizer as a click.
        plate.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(310)
        compose.runOnIdle { assertEquals(listOf(true), events) }
        plate.performTouchInput { advanceEventTime(310); up() }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle {
            assertEquals(listOf(true, false), events)
            assertEquals("An original peek cannot also hide chrome", 0, toggles)
        }
        plate.performTouchInput { advanceEventTime(650); click(center) }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { assertEquals("A real tap must still work", 1, toggles) }
    }

    @Test fun aRealPhoneCanvasHasOneOwnerEvenPastTheSecondLongPressDeadline() {
        val before = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        val after = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        val events = mutableListOf<String>()
        var held by mutableStateOf(false)
        var adjusted by mutableStateOf(false)
        var locked by mutableStateOf(false)
        var shown by mutableStateOf(after)
        var rendering by mutableStateOf(false)
        var revision by mutableStateOf(0)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpPhoneCanvas provides true, LocalSpReduceMotion provides true) {
                    Box(Modifier.size(280.dp).testTag("render")) {
                        PreviewRegion(
                            zoomRequests = kotlinx.coroutines.flow.emptyFlow(),
                            preview = shown, placeholder = null, before = before,
                            busy = rendering, decoding = false, exporting = locked, renderErr = null,
                            compareMode = false, showHistogram = false, showClipping = false,
                            gpuEnabled = false, gpuProxy = null, gpuLut = null, gpuGain = 1f,
                            onPointPicked = { _, _ -> events += "tap" },
                            onOpenMagnifier = { events += "magnifier" }, renderKey = revision,
                            roiOverlay = null, onRoiSettled = { events += "roi" }, onRoiCleared = {},
                            peekOriginal = held,beforeIncludesArtisticBalance=adjusted, onPhonePeek = { held = it; events += if (it) "down" else "up" },
                        )
                    }
                }
            }
        }
        val plate = compose.onNodeWithTag("render")
        plate.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(750)
        compose.runOnIdle {
            assertEquals(listOf("down"), events)
            rendering = true
            revision++
        }
        compose.mainClock.advanceTimeBy(700)
        compose.runOnIdle {
            shown = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
            rendering = false
            revision++
            assertTrue(held)
        }
        compose.mainClock.advanceTimeBy(700)
        action(R.string.tool_viewer_original_desc).assertIsDisplayed()
        compose.runOnIdle { adjusted=true;revision++ }
        action(R.string.tool_viewer_adjusted_basis_desc).assertIsDisplayed()
        action(R.string.tool_viewer_original_desc).assertDoesNotExist()
        compose.runOnIdle { assertTrue(held);assertEquals(listOf("down"),events);adjusted=false }
        action(R.string.tool_viewer_original_desc).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("down"), events)
            locked = true
        }
        compose.waitForIdle()
        action(R.string.tool_viewer_original_desc).assertDoesNotExist()
        plate.performTouchInput { advanceEventTime(2_150); up() }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle {
            assertFalse(held)
            assertEquals(listOf("down", "up"), events)
            locked = false
        }
        plate.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(350)
        plate.performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(350)
        compose.runOnIdle { assertEquals(listOf("down", "up", "down", "up"), events) }
    }

    @Test fun splitIsAdjustableAndSurvivesAFullOriginalPeek() {
        val before = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        val after = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        var peek by mutableStateOf(false)
        compose.setContent { Box(Modifier.fillMaxSize()) { CompareSlider(before, after, showOriginal = peek) } }
        val slider = action(R.string.tool_viewer_compare_desc)
        fun position() = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(.5f, position(), .001f)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.23f)) }
        assertEquals(.23f, position(), .001f)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { assertFalse(it(Float.NaN)) }
        compose.runOnIdle { peek = true }
        action(R.string.sp_state_original).assertIsDisplayed()
        compose.runOnIdle { peek = false }
        assertEquals(.23f, position(), .001f)
        slider.performTouchInput { click(centerRight) }
        assertTrue(position() > .95f)
    }
}

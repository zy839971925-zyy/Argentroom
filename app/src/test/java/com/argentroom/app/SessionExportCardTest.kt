/* Argentroom · the readout stays local, legible and unambiguous. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.diagnostics.DiagLog
import com.argentroom.app.diagnostics.DiagnosticMaintenanceActions
import com.argentroom.app.diagnostics.SessionExportCard
import com.argentroom.app.export.EditorExportTrace.Route
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportReading
import com.argentroom.app.export.ExportReading.Part
import com.argentroom.app.export.ExportRouteDecoder
import com.argentroom.app.export.ExportRouteProof
import com.argentroom.app.export.sessionExportTiming
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionExportCardTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val saved = ExportReading.Saved(
        ExportFormat.JPEG, Route.RENDER, false,
        ExportReading.Pixels(6000, 4000), ExportReading.Pixels(5600, 3860), ExportReading.Pixels(4080, 3060),
        15_001, 455, listOf(
            ExportReading.Section(Part.PREPARE, 350),
            ExportReading.Section(Part.READ, 1_100),
            ExportReading.Section(Part.RENDER, 12_200),
            ExportReading.Section(Part.WRITE, 1_351),
        ),
    )
    private val state = MutableStateFlow<ExportReading?>(saved)

    @Test fun diagnosticClearRequiresAnExplicitConfirmationAndCancelDoesNotDelete() {
        var events=0
        var crash=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                Column { DiagnosticMaintenanceActions(true,{events++},{crash++}) }
            }
        }
        fun press(res:Int)=compose.onNodeWithText(context.getString(res)).performClick()
        press(R.string.diag_clear_logs)
        compose.runOnIdle { assertEquals(0,events);assertEquals(0,crash) }
        press(R.string.editor_cancel)
        compose.runOnIdle { assertEquals(0,events);assertEquals(0,crash) }
        press(R.string.diag_clear_logs)
        press(R.string.screen_diag_clear)
        compose.runOnIdle { assertEquals(1,events);assertEquals(0,crash) }
        press(R.string.screen_diag_clear_crash_desc)
        press(R.string.screen_diag_clear)
        compose.runOnIdle { assertEquals(1,events);assertEquals(1,crash) }
    }

    private fun mount(rtl: Boolean = false, reduce: Boolean = false, session: Boolean = false) {
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, 1.75f),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalSpReduceMotion provides reduce,
                ) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    ) {
                        if (session) SessionExportCard() else SessionExportCard(state)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun node(label: String) = compose.onNodeWithText(label, useUnmergedTree = true)
    private fun label(res: Int) = node(context.getString(res))

    private fun verifyLine(text: String) {
        val lines = mutableListOf<TextLayoutResult>()
        node(text).performScrollTo().assertIsDisplayed().performSemanticsAction(
            SemanticsActions.GetTextLayoutResult,
        ) { it(lines) }
        val layout = lines.single()
        assertFalse(layout.didOverflowHeight)
        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        for (i in 0 until layout.lineCount) {
            assertFalse(layout.isLineEllipsized(i))
            assertTrue(layout.getLineLeft(i) >= -0.5f && layout.getLineRight(i) <= layout.size.width + 0.5f)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun requestedAndActualStagesStaySeparateAtLargeFont() {
        val actual = ExportRouteDecoder.read("fast_film=exp2/dev3/grain4 gpu_film=ok1/calls2/first:x:y")
        state.value = saved.copy(proof = ExportRouteProof(3840, true, false, true, actual))
        mount()
        label(R.string.diag_route_film).assertDoesNotExist()
        label(R.string.diag_photo_details).performScrollTo().performClick()
        verifyLine("3840 px")
        verifyLine("Fast / Exact")
        verifyLine("2 / 3 / 4")
        verifyLine("1 / 2")
        verifyLine(context.getString(R.string.diag_route_cpu))
        verifyLine(context.getString(R.string.diag_route_note))
        label(R.string.diag_route_halo).assertDoesNotExist()
        label(R.string.diag_route_dir).assertDoesNotExist()
        compose.runOnIdle { state.value = ExportReading.Running }
        label(R.string.diag_photo_running).assertExists()
        node("1 / 2").assertDoesNotExist()
    }

    @Test fun missingNativeSummaryNeverTurnsIntoADeviceClaim() {
        state.value = saved.copy(proof = ExportRouteProof(null, false, false, true))
        mount(reduce = true)
        label(R.string.diag_photo_details).performScrollTo().performClick()
        verifyLine(context.getString(R.string.diag_route_unknown))
        label(R.string.diag_route_uncapped).assertExists()
        label(R.string.diag_route_film).assertDoesNotExist()
        label(R.string.diag_route_idle).assertDoesNotExist()
    }

    @Test fun durationAndBreakdownStayDistinctAndNeverOutliveTheRun() {
        mount()
        verifyLine("15.001 s")
        verifyLine("4080 × 3060")
        node("0.455 s").assertDoesNotExist()
        label(R.string.diag_photo_details).performScrollTo().performClick()
        verifyLine("12.200 s")
        verifyLine("0.455 s")
        verifyLine("6000 × 4000")
        verifyLine("5600 × 3860")
        for ((replacement, id) in listOf(
            ExportReading.Running to R.string.diag_photo_running,
            ExportReading.Cancelled to R.string.diag_photo_cancelled,
            ExportReading.Failed to R.string.diag_photo_failed,
            ExportReading.Unconfirmed to R.string.diag_photo_unconfirmed,
            ExportReading.SavedWithoutTiming to R.string.diag_photo_untimed,
        )) {
            compose.runOnIdle { state.value = replacement }
            label(id).performScrollTo().assertIsDisplayed()
            node("15.001 s").assertDoesNotExist()
            node("0.455 s").assertDoesNotExist()
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun reusedFileHasNoInventedDimensionsOrRenderTime() {
        state.value = saved.copy(
            route = Route.ENCODED_CACHE, decoded = null, rendered = null, output = null,
            toSaveMs = 54, steps = listOf(ExportReading.Section(Part.WRITE, 54)),
        )
        mount(reduce = true)
        verifyLine("0.054 秒")
        verifyLine(context.getString(ExportFormat.JPEG.labelRes) + " · " + context.getString(R.string.diag_photo_file))
        label(R.string.diag_photo_details).performScrollTo().performClick()
        label(R.string.diag_photo_render).assertDoesNotExist()
        label(R.string.diag_photo_output).assertDoesNotExist()
        verifyLine(context.getString(R.string.diag_photo_no_size))
        label(R.string.diag_photo_less).performScrollTo().performClick()
        label(R.string.diag_photo_no_size).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "de-rDE-w320dp-h600dp-port-mdpi")
    fun numericGroupsKeepLocalizedDecimalsAndDimensionOrderInMirroredLayouts() {
        mount(rtl = true)
        verifyLine("\u206615,001 s\u2069")
        verifyLine("\u20664080 × 3060\u2069")
        label(R.string.diag_photo_details).performScrollTo().performClick()
        verifyLine(context.getString(R.string.diag_photo_after))
    }

    @Test fun clearLogsAlsoForgetsTheActiveReadout() {
        sessionExportTiming.begin(true)
        try {
            mount(session = true)
            label(R.string.diag_photo_running).assertIsDisplayed()
            compose.runOnIdle { DiagLog.clear(context) }
            label(R.string.diag_photo_heading).assertDoesNotExist()
            assertNull(sessionExportTiming.value.value)
        } finally {
            sessionExportTiming.clear()
        }
    }
}

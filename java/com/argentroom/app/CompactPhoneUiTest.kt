/* Argentroom · verify the actual phone editor, including its floating sheets. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.argentroom.app.editor.PreviewRegion
import com.argentroom.app.library.BrowseFrame
import com.argentroom.app.library.FolderStripModel
import com.argentroom.app.silverphase.SpExportStatus
import com.argentroom.app.silverphase.SpPhoneEditorBody
import com.argentroom.app.silverphase.SpPhoneSlots
import com.argentroom.app.silverphase.SpTextAction
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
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
class CompactPhoneUiTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val progress = MutableStateFlow(0f)
    private lateinit var view: View
    private var open by mutableStateOf(false)
    private var hidden by mutableStateOf(false)
    private var chart by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var clicked = -1

    private fun mount(folder: FolderStripModel? = null, rtl: Boolean = false) {
        val bitmap = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, 1.75f),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    val owner = LocalView.current
                    SideEffect { view = owner }
                    SpPhoneEditorBody(
                        stage = null, onStage = {}, onClosePanel = {}, onResetStage = {},
                        tabsEnabled = true, chromeHidden = hidden, backEnabled = true,
                        reduceMotion = true, reduceTransparency = false,
                        materialsOpenForPaper = null, materialOrigin = null, onMaterialsDone = {},
                        toolsOpen = open, toolsTitle = res.getString(R.string.sp_more_tools_title),
                        toolsBack = null, onToolsClose = { open = false },
                        onBack = {}, exportVisible = true, exportEnabled = true, onExport = {},
                        menuItems = { emptyList() },
                        slots = SpPhoneSlots(
                            empty = null, materialList = {}, panelContent = {},
                            status = { SpExportStatus("File", "4080 × 3060", "Ready", false, progress) },
                            toolsContent = { repeat(24) { i -> SpTextAction("Control $i") { clicked = i } } },
                            canvas = {
                                Box(Modifier.fillMaxSize().testTag("canvas")) {
                                    PreviewRegion(
                                        zoomRequests = emptyFlow(), preview = bitmap, placeholder = null, before = null,
                                        busy = false, decoding = false, exporting = false, renderErr = error,
                                        compareMode = false, showHistogram = chart, showClipping = false,
                                        gpuEnabled = false, gpuProxy = null, gpuLut = null, gpuGain = 1f,
                                        onPointPicked = { _, _ -> }, onOpenMagnifier = {}, renderKey = 0,
                                        roiOverlay = null, onRoiSettled = {}, onRoiCleared = {}, strip = folder,
                                    )
                                }
                            },
                        ),
                    )
                }
            }
        }
        val description = hasContentDescription(res.getString(R.string.tool_viewer_histogram_desc_clipped_low))
        compose.waitUntil(5_000) { compose.onAllNodes(description, true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun frame() = compose.onNodeWithTag("canvas", true).fetchSemanticsNode().boundsInRoot
    private fun plot() = compose.onNodeWithContentDescription(
        res.getString(R.string.tool_viewer_histogram_desc_clipped_low), useUnmergedTree = true,
    )

    private fun keyboard(height: Int) {
        compose.runOnUiThread {
            val type = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(type, Insets.of(0, 0, 0, height)).setVisible(type, height != 0).build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        compose.waitForIdle()
    }

    @Test fun immersivePreviewReclaimsBothControlBandsAndRestoresTheInspector() {
        mount()
        val closed = frame()
        compose.runOnIdle { open = true }
        val inspecting = frame()
        compose.runOnIdle { hidden = true }
        val full = frame()
        assertTrue(full.top <= closed.top - 48f)
        assertTrue(full.bottom >= closed.bottom + 48f)
        compose.runOnIdle { hidden = false }
        assertEquals(inspecting, frame())
        compose.onNodeWithText("Control 0").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, clicked) }
    }

    @Test fun shortSheetAndKeyboardKeepThePhotoAndTheLastRow() {
        mount()
        val full = frame()
        compose.runOnIdle { open = true }
        val fitted = frame()
        assertTrue(fitted.height >= 80f && fitted.height < full.height)
        val halfWidth = fitted.height * 0.75f // 96 × 64 at fit
        val photo = Rect(fitted.center.x - halfWidth, fitted.top, fitted.center.x + halfWidth, fitted.bottom)
        assertFalse(plot().assertIsDisplayed().fetchSemanticsNode().boundsInRoot.overlaps(photo))
        compose.runOnIdle { chart = false }
        assertEquals(fitted, frame())
        keyboard(240)
        assertTrue(frame().height in 40f..75f)
        val last = compose.onNodeWithText("Control 23").performScrollTo().assertIsDisplayed()
        assertTrue(last.fetchSemanticsNode().boundsInRoot.height >= 48f)
        last.performTouchInput { click() }
        compose.runOnIdle { assertEquals(23, clicked) }
        keyboard(0)
        assertEquals(fitted, frame())
        compose.onNodeWithContentDescription(res.getString(R.string.sp_collapse_panel)).performClick()
        assertEquals(full, frame())
    }

    @Test fun folderNumbersAndLongErrorsDoNotCompeteWithThePlot() {
        // The list stays closed; no provider calls, loading or allocation of 20,000 rows.
        val frames = object : AbstractList<BrowseFrame>() {
            override val size = 20_000
            override fun get(index: Int) = BrowseFrame("content://example/fake/$index", false)
        }
        mount(FolderStripModel(frames, 9_999, null, 0, true, Dispatchers.IO) {}, rtl = true)
        val button = compose.onNodeWithContentDescription(
            res.getString(R.string.editor_folder_strip_show), useUnmergedTree = true,
        ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(res.getString(R.string.editor_folder_strip_counter, 10_000, 20_000), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val text = results.single()
        assertEquals(1, text.lineCount)
        assertFalse(text.isLineEllipsized(0))
        assertEquals(text.layoutInput.text.length, text.getLineEnd(0, visibleEnd = true))
        assertTrue(text.getLineBottom(0) <= text.size.height)
        val fitted = frame()
        assertFalse(plot().assertIsDisplayed().fetchSemanticsNode().boundsInRoot.overlaps(button))
        compose.runOnIdle { error = "Processing failed for this test image" }
        val label = res.getString(R.string.editor_pill_render_error, error)
        val message = compose.onNodeWithContentDescription(label, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertFalse(message.overlaps(button))
        assertFalse(message.overlaps(plot().assertIsDisplayed().fetchSemanticsNode().boundsInRoot))
        assertEquals(fitted, frame())
    }

    @Test fun shortStripClosesByTouchAndKeepsKeyboardErrorAndNavigationReachable() {
        val selected = mutableListOf<Int>()
        val frames = List(6) { BrowseFrame("content://example/fake/$it", false) }
        mount(FolderStripModel(frames, 2, null, 0, true, Dispatchers.IO) { selected += it }, rtl = true)
        compose.runOnIdle { open = true }
        val fitted = frame()
        fun toggle(open: Boolean) = compose.onNodeWithContentDescription(
            res.getString(if (open) R.string.editor_folder_strip_hide else R.string.editor_folder_strip_show),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        toggle(false).performTouchInput { click() }
        // Calling the semantics action alone would not detect a row covering its own close button.
        toggle(true).performTouchInput { click() }
        toggle(false).performTouchInput { click() }
        assertEquals(fitted, frame())
        keyboard(240)
        compose.runOnIdle { error = "Please try again" }
        val status = compose.onNodeWithContentDescription(
            res.getString(R.string.editor_pill_render_error, error), useUnmergedTree = true,
        ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val counter = toggle(true).fetchSemanticsNode().boundsInRoot
        val row = compose.onNode(hasScrollToIndexAction(), true)
        val bounds = row.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("thumbnail touch target must stay reachable: $bounds", bounds.height >= 48 && bounds.width >= 72)
        assertFalse(counter.overlaps(bounds) || status.overlaps(bounds) || status.overlaps(counter))
        compose.runOnIdle { error = null }
        keyboard(0)
        row.performScrollToIndex(5)
        compose.onNodeWithContentDescription(
            res.getString(R.string.editor_folder_strip_frame, 6, 6), useUnmergedTree = true,
        ).assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(5), selected) }
    }
}

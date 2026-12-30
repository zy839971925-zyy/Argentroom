/* Argentroom · keep the sampled histogram clear of live announcements. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.PreviewInstruments
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewInstrumentsUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val res get() = RuntimeEnvironment.getApplication().resources
    private val busy get() = res.getString(R.string.editor_rendering)
    private val chart get() = res.getString(R.string.tool_viewer_histogram_desc_clipped_both)
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private var rendering by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var height by mutableStateOf(260)
    private var visible by mutableStateOf(true)

    private fun mount(scale: Float = 1f, rtl: Boolean = false, reduce: Boolean = false) {
        val preview = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        preview.eraseColor(android.graphics.Color.BLACK)
        Canvas(preview).drawRect(48f, 0f, 96f, 64f, Paint().apply { color = android.graphics.Color.WHITE })
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, scale),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalSpReduceMotion provides reduce,
                ) {
                    Box(Modifier.fillMaxWidth().height(height.dp).testTag("frame")) {
                        PreviewInstruments(preview.takeIf { visible }, false, rendering, false, error)
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(chart).fetchSemanticsNodes().size == 1
        }
    }

    private fun bounds(label: String): Rect =
        compose.onNodeWithContentDescription(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun clearReadouts(label: String): Rect {
        val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
        val plot = bounds(chart)
        val status = bounds(label)
        assertTrue(frame.contains(plot.center))
        assertTrue(frame.contains(status.center))
        assertFalse("status $status overlaps chart $plot", status.overlaps(plot))
        compose.onNodeWithContentDescription(label).assert(polite)
        compose.onAllNodes(polite).assertCountEquals(1)
        return plot
    }

    private fun checkPlacement() {
        val original = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
        val plot = clearReadouts(busy)
        val message = "Unable to process this frame. Please try another photo."
        compose.runOnIdle {
            rendering = false
            error = message
        }
        val description = res.getString(R.string.editor_pill_render_error, message)
        assertEquals(plot, clearReadouts(description))
        assertEquals(original, compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { height = 62 }
        bounds(description)
        compose.onNodeWithContentDescription(chart).assertIsNotDisplayed()
        compose.runOnIdle { error = null }
        bounds(chart)
        compose.onAllNodes(polite).assertCountEquals(0)
        compose.runOnIdle { visible = false; rendering = true }
        bounds(busy)
        compose.onNodeWithContentDescription(chart).assertDoesNotExist()
    }

    @Test fun errorDoesNotCoverOptionalReadoutAndFadingOutNeverLeavesAReportedTiming() {
        mount()
        checkPlacement()
    }

    @Test
    @Config(qualifiers = "de-rDE-w320dp-h600dp-port-mdpi")
    fun largeTypeAndRtlWithReducedMotion() {
        mount(scale = 1.75f, rtl = true, reduce = true)
        checkPlacement()
    }
}

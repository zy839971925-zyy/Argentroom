// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Compose controls only. No hardware capture or claim about the sensor's final output. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
class CameraSourceChoiceUiTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val choices = mutableListOf<Boolean>()
    private var raw by mutableStateOf<Boolean?>(true)
    private var front by mutableStateOf(false)
    private var quick by mutableStateOf(false)
    private var liveLook by mutableStateOf(true)
    private var reduced by mutableStateOf(false)
    private var monitor by mutableStateOf(false)
    private var nativeCandidate by mutableStateOf(false)
    private var atUnity by mutableStateOf(true)
    private var enabled by mutableStateOf(true)
    private var grid by mutableStateOf(GridMode.THIRDS)
    private var level by mutableStateOf(false)

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun gate() = compose.onNodeWithContentDescription(label(R.string.camera_source_title))
    private fun text(id: Int) = compose.onNodeWithText(label(id))

    private fun recordMenu(name: String) {
        if (System.getenv("ARGENTROOM_DESK_PROOFS") != "1" && System.getenv("ARGENTROOM_STUDIO_PROOFS") != "1") return
        val menu = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        val dir = java.io.File("build/reports/desk-proofs").also { it.mkdirs() }
        java.io.File(dir, "camera-source-$name.png").outputStream().use {
            assertTrue(menu.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun mount(scale: Float = 1f) {
        // Android's popup and dialog roots get density from the host configuration.
        // A LocalDensity override alone can leave the floated content at 1x.
        RuntimeEnvironment.setFontScale(scale)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                SpektraTheme(dark = true, dynamicColor = false) {
                    CompositionLocalProvider(com.argentroom.app.silverphase.LocalSpReduceMotion provides reduced) {
                    CompositionMenu(grid, level, enabled, 0f, { grid = it }, { level = it }, if(front)null else raw, {
                        choices += it
                        raw = it
                        quick = false
                    }, atUnity, quick = quick, onQuick = { quick = !quick },
                        monitor = monitor, onMonitor = { monitor = !monitor }, frontJpegOnly=front, nativeRawCandidate=nativeCandidate,
                        liveLook=liveLook, onLiveLook={liveLook=!liveLook})
                    }
                }
            }
        }
    }

    @Test fun quickJpegAndMeterAreIndependentAndDoNotReplaceTheSavedFormat() {
        mount()
        gate().performClick()
        text(R.string.cam_quick).assertIsNotSelected().performClick()
        gate().assert(hasStateDescription(label(R.string.cam_quick))).performClick()
        text(R.string.spcam_prefer_raw).assertIsNotSelected()
        text(R.string.camera_source_jpeg).assertIsNotSelected()
        text(R.string.cam_quick).assertIsSelected()
        text(R.string.cam_meter_toggle).assertDoesNotExist()
        text(R.string.finder_tab_view).performScrollTo().performClick()
        text(R.string.finder_source).performScrollTo().performClick()
        text(R.string.cam_quick).assertIsSelected()
        text(R.string.finder_tab_view).performScrollTo().performClick()
        text(R.string.camera_live_look_note).assertDoesNotExist()
        val help = RuntimeEnvironment.getApplication().getString(R.string.widget_help_badge_description, label(R.string.camera_live_look_toggle))
        compose.onNodeWithContentDescription(help).performScrollTo().performClick()
        text(R.string.camera_live_look_note).assertIsDisplayed()
        text(R.string.screen_close).performClick()
        compose.runOnIdle { assertTrue(liveLook && quick && !monitor) }
        gate().performClick()
        text(R.string.finder_tab_view).performScrollTo().performClick()
        text(R.string.cam_meter_toggle).performScrollTo().performClick()
        compose.runOnIdle {
            assertTrue(monitor && quick && raw == true)
            assertTrue(choices.isEmpty())
        }
        gate().performClick()
        text(R.string.spcam_prefer_raw).performScrollTo().performClick()
        gate().assert(hasStateDescription(label(R.string.spcam_prefer_raw)))
        compose.runOnIdle { assertTrue(monitor && !quick) }
    }

    @Test fun formatMenuGrowsAndFoldsIntoItsTriggerWithoutChangingCapture() {
        mount()
        compose.mainClock.autoAdvance = false
        try {
            fun frame(name: String): android.graphics.Bitmap {
                val bitmap = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
                if (System.getenv("ARGENTROOM_STUDIO_PROOFS") == "1") {
                    val dir = java.io.File("build/reports/desk-proofs").apply { mkdirs() }
                    dir.resolve("finder-morph-$name.png").outputStream().use {
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                return bitmap
            }
            gate().performClick()
            compose.mainClock.advanceTimeBy(48)
            val opening = frame("open-048")
            compose.mainClock.advanceTimeBy(96)
            val visible = frame("open-144")
            assertTrue("Rendered opening must change", !opening.sameAs(visible))
            // Choose the already active format during the spring, not after waiting to settle.
            text(R.string.spcam_prefer_raw).performClick()
            compose.mainClock.advanceTimeBy(64)
            val closing = frame("close-064")
            assertTrue("Closing must not leave a static full plate", !visible.sameAs(closing))
            compose.mainClock.advanceTimeBy(640)
            gate().assertIsDisplayed()
            compose.onNode(isPopup()).assertDoesNotExist()
            compose.runOnUiThread { assertTrue(choices.isEmpty()); reduced = true }
        } finally { compose.mainClock.autoAdvance = true }
        // Let Android attach the independent Popup window (not a Compose animation).
        gate().assertIsDisplayed().performClick()
        text(R.string.camera_source_jpeg).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            text(R.string.camera_source_jpeg).performClick()
            compose.mainClock.advanceTimeBy(32)
            // Two UI frames: sufficient for removal, not for Material's stock exit animation.
            compose.onNode(isPopup()).assertDoesNotExist()
        } finally { compose.mainClock.autoAdvance = true }
        gate().assert(hasStateDescription(label(R.string.camera_source_jpeg)))
        compose.runOnIdle { assertEquals(listOf(false), choices) }
    }

    @Test fun aDifferentCropUpdatesTheExpectedSourceButDoesNotRewriteThePreference() {
        mount()
        gate().assert(hasStateDescription(label(R.string.spcam_prefer_raw)))
        compose.runOnIdle { atUnity = false }
        gate().assert(hasStateDescription(label(R.string.camera_source_fallback)))
        compose.runOnIdle { nativeCandidate = true }
        gate().assert(hasStateDescription(label(R.string.camera_native_raw_candidate)))
        compose.runOnIdle { nativeCandidate = false }
        gate().assert(hasStateDescription(label(R.string.camera_source_fallback))).performClick()
        recordMenu("crop")
        text(R.string.spcam_prefer_raw).assertIsSelected().performClick()
        compose.runOnIdle {
            assertTrue(choices.isEmpty())
            atUnity = true
        }
        gate().assert(hasStateDescription(label(R.string.spcam_prefer_raw))).performClick()
        text(R.string.camera_source_jpeg).assertIsNotSelected().performClick()
        gate().assert(hasStateDescription(label(R.string.camera_source_jpeg))).performClick()
        text(R.string.camera_source_jpeg).assertIsSelected().performClick()
        compose.runOnIdle { assertEquals(listOf(false), choices) }
        gate().performClick()
        text(R.string.spcam_prefer_raw).performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), choices) }
    }

    @Test fun aLensSwitchOrACaptureClosesTheMenuWithoutChangingTheSession() {
        mount()
        gate().performClick()
        text(R.string.camera_source_jpeg).assertIsDisplayed()
        compose.runOnIdle { enabled = false }
        gate().assertIsNotEnabled()
        text(R.string.camera_source_jpeg).assertDoesNotExist()
        compose.runOnIdle { enabled = true }
        text(R.string.camera_source_jpeg).assertDoesNotExist()
        gate().performClick()
        compose.runOnIdle { raw = null }
        gate().assertDoesNotExist()
        compose.onNodeWithContentDescription(label(R.string.spcam_composition)).performClick()
        text(R.string.spcam_prefer_raw).assertDoesNotExist()
        text(R.string.camera_source_jpeg).assertDoesNotExist()
        text(R.string.spcam_grid_golden).performClick()
        compose.runOnIdle {
            assertEquals(GridMode.GOLDEN, grid)
            assertTrue(choices.isEmpty())
        }
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
    fun frontJpegMenuDoesNotRewriteTheBackRawPreference() {
        mount(2f)
        gate().assert(hasStateDescription(label(R.string.spcam_prefer_raw)))
        compose.runOnIdle { front=true }
        gate().assertDoesNotExist()
        compose.onNodeWithContentDescription(label(R.string.spcam_composition)).performClick()
        text(R.string.camera_front_jpeg_only).performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val note = compose.onNodeWithText(label(R.string.camera_front_jpeg_only),useUnmergedTree=true)
        note.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("English safety copy must wrap without ellipsis or overflow at 2x",
            layouts.isNotEmpty() && layouts.all { !it.hasVisualOverflow && it.lineCount > 1 })
        val live = compose.onNodeWithText(label(R.string.camera_live_look_toggle), useUnmergedTree=true)
        val meter = compose.onNodeWithText(label(R.string.cam_meter_toggle), useUnmergedTree=true)
        meter.performScrollTo().assertIsDisplayed()
        val gap = meter.fetchSemanticsNode().boundsInRoot.top - live.fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("Wrapped control labels need at least 8dp between their lines; gap=$gap", gap >= 8f)
        recordMenu("english-safe-320")
        text(R.string.spcam_prefer_raw).assertDoesNotExist()
        text(R.string.camera_source_jpeg).assertDoesNotExist()
        text(R.string.spcam_grid_golden).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(raw==true&&choices.isEmpty());front=false }
        gate().assert(hasStateDescription(label(R.string.spcam_prefer_raw))).performClick()
        text(R.string.spcam_prefer_raw).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w640dp-h320dp-land-mdpi")
    fun atLargeTypeInLandscapeTheSourceAndBottomAidsStillWork() {
        mount(1.8f)
        gate().assertIsDisplayed().performClick()
        compose.onNodeWithText(label(R.string.spcam_prefer_raw), useUnmergedTree = true)
            .assertHeightIsAtLeast(25.dp)
        recordMenu("large")
        text(R.string.camera_source_jpeg).performScrollTo().assertIsDisplayed().performClick()
        gate().performClick()
        text(R.string.finder_tab_view).performScrollTo().performClick()
        text(R.string.spcam_level).performScrollTo().assertIsDisplayed()
        recordMenu("large-bottom")
        text(R.string.spcam_level).performClick()
        compose.runOnIdle {
            assertTrue(level)
            assertEquals(listOf(false), choices)
        }
    }
}

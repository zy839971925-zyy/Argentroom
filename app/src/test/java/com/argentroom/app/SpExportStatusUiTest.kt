/* Argentroom for Android — status updates stay local to the visible phone HUD. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.argentroom.app.silverphase.LocalSpInlineStatus
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpStatusOverlay
import com.argentroom.app.silverphase.SpExportStatus
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
class SpExportStatusUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val progress = MutableStateFlow(0f)
    private var active by mutableStateOf(true)
    private var mounted by mutableStateOf(true)
    private var parentFrames = 0
    private val label get() = RuntimeEnvironment.getApplication().getString(R.string.sp_state_exporting)

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun mount(reduced: Boolean): LifecycleRegistry {
        lateinit var owner: Owner
        compose.runOnIdle { owner = Owner().also { it.lifecycle.currentState = Lifecycle.State.RESUMED } }
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSpReduceMotion provides reduced) {
                    SideEffect { parentFrames++ }
                    if (mounted) SpExportStatus("Sample.jpg", "4080 × 3060", "Ready", active, progress)
                }
            }
        }
        compose.waitForIdle()
        return owner.lifecycle
    }

    private fun change(action: () -> Unit) {
        compose.runOnIdle(action)
        compose.waitForIdle()
    }

    @Test fun oneLinePhotoCaptionKeepsTheCanvasFixedAndReservesTheLiveStateInBothDirections() {
        val name = "DAWN IN THE CITY 2026 · CONTACT SHEET 0-726361848241-12.jpg"
        var rtl by mutableStateOf(false)
        var value by mutableStateOf<Float?>(null)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalSpReduceMotion provides true,
                    LocalSpInlineStatus provides true,
                ) {
                    Box(Modifier.width(360.dp).testTag("info")) {
                        SpStatusOverlay(
                            name, "4080 × 3060", if (value == null) "Original" else "Export 79%",
                            progress = value,
                        )
                    }
                }
            }
        }
        val caption = compose.onNodeWithTag("info")
        val photoTop = caption.fetchSemanticsNode().boundsInRoot.bottom
        for (reverse in listOf(false, true)) {
            for (fraction in listOf(.79f, null)) {
                change { rtl = reverse; value = fraction }
                val status = if (fraction == null) "Original" else "Export 79%"
                val dimensions = if (reverse) "\u20664080 × 3060\u2069" else "4080 × 3060"
                val head = compose.onNodeWithText(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val info = compose.onNodeWithText("$status · $dimensions")
                    .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(photoTop, caption.fetchSemanticsNode().boundsInRoot.bottom, .5f)
                assertEquals(head.center.y, info.center.y, 1f)
                org.junit.Assert.assertTrue(if (reverse) info.right <= head.left else head.right <= info.left)
            }
        }
    }

    @Test fun narrowDeskKeepsThePercentageVisibleAtDoubleTypeWithoutMovingThePhoto() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f), LocalSpReduceMotion provides true) {
                Box(Modifier.width(180.dp).testTag("info")) {
                    SpExportStatus("Sample.jpg", "4080 × 3060", "Ready", active, progress)
                }
            }
        }
        fun photoTop() = compose.onNodeWithTag("info").fetchSemanticsNode().boundsInRoot.bottom
        val initial = photoTop()
        change { progress.value = 1f }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("99%", substring = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val line = results.single()
        val end = line.layoutInput.text.text.indexOf("99%") + 3
        org.junit.Assert.assertTrue(line.getLineEnd(0, visibleEnd = true) >= end)
        assertEquals(initial, photoTop(), .5f)
        change { active = false }
        assertEquals(initial, photoTop(), .5f)
    }

    @Test fun sourceInfoAtDoubleTypeKeepsRealDimensionsAndLiveProgressInOneStableTouchTarget(){
        RuntimeEnvironment.setFontScale(2f)
        var clicks=0
        active=false
        compose.setContent {
            SpektraTheme(dark = true,dynamicColor=false){
                CompositionLocalProvider(LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    Box(Modifier.width(180.dp).testTag("info-boundary")){
                        SpExportStatus("ARG_0001.DNG","Source 1376 × 1840 · Preview 383 × 512","Ready",active,progress,
                            onPhotoInfo={clicks++})
                    }
                }
            }
        }
        compose.waitForIdle()
        val action=compose.onNodeWithTag("ar_phone_photo_info").assertHasClickAction().assertIsDisplayed()
        val bottom=action.fetchSemanticsNode().boundsInRoot.bottom
        org.junit.Assert.assertTrue(action.fetchSemanticsNode().touchBoundsInRoot.height>=48f)
        compose.onNodeWithText("ARG_0001.DNG",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithText("Source 1376 × 1840 · Preview 383 × 512",substring=true,useUnmergedTree=true).assertIsDisplayed()
        action.performClick()
        compose.runOnIdle{assertEquals(1,clicks);active=true;progress.value=.73f}
        compose.waitForIdle()
        compose.onNodeWithText("73%",substring=true,useUnmergedTree=true).assertIsDisplayed()
        assertEquals(bottom,action.fetchSemanticsNode().boundsInRoot.bottom,.5f)
        change{active=false}
        assertEquals(bottom,action.fetchSemanticsNode().boundsInRoot.bottom,.5f)
        action.performClick()
        compose.runOnIdle{assertEquals(2,clicks)}
    }

    @Test fun ticksUpdateOneLabelNotTheParentAndDoNotClaimSuccess() {
        mount(reduced = false)
        val initial = parentFrames
        assertEquals(1, progress.subscriptionCount.value)
        for (percent in 1..24) {
            change { progress.value = percent / 32f }
            val expected = "$label " + (percent * 100 / 32) + "%"
            compose.onAllNodesWithText(expected, substring = true).assertCountEquals(1)
        }
        change { progress.value = 1f }
        compose.onNodeWithText("$label 99%", substring = true).assertExists()
        compose.onNodeWithText("100%", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Ready", substring = true).assertDoesNotExist()
        assertEquals(initial, parentFrames)
        change { active = false }
        compose.onNodeWithText("Ready", substring = true).assertExists()
        assertEquals(0, progress.subscriptionCount.value)
        val idle = parentFrames
        change { progress.value = .75f }
        assertEquals(idle, parentFrames)
    }

    @Test fun stopDetachAndResumeObserveOnlyTheCurrentValue() {
        val owner = mount(reduced = true)
        change { progress.value = .25f }
        change { owner.currentState = Lifecycle.State.CREATED }
        assertEquals(0, progress.subscriptionCount.value)
        change { progress.value = .5f }
        compose.onNodeWithText("$label 25%", substring = true).assertExists()
        change { owner.currentState = Lifecycle.State.STARTED }
        assertEquals(1, progress.subscriptionCount.value)
        compose.onNodeWithText("$label 50%", substring = true).assertExists()
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f)) {
            change { progress.value = bad }
            compose.onNodeWithText("4080 × 3060 · $label").assertExists()
        }
        change { mounted = false }
        assertEquals(0, progress.subscriptionCount.value)
        compose.onNodeWithText("Sample.jpg").assertDoesNotExist()
    }
}

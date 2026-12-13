/* Argentroom for Android — status updates stay local to the visible phone HUD. GPLv3. */
package com.argentroom.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.argentroom.app.silverphase.LocalSpReduceMotion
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

/* Argentroom — reduced motion keeps the controls and real progress available. GPLv3. */
package com.argentroom.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpTickRuler
import com.argentroom.app.silverphase.StudioFeedback
import com.argentroom.app.ui.SpectraLoadingIndicator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h540dp-port-mdpi")
class StudioTravelTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun aQuietIndeterminateWaitIsStillAnnouncedAndInlineHelpSkipsResize() {
        assertEquals(EnterTransition.None, SpMotion.revealPanel(true))
        assertEquals(ExitTransition.None, SpMotion.hidePanel(true))
        assertNotEquals(EnterTransition.None, SpMotion.revealPanel(false))
        assertNotEquals(ExitTransition.None, SpMotion.hidePanel(false))
        compose.setContent {
            StudioFeedback(systemMotionOff = true, reduceMotion = false, hapticsEnabled = true) {
                SpectraLoadingIndicator(modifier = Modifier.testTag("waiting"))
            }
        }
        val config = compose.onNodeWithTag("waiting").assertIsDisplayed().fetchSemanticsNode().config
        assertEquals(ProgressBarRangeInfo.Indeterminate, config[SemanticsProperties.ProgressBarRangeInfo])
        assertEquals(
            RuntimeEnvironment.getApplication().getString(R.string.sp_state_processing),
            config[SemanticsProperties.StateDescription],
        )
    }

    @Test fun motionPreferenceCanChangeDuringADragWithoutDroppingOrSplittingTheEdit() {
        val quiet = mutableStateOf(false)
        val value = mutableStateOf(0.0)
        val updates = mutableListOf<Double>()
        val touch = mutableListOf<Boolean>()
        compose.setContent {
            StudioFeedback(systemMotionOff = false, reduceMotion = quiet.value, hapticsEnabled = false) {
                SpTickRuler(
                    value = value.value, lo = -4.0, hi = 4.0, anchor = 0.0, resolution = .01, step = .1,
                    enabled = true, onPreview = { updates += it; value.value = it },
                    onDragging = { touch += it }, onReset = { fail("drag must not reset") },
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("ticks"),
                )
            }
        }
        val ruler = compose.onNodeWithTag("ticks")
        ruler.performTouchInput {
            down(center)
            moveBy(Offset(-50f, 0f))
            moveBy(Offset(-20f, 0f))
        }
        val before = compose.runOnIdle {
            assertEquals(listOf(true), touch)
            assertTrue(value.value > 0.0)
            quiet.value = true
            value.value
        }
        compose.waitForIdle()
        ruler.performTouchInput { moveBy(Offset(-36f, 0f)); up() }
        compose.runOnIdle {
            assertEquals(listOf(true, false), touch)
            assertTrue(updates.last() > before)
            assertEquals(updates.distinct(), updates)
        }
        ruler.performTouchInput { down(center); moveBy(Offset(50f, 0f)); cancel() }
        compose.runOnIdle { assertEquals(listOf(true, false, true, false), touch) }
    }
}

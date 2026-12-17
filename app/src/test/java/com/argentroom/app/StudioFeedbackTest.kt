/* Argentroom. GPL-3.0-or-later. Device-independent routing, not a motor measurement. */
package com.argentroom.app

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpHaptics
import com.argentroom.app.silverphase.StudioFeedback
import com.argentroom.app.silverphase.rememberSpHaptics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StudioFeedbackTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun muteAlreadyCapturedGestureCallbacksWithoutRestartingThemOrChangingOtherWindows() {
        val frames = mutableListOf<Int>()
        val gestures = mutableListOf<HapticFeedbackType>()
        val target = object : View(RuntimeEnvironment.getApplication()) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean = frames.add(feedbackConstant)
        }
        val parent = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                gestures += hapticFeedbackType
            }
        }
        val muted = mutableStateOf(false)
        val local = mutableStateOf(false)
        val system = mutableStateOf(false)
        lateinit var handle: SpHaptics
        lateinit var composeHandle: HapticFeedback
        var reduced = false
        compose.setContent {
            CompositionLocalProvider(LocalView provides target, LocalHapticFeedback provides parent) {
                StudioFeedback(system.value, local.value, !muted.value) {
                    val touch = rememberSpHaptics()
                    val feedback = LocalHapticFeedback.current
                    val motion = LocalSpReduceMotion.current
                    SideEffect {
                        handle = touch
                        composeHandle = feedback
                        reduced = motion
                    }
                }
            }
        }
        compose.waitForIdle()
        val captured = handle
        val lastFeedback = composeHandle
        fun burst() {
            captured.select()
            captured.tick(major = false)
            captured.release()
            lastFeedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        compose.runOnIdle {
            assertFalse(reduced)
            burst()
            assertEquals(listOf(
                HapticFeedbackConstants.SEGMENT_TICK,
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK,
                HapticFeedbackConstants.KEYBOARD_RELEASE,
            ), frames)
            assertEquals(1, gestures.size)
            muted.value = true
            local.value = true
        }
        compose.runOnIdle {
            assertSame(captured, handle)
            assertSame(lastFeedback, composeHandle)
            assertTrue(reduced)
            burst()
            assertEquals(3, frames.size)
            assertEquals(1, gestures.size)
            parent.performHapticFeedback(HapticFeedbackType.SegmentTick)
            assertEquals(2, gestures.size)
            local.value = false
            system.value = true
            muted.value = false
        }
        compose.runOnIdle {
            assertTrue(reduced)
            burst()
            assertEquals(6, frames.size)
            assertEquals(3, gestures.size)
            system.value = false
        }
        compose.runOnIdle { assertFalse(reduced) }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.PageSpring
import com.argentroom.app.silverphase.SpOptionRail
import com.argentroom.app.silverphase.SpText
import com.argentroom.app.silverphase.dockInput
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.app.ui.StudioChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Full Compose UI touch regression suite for glass capsule interaction invariants.
 * Executed on x86_64 CI (Robolectric NATIVE runtime unsupported on Linux/aarch64).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-mdpi")
class GlassCapsuleRegressionTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val options = listOf("left" to "Left", "mid" to "Middle", "right" to "Right")
    private var selected by mutableStateOf("left")
    private val commits = mutableListOf<String>()
    private val railRecomposeCount = mutableIntStateOf(0)
    private val rail get() = compose.onNodeWithTag("capsule")

    @Before fun bind() {
        SpText.bind(RuntimeEnvironment.getApplication().resources)
        selected = "left"
        commits.clear()
        railRecomposeCount.intValue = 0
    }

    private fun mount(rtl: Boolean = false, reduce: Boolean = false, glass: Boolean = true) {
        val dir = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        compose.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides dir,
                LocalSpReduceMotion provides reduce,
                LocalStudioChrome provides StudioChrome(
                    style = if (glass) StudioStyle.GLASS else StudioStyle.MATERIAL,
                    opaque = !glass,
                    refract = false,
                ),
            ) {
                SpektraTheme(dark = true, dynamicColor = false, studioStyle = if (glass) StudioStyle.GLASS else StudioStyle.MATERIAL) {
                    Box(Modifier.fillMaxWidth().padding(16.dp)) {
                        SideEffect { railRecomposeCount.intValue++ }
                        SpOptionRail(
                            options = options,
                            current = selected,
                            modifier = Modifier.testTag("capsule"),
                            pageNavigation = true,
                            onSelect = {
                                commits += it
                                selected = it
                            },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun leftThenRightClicksCommitExactTargetEveryTime() {
        mount()
        rail.performTouchInput { click(Offset(width * 0.16f, centerY)) }
        compose.waitForIdle()
        rail.performTouchInput { click(Offset(width * 0.84f, centerY)) }
        compose.mainClock.advanceTimeBy(320)
        compose.waitForIdle()
        assertEquals("right", selected)
        assertEquals(listOf("right"), commits)
    }

    @Test fun rapidAlternatingClicksAndMidAnimationSwitchesStayConsistent() {
        mount()
        val sequence = listOf(0.84f to "right", 0.16f to "left", 0.50f to "mid", 0.84f to "right", 0.16f to "left")
        for ((frac, expected) in sequence) {
            rail.performTouchInput { click(Offset(width * frac, centerY)) }
            // Intentionally switch before spring settles (60ms < ~300ms settle).
            compose.mainClock.advanceTimeBy(60)
            compose.waitForIdle()
            assertEquals(expected, selected)
        }
        assertEquals(sequence.map { it.second }, commits)
    }

    @Test fun boundaryClicksRespectStrictSlotOwnershipInLtr() {
        mount(rtl = false, reduce = true)
        rail.performTouchInput { click(Offset(width / 3f + 2f, centerY)) }
        compose.waitForIdle()
        assertEquals("mid", selected)
        rail.performTouchInput { click(Offset(width * 2f / 3f + 2f, centerY)) }
        compose.waitForIdle()
        assertEquals("right", selected)
        rail.performTouchInput { click(Offset(1f, centerY)) }
        compose.waitForIdle()
        assertEquals("left", selected)
    }

    @Test fun boundaryClicksRespectStrictSlotOwnershipInRtl() {
        mount(rtl = true, reduce = true)
        // In RTL, physical left edge belongs to slot 2 ("right"), right edge to slot 0 ("left").
        rail.performTouchInput { click(Offset(2f, centerY)) }
        compose.waitForIdle()
        assertEquals("right", selected)
        rail.performTouchInput { click(Offset(width - 2f, centerY)) }
        compose.waitForIdle()
        assertEquals("left", selected)
    }

    @Test fun holdAndContinuousDragAcrossAllSlotsCommitsDestinationOnceWithoutRecomposeStorm() {
        mount()
        val before = railRecomposeCount.intValue
        rail.performTouchInput {
            down(Offset(width * 0.16f, centerY))
            advanceEventTime(60)
            moveTo(Offset(width * 0.50f, centerY))
            advanceEventTime(48)
            moveTo(Offset(width * 0.84f, centerY))
            advanceEventTime(48)
        }
        assertTrue("Drag must not commit before release", commits.isEmpty())
        rail.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf("right"), commits)
        assertEquals("right", selected)
        // Allow at most the single selection commit recomposition on parent.
        assertTrue("Unexpected recompositions during drag: ${railRecomposeCount.intValue - before}",
            railRecomposeCount.intValue - before <= 2)
    }

    @Test fun cancelAndVerticalOutOfBoundsNeverCommitSelection() {
        mount(reduce = true)
        rail.performTouchInput {
            down(Offset(width * 0.84f, centerY))
            advanceEventTime(40)
            cancel()
        }
        rail.performTouchInput {
            down(Offset(width * 0.16f, centerY))
            advanceEventTime(40)
            moveTo(Offset(width * 0.84f, centerY - 300f))
            up()
        }
        compose.waitForIdle()
        assertTrue("Cancelled or out-of-bounds gesture must never commit: $commits", commits.isEmpty())
        assertEquals("left", selected)
    }

    @Test fun downOnRightWhileLeftIsSelectedOnlyPressesRightNeverLeft() {
        val spring = PageSpring()
        val seenPressed = mutableListOf<Int?>()
        val current = mutableStateOf<Int?>(0)
        compose.setContent {
            Box(
                Modifier.fillMaxWidth()
                    .testTag("raw_dock")
                    .dockInput(
                        state = spring,
                        count = 3,
                        selected = current.value,
                        pitch = 120f,
                        overflow = false,
                        scroll = { 0 },
                        choose = { current.value = it },
                    ),
            ) {
                androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().padding(vertical = 28.dp))
                SideEffect { seenPressed += spring.pressedSlot }
            }
        }
        compose.waitForIdle()
        seenPressed.clear()
        // First tap Left (0)
        compose.onNodeWithTag("raw_dock").performTouchInput { down(Offset(30f, centerY)) }
        compose.waitForIdle()
        assertEquals(0, spring.pressedSlot)
        compose.onNodeWithTag("raw_dock").performTouchInput { up() }
        compose.waitForIdle()
        seenPressed.clear()

        // Now press DOWN on Right (2) while Left (0) is selected
        compose.onNodeWithTag("raw_dock").performTouchInput { down(Offset(320f, centerY)) }
        compose.waitForIdle()
        assertEquals(2, spring.pressedSlot)
        assertTrue("Left (0) must NEVER be pressed when tapping Right (2): $seenPressed", 0 !in seenPressed)
        compose.onNodeWithTag("raw_dock").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(2, current.value)
        assertEquals(null, spring.pressedSlot)
    }
}

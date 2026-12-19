// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.ui.geometry.Offset
import com.argentroom.app.export.CODEX_SHIMMER_CYCLE_MS
import com.argentroom.app.export.codexShimmerPhase
import com.argentroom.app.silverphase.CapsuleInteractionState
import com.argentroom.app.silverphase.DockDragOptics
import com.argentroom.app.silverphase.dockSlotAt
import com.argentroom.app.silverphase.monotonicGripFactor
import com.argentroom.app.silverphase.smoothVelocityStrain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of decoupled glass capsule hit-testing, damping, and shimmer clock. */
class GlassCapsuleStateMachineTest {
    @Test fun dockSlotAtMatchesExactLayoutBoundariesInLtrAndRtl() {
        val viewport = 300
        val pitch = 100f
        // LTR boundaries: [0,100) -> 0, [100,200) -> 1, [200,300] -> 2
        assertEquals(0, dockSlotAt(0f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(0, dockSlotAt(1f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(0, dockSlotAt(99.9f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(1, dockSlotAt(100f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(1, dockSlotAt(199.9f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(2, dockSlotAt(200f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(2, dockSlotAt(299f, viewport, 0, pitch, 3, rtl = false))
        // Clamped overshoot & invalid inputs
        assertEquals(0, dockSlotAt(-50f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(2, dockSlotAt(450f, viewport, 0, pitch, 3, rtl = false))
        assertEquals(0, dockSlotAt(Float.NaN, viewport, 0, pitch, 3, rtl = false))
        assertEquals(0, dockSlotAt(50f, viewport, 0, 0f, 3, rtl = false))

        // RTL mirrors reading order cleanly
        assertEquals(2, dockSlotAt(1f, viewport, 0, pitch, 3, rtl = true))
        assertEquals(2, dockSlotAt(99f, viewport, 0, pitch, 3, rtl = true))
        assertEquals(1, dockSlotAt(150f, viewport, 0, pitch, 3, rtl = true))
        assertEquals(0, dockSlotAt(201f, viewport, 0, pitch, 3, rtl = true))
        assertEquals(0, dockSlotAt(299f, viewport, 0, pitch, 3, rtl = true))

        // Overflow scroll shifts logical coordinates without distorting slot width
        assertEquals(2, dockSlotAt(15f, viewport = 200, scroll = 200, pitch = 100f, count = 5, rtl = false))
        assertEquals(3, dockSlotAt(115f, viewport = 200, scroll = 200, pitch = 100f, count = 5, rtl = false))
    }

    @Test fun monotonicGripFactorDecaysSmoothlyWithoutReversalCusp() {
        val pitch = 100f
        assertEquals(1f, monotonicGripFactor(0f, pitch), 0.0001f)
        var prev = 1f
        for (step in 1..100) {
            val cur = monotonicGripFactor(step.toFloat(), pitch)
            assertTrue("Expected monotonic decay at step=$step: $cur > $prev", cur <= prev)
            assertTrue(cur in 0f..1f)
            prev = cur
        }
        assertEquals(0f, monotonicGripFactor(65f, pitch), 0.0001f)
        assertEquals(0f, monotonicGripFactor(180f, pitch), 0.0001f)
        assertEquals(0f, monotonicGripFactor(Float.NaN, pitch), 0.0001f)
    }

    @Test fun smoothVelocityStrainSuppressesStationaryHoldNoiseAndClampsSpikes() {
        val pitch = 120f
        val height = 56f
        val deadzone = 2.0f
        // Sub-deadzone capacitive micro-jitter stays strictly zero
        assertEquals(Offset.Zero, smoothVelocityStrain(0.4f, -0.3f, 0f, pitch, height, deadzone))
        assertEquals(Offset.Zero, smoothVelocityStrain(-1.5f, 1.2f, 5f, pitch, height, deadzone))
        // Huge 1ms coalesced spike stays smoothly saturated inside [-1, 1]
        val spike = smoothVelocityStrain(5000f, -5000f, 1_000_000f, pitch, height, deadzone)
        assertTrue(spike.x in -1f..1f && spike.y in -1f..1f)
        assertTrue(spike.x > 0.7f && spike.y < -0.7f)
        // NaN safety
        assertEquals(Offset.Zero, smoothVelocityStrain(Float.NaN, 1f, Float.POSITIVE_INFINITY, pitch, height, deadzone))
    }

    @Test fun decoupledInteractionStatePreventsCrossSlotBounceOnLeftThenRightTap() {
        var state = CapsuleInteractionState(selectedSlot = 0)
        // Tap Right (2) while Left (0) is selected: pressedSlot MUST be 2, NEVER 0
        state = state.onDown(hitSlot = 2)
        assertEquals(0, state.selectedSlot)
        assertEquals(2, state.pressedSlot)
        assertEquals(2, state.hoveredSlot)
        assertFalse(state.isDragging)

        // Release clears transient press without mutating parent-owned selection
        state = state.onRelease()
        assertEquals(0, state.selectedSlot)
        assertNull(state.pressedSlot)
        assertNull(state.hoveredSlot)

        // Rapid alternating sequence: parent updates selectedSlot independently
        for (target in listOf(2, 0, 1, 2, 0)) {
            val down = state.onDown(target)
            assertEquals(target, down.pressedSlot)
            assertEquals(target, down.hoveredSlot)
            val dragging = down.onEnterDrag((target + 1) % 3, leftPx = 123f)
            assertNull("Entering drag must clear pressedSlot", dragging.pressedSlot)
            assertTrue(dragging.isDragging)
            state = dragging.onCancel().copy(selectedSlot = target)
            assertNull(state.pressedSlot)
            assertFalse(state.isDragging)
            assertNull(state.dragLeftPx)
        }
    }

    @Test fun dockDragOpticsCarriesContinuousLiftAndHigherPullResolution() {
        val rest = DockDragOptics.from(150f, 300f, 0f, 0f, 1f, 1f, lift = 0f)
        val held = DockDragOptics.from(150f, 300f, 0f, 0f, 1f, 1f, lift = 1f)
        assertEquals(0f, rest.lift, 0.001f)
        assertEquals(1f, held.lift, 0.001f)
        assertTrue(rest != held)
        // Subtle 0.04 pull is now cleanly resolved instead of collapsing into 24-bin stepping
        val slight = DockDragOptics.from(150f, 300f, 0.04f, 0f, 1f, 1f, lift = 0.5f)
        assertTrue(slight.stretchX > 0.03f && slight.stretchX < 0.05f)
        assertEquals(0.5f, slight.lift, 0.01f)
    }

    @Test fun codexShimmerPhaseWrapsMonotonicallyAndHandlesInvalidInputs() {
        assertEquals(0f, codexShimmerPhase(-100L), 0f)
        assertEquals(0f, codexShimmerPhase(0L), 0f)
        assertEquals(0.5f, codexShimmerPhase(CODEX_SHIMMER_CYCLE_MS * 500_000L), 0.001f)
        val wrapped = codexShimmerPhase(CODEX_SHIMMER_CYCLE_MS * 2_250_000L)
        assertEquals(0.25f, wrapped, 0.001f)
    }
}

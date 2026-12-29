// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real touch dispatch through the finder modifier. No claim about the sensor, AE or AF hardware. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h820dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraFinderPointerTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private var zoomCancelled=0
    private val taps = mutableListOf<Offset>()
    private val holds = mutableListOf<Offset>()
    private val drags = mutableListOf<Float>()
    private val zooms = mutableListOf<Float>()
    private enum class Claim { NONE, DOWN, MOVE, UP }

    @Volatile private var claim = Claim.NONE

    private fun mount(): SemanticsNodeInteraction {
        compose.setContent {
            Box(Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // A parent sees Main *after* the child. It may take over on
                        // one event only; the rest of this stream must stay cancelled.
                        for (change in awaitPointerEvent(PointerEventPass.Main).changes) {
                            if (when (claim) {
                                    Claim.NONE -> false
                                    Claim.DOWN -> change.pressed && !change.previousPressed
                                    Claim.MOVE -> change.pressed && change.previousPressed
                                    Claim.UP -> !change.pressed && change.previousPressed
                                }
                            ) change.consume()
                        }
                    }
                }
            }) {
                Box(
                    Modifier.size(300.dp).testTag("finder").finderGestures(
                        session = null, enabled = true,
                        onTap = { taps.add(it) }, onLongPress = { holds.add(it) },
                        onDrag = { drags.add(it) }, onDragEnd = {}, onZoom = { zooms.add(it) },
                        onGestureCancel = { zoomCancelled++ },
                    ),
                )
            }
        }
        return compose.onNodeWithTag("finder")
    }

    @Test fun cancelDoesNotMeterAndNextTapMetersOnce() {
        val finder = mount()
        finder.performTouchInput { down(center); cancel() }
        compose.runOnIdle { assertTrue(taps.isEmpty() && holds.isEmpty()) }
        finder.performTouchInput { click(Offset(75f, 90f)) }
        compose.runOnIdle {
            assertEquals(listOf(Offset(75f, 90f)), taps)
            assertTrue(holds.isEmpty() && drags.isEmpty() && zooms.isEmpty())
        }
    }

    @Test fun parentCanClaimDownSmallMoveOrUpWithoutTriggeringFocus() {
        val finder = mount()
        for (take in listOf(Claim.DOWN, Claim.MOVE, Claim.UP)) {
            claim = take
            finder.performTouchInput {
                down(center)
                moveBy(Offset(1f, 1f))
                up()
            }
            compose.runOnIdle {
                assertTrue(take.toString(), taps.isEmpty() && holds.isEmpty() && drags.isEmpty())
            }
        }
        claim = Claim.NONE
        finder.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, taps.size) }
    }

    @Test fun replacingAPinchPartnerRebasesBeforeZoomResumes() {
        val finder = mount()
        finder.performTouchInput {
            down(0, Offset(40f, 80f))
            down(1, Offset(120f, 80f))
            moveTo(1, Offset(140f, 80f)) // 100 / 80
            down(2, Offset(240f, 80f))
            up(1)                       // 200 / 100 is NOT a zoom
            moveTo(2, Offset(260f, 80f)) // 220 / 200
            up(2)
            up(0)
        }
        compose.runOnIdle {
            assertEquals(2, zooms.size)
            assertEquals(1.25f, zooms[0], 1e-4f)
            assertEquals(1.1f, zooms[1], 1e-4f)
            assertTrue(taps.isEmpty() && holds.isEmpty() && drags.isEmpty())
        }
        finder.performTouchInput {
            down(0, Offset(50f, 80f))
            down(1, Offset(150f, 80f))
            moveTo(1, Offset(125f, 80f))
            up(0)
            up(1)
        }
        compose.runOnIdle {
            assertEquals(3, zooms.size)
            assertEquals(.75f, zooms.last(), 1e-4f)
        }
    }

    @Test fun cancelledPinchInvalidatesUndeliveredTargetButCleanReleaseDoesNot(){
        val finder=mount()
        finder.performTouchInput {
            down(0,Offset(30f,82f));down(1,Offset(105f,82f))
            moveTo(1,Offset(143f,82f));cancel()
        }
        compose.runOnIdle { assertTrue(zooms.isNotEmpty());assertEquals(1,zoomCancelled) }
        finder.performTouchInput {
            down(0,Offset(25f,82f));down(1,Offset(90f,82f))
            moveTo(1,Offset(139f,82f));up(1);up(0)
        }
        compose.runOnIdle { assertEquals(1,zoomCancelled);assertTrue(taps.isEmpty()) }
    }
}

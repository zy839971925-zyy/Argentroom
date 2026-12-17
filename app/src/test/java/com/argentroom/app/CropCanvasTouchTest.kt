// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real crop composable and gesture detector, with an empty synthetic input. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
class CropCanvasTouchTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val photo by lazy { Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888) }
    private fun draft(size: Float) = CropDraft(320f, 320f, true, .5f to .5f, size to size, 0f)
    private fun frame() = compose.onNodeWithContentDescription(app.getString(R.string.tool_crop_canvas_desc))

    @Test fun touchDownOwnsTheHandleEvenIfTheFirstMoveHasPassedTheGrabBand() {
        var active by mutableStateOf(draft(.05f))
        compose.setContent { CropCanvas(photo, active) }
        frame().performTouchInput {
            val start = center + Offset(width * .025f, 0f)
            down(start)
            moveTo(start + Offset(52f, 0f), delayMillis = 80L)
            moveTo(start + Offset(92f, 0f), delayMillis = 80L)
            up()
        }
        val first = active
        val after = compose.runOnIdle { first.rect }
        assertEquals(.475f, after.left, 1e-5f)
        assertEquals(.475f, after.top, 1e-5f)
        assertEquals(.525f, after.bottom, 1e-5f)
        assertTrue(after.right > .63f)
        // Undo can replace a draft without changing the bitmap size. A
        // subsequent drag belongs to the new draft, never the retired one.
        compose.runOnIdle { active = draft(.05f) }
        frame().performTouchInput {
            down(center)
            moveTo(center + Offset(50f, 0f), delayMillis = 80L)
            moveTo(center + Offset(82f, 0f), delayMillis = 80L)
            up()
        }
        compose.runOnIdle {
            assertEquals(after, first.rect)
            assertEquals(.05f, active.rect.width, 1e-5f)
            assertEquals(.05f, active.rect.height, 1e-5f)
            assertTrue(active.rect.center.x > .6f)
        }
    }

    @Test fun aVerticalSwipeOnTheLowerEdgeChangesTheLockedCrop() {
        val d = draft(.5f).also { it.pickAspect(CropAspect.SQUARE) }
        compose.setContent { CropCanvas(photo, d) }
        frame().assertIsDisplayed().performTouchInput {
            val bottomMidpoint = Offset(center.x, height - 2f)
            swipe(bottomMidpoint, bottomMidpoint - Offset(0f, 84f), durationMillis = 340L)
        }
        compose.runOnIdle {
            assertEquals(0f, d.rect.top, 1e-5f)
            assertTrue(d.rect.height < .86f)
            assertEquals(d.rect.width, d.rect.height, 1e-5f)
            assertEquals(.5f, d.rect.center.x, 1e-5f)
            assertTrue(d.commit().crop)
        }
    }
}

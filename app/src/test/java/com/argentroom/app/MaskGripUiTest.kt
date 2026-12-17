// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.editor.MaskGeometryOverlay
import com.argentroom.app.masks.BlendMode
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.MaskComponent
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "de-rDE-w320dp-h600dp-port-mdpi")
class MaskGripUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun rotatedRadialHandleAgreesWithBothTheRenderedTargetAndGestureOnAWidePhoto() {
        val photo = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        photo.eraseColor(Color.rgb(25, 25, 25))
        val oval = MaskComponent.Radial(.50f, .5f, .18f, .09f, angleDeg = 90f)
        val tail = Mask.Component(BlendMode.SUBTRACT, MaskComponent.Linear(.24f, .47f, .68f, .24f))
        val mask = Mask(listOf(Mask.Component(BlendMode.ADD, oval), tail))
        var result: Mask? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.7f)) {
                MaterialTheme {
                    MaskGeometryOverlay(photo, mask, { result = it }, { fail("unexpected cancellation") })
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val photoNode = compose.onNodeWithContentDescription(app.getString(R.string.tool_mask_geometry_canvas_desc))
        val apply = compose.onNodeWithContentDescription(app.getString(R.string.tool_apply))
        apply.assertIsDisplayed().assertIsEnabled()
        val pixels = photoNode.assertIsDisplayed().captureToImage().asAndroidBitmap()
        assertEquals(2f, pixels.width.toFloat() / pixels.height, .03f)
        fun red(x: Float, y: Float) = Color.red(
            pixels.getPixel((x * pixels.width).roundToInt(), (y * pixels.height).roundToInt()),
        )
        assertTrue(red(.5f, .68f) > 100)
        assertTrue(red(.41f, .5f) > 100)
        assertTrue(red(.68f, .5f) in 23..27)
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            val img = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("mask-wide.png").outputStream().use { check(img.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        photoNode.performTouchInput {
            down(Offset(width * .50f, height * .68f))
            moveTo(Offset(width * .50f, height * .82f), delayMillis = 80L)
            moveTo(Offset(width * .50f, height * .9f), delayMillis = 80L)
            up()
        }
        apply.performClick()
        compose.runOnIdle {
            val saved = requireNotNull(result)
            val resized = saved.components.first().shape as MaskComponent.Radial
            assertEquals(.50f, resized.cx, 1e-6f)
            assertEquals(.50f, resized.cy, 1e-6f)
            assertTrue(resized.rx > .28f)
            assertEquals(.09f, resized.ry, 1e-6f)
            assertEquals(90f, resized.angleDeg, 0f)
            assertEquals(tail, saved.components.last())
        }
    }

    @Test fun aCancelledMotionLeavesThePriorMoveAndTheOtherComponentsIntact() {
        val photo = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val oval = MaskComponent.Radial(.50f, .50f, .26f, .17f, angleDeg = 14f)
        val tail = Mask.Component(BlendMode.SUBTRACT, MaskComponent.Linear(.2f, .4f, .6f, .1f))
        val mask = Mask(listOf(Mask.Component(BlendMode.ADD, oval), tail))
        var result: Mask? = null
        compose.setContent { MaterialTheme { MaskGeometryOverlay(photo, mask, { result = it }, {}) } }
        val app = RuntimeEnvironment.getApplication()
        val node = compose.onNodeWithContentDescription(app.getString(R.string.tool_mask_geometry_canvas_desc))
        val done = compose.onNodeWithContentDescription(app.getString(R.string.tool_apply))
        val move = node.fetchSemanticsNode().config[SemanticsActions.CustomActions].single {
            it.label == app.getString(R.string.crop_step_right)
        }
        assertTrue(compose.runOnIdle { move.action() })
        node.performTouchInput {
            down(Offset(width * .52f, height * .50f))
            moveTo(Offset(width * .72f, height * .50f), delayMillis = 80L)
            moveTo(Offset(width * .80f, height * .50f), delayMillis = 80L)
        }
        done.assertIsNotEnabled()
        assertFalse(compose.runOnIdle { move.action() })
        node.performTouchInput { cancel() }
        done.assertIsEnabled().performClick()
        compose.runOnIdle {
            val saved = requireNotNull(result)
            assertEquals(oval.copy(cx = .52f), saved.components.first().shape)
            assertEquals(tail, saved.components.last())
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w600dp-h320dp-land-mdpi")
    fun nonDragActionsMoveAGradientTogetherAndReportItsActualCentre() {
        val photo = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        val line = MaskComponent.Linear(.19f, .2f, .99f, .8f)
        val mask = Mask(listOf(Mask.Component(BlendMode.ADD, line)))
        val app = RuntimeEnvironment.getApplication()
        var result: Mask? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.8f)) {
                MaterialTheme { MaskGeometryOverlay(photo, mask, { result = it }, {}) }
            }
        }
        val node = compose.onNodeWithContentDescription(app.getString(R.string.tool_mask_geometry_canvas_desc))
        fun config() = node.fetchSemanticsNode().config
        fun action(label: Int) = config()[SemanticsActions.CustomActions].singleOrNull {
            it.label == app.getString(label)
        }
        fun move(label: Int) {
            val target = requireNotNull(action(label))
            assertTrue(compose.runOnIdle { target.action() })
        }
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue((bounds.bottom - bounds.top).value > 120f)
        val before = config()[SemanticsProperties.StateDescription]
        assertNull(action(R.string.tool_mask_geometry_revert))
        move(R.string.crop_step_right)
        assertNull(action(R.string.crop_step_right))
        assertNotEquals(before, config()[SemanticsProperties.StateDescription])
        move(R.string.tool_mask_geometry_revert)
        assertEquals(before, config()[SemanticsProperties.StateDescription])
        move(R.string.crop_step_left)
        move(R.string.crop_step_down)
        compose.onNodeWithContentDescription(app.getString(R.string.tool_apply)).performClick()
        compose.runOnIdle {
            val moved = requireNotNull(result).components.first().shape as MaskComponent.Linear
            assertEquals(.17f, moved.x0, 1e-6f)
            assertEquals(.22f, moved.y0, 1e-6f)
            assertEquals(.97f, moved.x1, 1e-6f)
            assertEquals(.82f, moved.y1, 1e-6f)
        }
    }
}

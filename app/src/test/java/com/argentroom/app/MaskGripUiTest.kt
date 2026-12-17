// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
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
}

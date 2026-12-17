// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.*
import java.io.File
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
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
class CropAccessibleTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private fun draft() = CropDraft(480f, 320f, false, .5f to .5f, .1f to .1f, 0f)

    @Test fun readerCanResizeAndMoveTheRealCropWithoutTouchDragging() {
        val photo = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888)
        val d = draft()
        compose.setContent { CropCanvas(photo, d) }
        fun node() = compose.onNodeWithContentDescription(app.getString(R.string.tool_crop_canvas_desc))
            .fetchSemanticsNode().config
        fun action(id: Int) = node()[SemanticsActions.CustomActions].singleOrNull {
            it.label == app.getString(id)
        }
        fun choose(id: Int) {
            val target = requireNotNull(action(id))
            assertTrue(compose.runOnIdle { target.action() })
        }
        fun announce(w: Int, h: Int, x: Int, y: Int) {
            assertEquals(app.getString(R.string.crop_step_frame, w, h, x, y), node()[SemanticsProperties.StateDescription])
        }
        announce(100, 100, 50, 50)
        assertNull(action(R.string.crop_step_larger))
        assertNull(action(R.string.crop_step_left))
        assertFalse(d.touched)
        choose(R.string.crop_step_smaller)
        announce(95, 95, 50, 50)
        choose(R.string.crop_step_left)
        choose(R.string.crop_step_down)
        announce(95, 95, 48, 52)
        choose(R.string.crop_step_left)
        assertNull(action(R.string.crop_step_left))
        choose(R.string.crop_step_right)
        choose(R.string.crop_step_up)
        assertTrue(d.commit().crop)
        choose(R.string.crop_step_larger)
        announce(100, 100, 50, 50)
        compose.runOnIdle { d.pickAspect(CropAspect.SQUARE) }
        choose(R.string.crop_step_smaller)
        choose(R.string.crop_step_right)
        val stored = compose.runOnIdle { d.commit() }
        assertEquals(stored.size.first, stored.size.second, 1e-5f)
        assertTrue(stored.center.first > .5f)
        choose(R.string.tool_crop_reset)
        assertFalse(compose.runOnIdle { d.commit().crop })
    }

    @Test
    @Config(qualifiers = "zh-rCN-w390dp-h780dp-port-mdpi")
    fun shortLabelsKeepThreeSeparatedActionTargetsOnOneLine() {
        val d = draft().apply { pickAspect(CropAspect.R5_4, false) }
        compose.setContent {
            MaterialTheme { Column(Modifier.fillMaxWidth()) { CropPanelContent(d) {} } }
        }
        val keys = listOf(R.string.tool_crop_rotate, R.string.crop_step_portrait, R.string.tool_crop_reset)
        val boxes = keys.map {
            compose.onNodeWithContentDescription(app.getString(it)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertTrue(boxes.zipWithNext().all { (left, right) -> left.right <= right.left && left.top == right.top })
    }

    @Test
    @Config(qualifiers = "de-rDE-w320dp-h600dp-port-mdpi")
    fun longLabelsArePartOfTheButtonAndNoneOccupiesTheNextColumn() {
        val d = draft().apply { pickAspect(CropAspect.R5_4, false) }
        var rotations = 0
        compose.setContent {
            val px = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(px, 1.8f)) {
                MaterialTheme {
                    androidx.compose.material3.Surface {
                        Column(Modifier.fillMaxWidth()) { CropPanelContent(d) { rotations++ } }
                    }
                }
            }
        }
        fun target(id: Int) = compose.onNodeWithContentDescription(app.getString(id)).assertIsDisplayed()
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            val img = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("crop-large-type.png").outputStream().use { check(img.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        val keys = listOf(R.string.tool_crop_rotate, R.string.crop_step_portrait, R.string.tool_crop_reset)
        val boxes = keys.map { target(it).assertIsEnabled().fetchSemanticsNode().boundsInRoot }
        assertTrue(boxes.zipWithNext().all { (above, below) -> above.bottom <= below.top })
        val min = with(compose.density) { 48.dp.toPx() }
        assertTrue(boxes.all { it.width >= min && it.height >= min && it.width > min * 1.4f })
        fun label(id: Int) {
            target(id).performTouchInput { click(Offset(center.x, height - 10f)) }
        }
        label(keys[0])
        compose.runOnIdle { assertEquals(1, rotations) }
        label(keys[1])
        target(R.string.crop_step_landscape).assertIsEnabled()
        assertTrue(d.portrait)
        label(keys[2])
        target(R.string.tool_crop_reset).assertIsNotEnabled()
        assertTrue(d.isReset)
    }
}

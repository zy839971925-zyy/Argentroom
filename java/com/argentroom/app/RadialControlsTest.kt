// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.*
import com.argentroom.app.masks.*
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
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-port-mdpi")
class RadialControlsTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val s = EditorSession(null, 0)
    private val line = MaskComponent.Linear(.2f, .2f, .7f, .8f)
    private val oval = MaskComponent.Radial(.48f, .31f, .21f, .4f, .6f, -23f)
    private fun layer(base: MaskComponent) = LocalAdjustment(
        Mask(
            listOf(
                Mask.Component(BlendMode.ADD, base, true, .89f),
                Mask.Component(BlendMode.SUBTRACT, line, true, .34f),
            ),
            opacity = .74f,
        ),
        TierADelta(exposureEv = .55f),
    )
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun show(primary: MaskComponent.Radial) {
        s.params.localAdjustments = listOf(layer(line), layer(primary))
        s.settle()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MaterialTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                            val current = s.params.localAdjustments[1].mask.components.first().shape
                            RadialControls(current as MaskComponent.Radial) { change ->
                                s.params.localAdjustments = s.params.localAdjustments.editRadial(1, change)
                            }
                        }
                    }
                }
            }
        }
    }
    private fun adjust(id: Int, value: Float) {
        compose.onNodeWithContentDescription(text(id)).performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(value)) }
        compose.waitForIdle()
    }

    @Test fun changedRadiusLeavesTheOtherAxisUntouchedAndUndoRestoresTheOldAngle() {
        show(oval)
        compose.onNodeWithText(text(R.string.mask_axes_fraction)).assertExists()
        compose.onNodeWithText(text(R.string.tool_masks_size_help)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.tool_masks_size)).assertDoesNotExist()
        adjust(R.string.mask_axes_x, .5f)
        val wider = oval.copy(rx = .5f)
        compose.runOnIdle {
            assertEquals(listOf(layer(line), layer(wider)), s.params.localAdjustments)
            assertTrue(s.settle())
        }
        adjust(R.string.mask_axes_angle, 47f)
        compose.runOnIdle {
            assertEquals(listOf(layer(line), layer(wider.copy(angleDeg = 47f))), s.params.localAdjustments)
            assertTrue(s.settle())
            assertNotNull(s.undo())
            assertEquals(listOf(layer(line), layer(wider)), s.params.localAdjustments)
        }
        compose.onNodeWithText(text(R.string.mask_axes_equal)).performScrollTo().assertIsDisplayed()
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            val img = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("mask-axes.png").outputStream().use { check(img.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        compose.onNodeWithText(text(R.string.mask_axes_equal)).performClick()
        compose.runOnIdle {
            assertEquals(listOf(layer(line), layer(wider.copy(ry = wider.rx))), s.params.localAdjustments)
        }
        compose.onNodeWithContentDescription(text(R.string.tool_masks_size)).assertExists()
    }

    @Test fun separatingEqualAxesIsNotAnEditAndTheCommonSizeStillWorks() {
        val circle = oval.copy(ry = oval.rx, angleDeg = 0f)
        show(circle)
        adjust(R.string.tool_masks_size, .5f)
        val original = s.snapshot()
        compose.runOnIdle {
            assertEquals(listOf(layer(line), layer(circle.copy(rx = .5f, ry = .5f))), s.params.localAdjustments)
        }
        compose.onNodeWithText(text(R.string.mask_axes_separate)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.mask_axes_link)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.mask_axes_angle)).assertDoesNotExist()
        compose.runOnIdle { assertEquals(original, s.snapshot()) }
        adjust(R.string.mask_axes_y, .25f)
        compose.onNodeWithContentDescription(text(R.string.mask_axes_angle)).assertExists()
        compose.runOnIdle {
            val edited = s.params.localAdjustments[1].mask.components.first().shape as MaskComponent.Radial
            assertEquals(.25f, edited.ry, 1e-5f)
            assertEquals(.5f, edited.rx, 1e-5f)
        }
    }

    @Test fun aDelayedRadialEditCannotReplaceAnotherKindOrAnAbsentLayer() {
        val layers = listOf(layer(line), layer(oval))
        assertSame(layers, layers.editRadial(-1) { it.copy(rx = .5f) })
        assertSame(layers, layers.editRadial(0) { it.copy(rx = .5f) })
        assertSame(layers, layers.editRadial(2) { it.copy(rx = .5f) })
        assertSame(layers, layers.editRadial(1) { it.copy(rx = oval.rx) })
        assertEquals(-179f, radialDial(541f))
        assertEquals(170f, radialDial(-550f))
        assertEquals(-23f, radialDial(oval.angleDeg))
    }
}

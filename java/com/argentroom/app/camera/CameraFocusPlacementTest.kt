// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Same clipped, centre-aligned viewport as CameraFinder. Test actual
 * indicator pixels, not the metering request or a mocked camera result. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
class CameraFocusPlacementTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun absoluteTapAnchorsTheReticleAndTheWholeStatusInsideTheFinder() {
        var tap by mutableStateOf(Offset(144f, 192f))
        var rtl by mutableStateOf(false)
        var rotation by mutableFloatStateOf(0f)
        var scale by mutableFloatStateOf(1f)
        val size = IntSize(288, 384)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(1f, scale),
                ) {
                    Box(
                        Modifier.size(size.width.dp, size.height.dp).clipToBounds()
                            .background(SpStyle.ink).testTag("gate"),
                        contentAlignment = Alignment.Center,
                    ) {
                        FocusOverlay(tap, FocusReading.HELD, size, 1, false, 0f, rotation, true)
                    }
                }
            }
        }
        val held = RuntimeEnvironment.getApplication().getString(R.string.camera_drive_held)
        fun checkAt(name: String) {
            val node = compose.onNodeWithTag("gate")
            val field = node.fetchSemanticsNode().boundsInRoot
            val frame = node.captureToImage().asAndroidBitmap()
            if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
                val dir = File("build/reports/desk-proofs").apply { mkdirs() }
                dir.resolve("af-$name.png").outputStream().use {
                    check(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            // At both side midpoints the ten-pixel search window must
            // contain the amber AF stroke; the inside stays unobscured.
            val x = tap.x.toInt()
            val y = tap.y.toInt()
            fun lit(x: Int, y: Int) = Color.red(frame.getPixel(x, y)) > 128
            for (sign in listOf(-1, 1)) {
                assertTrue("reticle at $tap, side $sign, $name", (24..28).any { lit(x + sign * it, y) })
            }
            assertFalse(lit(x, y))
            val text = compose.onNodeWithText(held, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            val bounds = text.boundsInRoot
            val sideways = rotation == 90f || rotation == 270f
            val height = if (sideways) text.size.width else text.size.height
            val width = if (sideways) text.size.height else text.size.width
            assertTrue("badge cropped at $tap, $name: $bounds vs ${text.size}",
                bounds.width + 2f >= width && bounds.height + 2f >= height)
            val cy = y + field.top
            assertTrue("badge over the subject at $tap, $name", bounds.bottom <= cy - 28f || bounds.top >= cy + 28f)
        }
        checkAt("middle")
        compose.runOnIdle {
            tap = Offset(92f, 113f)
            rtl = true
        }
        checkAt("rtl")
        compose.runOnIdle {
            tap = Offset(242f, 341f)
            rotation = 90f
            scale = 1.65f
        }
        checkAt("quarter")
        compose.runOnIdle {
            tap = Offset(46f, 44f)
            rotation = 270f
        }
        checkAt("corner")
    }

    @Test fun exposureOnlyMovesTheIndexOnTheOutsideWall() {
        var ev by mutableFloatStateOf(-3f)
        var side by mutableStateOf(false)
        var square by mutableStateOf(false)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    val pane = if (side) Modifier.size(350.dp, 240.dp) else Modifier.size(288.dp, 520.dp)
                    Box(pane.clipToBounds().testTag("pocket").foldHood(side, square)) {
                        FilmIndex(side, square, ev, dragging = true, reduce = true)
                    }
                }
            }
        }
        fun snapshot() = compose.onNodeWithTag("pocket").captureToImage().asAndroidBitmap().let { b ->
            val pixels = IntArray(b.width * b.height)
            b.getPixels(pixels, 0, b.width, 0, 0, b.width, b.height)
            Triple(pixels, b.width, b.height)
        }
        fun compare(expectMotion: Boolean) {
            val (a, width, height) = snapshot()
            compose.runOnIdle { ev = -ev }
            val (b, widthB, heightB) = snapshot()
            assertEquals(width, widthB)
            assertEquals(height, heightB)
            val gate = hoodGate(Size(width.toFloat(), height.toFloat()), 11f, side, square)
            val changed = a.indices.filter { a[it] != b[it] }
            assertTrue("index motion in ${width}x$height: ${changed.size}", if (expectMotion) changed.size in 8..256 else changed.isEmpty())
            for (i in changed) {
                if (side) assertTrue("right wall", i % width > gate.right + 4f)
                else assertTrue("roof", i / width < gate.top - 4f)
            }
        }
        compare(true)
        compose.runOnIdle { side = true }
        compare(false) // 4:3 leaves no room on a 350×240 surface
        compose.runOnIdle { square = true }
        compare(true)
    }
}

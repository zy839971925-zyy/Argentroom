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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.assertSingleLineInkFits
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

    @Test fun longMeterOnlyBadgeWrapsAtDoubleTypeAndStaysInsideRotatedFinder() {
        var turn by mutableFloatStateOf(0f)
        var rtl by mutableStateOf(false)
        var tap by mutableStateOf(Offset(45f, 45f))
        val size = IntSize(288, 384)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(1f, 2f),
                ) {
                    Box(Modifier.size(size.width.dp, size.height.dp).clipToBounds()
                        .background(SpStyle.ink).testTag("meter-gate")) {
                        FocusOverlay(tap, FocusReading.METER_ONLY_HELD, size, 1, false, 0f, turn, true)
                    }
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val full = app.getString(R.string.camera_focus_meter_only_held)
        fun inspect(name: String) {
            val node = compose.onNodeWithText(full, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse("text visually truncated $name", layout.hasVisualOverflow)
            assertEquals(full.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
            assertTrue("long label should reflow", layout.lineCount > 1)
            val semantics = node.fetchSemanticsNode()
            val sideways = turn == 90f || turn == 270f
            assertTrue("rotated label clipped",
                semantics.boundsInRoot.width + 2f >= (if (sideways) semantics.size.height else semantics.size.width) &&
                semantics.boundsInRoot.height + 2f >= (if (sideways) semantics.size.width else semantics.size.height))
            if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
                val dir = File("build/reports/desk-proofs").apply { mkdirs() }
                val frame = compose.onNodeWithTag("meter-gate").captureToImage().asAndroidBitmap()
                dir.resolve("meter-label-$name.png").outputStream().use {
                    assertTrue(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
        inspect("2x")
        compose.runOnIdle { rtl = true; turn = 90f; tap = Offset(243f, 339f) }
        inspect("2x-rtl-quarter")
    }

    @Test fun focusBracketsCloseOnConfirmationAndReopenInterruptiblyWithReducedMotion() {
        var reading by mutableStateOf(FocusReading.SEARCHING)
        var reduced by mutableStateOf(false)
        val size = IntSize(288, 384)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                Box(Modifier.size(size.width.dp, size.height.dp).clipToBounds()
                    .background(SpStyle.ink).testTag("focus-motion")) {
                    FocusOverlay(Offset(144f, 192f), reading, size, 1, false, 0f, 0f, reduced)
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        fun advance(ms: Long, update: () -> Unit = {}) {
            compose.runOnUiThread(update)
            compose.mainClock.advanceTimeBy(ms)
        }
        fun count(name: String): Int {
            val image = compose.onNodeWithTag("focus-motion").captureToImage().asAndroidBitmap()
            if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
                val dir = File("build/reports/desk-proofs").apply { mkdirs() }
                dir.resolve("reticle-$name.png").outputStream().use {
                    assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            // Each column along the top reticle edge, rather than one exact
            // pixel sensitive to antialiasing; ignore all text above it.
            return (120..168).count { x ->
                (161..168).any { y -> Color.red(image.getPixel(x, y)) > 120 }
            }
        }
        advance(1000)
        val opened = count("opened")
        // The first frame may only recompose the state change in Robolectric;
        // sample a real temporal sequence including actual draw invalidations.
        compose.runOnUiThread { reading = FocusReading.HELD }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val moving = (1..8).map { i ->
            compose.mainClock.advanceTimeBy(32)
            compose.waitForIdle()
            count("moving-$i")
        }
        advance(800)
        compose.waitForIdle()
        val closed = count("closed")
        assertTrue("spring did not produce intermediate brackets: $opened/$moving/$closed",
            moving.any { it in (opened + 1) until closed })
        compose.runOnUiThread { reading = FocusReading.SEARCHING }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val reversing = (1..6).map { i ->
            compose.mainClock.advanceTimeBy(32)
            compose.waitForIdle()
            count("reverse-$i")
        }
        assertTrue("reverse interrupted the closed state: $reversing", reversing.any { it in (opened + 1) until closed })
        advance(64) { reduced = true }
        compose.waitForIdle()
        assertEquals("reduced motion snaps the actual state", opened, count("reduced"))
    }

    @Test fun largeQueueBadgeAndReducedMotionCaptureCueExposeActualStatus() {
        val app = RuntimeEnvironment.getApplication()
        var busy by mutableStateOf(true)
        var waiting by mutableStateOf(24)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                    Box(Modifier.size(260.dp, 110.dp).background(SpStyle.ink).testTag("queue-frame")) {
                        LatestShot(null, true, waiting, null, 0f, true,
                            Modifier.align(Alignment.CenterStart), onClick = {})
                        Box(Modifier.align(Alignment.CenterEnd)) { Shutter(!busy, busy, 0, true) {} }
                    }
                }
            }
        }
        val thumb = compose.onNodeWithContentDescription(app.getString(R.string.spcam_latest))
        thumb.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        assertTrue(thumb.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains(
            app.getString(R.string.camera_drive_queue_count, waiting)))
        val badge = compose.onNodeWithText("24", useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        badge.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val measured=layouts.single()
        val shutter = compose.onNodeWithContentDescription(app.getString(R.string.spcam_shutter))
        shutter.assertIsNotEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            app.getString(R.string.camera_shutter_busy)))
        val frame = compose.onNodeWithTag("queue-frame")
        val before = frame.captureToImage().asAndroidBitmap()
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            dir.resolve("shutter-busy-queue-2x.png").outputStream().use {
                assertTrue(before.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        assertSingleLineInkFits(measured, "24 queue count")
        compose.runOnIdle { waiting = 100 }
        val threeDigits = compose.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
        val wide = mutableListOf<TextLayoutResult>()
        threeDigits.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(wide) }
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            dir.resolve("shutter-busy-queue-over99-2x.png").outputStream().use {
                assertTrue(frame.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        assertSingleLineInkFits(wide.single(), "99+ queue count")
        compose.runOnIdle { busy = false; waiting = 0 }
        shutter.assertIsEnabled()
        badge.assertDoesNotExist()
        assertFalse("busy cue is visually identical to idle", before.sameAs(frame.captureToImage().asAndroidBitmap()))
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

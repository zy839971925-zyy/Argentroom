/* Argentroom for Android -- physical-frame contact printing. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.engine.ColorSpace
import com.argentroom.app.look.*
import com.argentroom.app.render.retirePreviewBitmap
import com.argentroom.app.silverphase.StudioFeedback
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h720dp-port-mdpi")
class FrameStyleProofTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val res get() = RuntimeEnvironment.getApplication().resources

    @Test fun contactSheetHoldsOneBoundedCopyEvenWhenSmallSourceIsRetired() {
        for ((w, h) in listOf(7 to 5, 160 to 90, 908 to 1250, 2048 to 124)) {
            val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.RED) }
            val thumb = checkNotNull(frameProofSource(source))
            assertNotSame(source, thumb)
            assertEquals(minOf(160, maxOf(w, h)), maxOf(thumb.width, thumb.height))
            retirePreviewBitmap(source)
            assertTrue(source.isRecycled)
            assertNull(frameProofSource(source))
            assertEquals(Color.RED, thumb.getPixel(0, 0))
        }
    }

    @Test fun convertingAnOwnedNonArgbThumbnailRecyclesOnlyTheIntermediate(){
        val source=Bitmap.createBitmap(960,640,Bitmap.Config.RGB_565).apply{eraseColor(Color.GREEN)}
        var proof:Bitmap?=null
        try{
            val small=Bitmap.createScaledBitmap(source,160,107,true)
            assertNotSame(source,small)
            assertEquals(Bitmap.Config.RGB_565,small.config)
            val oracle=checkNotNull(small.copy(Bitmap.Config.ARGB_8888,false))
            try{
                proof=checkNotNull(detachFrameProofBitmap(source,small))
                assertTrue(small.isRecycled)
                assertFalse(source.isRecycled)
                assertEquals(Bitmap.Config.ARGB_8888,proof.config)
                assertEquals(oracle.getPixel(80,50),proof.getPixel(80,50))
            }finally{oracle.recycle()}
        }finally{proof?.recycle();source.recycle()}
    }

    @Test fun selectedFrameIsRestoredAndAllTenArePaintedFromTheSample() {
        val changes = mutableListOf<FilmBorder>()
        var spec by mutableStateOf(FrameSpec(FilmBorder.ROUGH_FILED))
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                StudioFeedback(systemMotionOff = false, reduceMotion = true, hapticsEnabled = false) {
                    Surface {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                            SampleFrameControls(spec) {
                                changes += it.style
                                spec = it
                            }
                        }
                    }
                }
            }
        }
        val row = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        fun tile(style: FilmBorder) = compose.onNode(hasText(res.getString(style.labelRes)) and hasAnyAncestor(hasScrollToIndexAction()))
        tile(FilmBorder.ROUGH_FILED).assertIsDisplayed().assertIsSelected().performClick()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithText(res.getString(R.string.settings_frame_sample)).assertIsDisplayed()
        val styles = FilmBorder.entries.toList()
        assertEquals(10, styles.size)
        for ((index, style) in styles.withIndex()) {
            row.performScrollToIndex(index)
            val choice = tile(style)
            choice.assertIsDisplayed().performClick()
            choice.assertIsSelected()
            val cd = res.getString(R.string.tool_export_border_preview_cd, res.getString(style.labelRes))
            compose.waitUntil(12_000L) {
                compose.onAllNodesWithContentDescription(cd).fetchSemanticsNodes().isNotEmpty()
            }
            // Inspect the interior, away from the selected border and the text.
            compose.waitUntil(12_000L) {
                val bitmap = choice.captureToImage().asAndroidBitmap()
                val colors = hashSetOf<Int>()
                for (y in 18..54) for (x in (bitmap.width / 2 - 16)..(bitmap.width / 2 + 16)) {
                    colors += bitmap.getPixel(x, y)
                }
                colors.size > 96
            }
            if ((style == FilmBorder.STRIP_135 || style == FilmBorder.CAMERA_PROOF) && System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
                val dir = File("build/reports/desk-proofs").apply { mkdirs() }
                val picture = compose.onRoot().captureToImage().asAndroidBitmap()
                dir.resolve("frame-contact-${style.name}.png").outputStream().use {
                    check(picture.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
        compose.runOnIdle { assertEquals(styles, changes) }
    }

    @Test fun clearingARealPhotoDropsBothFrameAndSampleBeforeTheNextSource() {
        val initial = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.GREEN) }
        var preview by mutableStateOf<Bitmap?>(initial)
        var displayed by mutableStateOf<Bitmap?>(null)
        compose.setContent {
            val framed = rememberFramedPreview(preview, FrameSpec(FilmBorder.PRINT_WHITE), 72, "A")
            androidx.compose.runtime.SideEffect { displayed = framed }
            FrameStyleRow(FrameSpec(FilmBorder.PRINT_WHITE), preview) { error("Unexpected selection") }
        }
        compose.waitUntil(12_000L) { displayed != null }
        compose.runOnIdle { preview = null }
        compose.runOnIdle {
            assertNull(displayed)
            retirePreviewBitmap(initial)
        }
        compose.onNodeWithText(res.getString(R.string.settings_frame_sample)).assertDoesNotExist()
    }

    @Test fun inheritedFramePreviewsTheEditorsActualPhotoAndCanBeDetachedByTappingTheLabel() {
        val actual = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.GREEN) }
        val global = FrameSpec(FilmBorder.PRINT_WHITE, FrameLook(width = .1f))
        var options by mutableStateOf(ExportOptions(
            format = ExportFormat.JPEG, jpegQuality = 90, size = ExportSize.entries.first(),
            customLongEdge = 0, customName = "", border = FilmBorder.STRIP_135, useGlobalFrame = true,
        ))
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        FilmBorderSection(options, { options = it }, actual, null, false, global)
                    }
                }
            }
        }
        val label = res.getString(R.string.export_use_global_frame)
        val toggle = compose.onNodeWithText(label)
        toggle.performScrollTo().assertIsOn()
        compose.onNodeWithText(res.getString(R.string.settings_frame_sample)).assertDoesNotExist()
        val cd = res.getString(R.string.tool_export_border_preview_cd, res.getString(global.style.labelRes))
        compose.waitUntil(12_000L) {
            compose.onAllNodesWithContentDescription(cd).fetchSemanticsNodes().isNotEmpty()
        }
        val rendered = compose.onNodeWithContentDescription(cd).performScrollTo().captureToImage().asAndroidBitmap()
        assertEquals(Color.GREEN, rendered.getPixel(rendered.width / 2, rendered.height / 2))
        toggle.performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(24f, center.y)) }
        toggle.assertIsOff()
        compose.runOnIdle {
            assertFalse(options.useGlobalFrame)
            assertEquals(global, options.frameSpec)
        }
        toggle.performClick().assertIsOn()
    }

    @Test fun libraryUsesALabelledSampleAndNeverShowsAFrameOnUnsupportedFormats() {
        val global = FrameSpec(FilmBorder.INSTANT)
        var options by mutableStateOf(ExportOptions(
            format = ExportFormat.JPEG, jpegQuality = 90, size = ExportSize.entries.first(),
            customLongEdge = 0, customName = "", useGlobalFrame = true,
        ))
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                ExportSheet(
                    options, { options = it }, ColorSpace.SRGB, {}, false, {}, false, {},
                    onDismiss = { error("No dismiss") }, onExport = { error("No export") },
                    photoCount = 3, globalFrame = global,
                )
            }
        }
        val toggle = compose.onNodeWithText(res.getString(R.string.export_use_global_frame))
        val sample = compose.onNodeWithText(res.getString(R.string.settings_frame_sample))
        val frame = compose.onNodeWithTag("ar_export_advanced")
        sample.assertDoesNotExist()
        frame.performScrollTo().assertIsDisplayed().performClick()
        sample.performScrollTo().assertIsDisplayed()
        toggle.performScrollTo().assertIsOn().performClick()
        toggle.assertIsOff()
        sample.performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(global, options.frameSpec)
            options = options.copy(format = ExportFormat.PNG16)
        }
        frame.assertExists()
        toggle.assertDoesNotExist()
        sample.assertDoesNotExist()
        compose.onNodeWithText(res.getString(R.string.tool_export_border_high_bit_note))
            .performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(FrameSpec.NONE, options.effectiveFrame())
            assertEquals(global, options.frameSpec)
        }
    }
}

/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.argentroom.app

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.argentroom.app.editor.ExportMask
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportOptions
import com.argentroom.app.export.ExportSheet
import com.argentroom.app.export.ExportSize
import com.argentroom.app.silverphase.SpPhoneExportDialog
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.engine.ColorSpace
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h873dp-port-440dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneExportDialogUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun firstMeasuredFrameContainsOpaqueFormPixelsWithoutWaitingForDecoration() {
        compose.mainClock.autoAdvance = false
        var separateWindow = false
        val ink = 0xff245986.toInt()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                Box(Modifier.fillMaxSize().background(Color(0xff97713a)))
                SpPhoneExportDialog(reduceMotion = false, onDismiss = {}) {
                    val view = LocalView.current
                    SideEffect { separateWindow = view.parent is DialogWindowProvider }
                    Box(Modifier.fillMaxSize().background(Color(ink)).testTag("export-pixel-chart"))
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        val patch = compose.onNodeWithTag("export-pixel-chart").assertIsDisplayed()
        val image = patch.captureToImage().asAndroidBitmap()
        assertTrue("Content must have its own real Android Dialog", separateWindow)
        assertTrue(image.width > 100 && image.height > 100)
        assertEquals("Animated decorations must not blank the form", ink, image.getPixel(image.width / 2, image.height / 2))
        writeProof("phone-export-first-measured-frame.png",
            compose.onNodeWithTag("ar_export_dialog_surface").captureToImage().asAndroidBitmap())
        compose.mainClock.autoAdvance = true
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
    fun narrowLargeTypeAccountsForImeAndCloseBackAndScrimReturnToTheSamePhoto() {
        var show by mutableStateOf(false)
        val source = "retained-photo"
        var closes = 0
        var confirmed = 0
        var exporting by mutableStateOf(false)
        lateinit var view: View
        var options by mutableStateOf(ExportOptions(ExportFormat.JPEG, 96, ExportSize.FULL, 2048, ""))
        val dismiss: () -> Unit = { closes++; show = false }
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.65f)) {
                    Box(Modifier.fillMaxSize().testTag(source))
                    if (exporting) ExportMask(runId = 81, onCancel = {})
                    if (show) SpPhoneExportDialog(reduceMotion = true, onDismiss = dismiss) {
                        val owner = LocalView.current
                        SideEffect { view = owner }
                        ExportSheet(
                            options, { options = it }, ColorSpace.SRGB, {}, false, {}, false, {},
                            onDismiss = dismiss, onExport = { confirmed++; show = false; exporting = true },
                            inSheet = false,
                        )
                    }
                }
            }
        }
        compose.runOnIdle { show = true }
        val panel = compose.onNodeWithTag("ar_export_dialog_surface").assertIsDisplayed()
        val expandedHeight = panel.fetchSemanticsNode().boundsInRoot.height
        writeProof("phone-export-compact-large-type.png", panel.captureToImage().asAndroidBitmap())
        val viewport = compose.onNodeWithTag("ar_export_options_scroll").assertIsDisplayed()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(ime, Insets.of(0, 0, 0, 220))
                .setVisible(ime, true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        assertTrue("IME must reduce the actual modal viewport", panel.fetchSemanticsNode().boundsInRoot.height < expandedHeight)
        viewport.assertIsDisplayed()
        compose.onNodeWithTag("ar_export_dialog_close").assertIsDisplayed().performTouchInput { click() }
        panel.assertDoesNotExist()
        compose.onNodeWithTag(source).assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, closes); show = true }
        panel.assertIsDisplayed()
        compose.runOnUiThread { ShadowDialog.getLatestDialog().onBackPressed() }
        panel.assertDoesNotExist()
        compose.onNodeWithTag(source).assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, closes); show = true }
        panel.assertIsDisplayed()
        compose.onNodeWithTag("ar_export_dialog_scrim").performTouchInput { click(Offset(5f, 5f)) }
        panel.assertDoesNotExist()
        compose.onNodeWithTag(source).assertIsDisplayed()
        compose.runOnIdle { assertEquals(3, closes); show = true }
        compose.onNodeWithTag("ar_export_confirm").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        panel.assertDoesNotExist()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.editor_export_cancel)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test fun realFormatDropdownChangesPngToJpegBeforeSingleConfirm() {
        val context = RuntimeEnvironment.getApplication()
        var show by mutableStateOf(true)
        var sent: List<ExportFormat> = emptyList()
        var options by mutableStateOf(ExportOptions(ExportFormat.PNG, 95, ExportSize.FULL, 2048, ""))
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                Box(Modifier.fillMaxSize())
                if (show) SpPhoneExportDialog(reduceMotion = true, onDismiss = { show = false }) {
                    ExportSheet(
                        options, { options = it }, ColorSpace.SRGB, {}, false, {}, false, {},
                        onDismiss = { show = false },
                        onExport = { sent = sent + options.format; show = false },
                        inSheet = false,
                    )
                }
            }
        }
        val summary = compose.onNodeWithTag("ar_export_size_summary")
        val initial = context.getString(R.string.tool_export_format_png)
        val jpeg = context.getString(R.string.tool_export_format_jpeg)
        summary.assertTextContains(initial, substring = true)
        compose.onNodeWithTag("ar_export_format", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("ar_export_format_jpeg").assertIsDisplayed()
            .assertTextEquals(jpeg).performTouchInput { click() }
        compose.runOnIdle { assertEquals(ExportFormat.JPEG, options.format); assertTrue(sent.isEmpty()) }
        summary.performScrollTo().assertTextContains(jpeg, substring = true)
        compose.onNodeWithTag("ar_export_confirm").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(ExportFormat.JPEG), sent) }
        compose.onNodeWithTag("ar_export_dialog_surface").assertDoesNotExist()
    }

    private fun writeProof(name: String, bitmap: Bitmap) {
        val dir = System.getenv("ARGENTROOM_DIALOG_PROOF_DIR") ?: return
        File(dir, name).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}

package com.argentroom.app

import com.argentroom.app.export.*
import com.argentroom.app.look.LcPreset
import com.argentroom.app.look.ParamsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.argentroom.engine.ColorSpace
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Compose UI tests for the export sheet on the JVM (#280). #257 was "nothing on the export sheet
 * is clickable": these click its real controls and check that each reaches its callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ExportSheetUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()

    @get:Rule(order = 1) val compose = createComposeRule()

    private fun str(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    // The sheet title and the button share the "Export" text; the button is the clickable one.
    private fun exportButton() = hasText(str(R.string.tool_export_action)) and hasClickAction()

    private val jpeg = ExportOptions(
        format = ExportFormat.JPEG,
        jpegQuality = 90,
        size = ExportSize.entries.first(),
        customLongEdge = 0,
        customName = "",
    )

    private class Calls {
        var exports = 0
        var dismissals = 0
        val gps = mutableListOf<Boolean>()
    }

    private fun show(options: ExportOptions = jpeg, keepGps: Boolean = false): Calls {
        val calls = Calls()
        compose.setContent {
            MaterialTheme {
                ExportSheet(
                    options = options,
                    onOptionsChange = {},
                    colorSpace = ColorSpace.SRGB,
                    onColorSpaceChange = {},
                    cctf = false,
                    onCctfChange = {},
                    keepGps = keepGps,
                    onKeepGpsChange = { calls.gps += it },
                    onDismiss = { calls.dismissals++ },
                    onExport = { calls.exports++ },
                )
            }
        }
        compose.waitForIdle()
        return calls
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h720dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun lcStatusTracksTheActualTransferAndNotTheContainerOrGradeRequestAlone() {
        val state = ParamsState().apply {
            filmProfile = LcPreset.BASE
            scanFilm = true
            outputColorSpace = ColorSpace.SRGB
            savingCctfEncoding = true
        }
        val options = mutableStateOf(jpeg)
        val count = mutableStateOf<Int?>(null)
        compose.setContent {
            MaterialTheme {
                ExportSheet(
                    options = options.value,
                    onOptionsChange = { options.value = it },
                    colorSpace = state.outputColorSpace,
                    onColorSpaceChange = { state.outputColorSpace = it },
                    cctf = state.savingCctfEncoding,
                    onCctfChange = { state.savingCctfEncoding = it },
                    keepGps = false,
                    onKeepGpsChange = { error("GPS change") },
                    onDismiss = { error("Unexpected dismissal") },
                    onExport = { error("Unexpected save") },
                    filmicLc = state.filmicLc,
                    photoCount = count.value,
                    inSheet = false,
                )
            }
        }
        val applied = compose.onNodeWithText(str(R.string.export_lc_applied))
        val skipped = compose.onNodeWithText(str(R.string.export_lc_skipped))
        fun space(from: Int, to: Int) {
            compose.onNodeWithText(str(from)).performScrollTo().performClick()
            compose.onNodeWithText(str(to)).performClick()
        }
        fun flipEncoding() {
            compose.onNodeWithText(str(R.string.tool_export_cctf)).performScrollTo().performClick()
        }
        applied.assertDoesNotExist()
        skipped.assertDoesNotExist()
        val original = compose.runOnIdle { state.filmicLc = true; state.snapshot() }
        applied.assertIsDisplayed()
        skipped.assertDoesNotExist()
        space(R.string.tool_color_space_srgb, R.string.tool_color_space_rec2020)
        skipped.performScrollTo().assertIsDisplayed()
        applied.assertDoesNotExist()
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = java.io.File("build/reports/desk-proofs").apply { mkdirs() }
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("export-lc-skipped.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.runOnIdle {
            assertEquals(true, LcPreset.selected(state))
            assertEquals(ColorSpace.REC2020, state.outputColorSpace)
        }
        space(R.string.tool_color_space_rec2020, R.string.tool_color_space_srgb)
        applied.performScrollTo().assertIsDisplayed()
        flipEncoding()
        skipped.performScrollTo().assertIsDisplayed()
        flipEncoding()
        for (format in listOf(ExportFormat.PNG16, ExportFormat.TIFF, ExportFormat.TIFF32F)) {
            compose.runOnIdle { options.value = jpeg.copy(format = format) }
            applied.performScrollTo().assertIsDisplayed()
            skipped.assertDoesNotExist()
        }
        compose.runOnIdle { options.value = jpeg.copy(format = ExportFormat.SCENE_LINEAR_TIFF) }
        skipped.performScrollTo().assertIsDisplayed()
        applied.assertDoesNotExist()
        compose.runOnIdle { options.value = jpeg }
        applied.performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(original, state.snapshot())
            count.value = 2 // Library exports per-photo edits, not the editor's recipe
        }
        applied.assertDoesNotExist()
        skipped.assertDoesNotExist()
    }

    @Test fun exportButtonExports() {
        val calls = show()
        compose.onNode(exportButton()).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1, calls.exports)
        assertEquals(0, calls.dismissals)
    }

    // No Cancel button any more: the sheet closes as an M3 modal sheet does. Its drag
    // handle carries the accessibility Dismiss action, which is also what TalkBack offers.
    @Test fun sheetDismissActionDismissesWithoutExporting() {
        val calls = show()
        compose.onNodeWithTag("ar_export_sheet").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.tool_cancel)).assertDoesNotExist()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .onFirst()
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        assertEquals(1, calls.dismissals)
        assertEquals(0, calls.exports)
    }

    @Test fun gpsRowToggles() {
        val calls = show(keepGps = false)
        val row = compose.onNodeWithText(str(R.string.tool_export_include_gps), useUnmergedTree = false)
        row.performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()
        assertEquals(listOf(true), calls.gps)
    }

    @Test fun sceneLinearHidesGpsAndColour() {
        show(options = jpeg.copy(format = ExportFormat.SCENE_LINEAR_TIFF))
        compose.onNodeWithText(str(R.string.tool_export_include_gps)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.tool_export_color_space)).assertDoesNotExist()
        compose.onNode(exportButton()).performScrollTo()
    }
}

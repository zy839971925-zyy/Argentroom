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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
        compose.onNodeWithTag("ar_export_advanced").performScrollTo().performClick()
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

    @Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun outputLimitShowsWhatIsSavedWithoutChangingTheTypedValueOrRenderRequest() {
        val options = mutableStateOf(jpeg.copy(size = ExportSize.CUSTOM, customLongEdge = 6000))
        val count = mutableStateOf<Int?>(null)
        val accepted = mutableListOf<ExportOptions>()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    ExportSheet(
                        options = options.value, onOptionsChange = { options.value = it },
                        colorSpace = ColorSpace.SRGB, onColorSpaceChange = { error("Colour changed") },
                        cctf = true, onCctfChange = { error("Encoding changed") },
                        keepGps = false, onKeepGpsChange = { error("GPS changed") },
                        onDismiss = { error("Unexpected dismissal") },
                        onExport = { accepted += options.value }, photoCount = count.value, inSheet = false,
                    )
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val summary = compose.onNodeWithTag("ar_export_size_summary")
        val input = compose.onNodeWithTag("ar_export_long_edge")
        val note = compose.onNodeWithTag("ar_export_output_cap")
        val rule = compose.onNodeWithTag("ar_export_custom_rule")
        fun proof(name: String) {
            if (System.getenv("ARGENTROOM_DESK_PROOFS") != "1") return
            val dir = java.io.File("build/reports/desk-proofs").apply { mkdirs() }
            val b = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("export-edge-$name.png").outputStream().use {
                check(b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun limit(raw: Int, cap: Int) {
            compose.runOnIdle {
                assertEquals(raw, options.value.customLongEdge)
                assertEquals(cap, options.value.targetLongEdge())
            }
            summary.assertTextContains(app.getString(R.string.export_edge_cap, cap), substring = true)
            note.performScrollTo().assertIsDisplayed()
                .assertTextEquals(app.getString(R.string.export_edge_after_render, cap))
        }
        limit(6000, 6000)
        input.performScrollTo().performTextClearance()
        summary.assertTextContains(str(R.string.tool_export_size_full), substring = true)
        note.assertDoesNotExist()
        rule.performScrollTo().assertIsDisplayed().assertTextEquals(
            app.getString(R.string.export_edge_empty, ExportOptions.MIN_CUSTOM_EDGE, ExportOptions.MAX_CUSTOM_EDGE),
        )
        proof("empty")
        compose.onNode(exportButton()).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(null, accepted.single().targetLongEdge()) }

        input.performScrollTo().performTextReplacement("24")
        limit(24, ExportOptions.MIN_CUSTOM_EDGE)
        input.performScrollTo().performTextReplacement("20000")
        limit(20000, ExportOptions.MAX_CUSTOM_EDGE)
        proof("adjusted")
        input.performScrollTo().performTextReplacement("6000")
        limit(6000, 6000)
        for (format in ExportFormat.entries.filter { it.isHighBitDepth() }) {
            compose.runOnIdle { options.value = options.value.copy(format = format) }
            input.assertDoesNotExist()
            note.assertDoesNotExist()
            rule.assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(6000, options.value.customLongEdge)
                assertEquals(null, options.value.targetLongEdge())
            }
        }
        compose.runOnIdle { options.value = options.value.copy(format = ExportFormat.JPEG) }
        limit(6000, 6000)
        compose.onNode(exportButton()).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(null, 6000), accepted.map { it.targetLongEdge() })
            count.value = 4
            options.value = options.value.copy(format = ExportFormat.PNG, size = ExportSize.LARGE)
        }
        input.assertDoesNotExist()
        rule.assertDoesNotExist()
        note.performScrollTo().assertTextEquals(app.getString(R.string.export_edge_after_render, 4096))
        compose.runOnIdle { options.value = options.value.copy(size = ExportSize.FULL) }
        note.assertDoesNotExist()
        summary.assertTextContains(str(R.string.tool_export_size_full), substring = true)
    }

    @Test fun gpsRowToggles() {
        val calls = show(keepGps = false)
        compose.onNodeWithTag("ar_export_advanced").performScrollTo().performClick()
        val row = compose.onNodeWithText(str(R.string.tool_export_include_gps), useUnmergedTree = false)
        row.performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()
        assertEquals(listOf(true), calls.gps)
    }

    @Test fun sceneLinearHidesGpsAndColour() {
        show(options = jpeg.copy(format = ExportFormat.SCENE_LINEAR_TIFF))
        compose.onNodeWithTag("ar_export_advanced").performScrollTo().performClick()
        compose.onNodeWithTag("ar_export_route_fast").assertDoesNotExist()
        compose.onNodeWithTag("ar_export_route_exact").assertDoesNotExist()
        compose.onNodeWithText(str(R.string.tool_export_include_gps)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.tool_export_color_space)).assertDoesNotExist()
        compose.onNode(exportButton()).performScrollTo()
    }

    // Inspect actual published Compose geometry, not an inferred text-metrics mock.
    @Config(qualifiers = "zh-rCN-w320dp-h640dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun compactChineseRouteTouchProof() = inspectRoute("zh", 2f)

    @Config(qualifiers = "en-rUS-w320dp-h640dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun compactEnglishRouteTouchProof() = inspectRoute("en", 2f)

    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun normalChineseRouteTouchProof() = inspectRoute("normal-zh", 1f)

    private fun inspectRoute(name: String, factor: Float) {
        val options = mutableStateOf(jpeg.copy(renderMode = ExportRenderMode.DEFAULT))
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, factor)) {
                    ExportSheet(options.value, { options.value = it }, ColorSpace.SRGB, {}, false, {}, false, {},
                        onDismiss = {}, onExport = {}, inSheet = false, defaultFastRender = true)
                }
            }
        }
        val rail = compose.onNodeWithTag("ar_export_route_exact")
        fun record(stage: String): Float {
            val rect = rail.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val dir = System.getenv("ARGENTROOM_ROUTE_PROOF")?.let { java.io.File(it).apply { mkdirs() } }
            if (dir != null) {
                val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
                try { dir.resolve("$name-$stage.png").outputStream().use { check(bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) } }
                finally { bmp.recycle() }
                dir.resolve("$name-$stage.txt").writeText("Exact hit target px at mdpi: $rect; fontScale=$factor")
            }
            return rect.top
        }
        val start = record("inherited")
        rail.performClick().assertIsSelected()
        val changed = record("explicit")
        println("EXPOSURE_STUDIO_ROUTE $name $start -> $changed, delta=${changed - start} dp")
        assertEquals("Switching routes must not move the active tap target", start, changed, 1f)
        assertEquals(ExportRenderMode.EXACT, options.value.renderMode)
        compose.onNodeWithTag("ar_export_route_follow_settings").performScrollTo().performClick()
        assertEquals(ExportRenderMode.DEFAULT, options.value.renderMode)
    }

    @Config(qualifiers = "zh-rCN-w320dp-h640dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun routeIsVisibleOnFirstScreenAndOnlyChangesExportChoices() {
        val options = mutableStateOf(jpeg.copy(customName = "album", jpegQuality = 94))
        val output = mutableListOf<ExportOptions>()
        val count = mutableStateOf<Int?>(null)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    ExportSheet(
                        options = options.value,
                        onOptionsChange = { options.value = it },
                        colorSpace = ColorSpace.SRGB, onColorSpaceChange = { error("Changed look") },
                        cctf = false, onCctfChange = { error("Changed transfer") },
                        keepGps = false, onKeepGpsChange = { error("Changed GPS") },
                        onDismiss = { error("Unexpected dismissal") },
                        onExport = { output.add(options.value) },
                        photoCount = count.value,
                        inSheet = false,
                        defaultFastRender = false,
                    )
                }
            }
        }
        val fast = compose.onNodeWithTag("ar_export_route_fast")
        val exact = compose.onNodeWithTag("ar_export_route_exact")
        val reset = compose.onNodeWithTag("ar_export_route_follow_settings")
        fast.assertIsDisplayed()
        exact.assertIsDisplayed().assertIsSelected()
        reset.assertDoesNotExist()
        val initial = compose.runOnIdle { options.value }
        val duplicate = compose.onNodeWithTag("ar_export_frame")
        duplicate.assertDoesNotExist()
        fast.performClick().assertIsSelected()
        duplicate.assertDoesNotExist()
        exact.performClick().assertIsSelected()
        duplicate.assertDoesNotExist()
        fast.performClick().assertIsSelected()
        compose.onNode(exportButton()).performScrollTo().performClick()
        assertEquals(initial.copy(renderMode = ExportRenderMode.FAST), output.single())
        reset.performScrollTo().performClick()
        exact.assertIsSelected()
        assertEquals(initial, compose.runOnIdle { options.value })

        compose.runOnIdle { options.value = options.value.copy(format = ExportFormat.SCENE_LINEAR_TIFF) }
        fast.assertDoesNotExist()
        exact.assertDoesNotExist()
        compose.runOnIdle { options.value = initial; count.value = 3 }
        exact.performScrollTo().performClick()
        compose.onNode(exportButton()).performScrollTo().performClick()
        assertEquals(initial.copy(renderMode = ExportRenderMode.EXACT), output.last())
    }
}

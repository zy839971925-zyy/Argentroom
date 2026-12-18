/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.editor.CropPanelContent
import com.argentroom.app.editor.EditorSession
import com.argentroom.app.editor.EditorWorkspace
import com.argentroom.app.editor.LocalEditorWorkspace
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.editor.commitFraming
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportOptions
import com.argentroom.app.export.ExportSheet
import com.argentroom.app.export.ExportSize
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.engine.ColorSpace
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h873dp-port-440dpi")
class GalleryEditorSemanticsUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun simpleCanRotateDuringPreviewLoadAndPressTheActualSaveConfirmation() =
        exercise(simple = true, font = 1f, compact = false)

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
    fun professionalWithLargeTypeCanRevealTheSameRotateAndSaveControls() =
        exercise(simple = false, font = 1.65f, compact = true)

    private fun exercise(simple: Boolean, font: Float, compact: Boolean) {
        val session = EditorSession(document = null, rotationDegrees = 0)
        var stage by mutableStateOf<SpStage?>(null)
        var busy by mutableStateOf(false)
        var sheet by mutableStateOf(false)
        var options by mutableStateOf(ExportOptions(ExportFormat.JPEG, 92, ExportSize.FULL, 0, ""))
        var saves = 0
        var confirms = 0
        val host = object : SpEditorHost {
            override val state = session.params
            override val isRaw = false
            override val imageAspect = 1280f / 768f
            override val enabled get() = !busy
            override val filmId get() = state.filmProfile
            override val printId get() = state.printProfile
            override val scanFilm get() = state.scanFilm
            override fun setFilm(stock: SpStock) = error("The journey never changes film")
            override fun setPaper(stock: SpStock?) = error("The journey never changes paper")
            override fun interaction(active: Boolean) = Unit
            @Composable override fun ColumnScope.cropControls() {
                // Hold a real, intentionally not-yet-ready crop preview throughout both turns.
                CropPanelContent(draft = null, canRotate = !busy) {
                    session.commitFraming(null, turnClockwise = true)
                }
            }
        }
        compose.setContent {
            val ui = remember { SpUiKeys() }
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalEditorWorkspace provides EditorWorkspace(simple, true) {},
                    LocalDensity provides Density(LocalDensity.current.density, font),
                ) {
                    SpPhoneEditorBody(
                        stage = stage, onStage = { stage = it }, onClosePanel = { stage = null }, onResetStage = {},
                        tabsEnabled = true, chromeHidden = false, backEnabled = true,
                        reduceMotion = true, reduceTransparency = false,
                        materialsOpenForPaper = null, materialOrigin = null, onMaterialsDone = {},
                        toolsOpen = false, toolsTitle = "", toolsBack = null, onToolsClose = {},
                        onBack = {}, exportVisible = true, exportEnabled = !busy,
                        onExport = { saves++; stage = null; sheet = true }, menuItems = { emptyList() },
                        slots = SpPhoneSlots(
                            empty = null, materialList = {}, panelContent = { SpProcessControls(it, host, ui) },
                            status = { Box {} }, toolsContent = {}, canvas = { Box {} },
                        ),
                    )
                    if (sheet) SpPhoneExportDialog(true, { sheet = false }) {
                        ExportSheet(
                            options, { options = it }, ColorSpace.SRGB, {}, false, {}, false, {},
                            onDismiss = { sheet = false }, onExport = { confirms++; sheet = false },
                            inSheet = false,
                        )
                    }
                }
            }
        }
        val tab = compose.onNodeWithTag("ar_composition_tab")
        if (compact) tab.performScrollTo()
        if (simple) {
            // The wide capsule's stationary long press is a gesture, not a
            // tap. An accepted pointer sequence must not be used as proof a
            // panel opened; the explicit accessibility click is independent.
            tab.assertIsDisplayed().performTouchInput { longClick() }
            compose.onNodeWithTag("ar_composition_scroll").assertDoesNotExist()
        }
        tab.assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithTag("ar_composition_scroll").assertIsDisplayed()
        val rotate = compose.onNodeWithTag("ar_composition_rotate")
        compose.onNodeWithTag("ar_composition_preview_pending").assertExists()
        if (compact) rotate.performScrollTo()
        rotate.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(SourceRotation.CW90, session.rotation.value)
            busy = true
        }
        rotate.assertIsNotEnabled()
        compose.onNodeWithTag("ar_editor_export").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(SourceRotation.CW90, session.rotation.value)
            busy = false
        }
        compose.onNodeWithTag("ar_export_options_scroll").assertDoesNotExist()
        compose.onNodeWithTag("ar_export_confirm").assertDoesNotExist()
        if (simple) {
            // Follow the exact first-action journey: no pause for a refreshed preview.
            compose.onNodeWithTag("ar_editor_export").assertHasClickAction().performClick()
        } else {
            rotate.assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(180, session.rotation.value.degrees) }
            compose.onNodeWithTag("ar_editor_export").assertHasClickAction().performClick()
        }
        // Prove the actual controls sit under the same newly opened options
        // viewport, without relying on a heading's exported resource identity.
        val insideFreshOptions = hasAnyAncestor(hasTestTag("ar_export_options_scroll"))
        compose.onNodeWithTag("ar_export_options_scroll").assertIsDisplayed()
        for (id in listOf("ar_export_size_summary", "ar_export_route_fast", "ar_export_route_exact")) {
            compose.onNode(hasTestTag(id) and insideFreshOptions).assertExists()
        }
        val confirm = compose.onNode(hasTestTag("ar_export_confirm") and insideFreshOptions).assertHasClickAction()
        if (compact) confirm.performScrollTo()
        confirm.assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, saves)
            assertEquals(1, confirms)
        }
    }
}

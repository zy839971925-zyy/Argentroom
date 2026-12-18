/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.silverphase.*
import com.argentroom.app.source.SourceKind
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.engine.ColorSpace
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h873dp-port-440dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorColdSaveReadinessUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun onePhysicalSaveAfterQuarterTurnOpensBeforeRendererAndEnablesTheSameFormWhenReady() {
        val vm = ExportViewModel()
        val session = EditorSession(document = null, rotationDegrees = 0)
        val source = "content://media/external/images/media/123"
        val owner = ExportSourceIdentityAuthority.bind(source, SourceKind.PHOTO, false)
        val previewBusy = mutableStateOf(true) // never waits for crop preview to complete
        var engineReady by mutableStateOf(false)
        var submitted = 0
        val denials = mutableListOf<Int>()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                val ui by vm.uiState.collectAsStateWithLifecycle()
                var origin by remember { mutableStateOf<SpOrigin?>(null) }
                val tap = rememberExportTap(owner, previewBusy, { false }) {
                    assertEquals(ExportTap.SAVE, it)
                    val blocked = editorExportOptionsBlock(owner, source, true, vm.current.inFlight)
                    requestEditorExportSheet(vm, false, null, blocked, denials::add)
                }
                Box(Modifier.fillMaxSize()) {
                    Column {
                        SpEditorTopBar(
                            {}, exportVisible = true, exportEnabled = !ui.inFlight,
                            onExport = { tap(ExportTap.SAVE) }, onMenu = {},
                            onMenuOrigin = {}, onExportOrigin = { origin = it },
                        )
                        CropPanelContent(draft = null, canRotate = !ui.inFlight) {
                            session.commitFraming(null, turnClockwise = true)
                        }
                    }
                    SpPhoneModal(ui.sheetOpen, origin, true, { vm.onAction(ExportAction.CloseSheet) }) {
                        val confirmBlock = editorExportBlock(owner, source, true, engineReady, ui.inFlight)
                        ExportSheet(
                            ui.options, {}, ColorSpace.SRGB, {}, false, {}, false, {},
                            onDismiss = {}, onExport = { submitted++ }, inSheet = false,
                            confirmUnavailableText = confirmBlock?.let { stringResource(it) },
                        )
                    }
                }
            }
        }
        val viewport = compose.onNodeWithTag("ar_export_options_scroll")
        viewport.assertDoesNotExist()
        compose.onNodeWithTag("ar_composition_rotate").assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithTag("ar_editor_export").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(SourceRotation.CW90, session.rotation.value)
            assertTrue(previewBusy.value)
            assertEquals("One physical Save should open options; denial resource IDs=" + denials, true, vm.current.sheetOpen)
            assertTrue(denials.isEmpty())
        }
        viewport.assertIsDisplayed()
        val confirm = compose.onNodeWithTag("ar_export_confirm")
        confirm.assertIsNotEnabled()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.editor_status_initializing))
            .assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, submitted)
            engineReady = true
        }
        viewport.assertIsDisplayed()
        confirm.assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, submitted)
            assertTrue(previewBusy.value)
        }
    }

    @Test fun outputStillRequiresSourceAndRendererWhileOptionsRequireOnlySourceAndIdle() {
        val uri = "content://media/external/images/media/123"
        val owner = ExportSourceIdentityAuthority.bind(uri, SourceKind.PHOTO, false)
        assertNull(editorExportOptionsBlock(owner, uri, true, false))
        assertEquals(R.string.editor_status_initializing, editorExportBlock(owner, uri, true, false, false))
        assertEquals(R.string.editor_status_export_running, editorExportOptionsBlock(owner, uri, true, true))
        assertEquals(R.string.editor_status_export_running, editorExportBlock(owner, uri, true, true, true))
        assertEquals(R.string.editor_status_source_access_required, editorExportOptionsBlock(owner, uri, false, false))
        val revoked = ExportSourceIdentityAuthority.bind(uri, SourceKind.PHOTO, true)
        assertEquals(R.string.editor_status_source_access_required, editorExportBlock(revoked, uri, true, true, false))
        val rebound = ExportSourceIdentityAuthority.bind(uri, SourceKind.PHOTO, false)
        assertEquals(R.string.editor_status_source_access_required, editorExportOptionsBlock(owner, uri, true, false))
        assertEquals(R.string.editor_status_source_access_required, editorExportBlock(owner, uri, true, true, false))
        assertNull(editorExportOptionsBlock(rebound, uri, true, false))
        assertNull(editorExportBlock(rebound, uri, true, true, false))
    }
}

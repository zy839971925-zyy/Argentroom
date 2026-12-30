/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.settings.StudioStyle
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

    @Test fun onePhysicalSaveOpensBeforeRendererAndConfirmedExportStartsOnlyAfterPreviewSettles() =
        checkFirstSave(StudioStyle.MATERIAL)

    @Test fun liquidGlassSaveStillOpensImmediatelyAndConfirmationKeepsOldExportTiming() =
        checkFirstSave(StudioStyle.GLASS)

    private fun checkFirstSave(style: StudioStyle) {
        val vm = ExportViewModel()
        val session = EditorSession(document = null, rotationDegrees = 0)
        val source = "content://media/external/images/media/123"
        val owner = ExportSourceIdentityAuthority.bind(source, SourceKind.PHOTO, false)
        val previewBusy = mutableStateOf(true) // crop preview must not block opening options
        var engineReady by mutableStateOf(false)
        var submitted = 0
        val denials = mutableListOf<Int>()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false, studioStyle = style) {
                val ui by vm.uiState.collectAsStateWithLifecycle()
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
                            onMenuOrigin = {}, onExportOrigin = {},
                        )
                        CropPanelContent(draft = null, canRotate = !ui.inFlight) {
                            session.commitFraming(null, turnClockwise = true)
                        }
                    }
                    if (ui.sheetOpen) SpPhoneExportDialog(true, { vm.onAction(ExportAction.CloseSheet) }) {
                        val confirmBlock = editorExportBlock(owner, source, true, engineReady, ui.inFlight)
                        val confirmation = rememberEditorExportConfirmation(
                            owner, ui.sheetOpen, { vm.current.sheetOpen },
                            readBlock = { editorExportBlock(owner, source, true, engineReady, vm.current.inFlight) },
                            readPreviewBusy = { previewBusy.value },
                            readSelection = { vm.current.options },
                            askPermission = { it() },
                            start = { submitted++ },
                        )
                        ExportSheet(
                            ui.options, {}, ColorSpace.SRGB, {}, false, {}, false, {},
                            onDismiss = {}, onExport = confirmation.request, inSheet = false,
                            confirmUnavailableText = confirmBlock?.let { stringResource(it) },
                            confirmNoticeText = confirmation.notice?.let { stringResource(it) },
                            onCancelConfirmation = confirmation.cancel.takeIf { confirmation.pending },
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
        confirm.assertIsNotEnabled()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.editor_export_waiting_preview))
            .assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("No decode or write may start while the work buffer is held", 0, submitted)
            previewBusy.value = false
        }
        compose.runOnIdle {
            assertEquals("The original tap resumes exactly once", 1, submitted)
        }
    }

    @Test fun waitingConfirmationNeverLaunchesForCancelledSettingsOrLatePermission() {
        val source = "content://media/external/images/media/200"
        var owner by mutableStateOf(ExportSourceIdentityAuthority.bind(source, SourceKind.PHOTO, false))
        var sheetOpen by mutableStateOf(true)
        var previewBusy by mutableStateOf(true)
        var size by mutableStateOf(ExportSize.MEDIUM)
        var permissionAnswer: (() -> Unit)? = null
        var ask = false
        var launched = 0
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                if (sheetOpen) {
                    val confirmation = rememberEditorExportConfirmation(
                        owner, sheetOpen, { sheetOpen }, readBlock = { null },
                        readPreviewBusy = { previewBusy },
                        readSelection = { size },
                        askPermission = { run -> if (ask) permissionAnswer = run else run() },
                        start = { launched++ },
                    )
                    Column {
                        Button(
                            onClick = confirmation.request,
                            enabled = !confirmation.pending,
                            modifier = Modifier.testTag("fixture_export"),
                        ) { Text("Fixture Export") }
                        if (confirmation.pending) {
                            Button(onClick = confirmation.cancel, modifier = Modifier.testTag("fixture_cancel")) {
                                Text("Cancel Fixture")
                            }
                        }
                        confirmation.notice?.let { Text(stringResource(it)) }
                    }
                }
            }
        }
        val submit = compose.onNodeWithTag("fixture_export")
        submit.performClick()
        compose.onNodeWithTag("fixture_cancel").performClick()
        compose.runOnIdle { previewBusy = false }
        compose.runOnIdle { assertEquals(0, launched); previewBusy = true }

        submit.performClick()
        compose.runOnIdle { size = ExportSize.LARGE; previewBusy = false }
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.editor_export_selection_changed))
            .assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, launched); ask = true }

        submit.performClick()
        compose.runOnIdle {
            assertNotNull(permissionAnswer)
            sheetOpen = false
            owner = ExportSourceIdentityAuthority.bind("content://media/external/images/media/201", SourceKind.PHOTO, false)
        }
        compose.runOnIdle { sheetOpen = true }
        submit.assertIsEnabled()
        compose.runOnIdle { permissionAnswer?.invoke(); assertEquals(0, launched) }
        compose.runOnIdle { assertEquals(0, launched) }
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

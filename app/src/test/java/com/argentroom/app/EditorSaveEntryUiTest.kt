/* Argentroom for Android. GPLv3. */
package com.argentroom.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h640dp-port-mdpi")
class EditorSaveEntryUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun topBarOpensExportAndConfirmWorksBeforePreviewSettlesInBothDesks() {
        var simple by mutableStateOf(true)
        var owner by mutableStateOf(bind("content://media/external/images/media/123"))
        val busy = mutableStateOf(true) // real pending control, deliberately never settles
        val vm = ExportViewModel()
        val confirmations = mutableListOf<ExportSourceIdentity>()
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalEditorWorkspace provides EditorWorkspace(simple, true) { simple = !simple },
                    LocalSpReduceMotion provides true,
                ) {
                    val live by vm.uiState.collectAsStateWithLifecycle()
                    var origin by remember { mutableStateOf<SpOrigin?>(null) }
                    val tap = rememberExportTap(owner, busy, awaitCancel = { false }) {
                        assertEquals(ExportTap.SAVE, it)
                        requestEditorExportSheet(vm, true, null, null) { unexpected ->
                            error("Unexpected denial: $unexpected")
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        SpEditorTopBar(
                            onBack = {}, exportVisible = true, exportEnabled = true,
                            onExport = { tap(ExportTap.SAVE) },
                            onMenu = {}, onMenuOrigin = {}, onExportOrigin = { origin = it },
                        )
                        SpPhoneModal(
                            live.sheetOpen, origin, true, { vm.onAction(ExportAction.CloseSheet) },
                        ) {
                            ExportSheet(
                                options = live.options, onOptionsChange = {},
                                colorSpace = ColorSpace.SRGB, onColorSpaceChange = {},
                                cctf = true, onCctfChange = {}, keepGps = false, onKeepGpsChange = {},
                                onDismiss = {},
                                onExport = {
                                    confirmations += owner
                                    vm.onAction(ExportAction.CloseSheet)
                                },
                                inSheet = false,
                            )
                        }
                    }
                }
            }
        }
        tapSaveAndWaitForPanel(vm)
        confirm()
        compose.runOnIdle {
            assertTrue(busy.value)
            assertEquals(listOf(owner), confirmations)
            simple = false
            // Camera original (FileProvider) uses the same editor path as the media picker.
            owner = bind("content://com.argentroom.app.fileprovider/camera/photo.jpg")
        }
        tapSaveAndWaitForPanel(vm)
        confirm()
        compose.runOnIdle {
            assertTrue(busy.value)
            assertEquals(
                listOf("content://media/external/images/media/123", owner.uri),
                confirmations.map { it.uri },
            )
        }
    }

    @Test fun aBlockedEntryExplainsWhyAndNeverOpensOrReusesAnotherSource() {
        val vm = ExportViewModel()
        val first = bind("content://media/external/images/media/123")
        val next = bind("content://com.argentroom.app.fileprovider/camera/photo.jpg")
        val messages = mutableListOf<Int>()
        fun open(identity: ExportSourceIdentity, uri: String?, allowed: Boolean, ready: Boolean, running: Boolean) {
            requestEditorExportSheet(
                vm, false, null, editorExportBlock(identity, uri, allowed, ready, running), messages::add,
            )
        }
        open(first, first.uri, true, true, false)
        open(next, first.uri, true, true, false)
        open(next, next.uri, false, true, false)
        open(next, next.uri, true, false, false)
        open(next, next.uri, true, true, true)
        assertFalse(vm.current.sheetOpen)
        assertEquals(
            listOf(
                R.string.editor_status_source_access_required,
                R.string.editor_status_source_access_required,
                R.string.editor_status_source_access_required,
                R.string.editor_status_initializing,
                R.string.editor_status_export_running,
            ),
            messages,
        )
        open(next, next.uri, true, true, false)
        assertTrue(vm.current.sheetOpen)
    }

    private fun tapSaveAndWaitForPanel(vm: ExportViewModel) {
        // Let the previous panel's phone morph and the new toolbar placement settle.
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.onNodeWithTag("ar_editor_export").performClick()
        compose.waitForIdle()
        assertTrue("The toolbar press did not open the export state", vm.current.sheetOpen)
        compose.mainClock.advanceTimeBy(600)
    }

    private fun confirm() {
        compose.onNodeWithTag("ar_export_sheet").assertIsDisplayed()
        val label = RuntimeEnvironment.getApplication().getString(R.string.tool_export_action)
        compose.onNode(hasText(label) and hasClickAction()).performClick()
        compose.onNodeWithTag("ar_export_sheet").assertDoesNotExist()
    }

    private fun bind(uri: String) = ExportSourceIdentityAuthority.bind(uri, SourceKind.PHOTO, false)
}

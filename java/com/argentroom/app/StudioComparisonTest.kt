// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.camera.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.settings.*
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.*
import com.argentroom.engine.ColorSpace
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real production Composables, deterministic sample slots. No device or camera required.
 * The baseline uses the old CameraStatus signature without the lens slot. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
class StudioComparisonTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun proofSheets() {
        org.junit.Assume.assumeTrue(System.getenv("ARGENTROOM_STUDIO_PROOFS") == "1")
        val dir = File("build/reports/studio").apply { mkdirs() }
        val files = File("../docs/images/camera-samples").listFiles().orEmpty()
            .filter { it.extension == "webp" }.sortedBy { it.name }
        check(files.size == 4)
        val photo = checkNotNull(BitmapFactory.decodeFile(files.last().absolutePath))
        val entries = files.mapIndexed { n, f ->
            LibraryEntry(Uri.fromFile(f.absoluteFile).toString(), f.name, "image/webp",
                1699999999000L - n * 1000L, f.length(), edited = n == 2)
        }
        val albums = entries.mapIndexed { i, e ->
            Album("a$i", listOf("Blue hour", "街角", "展览", "最后一班车")[i], 0, listOf(AlbumItem.of(e, null)))
        }
        SpText.bind(RuntimeEnvironment.getApplication().resources)
        var page by mutableStateOf("")
        val image: @Composable () -> Unit = {
            Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                StudioFeedback(true, true, false) {
                    Surface(Modifier.fillMaxSize()) {
                        key(page) {
                            when (page) {
                                "gallery", "albums" -> Box(Modifier.fillMaxSize()) {
                                    LibraryStudioScaffold("Argentroom", true, false, {}, {}, {}, {}) {
                                        if (page == "albums") AlbumsTab(albums, {}, {})
                                        else Column {
                                            val query = LibraryQuery(view = LibraryView.SQUARE)
                                            LibraryFindBar(query, {})
                                            LibraryGrid(entries, query, emptyMap(), null, emptySet(), {}, {})
                                        }
                                    }
                                    LibraryHomeBar(if (page == "albums") LibraryTab.ALBUMS else LibraryTab.GALLERY,
                                        {}, {}, Modifier.align(Alignment.BottomCenter).padding(12.dp))
                                }
                                "simple", "pro" -> CompositionLocalProvider(
                                    LocalEditorWorkspace provides EditorWorkspace(page == "simple", true) {},
                                ) {
                                    SpPhoneEditorBody(
                                        SpStage.CAMERA, {}, {}, {}, true, false, false, true, true,
                                        null, null, {}, false, "", null, {}, {}, true, true, {}, { emptyList() },
                                        slots = SpPhoneSlots(
                                            canvas = image, status = { SpStatusOverlay("AR_0236.dng", "4096 × 3072", null) },
                                            empty = null, materialList = {}, toolsContent = {},
                                            panelContent = {
                                                for (title in listOf("曝光补偿", "高光", "阴影", "黑场")) {
                                                    SpRulerRow(title, 0.0, -3.0, 3.0, 0.0,
                                                        onValue = {}, onReset = {}, onInteraction = {})
                                                }
                                            },
                                        ),
                                    )
                                }
                                "settings" -> SettingsSample(dark = true)
                                "welcome" -> WelcomeFlow(onFinish = {}, onPick = {}, onCamera = {})
                                "export" -> ExportSheet(
                                    ExportOptions(ExportFormat.JPEG, 95, ExportSize.FULL, 0, "", renderMode = ExportRenderMode.EXACT),
                                    {}, ColorSpace.SRGB, {}, true, {}, false, {}, onDismiss = {}, onExport = {},
                                    previewBitmap = photo, inSheet = false,
                                )
                                "camera" -> CameraBench(
                                    modifier = Modifier.fillMaxSize().background(SpStyle.ink), index = 24,
                                    back = { SpChromeButton("Back", SpGlyph.BACK) {} },
                                    tools = {
                                        for (g in listOf(SpCamGlyph.BOLT_AUTO, SpCamGlyph.METERING, SpCamGlyph.GRID, SpCamGlyph.OUTPUT))
                                            SpCamButton(g.name, g, true, 0f) {}
                                        CameraTimerButton(ShotDelay.NOW, true, 0f) {}
                                    },
                                    status = {
                                        CameraStatus(SpDriveState(), 0, null, null, SensorExposure(1, -6, 6, 1f / 3f),
                                            -.5f, false, false, {}, {}, sourceLabel = "DNG  ·  ≤12 MP",
                                            lensControl = {
                                                val lens = CameraHardwareLens("sample", "0", "1", false,
                                                    24, 6.4f, emptyList(), emptyList(), null)
                                                CameraLensDial(listOf(lens), lens, true) {}
                                            })
                                    },
                                    finder = { image() }, strip = {},
                                    optics = {
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            SpCamButton("Flip", SpCamGlyph.FLIP, true, 0f) {}
                                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                                CameraZoomRing(1f, 8f, 2f, true, 0f, true, {}, onZoom = {})
                                            }
                                            FrameMask(false, true, 0f, true) {}
                                        }
                                    },
                                    latest = { Box(Modifier.size(52.dp)) { image() } },
                                    shutter = { Shutter(true, false, 0, true) {} },
                                    film = { SpPill("800T") },
                                )
                            }
                        }
                    }
                }
            }
        }
        for (name in listOf("simple", "pro", "export", "settings", "gallery", "albums", "welcome", "camera")) {
            compose.runOnIdle { page = name }
            compose.waitForIdle()
            // Gallery and welcome decode their own sample thumbnails on a worker.
            if (name in listOf("gallery", "albums", "welcome")) {
                Thread.sleep(450)
                compose.waitForIdle()
            }
            val frame = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("$name.png").outputStream().use { check(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}

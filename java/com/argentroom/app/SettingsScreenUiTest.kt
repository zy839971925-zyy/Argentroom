package com.argentroom.app

import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.app.update.*
import com.argentroom.app.ui.SpektraTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertHasClickAction
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.argentroom.engine.ColorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Compose UI tests for the Settings screen on the JVM (#280): each control reaches the action it
 * claims, and rows that only make sense in some states are hidden in the others.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SettingsScreenUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()

    @get:Rule(order = 1) val compose = createComposeRule()

    private fun str(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private val base = SettingsUiState(
        theme = ThemeMode.SYSTEM,
        dynamicColor = false,
        fullScreenEditing = true,
        outputColorSpace = ColorSpace.SRGB,
        previewMaxSize = 640,
        previewAuto = true,
        draftMaxPx = 256,
        draftAuto = true,
        autoEdges = AutoPreviewEdges(PreviewTier.BASELINE, previewEdge = 640, draftEdge = 256),
        defaultFilm = "",
        defaultPrint = "",
        exportFormat = ExportFormat.JPEG,
        exportQuality = 90,
        keepGps = false,
        exportBorder = FilmBorder.NONE,
    )

    private class Calls {
        val settings = mutableListOf<SettingsAction>()
        val updates = mutableListOf<UpdateAction>()
        var howTo = 0
        var onboarding = 0
        var access = 0
        var about = 0
        var diagnostics = 0
    }

    private fun show(
        state: SettingsUiState = base,
        update: UpdateUiState = UpdateUiState(),
        hasCamera: Boolean = true,
    ): Calls {
        val calls = Calls()
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false, studioStyle = state.studioStyle) {
                // Match AppRoot's surface rather than the host Activity window.
                androidx.compose.material3.Surface {
                    SettingsScreen(
                        state = state,
                        onAction = { calls.settings += it },
                        filmGroups = emptyList(),
                        printGroups = emptyList(),
                        onShowOnboarding = { calls.onboarding++ },
                        onReviewAccess = { calls.access++ },
                        onOpenDiagnostics = { calls.diagnostics++ },
                        onOpenAbout = { calls.about++ },
                        onOpenHowTo = { calls.howTo++ },
                        updateUi = update,
                        onUpdateAction = { calls.updates += it },
                        hasCamera = hasCamera,
                    )
                }
            }
        }
        compose.waitForIdle()
        return calls
    }

    private fun click(id: Int) = click(str(id))

    private fun click(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun storageMenuClearsOnlyRebuildablePreviewsAndPreservesOriginalAndInFlightFiles() {
        val ctx = RuntimeEnvironment.getApplication()
        val root = java.io.File(ctx.cacheDir, "proxy-cache-v1").also { it.mkdirs() }
        val preview = root.resolve("a".repeat(64) + ".bin").also { it.writeBytes(ByteArray(263)) }
        val active = root.resolve("a".repeat(64) + ".part").also { it.writeBytes(ByteArray(47)) }
        val original = ctx.filesDir.resolve("stored-original.dng").also { it.writeBytes(ByteArray(501)) }
        val clear = hasText(str(R.string.cache_clear)) and isEnabled()
        try {
            show()
            click(R.string.cache_title)
            compose.onNodeWithText(str(R.string.cache_safe)).assertIsDisplayed()
            compose.waitUntil(10_000) { compose.onAllNodes(clear).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(clear).performClick()
            compose.waitUntil(10_000) { !preview.exists() }
            assertEquals(501L, original.length())
            assertEquals(47L, active.length())
        } finally {
            preview.delete()
            active.delete()
            original.delete()
        }
    }

    @Test fun idleExportPreparationIsAnExplicitDiscoverableChoice() {
        val calls = show()
        click(R.string.prepare_title)
        click(R.string.prepare_only_on_export)
        assertEquals(listOf(SettingsAction.SetExportPreparation(ExportPreparationMode.ON_EXPORT)), calls.settings)
    }

    @Test fun chooseBalancedWithoutEnablingExperimentalObserver() {
        val calls = show()
        click(R.string.lab_default_intent)
        compose.onNodeWithText(str(R.string.lab_observer)).assertDoesNotExist()
        click(R.string.lab_balanced)
        assertEquals(listOf(SettingsAction.SetColourIntent(ColourIntent.BALANCED)), calls.settings)
    }

    @Test fun newInstallUsesMaterialAndHidesGlassControls() {
        val calls = show()
        compose.onNodeWithText(str(R.string.studio_glass)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.studio_material)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.studio_reduce_transparency)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.screen_settings_theme)).performScrollTo().assertIsDisplayed()
        click(R.string.export_darkroom_animation)
        assertEquals(listOf(SettingsAction.SetDarkroomAnimation(false)), calls.settings)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h540dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun touchAndMotionAreIndependentEvenOnACompactScreen() {
        val calls = show(base.copy(reduceMotion = true, hapticsEnabled = false))
        click(R.string.studio_pulses)
        click(R.string.studio_motion)
        compose.onNodeWithText(str(R.string.studio_motion_paused)).performScrollTo().assertIsDisplayed()
        assertEquals(listOf(SettingsAction.SetHaptics(true), SettingsAction.SetReduceMotion(false)), calls.settings)
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val dir = java.io.File("build/reports/desk-proofs").apply { mkdirs() }
            dir.resolve("settings-feedback.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test fun legacyGlassPreferenceStillHidesStyleControlsAndKeepsPermissionReview() {
        val calls = show(base.copy(studioStyle = StudioStyle.GLASS))
        compose.onNodeWithText(str(R.string.screen_settings_theme)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.studio_glass)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.studio_reduce_transparency)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.settings_launch_access)).performScrollTo().assertIsDisplayed()
        click(R.string.studio_access)
        assertEquals(1, calls.access)
        assertTrue(calls.settings.isEmpty())
    }

    @Test fun materialKeepsAccessibilityTransparencyAndSystemPalette() {
        val calls = show(base.copy(studioStyle = StudioStyle.MATERIAL))
        compose.onNodeWithText(str(R.string.studio_glass)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.studio_material)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.studio_reduce_transparency)).performScrollTo().assertIsDisplayed()
        click(R.string.studio_reduce_transparency)
        click(R.string.screen_settings_dynamic_color)
        assertEquals(listOf(SettingsAction.SetReduceTransparency(true), SettingsAction.SetDynamicColor(true)), calls.settings)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun expandingDefaultFrameIsReadOnlyUntilARealSelection() {
        val calls = show()
        val header = RuntimeEnvironment.getApplication().getString(
            R.string.settings_default_export_frame, str(FilmBorder.NONE.labelRes),
        )
        val button = compose.onNodeWithText(header)
        button.performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.settings_frame_sample)).performScrollTo().assertIsDisplayed()
        assertEquals(emptyList<SettingsAction>(), calls.settings)
        click(FilmBorder.PRINT_WHITE.labelRes)
        assertEquals(listOf(SettingsAction.SetExportDefaultFrame(FrameSpec(FilmBorder.PRINT_WHITE))), calls.settings)
        button.performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.settings_frame_sample)).assertDoesNotExist()
    }

    @Test fun keepGpsToggleDispatchesAction() {
        val calls = show()
        compose.onNodeWithText(str(R.string.screen_settings_keep_gps)).performScrollTo().assertIsOff()
        click(R.string.screen_settings_keep_gps)
        assertEquals(listOf<SettingsAction>(SettingsAction.SetKeepGps(true)), calls.settings)
    }

    /** A conditional row above must not reset the rows below it (it used to collapse this one). */
    @Test fun hidingTheQualityRowKeepsTheDefaultFramePanelOpen() {
        var state by androidx.compose.runtime.mutableStateOf(base.copy(exportFormat = ExportFormat.JPEG))
        compose.setContent {
            SpektraTheme(dark = false, dynamicColor = false) {
                androidx.compose.material3.Surface {
                    SettingsScreen(state = state, onAction = {}, filmGroups = emptyList(), printGroups = emptyList(),
                        onShowOnboarding = {}, hasCamera = true)
                }
            }
        }
        compose.onNodeWithText(str(R.string.screen_settings_jpeg_quality)).performScrollTo().assertIsDisplayed()
        click(RuntimeEnvironment.getApplication().getString(R.string.settings_default_export_frame, str(FilmBorder.NONE.labelRes)))
        compose.onNodeWithText(str(R.string.settings_frame_sample)).assertExists()
        compose.runOnIdle { state = state.copy(exportFormat = ExportFormat.entries.first { !base.copy(exportFormat = it).showsQuality }) }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.screen_settings_jpeg_quality)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.settings_frame_sample)).assertExists()
    }

    @Test fun helpRowsOpenTheirScreens() {
        val calls = show()
        click(R.string.screen_how_to_use_app)
        click(R.string.screen_settings_show_onboarding)
        click(R.string.screen_about_title)
        click(R.string.settings_diag_row)
        assertEquals(1, calls.howTo)
        assertEquals(1, calls.onboarding)
        assertEquals(1, calls.about)
        assertEquals(1, calls.diagnostics)
    }

    @Test fun directBuildShowsExplicitConsentManualCheckAndPreparedUpdateAtTopOfSettings() {
        val calls = show(update = UpdateUiState(enabled = true, autoCheck = true, autoDownload = false,
            status = UpdateStatus.AVAILABLE, currentVersion = "1.3.10", latestTag = "v1.3.11", ready = true))
        compose.onNodeWithText(str(R.string.github_update_heading)).assertIsDisplayed()
        click(R.string.screen_settings_check_updates)
        click(R.string.screen_settings_update_view)
        click(R.string.github_update_auto_download)
        click(R.string.screen_settings_auto_update)
        assertEquals(listOf(UpdateAction.CheckNow, UpdateAction.ShowOffer, UpdateAction.SetAutoDownload(true),
            UpdateAction.SetAutoCheck(false)), calls.updates)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun availableOfficialUpdateHasDirectActionAndIndependentOptionalNotes(){
        val calls=show(update=UpdateUiState(enabled=true,autoCheck=true,
            status=UpdateStatus.AVAILABLE,currentVersion="2.0.0",latestTag="v2.0.1",canDownload=true))
        val direct=compose.onNodeWithTag("ar_settings_direct_update").performScrollTo()
            .assertIsDisplayed().assertHasClickAction()
        if(System.getenv("ARGENTROOM_STUDIO_PROOFS")=="1"){
            val dir=java.io.File("build/reports/studio").apply{mkdirs()}
            dir.resolve("settings-direct-update-card.png").outputStream().use{
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
            }
        }
        direct.performClick()
        assertEquals(listOf(UpdateAction.DownloadNow),calls.updates)
        compose.onNodeWithTag("ar_settings_release_notes").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf(UpdateAction.DownloadNow,UpdateAction.ShowOffer),calls.updates)
    }

    @Test fun directUpdateChannelOffersExplicitBetaChoiceAndWarning() {
        val calls = show(update = UpdateUiState(enabled = true, autoCheck = false))
        compose.onNodeWithText(str(R.string.github_update_channel_stable)).assertExists()
        click(R.string.github_update_channel_title)
        compose.onNodeWithText(str(R.string.github_update_channel_warning)).assertExists()
        compose.onNodeWithText(str(R.string.github_update_channel_beta)).performClick()
        assertEquals(listOf(UpdateAction.SetChannel(ReleaseChannel.BETA)), calls.updates)
    }

    @Test fun offlineSettingsDoNotOfferNetworkChecks() {
        val calls = show()
        compose.onNodeWithText(str(R.string.screen_settings_check_updates)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.screen_settings_updates_heading)).assertDoesNotExist()
        assertEquals(emptyList<UpdateAction>(), calls.updates)
    }

    @Test fun restoredUpdateStateDoesNotReenableChecksInOfflineSettings() {
        val calls = show(update = UpdateUiState(status = UpdateStatus.CHECKING))
        compose.onNodeWithText(str(R.string.screen_settings_check_updates)).assertDoesNotExist()
        click(R.string.settings_diag_row)
        assertEquals(1, calls.diagnostics)
        assertEquals(emptyList<UpdateAction>(), calls.updates)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun directorySearchTakesYouToVisibleExportSettingWithoutChangingIt() {
        RuntimeEnvironment.setFontScale(2f)
        val calls = show(base.copy(reduceMotion = true))
        compose.onNodeWithTag("ar_settings_directory").assertIsDisplayed().performClick()
        val field = compose.onNodeWithTag("ar_settings_directory_query")
        field.performTextInput("no-such-color-873")
        compose.onNodeWithText(str(R.string.settings_directory_empty)).assertIsDisplayed()
        compose.onNodeWithContentDescription(str(R.string.library_search_clear)).performClick()
        field.assertIsDisplayed().performTextInput("ProPhoto")
        val label = str(R.string.screen_settings_default_output_cs)
        val dialog = hasAnyAncestor(isDialog())
        compose.onNode(dialog and hasText(label)).assertIsDisplayed()
        if (System.getenv("ARGENTROOM_STUDIO_PROOFS") == "1") {
            val dir = java.io.File("build/reports/studio").apply { mkdirs() }
            dir.resolve("settings-directory-zh-320dp-2x.png").outputStream().use {
                check(compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.onNode(dialog and hasText(label)).performClick()
        compose.onNodeWithText(label).assertIsDisplayed().performClick()
        assertTrue(calls.settings.isEmpty())
        compose.onNode(dialog and hasText(ColorSpace.SRGB.name)).performClick()
        assertEquals(listOf(SettingsAction.SetOutputColorSpace(ColorSpace.SRGB)), calls.settings)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun toolbarDirectoryStaysAvailableAtBottomAndFindsFullWidthMixedQuery() {
        RuntimeEnvironment.setFontScale(2f)
        val calls = Calls()
        compose.setContent {
            SpektraTheme(dark=false, dynamicColor=false, studioStyle=base.studioStyle) {
                SettingsDestination(onBack = {}, onOpenDetail = {}) { _, _ ->
                    SettingsScreen(base.copy(reduceMotion = true), { calls.settings += it },
                        emptyList(), emptyList(), {}, hasCamera = false)
                }
            }
        }
        val toolbar = compose.onNodeWithTag("ar_settings_directory")
        // The actual app has one persistent toolbar control. The old inline
        // result became unreachable after scrolling to the bottom.
        compose.onNodeWithText(str(R.string.screen_about_title)).performScrollTo()
        toolbar.assertIsDisplayed().performClick()
        val field = compose.onNodeWithTag("ar_settings_directory_query")
        field.performTextInput("诊断　ＧＰＵ")
        val gpu = str(R.string.settings_gpu_device)
        val dialog = hasAnyAncestor(isDialog())
        val gpuNode = compose.onNode(dialog and hasText(gpu)).assertIsDisplayed()
        val logsNode = compose.onNode(dialog and hasText(str(R.string.settings_diag_row))).assertIsDisplayed()
        assertTrue("specific GPU row must lead the qualified search",
            gpuNode.fetchSemanticsNode().boundsInRoot.top < logsNode.fetchSemanticsNode().boundsInRoot.top)
        if (System.getenv("ARGENTROOM_STUDIO_PROOFS") == "1") {
            val dir = java.io.File("build/reports/studio").apply { mkdirs() }
            dir.resolve("settings-toolbar-search-mixed-2x.png").outputStream().use {
                check(compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
            }
        }
        field.performImeAction()
        compose.onNodeWithText(gpu).assertIsDisplayed().performClick()
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText(str(R.string.settings_gpu_unavailable)).fetchSemanticsNodes().isNotEmpty()
        }
        toolbar.assertIsDisplayed().performClick()
        field.performTextInput(str(R.string.screen_settings_start_screen))
        compose.onNode(dialog and hasText(str(R.string.screen_settings_start_screen)) and !hasSetTextAction()).assertDoesNotExist()
        // Search and disclosure do not write preferences.
        assertTrue(calls.settings.isEmpty())
    }

    @Test fun groupQualifiedQueryRanksSpecificControlOverGenericAlias() {
        val generic=DirectoryTarget(1,"诊断与日志","诊断与错误日志",listOf("GPU"))
        val specific=DirectoryTarget(2,"诊断与日志","渲染 GPU",emptyList())
        val query=normalizeSettingsQuery("诊断　ＧＰＵ")
        val words=query.split(' ')
        assertTrue(checkNotNull(specific.relevance(query,words)) < checkNotNull(generic.relevance(query,words)))
    }

    @Test fun directoryRanksExactTitleAheadOfCategoryAndAliasMatches() {
        val exact = DirectoryTarget(1, "Diagnostics", "GPU", emptyList())
        val withinCategory = DirectoryTarget(2, "GPU settings", "Cache", emptyList())
        val alias = DirectoryTarget(3, "Output", "Render device", listOf("GPU"))
        val normalized = normalizeSettingsQuery("ＧＰＵ")
        val words = listOf(normalized)
        assertEquals("gpu", normalized)
        assertTrue(exact.relevance(normalized, words)!! < alias.relevance(normalized, words)!!)
        assertTrue(alias.relevance(normalized, words)!! < withinCategory.relevance(normalized, words)!!)
        assertEquals(null, exact.relevance("memory", listOf("memory")))
    }

    @Test fun staleUpdateOfferStaysHiddenOnOfflineBuilds() {
        val calls = show(update = UpdateUiState(status = UpdateStatus.AVAILABLE, latestTag = "v9.9.9"))
        compose.onNodeWithText(str(R.string.screen_settings_update_view)).assertDoesNotExist()
        assertEquals(emptyList<UpdateAction>(), calls.updates)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unavailableNativeGpuStillOpensDiagnostics() {
        val calls = show()
        val message = str(R.string.settings_gpu_unavailable)
        val device = str(R.string.settings_gpu_device)
        val proofDir = if (System.getenv("ARGENTROOM_STUDIO_PROOFS") == "1")
            java.io.File("build/reports/studio").apply { mkdirs() } else null
        fun proof(name: String) {
            proofDir?.resolve("settings-gpu-$name.png")?.outputStream()?.use { out ->
                check(compose.onRoot().captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
            }
        }
        // Capability discovery is an intentional disclosure. On this host
        // there is no Android GPU: a tap must yield an honest fallback.
        compose.onNodeWithText(device).performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(message).assertDoesNotExist()
        proof("closed")
        click(device)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(message).performScrollTo().assertIsDisplayed()
        proof("open")
        click(device)
        compose.onNodeWithText(message).assertDoesNotExist()
        click(R.string.settings_diag_row)
        assertEquals(1, calls.diagnostics)
    }

    @Test fun startScreenChoiceShownWhenCameraAvailableAndDispatchesSelection() {
        val calls = show(hasCamera = true)
        click(R.string.screen_settings_start_screen)
        click(R.string.start_screen_camera)
        assertEquals(listOf(SettingsAction.SetStartScreen(StartScreen.CAMERA)), calls.settings)
    }

    @Test fun startScreenChoiceHiddenWithoutCameraHardware() {
        show(hasCamera = false)
        compose.onNodeWithText(str(R.string.screen_settings_start_screen)).assertDoesNotExist()
    }
}

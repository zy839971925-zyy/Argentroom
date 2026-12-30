package com.argentroom.app

import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.engine.ColorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsViewModelTest {
    /** In-memory store that clamps like AppSettings does. */
    private class FakeStore : SettingsStore {
        override var exportPreparation = ExportPreparationMode.WHILE_CHARGING
        override var darkroomAnimation = true
        override var studioStyle = StudioStyle.MATERIAL
        override var reduceTransparency = false
        override var reduceMotion = false
        override var hapticsEnabled = true
        override var theme = ThemeMode.SYSTEM
        override var startScreen = StartScreen.LIBRARY
        override var dynamicColor = true
        override var fullScreenEditing = true
        override var defaultOutputColorSpace = ColorSpace.SRGB
        override var previewMaxSize = 640
        override var previewMaxSizeAuto = true
        override var draftRenderMaxPx = 384
            set(v) { field = v.coerceIn(128, 512) }
        override var draftRenderAuto = true
        override var defaultColourIntent = ColourIntent.CLASSIC
        override var defaultFilmProfile = ""
        override var defaultPrintProfile = ""
        override var exportFormat = ExportFormat.PNG
        override var exportQuality = 95
            set(v) { field = v.coerceIn(1, 100) }
        override var exportKeepGps = false
        override var fastExportNoise = false
        override var exactExport = false
        override var exportBorder = FilmBorder.NONE
        override var exportFrame = FrameLook()
    }

    private val edges = AutoPreviewEdges(PreviewTier.MAX, 1024, 512)

    @Test fun exportPreparationChoiceSurvivesRecreationWithoutChangingExportSettings() {
        val store = FakeStore()
        val first = SettingsViewModel(store, edges)
        val before = first.uiState.value
        assertEquals(ExportPreparationMode.WHILE_CHARGING, before.exportPreparation)
        first.onAction(SettingsAction.SetExportPreparation(ExportPreparationMode.ON_EXPORT))
        val next = SettingsViewModel(store, edges).uiState.value
        assertEquals(before.copy(exportPreparation = ExportPreparationMode.ON_EXPORT), next)
    }

    @Test fun lookAndTransparencySurviveModelRecreationWithoutChangingExportOrTheme() {
        val store = FakeStore()
        SettingsViewModel(store, edges).apply {
            onAction(SettingsAction.SetDarkroomAnimation(false))
            onAction(SettingsAction.SetReduceTransparency(true))
            onAction(SettingsAction.SetStudioStyle(StudioStyle.MATERIAL))
        }
        val restored = SettingsViewModel(store, edges).uiState.value
        assertEquals(StudioStyle.MATERIAL, restored.studioStyle)
        assertTrue(restored.reduceTransparency)
        assertFalse(restored.darkroomAnimation)
        assertFalse(restored.keepGps)
        assertEquals(ThemeMode.SYSTEM, restored.theme)
        assertTrue(restored.dynamicColor)
    }

    @Test fun feedbackIsIndependentAcrossRestartsAndNeverOverridesTheDarkroomChoice() {
        val store = FakeStore()
        val vm = SettingsViewModel(store, edges)
        assertTrue(vm.uiState.value.hapticsEnabled)
        assertFalse(vm.uiState.value.reduceMotion)
        vm.onAction(SettingsAction.SetReduceMotion(true))
        assertTrue(vm.uiState.value.hapticsEnabled)
        vm.onAction(SettingsAction.SetHaptics(false))
        val restored = SettingsViewModel(store, edges)
        assertTrue(restored.uiState.value.reduceMotion)
        assertFalse(restored.uiState.value.hapticsEnabled)
        restored.onAction(SettingsAction.SetReduceMotion(false))
        assertFalse(restored.uiState.value.hapticsEnabled)
        assertTrue(restored.uiState.value.darkroomAnimation)
    }

    @Test fun fastExportNoiseRequiresAnExplicitOptIn() {
        val store = FakeStore()
        val model = SettingsViewModel(store, edges)
        assertFalse(model.uiState.value.fastExportNoise)
        model.onAction(SettingsAction.SetFastExportNoise(true))
        assertTrue(model.uiState.value.fastExportNoise)
        assertTrue(store.fastExportNoise)
    }

    @Test fun initialStateMirrorsTheStore() {
        val store = FakeStore().apply { theme = ThemeMode.DARK; exportKeepGps = true; defaultFilmProfile = "kodak" }
        val s = SettingsViewModel(store, edges).uiState.value
        assertEquals(ThemeMode.DARK, s.theme)
        assertTrue(s.keepGps)
        assertEquals("kodak", s.defaultFilm)
        assertEquals(edges, s.autoEdges)
    }

    @Test fun everyActionWritesThroughAndUpdatesState() {
        val store = FakeStore()
        val vm = SettingsViewModel(store, edges)
        val actions = listOf(
            SettingsAction.SetStudioStyle(StudioStyle.MATERIAL),
            SettingsAction.SetReduceTransparency(true),
            SettingsAction.SetHaptics(false),
            SettingsAction.SetReduceMotion(true),
            SettingsAction.SetTheme(ThemeMode.LIGHT),
            SettingsAction.SetDynamicColor(false),
            SettingsAction.SetFullScreenEditing(false),
            SettingsAction.SetOutputColorSpace(ColorSpace.entries.last()),
            SettingsAction.SetPreviewAuto(false),
            SettingsAction.SetPreviewMaxSize(896),
            SettingsAction.SetDraftAuto(false),
            SettingsAction.SetDraftMaxPx(256),
            SettingsAction.SetDefaultFilm("film-a"),
            SettingsAction.SetDefaultPrint("print-b"),
            SettingsAction.SetExportFormat(ExportFormat.JPEG),
            SettingsAction.SetExportQuality(80),
            SettingsAction.SetKeepGps(true),
        )
        actions.forEach(vm::onAction)
        val s = vm.uiState.value
        assertEquals(StudioStyle.MATERIAL, s.studioStyle)
        assertEquals(StudioStyle.MATERIAL, store.studioStyle)
        assertTrue(store.reduceTransparency && s.reduceTransparency)
        assertTrue(store.reduceMotion && s.reduceMotion)
        assertFalse(store.hapticsEnabled || s.hapticsEnabled)
        assertEquals(ThemeMode.LIGHT, s.theme); assertEquals(ThemeMode.LIGHT, store.theme)
        assertFalse(s.dynamicColor); assertFalse(store.dynamicColor)
        assertFalse(s.fullScreenEditing); assertFalse(store.fullScreenEditing)
        assertEquals(ColorSpace.entries.last(), s.outputColorSpace)
        assertFalse(s.previewAuto); assertEquals(896, s.previewMaxSize); assertEquals(896, store.previewMaxSize)
        assertFalse(s.draftAuto); assertEquals(256, s.draftMaxPx)
        assertEquals("film-a", store.defaultFilmProfile); assertEquals("print-b", s.defaultPrint)
        assertEquals(ExportFormat.JPEG, s.exportFormat); assertEquals(80, s.exportQuality)
        assertTrue(s.keepGps); assertTrue(store.exportKeepGps)
    }

    @Test fun colourDefaultsPersistButObserverIsNotAGlobalPromise() {
        val store = FakeStore()
        for (intent in ColourIntent.defaults) {
            val vm = SettingsViewModel(store, edges)
            vm.onAction(SettingsAction.SetColourIntent(intent))
            assertEquals(intent, vm.uiState.value.colourIntent)
            assertEquals(intent, SettingsViewModel(store, edges).uiState.value.colourIntent)
        }
        SettingsViewModel(store, edges).onAction(SettingsAction.SetColourIntent(ColourIntent.EXPERIMENT))
        assertEquals(ColourIntent.CLASSIC, store.defaultColourIntent)
        assertEquals(ColourIntent.CLASSIC, ColourIntent.forNewEdit("unknown"))
        assertEquals(ColourIntent.CLASSIC, ColourIntent.forNewEdit(null))
    }

    @Test fun stateShowsTheClampedValueTheStoreSaved() {
        val vm = SettingsViewModel(FakeStore(), edges)
        vm.onAction(SettingsAction.SetExportQuality(250))
        assertEquals(100, vm.uiState.value.exportQuality)
        vm.onAction(SettingsAction.SetDraftMaxPx(64))
        assertEquals(128, vm.uiState.value.draftMaxPx)
    }

    @Test fun qualityIsOnlyOfferedForJpegFormats() {
        val vm = SettingsViewModel(FakeStore(), edges)
        assertFalse(vm.uiState.value.showsQuality)
        vm.onAction(SettingsAction.SetExportFormat(ExportFormat.JPEG))
        assertTrue(vm.uiState.value.showsQuality)
        vm.onAction(SettingsAction.SetExportFormat(ExportFormat.ULTRA_HDR))
        assertTrue(vm.uiState.value.showsQuality)
    }

    @Test fun storeChangesMadeElsewhereAppearOnTheNextAction() {
        val store = FakeStore()
        val vm = SettingsViewModel(store, edges)
        store.defaultPrintProfile = "elsewhere"
        vm.onAction(SettingsAction.SetKeepGps(true))
        assertEquals("elsewhere", vm.uiState.value.defaultPrint)
    }

    @Test fun startScreenDefaultsToLibraryAndPersistsCameraChoice() {
        assertEquals(StartScreen.LIBRARY, StartScreen.fromKey(null))
        assertEquals(StartScreen.LIBRARY, StartScreen.fromKey("unknown"))
        assertEquals(StartScreen.LIBRARY, StartScreen.fromKey("library"))
        assertEquals(StartScreen.CAMERA, StartScreen.fromKey("camera"))

        val store = FakeStore()
        val vm = SettingsViewModel(store, edges)
        assertEquals(StartScreen.LIBRARY, vm.uiState.value.startScreen)
        vm.onAction(SettingsAction.SetStartScreen(StartScreen.CAMERA))
        assertEquals(StartScreen.CAMERA, store.startScreen)
        assertEquals(StartScreen.CAMERA, SettingsViewModel(store, edges).uiState.value.startScreen)
    }
}

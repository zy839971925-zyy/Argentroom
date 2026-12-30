/*
 * Argentroom for Android — perf r6 app-side contracts (Fast render route). GPLv3.
 *
 *  * Settings > Exact export is opt-in: an absent key (every install before 1.2.0) means the
 *    Fast route, for new and existing users alike;
 *  * forAppExport writes the chosen route into SpektraParams.settings.fastRender and nothing else;
 *  * the editor preview state renders Fast;
 *  * the engine-level default stays Exact (parity goldens unchanged);
 *  * the export cache key and the render-payload key separate Fast from Exact, so the two
 *    routes' outputs can never be served for one another.
 */
package com.argentroom.app

import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SpektraParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfR6Test {

    private fun params() = SpektraParams(
        filmProfile = "kodak_portra_400",
        printProfile = "kodak_portra_endura",
    )

    @Test fun `exact export is off unless the user turned it on`() {
        assertFalse(exactExportOrDefault(null))
        assertTrue(exactExportOrDefault(true))
        assertFalse(exactExportOrDefault(false))
    }

    @Test fun `the engine default stays the exact route`() {
        assertFalse(params().settings.fastRender)
        assertFalse(com.argentroom.engine.SettingsParams().fastRender)
    }

    @Test fun `forAppExport sets the route and leaves the look alone`() {
        val base = params()
        val fast = base.forAppExport(fastNoise = true, fastRender = true)
        val exact = base.forAppExport(fastNoise = true, fastRender = false)
        assertTrue(fast.settings.fastRender)
        assertFalse(exact.settings.fastRender)
        assertTrue(fast.settings.gpuExport && exact.settings.gpuExport)
        // Only the route differs between the two.
        assertEquals(exact, fast.copy(settings = fast.settings.copy(fastRender = false)))
        assertEquals(base.filmRender, fast.filmRender)
        assertEquals(base.camera, fast.camera)
    }

    @Test fun `the editor preview renders on the fast route`() {
        val state = ParamsState()
        assertTrue(state.fastRender)
        assertTrue(state.toParams().settings.fastRender)
    }

    @Test fun `the export cache key separates fast and exact`() {
        val contract = ExportCacheKey.contractVersion(23, "1.2.0", "engine-test")
        val source = ExportCacheKey.Source("a".repeat(64), 10L, 16384, "kind=IMAGE")
        val grade = ExportCacheKey.Grade(true, 0f, 0f, 0f, emptyList())
        val descriptor = ExportOptions(
            format = ExportFormat.TIFF, jpegQuality = 95, size = ExportSize.FULL,
            customLongEdge = 0, customName = "",
        ).outputDescriptor(ColorSpace.SRGB, outputCctfEncoding = true, apiLevel = 36)
        fun key(p: SpektraParams) = ExportCacheKey.compute(
            source, p, grade, descriptor, null, 95, false, FilmBorder.NONE, contract,
        )
        val fast = params().forAppExport(true, fastRender = true)
        val exact = params().forAppExport(true, fastRender = false)
        assertEquals(key(fast), key(params().forAppExport(true, fastRender = true)))
        assertNotEquals(key(fast), key(exact))
    }

    @Test fun `the render payload key separates fast and exact`() {
        val source = ExportCacheKey.Source("abc", 10L, 4096, "kind=IMAGE")
        val fast = params().forAppExport(true, fastRender = true)
        val exact = params().forAppExport(true, fastRender = false)
        assertNotEquals(
            RenderPayloads.key(source, fast, ColorSpace.SRGB, "c1"),
            RenderPayloads.key(source, exact, ColorSpace.SRGB, "c1"),
        )
    }

    @Test fun `the settings screen writes exact export through`() {
        val store = object : SettingsStore {
            override var exportPreparation = ExportPreparationMode.WHILE_CHARGING
            override var darkroomAnimation = true
            override var studioStyle = StudioStyle.GLASS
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
            override var draftRenderAuto = true
            override var defaultColourIntent = ColourIntent.CLASSIC
            override var defaultFilmProfile = ""
            override var defaultPrintProfile = ""
            override var exportFormat = ExportFormat.PNG
            override var exportQuality = 95
            override var exportKeepGps = false
            override var fastExportNoise = true
            override var exactExport = exactExportOrDefault(null)
            override var exportBorder = FilmBorder.NONE
            override var exportFrame = FrameLook()
        }
        val vm = SettingsViewModel(store, AutoPreviewEdges(PreviewTier.MAX, 1024, 512))
        assertFalse(vm.uiState.value.exactExport)
        vm.onAction(SettingsAction.SetExactExport(true))
        assertTrue(vm.uiState.value.exactExport)
        assertTrue(store.exactExport)
        vm.onAction(SettingsAction.SetExactExport(false))
        assertFalse(store.exactExport)
    }
}

/* Argentroom — catalog actions, paper compatibility and 800T controls. GPL-3.0-or-later. */
package com.argentroom.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import com.argentroom.app.editor.profileInspection
import com.argentroom.app.editor.onDesk
import com.argentroom.app.editor.Category
import com.argentroom.app.editor.EditorBody
import com.argentroom.app.editor.FoliageBook
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.ui.SliderInteraction
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.annotation.GraphicsMode
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.argentroom.app.editor.editorStockSession
import com.argentroom.app.editor.editorIntentSession
import com.argentroom.app.editor.editorBracketSession
import com.argentroom.app.editor.editorDirSession
import com.argentroom.app.editor.CURRENT_PLATE
import com.argentroom.app.editor.EditorWorkspace
import com.argentroom.app.editor.LocalEditorWorkspace
import com.argentroom.app.look.Presets
import com.argentroom.app.look.LcPreset
import com.argentroom.app.look.BuiltInPreset
import com.argentroom.app.look.BuiltInPresets
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import com.argentroom.app.look.CONTACT_FRAME_LIMIT
import com.argentroom.app.look.LiveContact
import com.argentroom.app.look.FilmEdgeCapture
import com.argentroom.app.look.STOCK_PREVIEW_EDGE
import com.argentroom.app.look.SilverPrint
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.sync.Mutex
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.HalationSection
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
class SpMaterialBrowserUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val host = CatalogHost()
    private lateinit var memory: SpMaterialMemory

    @Before fun bind() {
        SpText.bind(app.resources)
        app.getSharedPreferences("silverphase_materials", Context.MODE_PRIVATE).edit().clear().commit()
        memory = SpMaterialMemory(app)
    }

    private inner class CatalogHost : SpEditorHost, SpMaterialOpener {
        override val state = ParamsState().apply {
            filmProfile = "cinestill_800t"
            printProfile = "kodak_2383"
            scanFilm = false
            digitalIntermediate = false
        }
        override val imageAspect = 1.5f
        override val isRaw = false
        override var jpegHdrEvidence by androidx.compose.runtime.mutableStateOf(
            com.argentroom.app.render.JpegHdrInputEvidence.UNKNOWN)
        override var enabled = true
        override val filmId get() = state.filmProfile
        override val printId get() = state.printProfile
        override val scanFilm get() = state.scanFilm
        override val digitalIntermediate get() = state.digitalIntermediate && !state.scanFilm
        override val digitalIntermediateAvailable get() = !StockCatalog.isReversalFilm(app, filmId)
        val picks = mutableListOf<String>()
        override fun setFilm(stock: SpStock) {
            picks += stock.id
            state.filmProfile = stock.id
        }
        override fun setPaper(stock: SpStock?) {
            picks += stock?.id ?: "direct"
            state.scanFilm = stock == null
            state.digitalIntermediate = false
            if (stock != null) state.printProfile = stock.id
        }
        override fun setDigitalIntermediate() {
            picks += "di"
            state.scanFilm = false
            state.digitalIntermediate = true
        }
        val requestedMeters = mutableListOf<String?>()
        val meterTools = com.argentroom.app.editor.EditorToolViewModel()
        override fun setMeteringMethod(method: String?) {
            requestedMeters += method
            if (method == "spot_point") meterTools.onAction(com.argentroom.app.editor.EditorToolAction.PickExposure)
            else super<SpEditorHost>.setMeteringMethod(method)
        }
        override fun interaction(active: Boolean) = Unit
        override var showProfile: ((Boolean) -> Unit)? = null
        var opener: (Boolean) -> Unit = {}
        override fun openMaterials(paper: Boolean) = opener(paper)
        override fun materialOrigin(paper: Boolean, origin: SpOrigin) = Unit
        @Composable override fun ColumnScope.cropControls() = Unit
    }

    private fun screen(body: @Composable () -> Unit) {
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    Box(Modifier.width(366.dp).height(440.dp)) { body() }
                }
            }
        }
    }

    /** A real 120dp finger travel, not a synthetic SetProgress(100), must change
     * the acquired film parameters enough to be perceptible on a neutral staircase.
     * The companion native fixture measures the actual draft/settle/export pixels. */
    private fun toneDragJourney(simple: Boolean) {
        screen {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (simple) SpSimpleLight(host)
                else SpProcessControls(SpStage.CAMERA, host, remember { SpUiKeys() })
            }
        }
        for (res in listOf(R.string.sp_highlights, R.string.sp_shadows)) {
            val dial = compose.onNode(hasContentDescription(app.getString(res)) and
                SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress))
            dial.performScrollTo().assertIsDisplayed()
            dial.performTouchInput {
                val start = center + androidx.compose.ui.geometry.Offset(60f, 0f)
                down(start)
                for (i in 1..10) { advanceEventTime(15); moveTo(start - androidx.compose.ui.geometry.Offset(i * 12f, 0f)) }
                up()
            }
            compose.waitForIdle()
            fun reading(): Float = host.state.toParams().camera.let {
                if (res == R.string.sp_highlights) it.toneHighlights else it.toneShadows
            }
            assertTrue("120dp ${app.getString(res)} → ${reading()}", reading() in 36f..52f)
            val steps = dial.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].steps
            assertEquals(199, steps)
            dial.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(1f) }
            compose.waitForIdle()
            assertEquals(1f, reading(), 0f)
        }
    }

    @Test fun simpleToneRulersRespondToRealThumbTravelAndKeepSingleUnitPrecision() = toneDragJourney(true)
    @Test fun proToneRulersRespondToRealThumbTravelAndKeepSingleUnitPrecision() = toneDragJourney(false)

    @Test fun catalogueNotesCoverAllStockAndPaperIdsAndSeparateProcessingVariants() {
        val catalogue = SpCatalog.all(app)
        assertTrue(catalogue.size >= 138)
        val notes = catalogue.map { checkNotNull(StockFieldNotes.lookup(app, it.id)) { it.id } }
        assertEquals(catalogue.size, notes.map { it.en }.distinct().size)
        assertEquals(catalogue.size, notes.map { it.zh }.distinct().size)
        assertTrue(notes.all { it.url.startsWith("https://") && it.citation.isNotBlank() && it.en != it.zh })
        assertTrue(notes.map { it.url }.distinct().size > 75)
        assertEquals("process", StockFieldNotes.lookup(app, "kodak_portra_800_push2")?.basis)
        assertEquals("variant", StockFieldNotes.lookup(app, "kodak_ektachrome_e100_2")?.basis)
        assertEquals("lab", StockFieldNotes.lookup(app, "lab_blue_hour")?.basis)
        assertNull(StockFieldNotes.lookup(app, "not-a-stock"))
        assertNull(StockFieldNotes.lookup(app, LcPreset.CARD))
    }

    @Test
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    fun tappingUnselectedEditorNotesNeverAppliesFilmAndDoesNotOpenTheNetwork() {
        val opened = mutableListOf<String>()
        val c200 = checkNotNull(StockFieldNotes.lookup(app, "fujifilm_c200"))
        val original = host.state.snapshot()
        screen {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides object : androidx.compose.ui.platform.UriHandler {
                override fun openUri(uri: String) { opened.add(uri) }
            }) { SpMaterialList(host, false, memory, true) }
        }
        val grid = compose.onNode(hasTestTag("materials.vertical-list") or hasTestTag("materials.contact-sheet"))
        grid.performScrollToNode(hasTestTag("material.fujifilm_c200"))
        val info = compose.onNodeWithTag("stock.note.fujifilm_c200")
        info.performScrollTo().assertIsDisplayed()
        val r = info.fetchSemanticsNode().touchBoundsInRoot
        assertTrue(r.width >= 47.5f && r.height >= 47.5f)
        info.performTouchInput { click(center) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(c200.zh).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(c200.zh).assertIsDisplayed()
        compose.onNodeWithText(c200.citation).assertExists()
        compose.onNodeWithText(c200.en).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(opened.isEmpty())
            assertTrue(host.picks.isEmpty() && memory.recent.isEmpty() && memory.favorites.isEmpty())
            assertEquals(original, host.state.snapshot())
        }
        label(R.string.stock_note_open).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(c200.url), opened) }
        label(R.string.stock_note_close).performClick()
        compose.onNodeWithTag("stock.note.dialog").assertDoesNotExist()
        tile("fujifilm_c200").assertIsNotSelected()
    }

    @Test fun cameraAndEditorShareStarsWithoutLoadingRollsOrLosingTheFilter() {
        val id="cinestill_800t"
        val stocks=SpCatalog.films(app)
        val originalRecipe=host.state.snapshot()
        val cameraPicks=mutableListOf<String>()
        var camera by androidx.compose.runtime.mutableStateOf(true)
        // Keep the same editor memory across the first camera trip; reloading the
        // page must observe writes made while that chooser was unmounted.
        memory.toggleFavorite("kodak_2383") // paper must not appear as a selectable camera film
        screen {
            if(camera) com.argentroom.app.camera.FilmStrip(stocks,"fujifilm_velvia_100",
                onLook={cameraPicks.add(LcPreset.CARD)},onPick={cameraPicks.add(it.id)})
            else SpMaterialList(host,false,memory,true)
        }
        val only=compose.onNodeWithTag("camera.roll.filter.favorites")
        val positive=label(R.string.sp_filter_positive)
        positive.performScrollTo().performClick().assertIsSelected()
        only.assertIsDisplayed().performClick().assertIsOn()
        label(R.string.studio_no_favorites).assertIsDisplayed()
        only.performClick()
        positive.assertIsSelected() // Leaving Favorites returns to the user's category.
        compose.onNodeWithContentDescription(app.getString(R.string.camera_roll_search_title)).performClick()
        compose.onNodeWithTag("camera.roll.query").performTextInput("800t")
        val star=compose.onNodeWithTag("camera.roll.star.$id")
        compose.waitUntil(8000){compose.onAllNodesWithTag("camera.roll.star.$id").fetchSemanticsNodes().isNotEmpty()}
        star.assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("camera.roll.query").assertTextContains("800t")
        only.performClick().assertIsOn()
        compose.onNodeWithContentDescription(app.getString(R.string.editor_cancel)).performClick()
        only.assertIsOn()
        compose.onNodeWithTag("camera.roll.$id").assertIsDisplayed().assertIsNotSelected()
        compose.runOnIdle {
            assertEquals(listOf("kodak_2383",id),SpMaterialMemory.favoriteIds(app))
            assertTrue(cameraPicks.isEmpty());camera=false
        }
        compose.onNodeWithContentDescription(app.getString(R.string.studio_show_favorites)).performClick()
        compose.onNodeWithTag("favorite.$id").assertIsDisplayed().assertIsOn().performClick()
        compose.runOnIdle {
            assertEquals(listOf("kodak_2383"),SpMaterialMemory.favoriteIds(app))
            assertTrue(host.picks.isEmpty());assertEquals(originalRecipe,host.state.snapshot());camera=true
        }
        only.performClick().assertIsOn()
        label(R.string.studio_no_favorites).assertIsDisplayed()
        compose.runOnIdle { assertTrue(cameraPicks.isEmpty());assertTrue(memory.recent.isEmpty()) }
    }

    @Test fun cameraBiographyIsIndependentOfTheShutterRecipeAndDismisses() {
        val picked = mutableListOf<String>()
        val items = listOf("cinestill_800t","fujifilm_c200").map { checkNotNull(SpCatalog.stock(app, it)) }
        val note = checkNotNull(StockFieldNotes.lookup(app, items[1].id))
        screen {
            com.argentroom.app.camera.FilmStrip(items, items[0].id, onPick = { picked.add(it.id) })
        }
        val info = compose.onNodeWithTag("stock.note.fujifilm_c200")
        info.performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(note.en).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(note.en).assertIsDisplayed()
        compose.runOnIdle { assertTrue(picked.isEmpty()) }
        label(R.string.stock_note_close).performClick()
        compose.onNodeWithContentDescription(items[0].name).assertIsSelected()
        compose.onNodeWithContentDescription(items[1].name).performClick()
        compose.runOnIdle { assertEquals(listOf(items[1].id), picked) }
    }

    @Test fun paperInfoIsAvailableEvenWhenItCannotBeApplied() {
        host.state.filmProfile = "fujifilm_provia_100f"
        screen { SpMaterialList(host, true, memory, true) }
        val id = "kodak_2383"
        val grid = compose.onNode(hasTestTag("materials.vertical-list") or hasTestTag("materials.contact-sheet"))
        grid.performScrollToNode(hasTestTag("material.$id"))
        tile(id).assertIsNotEnabled()
        compose.onNodeWithTag("stock.note.$id").performScrollTo().performClick()
        val note = checkNotNull(StockFieldNotes.lookup(app, id))
        compose.waitUntil(5_000) { compose.onAllNodesWithText(note.en).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(note.en).assertIsDisplayed()
        compose.runOnIdle { assertTrue(host.picks.isEmpty()) }
    }

    private fun inspect(stage: SpStage) {
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { SpProcessControls(stage, host, ui) }
        }
    }

    private fun action(id: Int) = compose.onNodeWithContentDescription(app.getString(id))
    private fun label(id: Int) = compose.onNodeWithText(app.getString(id))
    private fun tile(key: String) = compose.onNodeWithTag("material.$key")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    fun paperProofSwitchesOnlyTheMediumAndReturnsToTheOriginalStock() {
        val s = host.state
        ColourIntent.BALANCED.applyTo(s)
        s.extendedDynamicRange = true
        s.exposureCompensationEv = -.65f
        s.halationHeadroomEv = 1.5f
        val original = s.snapshot()
        val book = checkNotNull(FoliageBook.lookup(app, s))
        assertEquals("kodak_2383", book.base.id)
        assertEquals("fujifilm_crystal_archive_typeii", book.alternative.id)
        inspect(SpStage.PRINT)
        fun paper(id: String) = compose.onNodeWithTag("paper.proof:" + id)
        paper(book.base.id).assertDoesNotExist()
        compose.onNodeWithTag("paper.proof").performScrollTo().performClick()
        paper(book.base.id).assertIsSelected()
        paper(book.alternative.id).performScrollTo().assertIsDisplayed()
        inspectDesk("phone", "paper")
        assertTrue(host.picks.isEmpty())
        paper(book.alternative.id).performClick()
        paper(book.alternative.id).assertIsSelected()
        assertEquals(book.alternative.id, s.printProfile)
        assertEquals(1.5f, s.halationHeadroomEv, 0f)
        paper(book.alternative.id).performClick()
        paper(book.base.id).performScrollTo().performClick()
        paper(book.base.id).assertIsSelected()
        assertEquals(listOf(book.alternative.id, book.base.id), host.picks)
        assertEquals(original, s.snapshot())
    }

    @Test
    fun simpleProofRespectsManualPapersAndDisappearsWhenThePrintIsBypassed() {
        val s = host.state
        ColourIntent.BALANCED.applyTo(s)
        s.extendedDynamicRange = false
        val before = s.snapshot()
        screen {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SpSimpleControls(SpStage.FILM, host)
            }
        }
        fun choice() = compose.onNodeWithTag("paper.proof")
        choice().performScrollTo().assertIsDisplayed()
        assertEquals(before, s.snapshot())
        compose.runOnIdle { s.printProfile = "kodak_2393" }
        choice().assertDoesNotExist()
        compose.runOnIdle { s.printProfile = "kodak_2383"; s.scanFilm = true }
        choice().assertDoesNotExist()
        compose.runOnIdle { s.scanFilm = false; s.digitalIntermediate = true }
        choice().assertDoesNotExist()
        compose.runOnIdle { s.digitalIntermediate = false; s.printMFilterShift = 6f }
        choice().assertDoesNotExist()
        compose.runOnIdle { s.printMFilterShift = 0f; s.balanceToFilmStock = true }
        choice().assertDoesNotExist()
        compose.runOnIdle { s.balanceToFilmStock = false }
        choice().performScrollTo().assertIsDisplayed()
        assertTrue(host.picks.isEmpty())
        assertEquals(before, s.snapshot())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun phoneWorkspacesKeepTheHiddenCursorAndOpenTheActualLabDrawer() {
        runPhoneDesk(font = 1f, name = "phone")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    fun chinesePhoneHasTheSameReachableDesksAndLabShelf() {
        runPhoneDesk(font = 1f, name = "phone-zh")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun compactChineseDeskRemainsNavigableAtLargeType() {
        runPhoneDesk(font = 1.65f, name = "compact")
    }

    @Test fun profileLinksFollowDevelopmentWithoutEditingOrOpeningABypassedPrint() {
        val state = host.state
        state.filmProfile = "lab_double_x"
        state.printProfile = "lab_print_2302"
        state.filmDevelopmentSeconds = 540
        state.printDevelopmentSeconds = 210
        val initial = state.snapshot()
        val profileIds = mutableListOf<String>()
        host.showProfile = { paper -> profileIds += state.profileInspection(app, paper).asset }
        val stage = mutableStateOf<SpStage?>(null)
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val mode = stage.value
                if (mode == null) SpSimpleColor(host)
                else SpProcessControls(mode, host, ui)
            }
        }
        fun inspectFilm() = label(R.string.editor_sim_view_film_curves).performScrollTo().performClick()
        fun inspectPaper() = label(R.string.editor_sim_view_print_curves).performScrollTo().performClick()
        inspectFilm()
        inspectPaper()
        compose.runOnIdle { stage.value = SpStage.FILM }
        inspectFilm()
        compose.runOnIdle { stage.value = SpStage.PRINT }
        inspectPaper()
        val pair = listOf("lab_double_x_540s", "lab_print_2302_210s")
        assertEquals(pair + pair, profileIds)
        assertEquals(initial, state.snapshot())
        compose.runOnIdle { state.scanFilm = true }
        label(R.string.editor_sim_view_print_curves).assertDoesNotExist()
        compose.runOnIdle { stage.value = null; state.scanFilm = false; state.digitalIntermediate = true }
        label(R.string.editor_sim_view_print_curves).assertDoesNotExist()
        compose.runOnIdle { state.filmProfile = "kodak_portra_400" }
        inspectFilm()
        assertEquals("kodak_portra_400", profileIds.last())
        // A legacy look may be layered on any film; curves always describe its base.
        compose.runOnIdle { state.filmicLc = true }
        label(R.string.editor_sim_view_film_curves).assertDoesNotExist()
        label(R.string.curve_source_lc).performScrollTo().performClick()
        assertEquals("kodak_portra_400", profileIds.last())
    }

    /** The real catalog, not tokens alone: changing daylight while typing must retain
     * the exact search/recipe and switch the surrounding desk's rendered pixels. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stockDeskThemeRedrawsChromeWithoutRestartingSearchOrApplyingARecipe() {
        val dark = mutableStateOf(true)
        val original = host.state.snapshot()
        compose.setContent {
            SpektraTheme(dark = dark.value, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    Box(Modifier.width(366.dp).height(440.dp)) { SpMaterialList(host, false, memory, true) }
                }
            }
        }
        action(R.string.sp_search_materials).performClick()
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("portra")
        fun deskRed() = compose.onNodeWithTag("materials.viewing-desk").captureToImage().asAndroidBitmap()
            .let { android.graphics.Color.red(it.getPixel(1, it.height / 2)) }
        val night = deskRed()
        inspectDesk("film-search", "dark")
        compose.runOnIdle { dark.value = false }
        input.assertTextContains("portra")
        val day = deskRed()
        inspectDesk("film-search", "light")
        assertTrue("night=$night day=$day", night < 64 && day > 210)
        compose.runOnIdle { assertTrue(host.picks.isEmpty()); assertEquals(original, host.state.snapshot()) }
    }

    // Optional local visual inspection. The regression itself needs no photo, files or network.
    private val proofs get() = File("build/reports/desk-proofs").takeIf { System.getenv("ARGENTROOM_DESK_PROOFS") == "1" }
    private fun proofPhoto() =
        (proofs?.resolve("source.png")?.takeIf(File::isFile)?.let { BitmapFactory.decodeFile(it.path) }
            ?: Bitmap.createBitmap(90, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.DKGRAY) }
            ).asImageBitmap()

    private fun inspectDesk(name: String, part: String) {
        val directory = proofs ?: return
        directory.mkdirs()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        directory.resolve("$name-$part.png").outputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w1000dp-h660dp-land-mdpi")
    fun wideRailSwitchKeepsPreviewAndRecipeOnTheSameDesk() {
        val simple = mutableStateOf(true)
        val cursor = mutableStateOf<Category?>(Category.EXPOSURE)
        val before = host.state.snapshot()
        val photo = proofPhoto()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                val desk = EditorWorkspace(simple.value, true) { simple.value = !simple.value }
                CompositionLocalProvider(
                    LocalEditorWorkspace provides desk,
                    LocalSpReduceMotion provides true,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        EditorBody(
                            foldingFeature = null, state = host.state, onParamsChanged = { fail("unexpected edit") },
                            activeCategory = cursor.value.onDesk(simple.value), onActiveCategoryChange = { cursor.value = it },
                            toolShown = { true }, wide = true, chromeHidden = false, panelBackEnabled = false,
                            sliderInteraction = remember { SliderInteraction() }, interacting = remember { mutableStateOf(false) },
                            sliderReadout = remember { mutableStateOf(null) }, panelBackProgress = 0f,
                            exportVisible = true, exportInFlight = false, onExport = {}, onShare = {}, onOpenCrop = {},
                            toolContent = { if (it == Category.EXPOSURE) SpSimpleLight(host) },
                            previewRegion = { _, _ ->
                                Image(photo, null, Modifier.fillMaxSize().testTag("test.canvas"), contentScale = ContentScale.Fit)
                            },
                            simpleHost = host.takeIf { simple.value },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("test.canvas").assertIsDisplayed()
        action(R.string.desk_use_pro).assertIsDisplayed()
        inspectDesk("wide", "simple")
        action(R.string.desk_use_pro).performClick()
        action(R.string.desk_use_simple).assertIsDisplayed().performClick()
        action(R.string.desk_use_pro).assertIsDisplayed()
        compose.onNodeWithTag("test.canvas").assertIsDisplayed()
        assertEquals(Category.EXPOSURE, cursor.value)
        assertEquals(before, host.state.snapshot())
    }

    /** The benchmark must not operate an unrelated ruler left open by an earlier visit. */
    private fun exerciseBenchmarkControls() {
        fun control() = compose.onNodeWithTag("ar_film_grain_strength")
        val before = host.state.snapshot()
        val prior = host.state.grainAmount
        val enabled = host.state.grainActive
        compose.onNodeWithTag("ar_editor_export").assertContentDescriptionEquals(app.getString(R.string.sp_export))
        action(R.string.sp_stage_camera).performClick().assertIsSelected()
        control().assertDoesNotExist()
        action(R.string.sp_stage_film).performClick().assertIsSelected()
        compose.onNodeWithTag("ar_film_panel").assertIsDisplayed()
        compose.onNode(hasText(app.getString(R.string.sp_grain)) and
            hasAnyAncestor(hasTestTag("ar_film_sections"))).performScrollTo().performClick()
        val flag = action(R.string.sp_grain)
        if (!enabled) flag.performScrollTo().performClick()
        flag.assertIsOn()
        val target = if (prior == .75f) 1f else .75f
        fun setStrength(value: Float) {
            control().performScrollTo().assertIsDisplayed().assertIsEnabled()
                .assertContentDescriptionEquals(app.getString(R.string.sp_grain_strength))
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(value) }
            compose.runOnIdle { assertEquals(value, host.state.grainAmount, .0001f) }
            compose.onNodeWithTag("ar_film_grain_strength_value")
                .assertTextEquals(String.format(java.util.Locale.US, "%.2f", value))
        }
        setStrength(target)
        setStrength(prior)
        if (!enabled) flag.performScrollTo().performClick()
        // Return via the real navigator as well: the hidden Pro stage is
        // separate from the edit snapshot checked below. The original desk
        // flow must still remember Development through the next Simple visit.
        action(R.string.sp_stage_film).assertIsSelected()
        action(R.string.sp_stage_development).performClick().assertIsSelected()
        control().assertDoesNotExist()
        compose.runOnIdle { assertEquals(before, host.state.snapshot()) }
    }

    private fun runPhoneDesk(font: Float, name: String) {
        val simple = mutableStateOf(true)
        val cursor = mutableStateOf<SpStage?>(SpStage.DEVELOPMENT)
        val materials = mutableStateOf<Boolean?>(null)
        host.opener = { materials.value = it }
        val contact = SampleSheet().contact("test://fixture", 1)
        val before = host.state.snapshot()

        val photo = proofPhoto()
        val progress = MutableStateFlow(0f)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                val ui = remember { SpUiKeys() }
                val desk = EditorWorkspace(simple.value, true) { simple.value = !simple.value }
                CompositionLocalProvider(
                    LocalEditorWorkspace provides desk,
                    LocalSpReduceMotion provides true,
                    LocalDensity provides Density(1f, font),
                ) {
                    SpPhoneEditorBody(
                        stage = cursor.value.onDesk(simple.value), onStage = { cursor.value = it },
                        onClosePanel = { cursor.value = null }, onResetStage = { fail("unexpected reset") },
                        tabsEnabled = true, chromeHidden = false, backEnabled = true,
                        reduceMotion = true, reduceTransparency = false,
                        materialsOpenForPaper = materials.value, materialOrigin = null, onMaterialsDone = { materials.value = null },
                        toolsOpen = false, toolsTitle = "", toolsBack = null, onToolsClose = {},
                        onBack = {}, exportVisible = true, exportEnabled = true, onExport = {},
                        menuItems = { emptyList() },
                        quickActions = SpQuickActions(true, false, true, false, {}, {}, {}, {}, {}),
                        slots = SpPhoneSlots(
                            empty = null, materialList = { SpMaterialList(host, it, memory, true, contact) },
                            status = { SpExportStatus("Oia", "5856 × 3909", null, false, progress) },
                            panelContent = { SpProcessControls(it, host, ui) }, toolsContent = {},
                            canvas = {
                                Image(photo, null, Modifier.fillMaxSize().testTag("test.canvas"), contentScale = ContentScale.Fit)
                            },
                        ),
                    )
                }
            }
        }
        action(R.string.sp_stage_film).assertIsSelected()
        compose.onNodeWithTag("test.canvas").assertIsDisplayed()
        inspectDesk(name, "simple")
        if (font == 1f) {
            // The 800T first-light choices must not open half outside the
            // scroll viewport. Do not call performScrollTo before measuring.
            listOf(R.string.sp_800t_ev_recorded, R.string.sp_800t_ev_soft, R.string.sp_800t_ev_default).forEach { id ->
                val station = label(id).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue("Truncated headroom target: $station", station.height >= 47f)
            }
            action(R.string.desk_use_pro).assertIsDisplayed().performClick()
            action(R.string.sp_stage_development).assertIsSelected()
            inspectDesk(name, "pro")
            if (name == "phone") exerciseBenchmarkControls()
            action(R.string.desk_use_simple).assertIsDisplayed().performClick()
        } else {
            // A 320dp screen at 165% font gets a dedicated status-row
            // target. It must be possible to switch back without opening
            // More, without sacrificing undo, compare or export.
            action(R.string.desk_use_pro).assertIsDisplayed().performClick()
            action(R.string.sp_stage_development).assertIsSelected()
            inspectDesk(name, "pro")
            action(R.string.desk_use_simple).assertIsDisplayed().performClick()
            label(R.string.desk_advanced).performScrollTo().assertIsDisplayed().performClick()
            action(R.string.sp_stage_development).assertIsSelected()
            action(R.string.desk_use_simple).assertIsDisplayed().performClick()
        }
        action(R.string.sp_stage_film).assertIsSelected()
        val film = app.getString(R.string.sp_film_desc, SpCatalog.stock(app, host.filmId)!!.name)
        compose.onNode(hasContentDescription(film, substring = true)).performScrollTo().performClick()
        compose.onNodeWithTag("materials.lab").assertIsDisplayed().performClick()
        compose.onNodeWithTag("materials.lab").assertIsOn()
        compose.onNodeWithTag("materials.photo-toggle").assertIsOff()
        inspectDesk(name, "lab")
        tile("lab_altitude_d").assertIsDisplayed()
            .assert(hasContentDescription(app.getString(R.string.lab_grade_c), substring = true))
            .assert(hasContentDescription(app.getString(R.string.sp_daylight), substring = true))
        // This assertion deliberately precedes a tap or any scroll: a partly
        // visible tile passes assertIsDisplayed() even with the grade cut off.
        val first = tile("lab_altitude_d").fetchSemanticsNode()
        assertTrue(
            "First LAB card clipped at $name: ${first.boundsInRoot} vs ${first.size}",
            first.boundsInRoot.height + 1f >= first.size.height,
        )
        compose.runOnIdle {
            assertEquals(SpStage.DEVELOPMENT, cursor.value)
            assertEquals(false, materials.value)
            assertEquals(before, host.state.snapshot())
        }
        tile("lab_altitude_d").performClick()
        compose.runOnIdle { assertEquals(listOf("lab_altitude_d"), host.picks) }
    }

    /** Real stock routing and grading snapshot; only the native engine is replaced here. */
    private inner class SampleSheet {
        val inputs = mutableListOf<LinearImage>()
        val renders = mutableListOf<SpektraParams>()
        val lane = Mutex()

        fun contact(
            uri: String, revision: Any?, paper: Boolean = false, intent: Boolean = false, light: Boolean = false,
            dir: Boolean = false,
        ) = LiveContact(
            uri, revision, lane, { host.enabled },
            session = {
                val source: suspend () -> LinearImage? = {
                    val pixels = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder())
                    LinearImage(pixels, 1, 1).also { inputs += it }
                }
                if (light) editorBracketSession(host.state, uri, checkNotNull(revision), source)
                else if (dir) editorDirSession(host.state, uri, checkNotNull(revision), source)
                else if (intent) editorIntentSession(host.state, uri, checkNotNull(revision), source)
                else editorStockSession(app, host.state, !paper, uri, checkNotNull(revision), source)
            },
            render = { session, _, id ->
                renders += session.paramsFor(id)
                val role = if (id == CURRENT_PLATE) "current" else "trial"
                val optional = when {
                    light -> proofs?.resolve("light-$role.png")
                    dir -> proofs?.resolve("dir-$role.png")
                    else -> null
                }
                (optional?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
                    ?: Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(when {
                        !intent -> 0xffffc7b2.toInt()
                        id == CURRENT_PLATE -> 0xff00ff00.toInt()
                        else -> 0xffffff00.toInt()
                    })
                }).asImageBitmap()
            },
        )

        fun closed() = inputs.all { runCatching { it.acquireDataLease().close() }.isFailure }
    }

    private fun settlePhotos() {
        compose.waitForIdle() // commit snapshot writes before advancing the proof debounce
        compose.mainClock.advanceTimeBy(450)
        compose.waitForIdle()
    }

    @Test
    fun channelHatchCountsEndpointsWithoutEquatingOneChannelWithWhiteOrBlack() {
        // Midtone, opaque channel-high, channel-low, both, transparent, translucent.
        val sample = intArrayOf(
            0xff7f8081.toInt(), 0xff03ff40.toInt(), 0xff880022.toInt(),
            0xffff0020.toInt(), 0, 0x7f00ffff,
        )
        val count = com.argentroom.app.silverphase.writeProofHatch(sample, 3)
        assertEquals(com.argentroom.app.silverphase.ProofCodes(4, 2, 2), count)
        assertTrue(listOf(0, 4, 5).all { sample[it] == 0 })
        assertTrue(listOf(1, 2, 3).all { sample[it] != 0 })
    }

    @Test
    fun twoPaperPreviewsUseOneSourceAndMovingTheSplitNeverChangesTheRecipe() {
        val revision = mutableStateOf<Any?>(null)
        val sheet = SampleSheet()
        ColourIntent.BALANCED.applyTo(host.state)
        val baseline = host.state.snapshot()
        val pair = checkNotNull(FoliageBook.lookup(app, host.state))
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SpProcessControls(SpStage.PRINT, host, ui) { kind ->
                    check(kind == SpPhotoProof.PAPER)
                    sheet.contact("proof", revision.value, paper = true)
                }
            }
        }
        val toggle = compose.onNodeWithTag("paper.photo.toggle")
        val slider = compose.onNodeWithTag("paper.photo.slider")
        toggle.assertDoesNotExist()
        compose.onNodeWithTag("paper.proof").performScrollTo().performClick()
        toggle.performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { revision.value = Any() }
        settlePhotos()
        assertTrue(sheet.inputs.isEmpty())
        toggle.assertIsEnabled().performClick()
        settlePhotos()
        assertEquals(listOf(pair.base.id, pair.alternative.id), sheet.renders.map { it.printProfile })
        assertEquals(1, sheet.inputs.size)
        assertTrue(sheet.closed())
        slider.performScrollTo().assertIsDisplayed()
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.8f) }
        compose.onNodeWithTag("paper.photo.image").performScrollTo().performTouchInput { swipeLeft() }
        settlePhotos()
        label(R.string.lab_limit_inspect).performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("proof.limits").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithTag("proof.limits").performScrollTo().assertIsDisplayed()
        label(R.string.lab_limit_inspect).performScrollTo().performClick()
        compose.onNodeWithTag("proof.limits").assertDoesNotExist()
        assertEquals(2, sheet.renders.size)
        assertTrue(host.picks.isEmpty())
        assertEquals(baseline, host.state.snapshot())
        // Reauthorising the same URI or reopening a panel never inherits old pixels.
        compose.runOnIdle { revision.value = Any() }
        settlePhotos()
        slider.assertDoesNotExist()
        toggle.assertIsEnabled()
        assertEquals(1, sheet.inputs.size)
    }

    @Test
    fun simple800TUsesDistinctPaperAndHeadroomSessionsAndForgetsAProofOnPause() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val sheet = SampleSheet()
        val revision = Any()
        ColourIntent.BALANCED.applyTo(host.state)
        val original = host.state.snapshot()
        screen {
            val ui = remember { SpUiKeys() }
            val desk = EditorWorkspace(true, true) {}
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalEditorWorkspace provides desk) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    SpProcessControls(SpStage.FILM, host, ui) { kind ->
                        sheet.contact("sample", revision, paper = kind == SpPhotoProof.PAPER)
                    }
                }
            }
        }
        label(R.string.sp_800t_proof).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("paper.proof").performScrollTo().performClick()
        compose.onNodeWithTag("paper.photo.toggle").performScrollTo().performClick()
        settlePhotos()
        val slider = compose.onNodeWithTag("paper.photo.slider")
        slider.performScrollTo().assertIsDisplayed()
        assertEquals(2, sheet.renders.size)
        assertTrue(sheet.closed())
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        settlePhotos()
        slider.assertDoesNotExist()
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        settlePhotos()
        slider.assertDoesNotExist()
        assertEquals(1, sheet.inputs.size)
        assertEquals(original, host.state.snapshot())
    }


    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun sameStockIntentLensMeasuresButDoesNotApplyUntilAsked() {
        val sheet = SampleSheet()
        // A custom pair must remain custom while trying a preset.
        host.state.setColourPair(ColourIntent.CLASSIC.input, ColourIntent.STUDIO.output)
        val baseline = host.state.snapshot()
        val rev = Any()
        screen {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SpSimpleColor(host) { kind ->
                    check(kind == SpPhotoProof.INTENT)
                    sheet.contact("proof", rev, intent = true)
                }
            }
        }
        val toggle = compose.onNodeWithTag("intent.photo.toggle")
        val slider = compose.onNodeWithTag("intent.photo.slider")
        toggle.performScrollTo().assertIsEnabled()
        settlePhotos()
        assertTrue(sheet.renders.isEmpty())
        toggle.performClick()
        settlePhotos()
        slider.performScrollTo().assertIsDisplayed()
        assertEquals(1, sheet.inputs.size)
        assertEquals(2, sheet.renders.size)
        val left = sheet.renders[0]
        val right = sheet.renders[1]
        assertEquals(ColourIntent.CLASSIC.input, left.io.inputGamutCompress)
        assertEquals(ColourIntent.STUDIO.output, left.io.outputGamutCompress)
        assertEquals(left.copy(io = left.io.copy(inputGamutCompress = ColourIntent.BALANCED.input,
            outputGamutCompress = ColourIntent.BALANCED.output)), right)
        assertFalse(left.filmRender.grain.active)
        label(R.string.patch_toggle).performScrollTo().performClick()
        settlePhotos()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("intent.photo.sample").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithTag("intent.photo.sample").assertTextContains("Δh -33", substring = true)
        val image = compose.onNodeWithTag("intent.photo.image")
        image.performScrollTo().performTouchInput { click(centerRight) }
        settlePhotos()
        image.performScrollTo().performTouchInput { swipeLeft() }
        settlePhotos()
        assertEquals(2, sheet.renders.size)
        assertEquals(baseline, host.state.snapshot())
        assertNull(ColourIntent.read(host.state))
        compose.onNodeWithText(app.getString(R.string.intent_apply, app.getString(ColourIntent.BALANCED.title)))
            .performScrollTo().performClick()
        settlePhotos()
        assertEquals(ColourIntent.BALANCED, ColourIntent.read(host.state))
        slider.assertDoesNotExist()
        assertTrue(sheet.closed())
    }

    @Test fun linkedPaperBrightnessAndFilmExposureAreIndependentAndSlidesHaveNoPaperDial() {
        val s = host.state
        s.printExposureCompensation = true
        s.printExposure = 1f
        s.exposureCompensationEv = 0f
        val before = s.snapshot()
        screen {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { SpSimpleLight(host) }
        }
        label(R.string.light_linked).assertExists()
        val paper = action(R.string.light_paper)
        fun set(dial: SemanticsNodeInteraction, x: Float) {
            dial.performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(x) }
        }
        set(paper, 1f)
        compose.runOnIdle {
            assertEquals(.5f, s.printExposure, 1e-6f)
            assertEquals(0f, s.exposureCompensationEv, 0f)
        }
        set(action(R.string.light_film), 1f)
        compose.runOnIdle {
            assertEquals(.5f, s.printExposure, 1e-6f)
            assertEquals(1f, s.exposureCompensationEv, 1e-6f)
        }
        set(paper, 0f)
        set(action(R.string.light_film), 0f)
        compose.runOnIdle { assertEquals(before, s.snapshot()); s.scanFilm = true }
        paper.assertDoesNotExist()
        label(R.string.light_linked).assertDoesNotExist()
        action(R.string.sp_exposure_compensation_ev).assertExists()
        compose.runOnIdle { s.scanFilm = false; s.digitalIntermediate = true }
        paper.assertDoesNotExist()
    }

    @Test fun labKeepsNativeStocksButNeverCreatesAnLcRecipe() {
        val s = host.state
        s.exposureCompensationEv = .45f
        screen { SpMaterialList(host, false, memory, true) }
        compose.onNodeWithTag("materials.lab").performClick()
        tile(LcPreset.CARD).assertDoesNotExist()
        tile("lab_altitude_d").performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(listOf("lab_altitude_d"), host.picks)
            assertFalse(s.filmicLc)
            assertEquals(.45f, s.exposureCompensationEv, 0f)
        }
    }

    @Test fun priorLcSearchAndFavoriteCannotCreateNewPresetInEitherCatalog() {
        val s = host.state
        s.outputColorSpace = ColorSpace.REC2020
        memory.toggleFavorite(LcPreset.CARD)
        val before = s.snapshot()
        val paper = mutableStateOf(false)
        screen { SpMaterialList(host, paper.value, memory, true) }
        action(R.string.sp_search_materials).performClick()
        val field = compose.onNode(hasSetTextAction())
        for (query in listOf("LC", "Leica", "徕卡仿色", "徕卡仿色预设", "实验室LC")) {
            field.performTextReplacement(query)
            tile(LcPreset.CARD).assertDoesNotExist()
        }
        compose.runOnIdle {
            assertEquals(before, s.snapshot())
            paper.value = true
        }
        tile(LcPreset.CARD).assertDoesNotExist()
    }

    @Test fun inheritedLookOnAnotherFilmCanBeRemovedWithoutReplacingItsRecipe() {
        val s = host.state
        s.filmicLc = true
        s.outputColorSpace = ColorSpace.REC2020
        val before = s.toParams()
        inspect(SpStage.OUTPUT)
        label(R.string.lab_filmic_inactive).performScrollTo().assertIsDisplayed()
        label(R.string.lab_remove_lc).performScrollTo().performClick()
        compose.runOnIdle {
            assertFalse(s.filmicLc)
            assertEquals(before, s.toParams())
        }
        label(R.string.lab_remove_lc).assertDoesNotExist()
        action(R.string.lab_filmic).assertDoesNotExist()
    }

    @Test fun plainStockUnderAPresetIsStillSelectableAndBuiltInResetsTheLook() {
        val s = host.state
        s.filmProfile = LcPreset.BASE
        s.scanFilm = true
        s.filmicLc = true
        screen { SpMaterialList(host, false, memory, true) }
        action(R.string.sp_search_materials).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("provia 100f")
        tile(LcPreset.BASE).assertIsNotSelected().performClick().assertIsSelected()
        compose.runOnIdle {
            assertFalse(s.filmicLc)
            assertEquals(LcPreset.BASE, s.filmProfile)
            s.filmicLc = true
            val patch = org.json.JSONObject().put("filmProfile", LcPreset.BASE)
            BuiltInPresets.apply(BuiltInPreset("standard", "Standard", "slide", "", patch), s)
            assertFalse(s.filmicLc)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun presetAndPlainProviaProofsShareAScanButNotTheirDisplayGrade() {
        val s = host.state
        s.filmicLc = true // an inherited combination, not a reason to tint every preview
        s.outputColorSpace = ColorSpace.SRGB
        s.savingCctfEncoding = true
        val before = s.snapshot()
        val session = editorStockSession(app, s, true, "proof", "proof") { null }
        val preset = session.paramsFor(LcPreset.CARD)
        assertEquals(LcPreset.BASE, preset.filmProfile)
        assertTrue(preset.io.scanFilm)
        assertFalse(preset.io.digitalIntermediate)
        assertEquals(preset, session.paramsFor(LcPreset.BASE))
        fun pixels(key: String): ByteArray {
            val data = ByteBuffer.allocateDirect(32 * 12).order(ByteOrder.nativeOrder())
            val floats = data.asFloatBuffer()
            for (i in 0 until 96) floats.put((i / 3 + .5f) / 32f)
            return SimResult.fromExternalBuffer(data, 32, 1, ColorSpace.SRGB) {}.use {
                val image = session.finishFor(key)(it)
                ByteBuffer.allocate(image.byteCount).also { out -> image.copyPixelsToBuffer(out) }.array()
            }
        }
        val plain = pixels(LcPreset.BASE)
        val look = pixels(LcPreset.CARD)
        assertFalse(plain.contentEquals(look))
        assertArrayEquals(plain, pixels("cinestill_800t"))
        assertEquals(before, s.snapshot())
        s.filmicLc = false
        assertArrayEquals(look, pixels(LcPreset.CARD))
    }

    @Test fun printLinkFlagPreservesExposureSettingsAndDisappearsOnBypass() {
        val s = host.state
        s.printExposureCompensation = true
        s.printExposure = 1.5f
        s.exposureCompensationEv = -.75f
        val before = s.snapshot()
        inspect(SpStage.PRINT)
        val link = action(R.string.editor_sim_print_auto_comp)
        link.performScrollTo().assertIsOn().performClick()
        compose.runOnIdle {
            assertFalse(s.printExposureCompensation)
            assertEquals(1.5f, s.printExposure, 0f)
            assertEquals(-.75f, s.exposureCompensationEv, 0f)
        }
        link.performScrollTo().assertIsOff().performClick()
        compose.runOnIdle { assertEquals(before, s.snapshot()); s.scanFilm = true }
        link.assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    @Test fun renderedPhotoOpensWithAnEditableExposureAndASourceNoteNotAWarningWall() {
        host.state.scanFilm = true
        host.state.exposureCompensationEv = .67f
        host.jpegHdrEvidence = com.argentroom.app.render.JpegHdrInputEvidence.NO_GAIN_MAP
        val original = host.state.snapshot()
        val photo = proofPhoto()
        val progress = MutableStateFlow(0f)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                val ui = remember { SpUiKeys() }
                CompositionLocalProvider(
                    LocalEditorWorkspace provides EditorWorkspace(true, true) {},
                    LocalSpReduceMotion provides true,
                ) {
                    SpPhoneEditorBody(
                        stage = SpStage.CAMERA, onStage = {}, onClosePanel = {}, onResetStage = {},
                        tabsEnabled = true, chromeHidden = false, backEnabled = true,
                        reduceMotion = true, reduceTransparency = false, materialsOpenForPaper = null,
                        materialOrigin = null, onMaterialsDone = {}, toolsOpen = false, toolsTitle = "",
                        toolsBack = null, onToolsClose = {}, onBack = {}, exportVisible = true,
                        exportEnabled = true, onExport = {}, menuItems = { emptyList() },
                        quickActions = SpQuickActions(true, false, true, false, {}, {}, {}, {}, {}),
                        slots = SpPhoneSlots(
                            empty = null, materialList = {}, toolsContent = {},
                            canvas = { Image(photo, null, Modifier.fillMaxSize().testTag("test.canvas"), contentScale = ContentScale.Fit) },
                            status = { SpExportStatus("Lake", "${photo.width} × ${photo.height}", null, false, progress) },
                            panelContent = { SpProcessControls(it, host, ui) },
                        ),
                    )
                }
            }
        }
        val ev = action(R.string.sp_exposure_compensation_ev)
        val meter = action(R.string.sp_metering_mode)
        val instrument = ev.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Exposure cannot be clipped: $instrument", instrument.height >= 47f)
        assertTrue(instrument.bottom <= meter.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top + 1f)
        compose.onNodeWithTag("test.canvas").assertIsDisplayed()
        label(R.string.photo_input_rendered_hint).assertDoesNotExist()
        assertEquals(original, host.state.snapshot())
        inspectDesk("phone", "light")
        // Exercise the accessibility action on the real non-continuous exposure ruler,
        // rather than inferring that a sighted double tap is available to a reader.
        val reset = ev.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
            .single { it.label == app.getString(R.string.widget_value_pill_reset_default, app.getString(R.string.sp_exposure_compensation_ev)) }
        compose.runOnIdle { assertTrue(reset.action()) }
        compose.runOnIdle { assertEquals(0f, host.state.exposureCompensationEv, 0f) }
        assertFalse(ev.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsActions.CustomActions))
        compose.runOnIdle { host.state.exposureCompensationEv = .67f; assertEquals(original, host.state.snapshot()) }
        // No hidden chooser on unsupported ordinary inputs, and no lost chooser on true Ultra HDR.
        compose.runOnIdle { host.jpegHdrEvidence = com.argentroom.app.render.JpegHdrInputEvidence.RECONSTRUCTED }
        label(R.string.photo_input_rendered_source).assertDoesNotExist()
        action(R.string.photo_input_intent).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { host.jpegHdrEvidence = com.argentroom.app.render.JpegHdrInputEvidence.UNKNOWN }
        action(R.string.photo_input_intent).assertDoesNotExist()
        label(R.string.photo_input_rendered_source).assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun jpegSimpleMeteringUsesRealModesAndAllowsScrollAtTwoTimesText() {
        val s = host.state
        host.jpegHdrEvidence = com.argentroom.app.render.JpegHdrInputEvidence.NO_GAIN_MAP
        s.exposureCompensationEv = .35f
        s.autoExposure = true
        s.autoExposureMethod = "matrix"
        var scroll: androidx.compose.foundation.ScrollState? = null
        screen {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                val position = rememberScrollState()
                scroll = position
                Column(Modifier.fillMaxSize().verticalScroll(position)) { SpSimpleLight(host) }
            }
        }
        val beforeHelp = s.snapshot()
        label(R.string.photo_input_rendered_hint).assertDoesNotExist()
        val source = label(R.string.photo_input_rendered_source)
        source.performScrollTo().assertIsDisplayed().performClick()
        label(R.string.photo_input_rendered_hint).performScrollTo().assertIsDisplayed()
        source.performScrollTo().performClick()
        label(R.string.photo_input_rendered_hint).assertDoesNotExist()
        compose.runOnIdle { assertEquals(beforeHelp, s.snapshot()) }
        val control = compose.onNodeWithContentDescription(app.getString(R.string.sp_metering_mode))
        control.performScrollTo().assertIsDisplayed()
        System.getenv("ARGENTROOM_METER_PROOFS")?.let { path ->
            val dir=java.io.File(path);dir.mkdirs()
            val bmp=compose.onRoot().captureToImage().asAndroidBitmap()
            try { dir.resolve("simple-jpeg-meter-2x.png").outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG,100,it)) } }
            finally { bmp.recycle() }
        }
        control.performClick()
        compose.onNode(hasText(app.getString(R.string.sp_auto_exposure_off_raw_baseline)) and
            hasAnyAncestor(isPopup())).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertFalse(s.autoExposure)
            assertEquals(.35f, s.exposureCompensationEv, 0f)
            assertEquals("cinestill_800t", s.filmProfile);assertEquals("kodak_2383", s.printProfile)
            assertEquals(listOf<String?>(null), host.requestedMeters)
        }
        control.performScrollTo().performClick()
        compose.onNode(hasText(app.getString(R.string.spcam_metering_matrix)) and
            hasAnyAncestor(isPopup())).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(s.autoExposure)
            assertEquals("matrix",s.toParams().camera.autoExposureMethod)
            assertTrue(s.toParams().camera.autoExposure)
        }
        val old=compose.runOnIdle{checkNotNull(scroll).value}
        control.performTouchInput {
            down(center)
            repeat(4){moveBy(androidx.compose.ui.geometry.Offset(0f,-26f))}
            up()
        }
        compose.runOnIdle{
            assertTrue(checkNotNull(scroll).value>old)
            assertEquals(listOf(null,"matrix"),host.requestedMeters)
        }
    }

    @Test fun selectedPointCanRequestANewActualOverlayWithoutMutatingLockedRecipe() {
        val s = host.state
        s.autoExposure = true; s.autoExposureMethod = "spot_point"
        val previous = com.argentroom.app.look.ExposureMeterAnchor("spot_point",1.35f,.24f,.81f,90)
        s.meteringAnchor = previous
        val before = s.snapshot()
        screen {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                SpProcessControls(SpStage.CAMERA,host,remember{SpUiKeys()})
            }
        }
        val control=compose.onNodeWithContentDescription(app.getString(R.string.sp_metering_mode))
        control.performScrollTo().assertIsDisplayed().performClick()
        val item=compose.onNode(hasText(app.getString(R.string.meter_point)) and hasAnyAncestor(isPopup()))
        item.performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals(listOf("spot_point"),host.requestedMeters)
            assertEquals(com.argentroom.app.editor.EditorOverlayTool.EXPOSURE_SAMPLE,host.meterTools.current.overlay)
            assertEquals(before,s.snapshot())
            host.meterTools.onAction(com.argentroom.app.editor.EditorToolAction.CloseSample)
            assertFalse(host.meterTools.current.sampleOpen)
        }
        control.performScrollTo().performClick()
        item.performScrollTo().performClick()
        compose.runOnIdle{
            assertEquals(listOf("spot_point","spot_point"),host.requestedMeters)
            assertTrue(host.meterTools.current.sampleExposure)
            assertEquals(previous,s.meteringAnchor)
            assertEquals(before,s.snapshot())
            assertTrue(s.toParams().camera.autoExposureLocked)
            assertEquals(1.35f,s.toParams().camera.autoExposureLockEv,0f)
        }
    }

    @Test fun jpegInputChoiceUsesActualEvidenceAndPreservesTheRestOfTheRecipe(){
        val s=host.state
        screen { SpJpegInputChoice(host) }
        label(R.string.photo_input_intent).assertDoesNotExist()
        compose.runOnIdle{host.jpegHdrEvidence=com.argentroom.app.render.JpegHdrInputEvidence.NO_GAIN_MAP}
        label(R.string.photo_input_intent).assertDoesNotExist()
        compose.runOnIdle{host.jpegHdrEvidence=com.argentroom.app.render.JpegHdrInputEvidence.RECONSTRUCTED}
        label(R.string.photo_input_hdr_reconstructed).assertIsDisplayed().performClick()
        label(R.string.photo_input_sdr_base).assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertTrue(s.cameraJpegBaseOnly)
            assertEquals("cinestill_800t",s.filmProfile)
            assertEquals("kodak_2383",s.printProfile)
            host.jpegHdrEvidence=com.argentroom.app.render.JpegHdrInputEvidence.VERIFIED_SDR_BASE
        }
        label(R.string.photo_input_sdr_base).assertIsDisplayed().performClick()
        label(R.string.photo_input_hdr_reconstructed).performClick()
        compose.runOnIdle{
            assertFalse(s.cameraJpegBaseOnly)
            host.jpegHdrEvidence=com.argentroom.app.render.JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP
        }
        label(R.string.photo_input_intent).assertDoesNotExist()
        label(R.string.photo_input_hdr_unavailable).assertIsDisplayed()
    }

    @Test fun everyMeterCanBeReachedOnAShortWideLayoutWithoutSilentSubstitution() {
        val s = host.state
        s.autoExposure = true
        s.autoExposureMethod = "matrix"
        screen {
            com.argentroom.app.look.AutoExposureControl(
                autoExposure = s.autoExposure, autoExposureMethod = s.autoExposureMethod,
                methods = com.argentroom.app.look.editorMeters,
                onAutoExposureChange = { s.autoExposure = it },
                onMethodChange = { s.autoExposureMethod = it },
            )
        }
        action(R.string.widget_ae_description).performClick()
        label(R.string.spcam_metering_average).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("average", s.autoExposureMethod) }
        label(R.string.sp_balanced).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("balanced", s.autoExposureMethod) }
        label(R.string.widget_ae_off_manual).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertFalse(s.autoExposure); assertEquals("balanced", s.autoExposureMethod) }
    }

    @Test fun matrixIsNotBalancedAndTheTwoDesksCoverAllEngineMeters() {
        val meters = com.argentroom.app.look.editorMeters
        assertEquals(com.argentroom.engine.AUTO_EXPOSURE_METHODS.sorted(), meters.sorted())
        host.state.autoExposure = true
        host.state.autoExposureMethod = "matrix"
        inspect(SpStage.CAMERA)
        label(R.string.spcam_metering_matrix).assertExists()
        label(R.string.sp_balanced).assertDoesNotExist()
        compose.runOnIdle { host.state.autoExposureMethod = "balanced" }
        label(R.string.sp_balanced).assertExists()
        label(R.string.spcam_metering_matrix).assertDoesNotExist()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun lumenUsesThePrintPreviewWithoutTouchingTheRecipeOrDirectScans() {
        val sheet = SampleSheet()
        val revision = Any()
        val state = host.state
        state.printProfile = "kodak_ultra_endura"
        state.exposureCompensationEv = .75f
        val before = state.snapshot()
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SpProcessControls(SpStage.PRINT, host, ui) { kind ->
                    check(kind == SpPhotoProof.LUMEN || kind == SpPhotoProof.PAPER)
                    sheet.contact("lumen", revision, paper = true)
                }
            }
        }
        val gate = compose.onNodeWithTag("lumen.photo.toggle")
        val slider = compose.onNodeWithTag("lumen.photo.slider")
        assertTrue(sheet.renders.isEmpty())
        gate.performScrollTo().performClick()
        settlePhotos()
        slider.performScrollTo().assertIsDisplayed()
        assertEquals(1, sheet.inputs.size)
        assertEquals(listOf("kodak_ultra_endura", "lab_lumen_40"), sheet.renders.map { it.printProfile })
        val (left, right) = sheet.renders
        assertEquals(left.copy(printProfile = "lab_lumen_40"), right)
        assertTrue(sheet.closed())
        assertEquals(before, state.snapshot())
        compose.onNodeWithText(app.getString(R.string.intent_apply, "Lumen 40")).performScrollTo().performClick()
        settlePhotos()
        slider.assertDoesNotExist()
        assertEquals(listOf("lab_lumen_40"), host.picks)
        assertEquals(.75f, state.exposureCompensationEv, 0f)
        gate.performScrollTo().performClick()
        settlePhotos()
        assertEquals(listOf("lab_lumen_40", "kodak_ultra_endura"), sheet.renders.takeLast(2).map { it.printProfile })
        compose.runOnIdle { state.scanFilm = true }
        settlePhotos()
        gate.assertDoesNotExist()
        slider.assertDoesNotExist()
        compose.runOnIdle { state.scanFilm = false; state.digitalIntermediate = true }
        gate.assertDoesNotExist()
        compose.runOnIdle { state.digitalIntermediate = false; state.filmProfile = "lab_quartz_25" }
        gate.assertDoesNotExist()
        compose.runOnIdle { state.filmProfile = "lab_double_x" }
        gate.assertDoesNotExist()
        assertEquals(listOf("lab_lumen_40"), host.picks)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun slideComparisonIsReversibleAndNeverRedirectsAnInvertedPrint() {
        val sheet = SampleSheet()
        val revision = Any()
        val simple = mutableStateOf(true)
        val state = host.state
        state.filmProfile = "kodak_kodachrome_25"
        state.scanFilm = true
        state.exposureCompensationEv = 2f
        val before = state.snapshot()
        screen {
            val ui = remember { SpUiKeys() }
            CompositionLocalProvider(LocalEditorWorkspace provides EditorWorkspace(simple.value, true) {}) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    SpProcessControls(SpStage.FILM, host, ui) { kind ->
                        check(kind == SpPhotoProof.SIBLING)
                        sheet.contact("slide", revision)
                    }
                }
            }
        }
        val gate = compose.onNodeWithTag("sibling.photo.toggle")
        val slider = compose.onNodeWithTag("sibling.photo.slider")
        assertTrue(sheet.renders.isEmpty())
        gate.performScrollTo().performClick()
        settlePhotos()
        slider.performScrollTo().assertIsDisplayed()
        assertEquals(1, sheet.inputs.size)
        assertEquals(2, sheet.renders.size)
        val (left, right) = sheet.renders
        assertEquals("kodak_kodachrome_25", left.filmProfile)
        assertTrue(left.io.scanFilm)
        assertEquals(left.copy(filmProfile = "lab_quartz_25"), right)
        assertTrue(sheet.closed())
        assertEquals(before, state.snapshot())
        compose.onNodeWithText(app.getString(R.string.intent_apply, "Quartz 25")).performScrollTo().performClick()
        settlePhotos()
        slider.assertDoesNotExist()
        assertEquals(listOf("lab_quartz_25"), host.picks)
        assertEquals(2f, state.exposureCompensationEv, 0f)
        compose.runOnIdle { simple.value = false }
        gate.performScrollTo().performClick()
        settlePhotos()
        slider.performScrollTo().assertIsDisplayed()
        assertEquals("lab_quartz_25", sheet.renders[2].filmProfile)
        assertEquals("kodak_kodachrome_25", sheet.renders[3].filmProfile)
        compose.runOnIdle { state.scanFilm = false }
        settlePhotos()
        gate.assertDoesNotExist()
        slider.assertDoesNotExist()
        assertEquals(listOf("lab_quartz_25"), host.picks)
        compose.runOnIdle { state.scanFilm = true; state.filmProfile = "kodak_kodachrome_64" }
        gate.performScrollTo().performClick()
        settlePhotos()
        assertEquals(listOf("kodak_kodachrome_64", "lab_prism_64"), sheet.renders.takeLast(2).map { it.filmProfile })
        assertTrue(sheet.closed())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lightBracketKeepsTheMeterAndHalationUntilTheAbsoluteValueIsAccepted() {
        val sheet = SampleSheet()
        val rev = Any()
        val state = host.state
        ColourIntent.BALANCED.applyTo(state)
        state.halationActive = true
        state.halationHeadroomEv = 4f
        state.exposureCompensationEv = 0f
        state.autoExposure = true
        state.autoExposureMethod = "center_weighted"
        val baseline = state.snapshot()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        SpSimpleLight(host) { kind ->
                            check(kind == SpPhotoProof.LIGHT)
                            sheet.contact("proof", rev, light = true)
                        }
                    }
                }
            }
        }
        assertTrue(sheet.renders.isEmpty())
        compose.onNodeWithTag("light.photo.toggle").performScrollTo().performClick()
        settlePhotos()
        val slider = compose.onNodeWithTag("light.photo.slider")
        slider.performScrollTo().assertIsDisplayed()
        assertEquals(1, sheet.inputs.size)
        assertEquals(2, sheet.renders.size)
        val (left, right) = sheet.renders
        assertEquals(4f, left.filmRender.halation.headroomEv, 0f)
        assertEquals(left.copy(camera = left.camera.copy(exposureCompensationEv = -2f / 3)), right)
        label(R.string.patch_toggle).performScrollTo().performClick()
        settlePhotos()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("light.photo.sample").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithTag("light.photo.sample").performScrollTo().assertIsDisplayed()
        assertEquals(baseline, state.snapshot())
        inspectDesk("phone", "bracket")
        compose.onNodeWithText(app.getString(R.string.intent_apply, "-0.67 EV"))
            .performScrollTo().performClick()
        settlePhotos()
        assertEquals(-2f / 3, state.exposureCompensationEv, 0f)
        assertEquals(4f, state.halationHeadroomEv, 0f)
        assertEquals("center_weighted", state.autoExposureMethod)
        assertTrue(state.autoExposure)
        slider.assertDoesNotExist()
        assertTrue(sheet.closed())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    fun compareDeveloperWithoutChangingPrintOrOtherLayerSettings() {
        val sheet = SampleSheet()
        val rev = Any()
        val s = host.state
        s.couplersActive = true
        s.couplersAmount = 1f
        s.couplersInhibitionSamelayer = 1f
        ColourIntent.BALANCED.applyTo(s)
        s.autoExposure = true
        s.autoExposureMethod = "center_weighted"
        s.glareActive = false
        s.extendedDynamicRange = true
        s.halationActive = true
        s.halationHeadroomEv = 4f
        val initial = s.snapshot()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    val ui = remember { SpUiKeys() }
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        SpProcessControls(SpStage.DEVELOPMENT, host, ui) { kind ->
                            check(kind == SpPhotoProof.DIR)
                            sheet.contact("proof", rev, dir = true)
                        }
                    }
                }
            }
        }
        val toggle = compose.onNodeWithTag("couplers.photo.toggle")
        assertTrue(sheet.inputs.isEmpty())
        toggle.performScrollTo().performClick()
        settlePhotos()
        val slider = compose.onNodeWithTag("couplers.photo.slider")
        slider.performScrollTo().assertIsDisplayed()
        assertEquals(1, sheet.inputs.size)
        assertEquals(2, sheet.renders.size)
        val (left, right) = sheet.renders
        val film = left.filmRender
        assertEquals(left.copy(filmRender = film.copy(dirCouplers = film.dirCouplers.copy(amount = .75f))), right)
        assertEquals(1f, right.filmRender.dirCouplers.inhibitionSamelayer, 0f)
        assertEquals(initial, s.snapshot())
        inspectDesk("phone-zh", "dir")
        val label = "DIR " + java.text.NumberFormat.getPercentInstance(app.resources.configuration.locales[0]).format(.75)
        compose.onNodeWithText(app.getString(R.string.intent_apply, label)).performScrollTo().performClick()
        settlePhotos()
        assertEquals(initial.copy(couplers = initial.couplers.copy(couplersAmount = .75f)), s.snapshot())
        slider.assertDoesNotExist()
        assertTrue(sheet.closed())
        compose.runOnIdle { s.scanFilm = true }
        toggle.assertDoesNotExist()
        compose.runOnIdle { s.scanFilm = false; s.digitalIntermediate = true }
        toggle.assertDoesNotExist()
        compose.runOnIdle { s.digitalIntermediate = false; s.filmProfile = "kodak_kodachrome_25" }
        toggle.assertDoesNotExist()
        compose.runOnIdle { s.filmProfile = "kodak_tri_x_400" }
        toggle.assertDoesNotExist()
    }

    @Test fun noIntentPhotoForDigitalIntermediateOrAHiddenColourStage() {
        host.state.digitalIntermediate = true
        val sheet = SampleSheet()
        val rev = Any()
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SpProcessControls(SpStage.OUTPUT, host, ui) { sheet.contact("proof", rev, intent = true) }
            }
        }
        compose.onNodeWithTag("intent.photo.toggle").assertDoesNotExist()
        assertTrue(sheet.inputs.isEmpty())
        compose.runOnIdle {
            host.state.digitalIntermediate = false
            host.state.filmProfile = "ilford_hp5_plus_400"
        }
        settlePhotos()
        compose.onNodeWithTag("intent.photo.toggle").assertDoesNotExist()
        compose.runOnIdle { host.state.filmProfile = "cinestill_800t" }
        settlePhotos()
        compose.onNodeWithTag("intent.photo.toggle").performScrollTo().assertIsEnabled()
        assertTrue(sheet.renders.isEmpty())
    }

    @Test fun contactProofsAreOptInAndOnlyOnePhotoIsEverShown() {
        val sheet = SampleSheet()
        val uri = mutableStateOf("content://source/One")
        val revision = mutableStateOf<Any?>(Any())
        val enabled = mutableStateOf(true)
        val proof = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, app.getString(R.string.studio_photo_proof),
        )
        screen {
            SpMaterialList(host, false, memory, enabled.value, sheet.contact(uri.value, revision.value))
        }
        settlePhotos()
        assertTrue(sheet.inputs.isEmpty())
        val button = compose.onNodeWithTag("materials.photo-toggle")
        button.assertIsOff().assertIsDisplayed().performClick()
        settlePhotos()
        tile("cinestill_800t").assert(proof).assertIsSelected()
        button.assertIsOn()
        assertEquals(1, sheet.inputs.size)
        assertTrue(sheet.renders.size in 1..CONTACT_FRAME_LIMIT)
        assertTrue(host.picks.isEmpty())
        assertTrue(memory.recent.isEmpty())
        compose.runOnIdle { enabled.value = false }
        settlePhotos()
        tile("cinestill_800t").assert(proof.not())
        label(R.string.studio_photo_paused).assertIsDisplayed()
        assertTrue(sheet.closed())
        compose.runOnIdle { enabled.value = true; revision.value = null }
        settlePhotos()
        assertEquals(1, sheet.inputs.size)
        compose.runOnIdle { revision.value = Any() }
        settlePhotos()
        assertEquals(2, sheet.inputs.size)
        tile("cinestill_800t").assert(proof)
        compose.runOnIdle { uri.value = "content://source/Two" }
        settlePhotos()
        button.assertIsOff()
        tile("cinestill_800t").assert(proof.not())
        assertTrue(sheet.closed())
        assertEquals(2, sheet.inputs.size)
    }

    @Test fun onlyCompatiblePaperTilesRequestProofs() {
        host.state.filmProfile = "kodak_tri_x_400"
        host.state.printProfile = "ilford_multigrade_iv_rc"
        val sheet = SampleSheet()
        val revision = Any()
        screen { SpMaterialList(host, true, memory, true, sheet.contact("photo", revision, paper = true)) }
        action(R.string.studio_show_photo).performClick()
        settlePhotos()
        assertTrue(sheet.renders.isNotEmpty())
        assertTrue(sheet.renders.all { SilverPrint.isSilverPaper(it.printProfile) })
        assertFalse(sheet.renders.any { it.io.scanFilm || it.io.digitalIntermediate })
        assertTrue(host.picks.isEmpty())
        action(R.string.studio_show_boxes).performClick()
        settlePhotos()
        assertTrue(sheet.closed())
    }

    @Test fun everyFilmEdgeNamesItsOwnStockAndKeepsTheCustomDate() {
        val names = SpCatalog.films(app).associate { it.id to ("Proof " + it.id) }
        val state = host.state
        state.filmEdge = state.filmEdge.copy(
            active = true, dateActive = true, dateText = "GUEST 42", dateWithData = true,
        )
        state.filmEdgeCapture = FilmEdgeCapture(year = 2023, month = 2, day = 7, data = "1/90 F2", stockNames = names)
        fun filmSheet() = editorStockSession(app, state, true, "photo", "edge") { null }
        val session = filmSheet()
        val before = state.toParams()
        for ((id, name) in names) {
            val edge = session.paramsFor(id).camera.filmEdge
            assertEquals(id, name, edge.edgeText)
            assertEquals(id, state.toParams(filmOverride = id).camera.filmEdge, edge)
            assertEquals("GUEST 42", edge.renderDateText)
            assertEquals("1/90 F2", edge.renderDataText)
        }
        val paper = editorStockSession(app, state, false, "photo", "edge") { null }
        for (stock in SpCatalog.papers(app)) {
            assertEquals(before.camera.filmEdge, paper.paramsFor(stock.id).camera.filmEdge)
        }
        assertEquals(before, state.toParams())
        // A later metadata bind cannot alter an in-flight proof. An unknown name
        // must defer to the native film, never inherit the first silver stock's name.
        state.filmEdgeCapture = state.filmEdgeCapture.copy(stockNames = mapOf(host.filmId to "Revised"))
        val next = filmSheet()
        assertNotEquals(session.key, next.key)
        assertEquals(names[host.filmId], session.paramsFor(host.filmId).camera.filmEdge.edgeText)
        assertEquals("Revised", next.paramsFor(host.filmId).camera.filmEdge.edgeText)
        assertEquals("", next.paramsFor("kodak_tri_x_400").camera.filmEdge.edgeText)
    }

    @Test fun filmNameMetadataDoesNotInvalidateProofsWithoutFilmEdges() {
        val state = host.state
        for (date in listOf(false, true)) {
            state.filmEdge = state.filmEdge.copy(active = false, dateActive = date, dateText = "CUSTOM")
            fun sheet(names: Map<String, String>): Any {
                state.filmEdgeCapture = FilmEdgeCapture(stockNames = names)
                val result = editorStockSession(app, state, true, "photo", "edge") { null }
                val edge = result.paramsFor("kodak_tri_x_400").camera.filmEdge
                if (date) assertEquals("CUSTOM", edge.renderDateText)
                return result.key
            }
            val names = SpCatalog.films(app).associate { it.id to it.id }
            assertEquals(sheet(emptyMap()), sheet(names))
        }
    }

    @Test fun warmSilverProofHasTheSelectedNegativeTimingAndFreezesEveryGrade() {
        host.state.apply {
            filmProfile = "fujifilm_neopan_1600"
            printProfile = SilverPrint.UMBER
            paperGrade = "5"
            printExposure = 1.18f
        }
        val before = host.state.toParams()
        val ref = before.enlarger
        val multigrade = host.state.toParams(printOverride = SilverPrint.MULTIGRADE).enlarger
        val films = editorStockSession(app, host.state, true, "photo", "test") { null }
        val papers = editorStockSession(app, host.state, false, "photo", "test") { null }
        host.state.paperGrade = "00"
        assertNotEquals(ref.printExposure, multigrade.printExposure)
        assertEquals(ref.printExposure, films.paramsFor(host.filmId).enlarger.printExposure)
        assertEquals(ref.printExposure, papers.paramsFor(SilverPrint.UMBER).enlarger.printExposure)
        assertEquals(multigrade.printExposure, papers.paramsFor(SilverPrint.MULTIGRADE).enlarger.printExposure)
        assertNotEquals(papers.key, editorStockSession(app, host.state, false, "photo", "test") { null }.key)
    }

    @Test fun labIsADistinctShelfAndNeverReinterpretsSilverSlidesAsNegatives() {
        val lab = SpCatalog.all(app).filter { it.isExperimental }
        assertEquals(12, lab.size)
        assertEquals(8, lab.count { it.isFilm })
        assertEquals(4, lab.count { it.isPaper })
        val lumen = lab.single { it.id == "lab_lumen_40" }
        assertTrue(lumen.isPaper && !lumen.isMonochrome)
        assertEquals("D", lumen.labGrade)
        for (s in lab) {
            assertTrue(s.coverAsset.startsWith(LAB_ART))
            assertNotNull(s.evidence())
            assertFalse(s.modelNote().isNullOrBlank())
        }
        assertTrue(StockCatalog.isReversalFilm(app, "lab_silver_r"))
        assertTrue(StockCatalog.isReversalFilm(app, "lab_tri_x_r"))
        assertTrue(StockCatalog.isReversalFilm(app, "lab_prism_64"))
        assertTrue(StockCatalog.isReversalFilm(app, "lab_quartz_25"))
        assertFalse(lab.single { it.id == "lab_quartz_25" }.isMonochrome)
        assertFalse(lab.single { it.id == "lab_prism_64" }.isMonochrome)
        assertFalse(StockCatalog.isReversalFilm(app, "lab_double_x"))
        assertEquals(3, lab.count { it.labGrade == "B" })
        val wide = listOf(true, false).flatMap { StockCatalog.optionsFor(app, lab.map { it.id }, it) }
        assertEquals(lab.map { it.id }.toSet(), wide.map { it.id }.toSet())
        assertTrue(wide.all { it.groupTitle == app.getString(R.string.lab_group) })
        screen { SpMaterialList(host, false, memory, true) }
        val before = host.state.snapshot()
        val toggle = compose.onNodeWithTag("materials.lab")
        toggle.assertIsDisplayed().performClick()
        tile("lab_altitude_d").assertIsDisplayed()
        tile("cinestill_800t").assertDoesNotExist()
        assertEquals(before, host.state.snapshot())
        tile("lab_altitude_d").performClick()
        compose.runOnIdle { assertEquals(listOf("lab_altitude_d"), host.picks) }
    }

    @Test fun paperLabRespectsSilverCompatibility() {
        host.state.filmProfile = "lab_blue_hour"
        host.state.printProfile = SilverPrint.MULTIGRADE
        screen { SpMaterialList(host, true, memory, true) }
        compose.onNodeWithTag("materials.lab").assertIsDisplayed().performClick()
        tile("lab_carbon_print").assertIsNotEnabled()
        tile(SilverPrint.PRINT_2302).assertIsEnabled()
        tile("lab_umber_fibre").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(SilverPrint.UMBER, host.printId) }
    }

    @Test fun developmentFollowsItsMaterialNotTheLastProofOrThePaperGrade() {
        val s = host.state
        s.filmProfile = "lab_double_x"
        s.printProfile = SilverPrint.PRINT_2302
        s.filmDevelopmentSeconds = 540
        s.printDevelopmentSeconds = 120
        s.paperGrade = "5"
        val frozen = editorStockSession(app, s, false, "photo", "test") { null }
        val warm = s.toParams(printOverride = SilverPrint.UMBER)
        val before = frozen.paramsFor(SilverPrint.PRINT_2302)
        assertEquals(0f, before.enlarger.yFilterNeutral, 0f)
        assertEquals(0f, before.enlarger.mFilterNeutral, 0f)
        assertEquals(540, before.filmDevelopmentSeconds)
        assertEquals(120, before.printDevelopmentSeconds)
        assertEquals(warm.enlarger.printExposure, frozen.paramsFor(SilverPrint.UMBER).enlarger.printExposure)
        s.printDevelopmentSeconds = 420
        assertNotEquals(frozen.key, editorStockSession(app, s, false, "photo", "test") { null }.key)
        assertEquals(120, frozen.paramsFor(SilverPrint.PRINT_2302).printDevelopmentSeconds)
        val filmProof = editorStockSession(app, s, true, "photo", "test") { null }
        assertEquals(540, filmProof.paramsFor("lab_double_x").filmDevelopmentSeconds)
        assertEquals(420, filmProof.paramsFor("lab_double_x").printDevelopmentSeconds)
    }

    @Test fun selectingTheDefaultDevelopmentIsLosslessAndHiddenOffThePrintRoute() {
        host.state.filmProfile = "lab_double_x"
        host.state.printProfile = SilverPrint.PRINT_2302
        host.state.scanFilm = false
        host.state.digitalIntermediate = false
        val before = host.state.snapshot()
        screen {
            Column {
                for (clock in com.argentroom.engine.CinemaDevelopment.entries) {
                    com.argentroom.app.editor.DevelopmentClock(host.state, clock)
                }
            }
        }
        val long = compose.onNodeWithTag("development:lab_double_x:720")
        val standard = compose.onNodeWithTag("development:lab_double_x:390")
        val short = compose.onNodeWithTag("development:lab_print_2302:120")
        val print = compose.onNodeWithTag("development:lab_print_2302:300")
        standard.assertIsSelected()
        long.assertIsDisplayed().performClick().assertIsSelected()
        short.assertIsDisplayed().performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(720, host.state.toParams().filmDevelopmentSeconds)
            assertEquals(120, host.state.toParams().printDevelopmentSeconds)
            host.state.scanFilm = true
        }
        print.assertDoesNotExist()
        long.assertIsSelected()
        compose.runOnIdle { host.state.scanFilm = false }
        short.assertIsSelected()
        print.performClick()
        standard.performClick()
        compose.runOnIdle {
            assertEquals(before, host.state.snapshot())
            host.state.filmProfile = "kodak_double_x_5222"
        }
        standard.assertDoesNotExist()
    }

    @Test fun everyFilmUsesTheTapRouteWithoutOverwritingTheEditor() {
        host.state.halationActive = true
        val films = SpCatalog.films(app)
        val papers = SpCatalog.papers(app)
        assertEquals(117, films.count { !it.isExperimental })
        assertEquals(9, papers.count { !it.isExperimental })
        assertEquals(125, films.size)
        assertEquals(13, papers.size)
        val before = host.state.toParams()
        val session = editorStockSession(app, host.state, true, "photo", "test") { null }
        for (film in films) {
            val p = session.paramsFor(film.id)
            assertEquals(film.id, p.filmProfile)
            assertEquals(film.id, film.isPositive, p.io.scanFilm)
            assertFalse(p.io.digitalIntermediate)
            assertFalse(p.filmRender.grain.active)
            assertEquals(film.id, film.id == "cinestill_800t", p.filmRender.halation.active)
            val expectedPaper = film.targetPrint ?: if (film.isMonochrome) {
                SilverPrint.MULTIGRADE
            } else {
                host.printId
            }
            assertEquals(film.id, expectedPaper, p.printProfile)
            assertTrue(SilverPrint.canPair(film.id, p.printProfile))
            assertEquals(STOCK_PREVIEW_EDGE, p.settings.previewMaxSize)
        }
        val print = editorStockSession(app, host.state, false, "photo", "test") { null }
        for (paper in papers) {
            val p = print.paramsFor(paper.id)
            assertEquals(paper.id, p.printProfile)
            assertEquals(host.filmId, p.filmProfile)
            assertFalse(p.io.scanFilm || p.io.digitalIntermediate)
        }
        assertEquals(before, host.state.toParams())
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h720dp-port-mdpi")
    fun narrowChinesePhoneKeepsThePhotoControlAndStarIndependent() {
        val sheet = SampleSheet()
        val revision = Any()
        screen {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                Box(Modifier.width(300.dp).fillMaxHeight()) {
                    SpMaterialList(host, false, memory, true, sheet.contact("photo", revision))
                }
            }
        }
        val toggle = compose.onNodeWithTag("materials.photo-toggle")
        toggle.assertIsDisplayed().assertHasClickAction().performClick()
        settlePhotos()
        label(R.string.studio_photo_caption).assertIsDisplayed()
        val star = compose.onNodeWithTag("favorite.cinestill_800t")
        star.assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf("cinestill_800t"), memory.favorites.toList())
            assertTrue(host.picks.isEmpty())
        }
        toggle.assertIsOn().performClick()
        settlePhotos()
        assertTrue(sheet.closed())
    }


    @Test fun pauseStopsTheProofJobEvenBeforeTheNextFrameAndResumeRebinds() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val sheet = SampleSheet()
        val revision = Any()
        screen {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                SpMaterialList(host, false, memory, true, sheet.contact("photo", revision))
            }
        }
        val toggle = compose.onNodeWithTag("materials.photo-toggle")
        toggle.performClick()
        settlePhotos()
        assertEquals(1, sheet.inputs.size)
        assertFalse(sheet.closed())
        val seen = sheet.renders.size
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
            // Run dispatches due now, but do not advance to the next 16 ms frame.
            compose.mainClock.advanceTimeBy(1, ignoreFrameDuration = true)
            compose.runOnUiThread { assertTrue(sheet.closed()) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        settlePhotos()
        label(R.string.studio_photo_paused).assertIsDisplayed()
        assertEquals(seen, sheet.renders.size)
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        settlePhotos()
        assertEquals(2, sheet.inputs.size)
        assertTrue(sheet.renders.size > seen)
        toggle.assertIsOn()
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
        settlePhotos()
        assertTrue(sheet.closed())
    }

    @Test fun paperProofsCannotBypassTheSlideOnlyRoute() {
        host.state.apply { filmProfile = "fujifilm_provia_100f"; scanFilm = true }
        val sheet = SampleSheet()
        val revision = Any()
        screen { SpMaterialList(host, true, memory, true, sheet.contact("photo", revision, paper = true)) }
        settlePhotos()
        compose.onNodeWithTag("materials.photo-toggle").assertDoesNotExist()
        assertTrue(sheet.renders.isEmpty())
        assertTrue(sheet.inputs.isEmpty())
        assertTrue(host.picks.isEmpty())
    }

    @Test fun filmProofsPreserveExplicitScanAndCustomHaloValues() {
        val films = SpCatalog.films(app)
        for (choice in listOf("direct", "di", "disabled")) {
            host.state.apply {
                scanFilm = choice == "direct"
                digitalIntermediate = choice == "di"
                halationActive = choice != "disabled"
                antihalationMode = "weak"
                halationHeadroomEv = 1.75f
                halHalationAmount = 0.25f
                halScatterAmount = 0.6f
            }
            val original = host.state.toParams()
            val session = editorStockSession(app, host.state, true, "photo", choice) { null }
            for (film in films) {
                val p = session.paramsFor(film.id)
                assertEquals(film.id, film.isPositive || choice == "direct", p.io.scanFilm)
                assertEquals(film.id, !film.isPositive && choice == "di", p.io.digitalIntermediate)
                val halo = original.filmRender.halation
                assertEquals(film.id, halo.copy(active = halo.active && film.id == "cinestill_800t"), p.filmRender.halation)
            }
            assertEquals(original, host.state.toParams())
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    fun adjacentCartonsInThePickerKeepTheirOwnRecipeAndTheirRealName() {
        host.state.filmProfile = "fujifilm_200"
        screen { SpMaterialList(host, false, memory, true) }
        tile("fujifilm_200").assertIsDisplayed().assertIsSelected()
        tile("fujifilm_400").assertIsDisplayed().assertIsNotSelected()
        tile("fujifilm_64t_type_ii").assertIsDisplayed()
        inspectDesk("carton", "picker")
        tile("fujifilm_400").performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(listOf("fujifilm_400"), host.picks)
            assertEquals("fujifilm_400", host.state.filmProfile)
        }
        action(R.string.studio_list_view).performClick()
        tile("fujifilm_400").assertIsDisplayed().assertIsSelected()
        inspectDesk("carton", "list")
    }

    @Test fun joinedWordsCanDistinguishPrintFilmFromPaperInTheActualTray() {
        val original = host.state.snapshot()
        screen { SpMaterialList(host, true, memory, true) }
        action(R.string.sp_search_materials).performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("柯达电影正片")
        tile("kodak_2383").assertIsDisplayed()
        tile("kodak_ultra_endura").assertDoesNotExist()
        field.performTextReplacement("柯达相纸")
        tile("kodak_2383").assertDoesNotExist()
        tile("kodak_portra_endura").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(original, host.state.snapshot())
            assertTrue(host.picks.isEmpty())
        }
    }

    @Test fun favoritesSearchAndViewStyleAreNotEdits() {
        screen { SpMaterialList(host, false, memory, true) }
        val sheet = compose.onNodeWithTag("materials.contact-sheet")
        sheet.assertIsDisplayed()
        tile("cinestill_800t").assertIsSelected().performClick()
        val star = compose.onNodeWithTag("favorite.fujifilm_c200")
        val bounds = star.assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
        assertTrue(bounds.width >= 47.5f && bounds.height >= 47.5f)
        star.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf("fujifilm_c200"), memory.favorites.toList())
            assertTrue(host.picks.isEmpty())
        }
        action(R.string.studio_show_favorites).performClick()
        tile("fujifilm_c200").assertIsDisplayed()
        tile("cinestill_800t").assertDoesNotExist()
        compose.onNodeWithTag("favorite.fujifilm_c200").performClick()
        label(R.string.studio_no_favorites).assertIsDisplayed()
        label(R.string.studio_filter_clear).performClick()
        action(R.string.studio_list_view).performClick()
        compose.onNodeWithTag("materials.vertical-list").assertIsDisplayed()
        assertFalse(SpMaterialMemory(app).contactSheet)
        action(R.string.studio_sheet_view).performClick()
        action(R.string.sp_search_materials).performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("钨光 500")
        tile("kodak_vision3_500t").assertIsDisplayed()
        field.performTextReplacement("实验室石英25")
        tile("lab_quartz_25").assertIsDisplayed()
        tile(LcPreset.CARD).assertDoesNotExist()
        field.performTextReplacement("灯光800T")
        tile("cinestill_800t").assertIsSelected()
        field.performTextReplacement("柯达电影负片５００Ｔ")
        tile("kodak_vision3_500t").assertIsDisplayed()
        tile("cinestill_800t").assertDoesNotExist()
        assertTrue(host.picks.isEmpty())
        tile("kodak_vision3_500t").performClick()
        tile("kodak_vision3_500t").assertIsSelected().performClick()
        compose.runOnIdle {
            assertEquals(listOf("kodak_vision3_500t"), host.picks)
            assertEquals(host.picks, memory.recent.toList())
        }
        field.performTextReplacement("daylight 800T")
        label(R.string.sp_no_materials_match).assertIsDisplayed()
        label(R.string.studio_filter_clear).performClick()
        tile("kodak_vision3_500t").assertIsDisplayed()
        assertEquals(1, host.picks.size)
    }

    @Test fun directAndDIRevealActualSelectionAndSilverBlocksColorPaper() {
        host.state.apply {
            filmProfile = "kodak_tri_x_400"
            printProfile = "kodak_ultra_endura"
            scanFilm = true
        }
        screen { SpMaterialList(host, true, memory, true) }
        tile("special.scan").assertIsDisplayed().assertIsSelected()
        tile("special.di").performClick()
        tile("special.di").assertIsSelected()
        tile("fujifilm_crystal_archive_typeii").assertIsNotEnabled()
        tile("ilford_multigrade_iv_rc").assertIsEnabled().performClick()
        tile("ilford_multigrade_iv_rc").assertIsSelected()
        tile("special.scan").performClick()
        compose.runOnIdle {
            assertTrue(host.scanFilm)
            assertFalse(host.digitalIntermediate)
            assertEquals(listOf("di", "ilford_multigrade_iv_rc", "direct"), host.picks)
        }
    }

    @Test fun restoredSlidePrintIsNotSilentlyRewrittenAndCanReturnToPositive() {
        host.state.filmProfile = "kodak_ektachrome_100"
        inspect(SpStage.PRINT)
        label(R.string.studio_inverted_slide).assertIsDisplayed()
        assertFalse(host.scanFilm)
        assertTrue(host.picks.isEmpty())
        label(R.string.studio_restore_slide).performClick()
        label(R.string.studio_inverted_slide).assertDoesNotExist()
        assertTrue(host.scanFilm)
        assertEquals(listOf("direct"), host.picks)
    }

    @Test fun onlyASettled800TProfileOffersThePhotoComparisonAndItNeverStartsByItself() {
        val sheet = SampleSheet()
        val revision = mutableStateOf<Any?>(null)
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SpProcessControls(SpStage.FILM, host, ui) { sheet.contact("sample", revision.value) }
            }
        }
        label(R.string.sp_800t_proof).assertIsNotEnabled()
        compose.runOnIdle { revision.value = Any() }
        label(R.string.sp_800t_proof).performScrollTo().assertIsEnabled()
        settlePhotos()
        assertTrue(sheet.inputs.isEmpty())
        compose.runOnIdle { host.state.halHalationAmount = 0f }
        label(R.string.sp_800t_proof).assertDoesNotExist()
        label(R.string.sp_800t_restore).assertExists()
        compose.runOnIdle { host.state.halHalationAmount = 1f; host.state.antihalationMode = "weak" }
        label(R.string.sp_800t_proof).assertDoesNotExist()
        compose.runOnIdle { host.state.filmProfile = "kodak_portra_400"; host.state.antihalationMode = "profile" }
        label(R.string.sp_800t_proof).assertDoesNotExist()
        assertTrue(sheet.inputs.isEmpty())
    }

    @Test fun aHeadroomShortcutEditsOnlyOneValueAndCustomDoesNotSelectTheFirstChip() {
        host.state.apply {
            halationActive = true
            antihalationMode = "profile"
            halHalationAmount = .05f
            halScatterAmount = .7f
            halationHeadroomEv = 2.375f
            fastRender = false
        }
        val before = host.state.snapshot()
        inspect(SpStage.FILM)
        val choices = listOf(
            R.string.sp_800t_ev_recorded to 0f, R.string.sp_800t_ev_soft to 1f, R.string.sp_800t_ev_default to 4f,
        )
        for ((id, _) in choices) label(id).assertIsNotSelected()
        for ((id, value) in choices) {
            label(id).performScrollTo().performClick().assertIsSelected()
            compose.runOnIdle {
                assertEquals(before.copy(halation = before.halation.copy(halationHeadroomEv = value)), host.state.snapshot())
                assertTrue(host.picks.isEmpty())
            }
            label(if (value == 0f) R.string.sp_800t_recorded else R.string.sp_800t_daylight).assertExists()
            label(R.string.sp_800t_restore).assertDoesNotExist()
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun zeroStrengthNeedsAnExplicitRestoreAndPreservesSoftHeadroom() {
        host.state.apply { halHalationAmount = 0f; halationHeadroomEv = 1f; halScatterAmount = .55f }
        inspect(SpStage.FILM)
        label(R.string.sp_800t_ev_soft).assertIsSelected().assertIsNotEnabled()
        label(R.string.sp_800t_amount_zero).assertExists()
        label(R.string.sp_800t_restore).performScrollTo().performClick()
        val selected = label(R.string.sp_800t_ev_soft).performScrollTo().assertIsDisplayed().assertIsSelected()
        val bounds = selected.fetchSemanticsNode().touchBoundsInRoot
        val minimum = with(compose.density) { 48.dp.toPx() } - .5f
        assertTrue(bounds.width >= minimum && bounds.height >= minimum)
        assertEquals(1f, host.state.halHalationAmount)
        assertEquals(1f, host.state.halationHeadroomEv)
        assertEquals(.55f, host.state.halScatterAmount)
    }

    @Test fun crossingZeroDoesNotMoveTheStrengthControlUnderADrag() {
        inspect(SpStage.FILM)
        val rail = label(R.string.sp_800t_ev_default).performScrollTo().assertIsSelected()
        val top = rail.fetchSemanticsNode().positionInRoot.y
        compose.runOnIdle { host.state.halHalationAmount = 0f }
        rail.assertIsNotEnabled()
        assertEquals(top, rail.fetchSemanticsNode().positionInRoot.y, .5f)
        compose.runOnIdle { host.state.halHalationAmount = .1f }
        rail.assertIsEnabled().assertIsSelected()
        assertEquals(top, rail.fetchSemanticsNode().positionInRoot.y, .5f)
        assertEquals(4f, host.state.halationHeadroomEv)
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
    fun largeTypeCanReachEveryShortcutInTheExtendedPanel() {
        screen {
            val density = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.8f),
            ) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { HalationSection(host.state) }
            }
        }
        for (id in listOf(R.string.sp_800t_ev_recorded, R.string.sp_800t_ev_soft, R.string.sp_800t_ev_default)) {
            label(id).performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        }
        assertEquals(4f, host.state.halationHeadroomEv)
    }

    @Test fun headroomHintsDoNotLeakOntoOtherStocks() {
        host.state.filmProfile = "kodak_vision3_500t"
        inspect(SpStage.FILM)
        label(R.string.studio_halation).performClick()
        label(R.string.sp_800t_quick_hint).assertDoesNotExist()
        label(R.string.sp_800t_restore).assertDoesNotExist()
        label(R.string.sp_800t_ev_soft).assertDoesNotExist()
    }

    @Test fun busyEditorCannotChangeHeadroom() {
        host.enabled = false
        inspect(SpStage.FILM)
        label(R.string.sp_800t_ev_soft).assertIsNotEnabled()
        label(R.string.sp_800t_ev_default).assertIsSelected().assertIsNotEnabled()
        assertEquals(4f, host.state.halationHeadroomEv)
    }

    @Test fun extendedToolsCanMakeTheSameBrightSceneAdjustment() {
        val before = host.state.snapshot()
        screen {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { HalationSection(host.state) }
        }
        label(R.string.sp_800t_ev_default).assertIsSelected()
        label(R.string.sp_800t_ev_soft).performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(before.copy(halation = before.halation.copy(halationHeadroomEv = 1f)), host.state.snapshot())
        }
    }

    @Test fun simpleAndProShareTheSame800tRecipeAndLayerStrength() {
        host.state.apply {
            exposureCompensationEv = 1f
            halationActive = true
            antihalationMode = "profile"
            halHalationAmount = .75f
            halationHeadroomEv = 3f
            filmGammaFactor = 1.15f
            grainActive = false
            grainAmount = .42f
        }
        val initial = Presets.toJsonString(host.state)
        val simple = mutableStateOf(true)
        screen {
            val ui = remember { SpUiKeys() }
            val desk = EditorWorkspace(simple.value, true) { simple.value = !simple.value }
            CompositionLocalProvider(LocalEditorWorkspace provides desk) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    SpProcessControls(SpStage.FILM, host, ui)
                }
            }
        }
        action(R.string.desk_simple_halo).performScrollTo().assertIsOn().performClick()
        compose.runOnIdle {
            assertFalse(host.state.halationActive)
            assertEquals(.75f, host.state.halHalationAmount)
            assertEquals(3f, host.state.halationHeadroomEv)
        }
        action(R.string.desk_simple_halo).performClick()
        action(R.string.desk_simple_grain).performScrollTo().performClick().assertIsOn()
        val changed = Presets.toJsonString(host.state)
        assertNotEquals(initial, changed)
        label(R.string.desk_advanced).performScrollTo().performClick()
        label(R.string.studio_halation).assertExists()
        compose.runOnIdle {
            assertEquals(changed, Presets.toJsonString(host.state))
            assertEquals(.42f, host.state.grainAmount)
            simple.value = true
        }
        action(R.string.desk_simple_grain).performScrollTo().performClick().assertIsOff()
        compose.runOnIdle {
            assertEquals(initial, Presets.toJsonString(host.state))
            assertTrue(host.picks.isEmpty())
        }
    }

    @Test fun navigatingThe800tInspectorDoesNotResetACustomRecipe() {
        host.state.apply {
            halationActive = false
            antihalationMode = "strong"
            halHalationAmount = .75f
            halationHeadroomEv = 0f
        }
        inspect(SpStage.FILM)
        label(R.string.studio_halation).assertIsSelected()
        label(R.string.sp_frame).performClick().assertIsSelected()
        label(R.string.studio_halation).performClick().assertIsSelected()
        assertFalse(host.state.halationActive)
        assertEquals("strong", host.state.antihalationMode)
        label(R.string.sp_800t_restore).performScrollTo().performClick()
        label(R.string.sp_800t_daylight).assertExists()
        assertTrue(host.state.halationActive)
        assertEquals("profile", host.state.antihalationMode)
        assertEquals(.75f, host.state.halHalationAmount)
        assertEquals(4f, host.state.halationHeadroomEv)
        assertTrue(host.picks.isEmpty())
    }
}

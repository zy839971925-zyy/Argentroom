/* Argentroom — catalog actions, paper compatibility and 800T controls. GPL-3.0-or-later. */
package com.argentroom.app

import android.content.Context
import android.graphics.Bitmap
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
        override fun interaction(active: Boolean) = Unit
        override fun openMaterials(paper: Boolean) = Unit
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

    private fun inspect(stage: SpStage) {
        screen {
            val ui = remember { SpUiKeys() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { SpProcessControls(stage, host, ui) }
        }
    }

    private fun action(id: Int) = compose.onNodeWithContentDescription(app.getString(id))
    private fun label(id: Int) = compose.onNodeWithText(app.getString(id))
    private fun tile(key: String) = compose.onNodeWithTag("material.$key")

    /** Real stock routing and grading snapshot; only the native engine is replaced here. */
    private inner class SampleSheet {
        val inputs = mutableListOf<LinearImage>()
        val renders = mutableListOf<SpektraParams>()
        val lane = Mutex()

        fun contact(uri: String, revision: Any?, paper: Boolean = false) = LiveContact(
            uri, revision, lane, { host.enabled },
            session = {
                editorStockSession(app, host.state, !paper, uri, checkNotNull(revision)) {
                    val pixels = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder())
                    LinearImage(pixels, 1, 1).also { inputs += it }
                }
            },
            render = { session, _, id ->
                renders += session.paramsFor(id)
                Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap()
            },
        )

        fun closed() = inputs.all { runCatching { it.acquireDataLease().close() }.isFailure }
    }

    private fun settlePhotos() {
        compose.waitForIdle() // commit snapshot writes before advancing the proof debounce
        compose.mainClock.advanceTimeBy(450)
        compose.waitForIdle()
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

    @Test fun everyFilmUsesTheTapRouteWithoutOverwritingTheEditor() {
        host.state.halationActive = true
        val films = SpCatalog.films(app)
        val papers = SpCatalog.papers(app)
        assertEquals(117, films.size)
        assertEquals(9, papers.size)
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

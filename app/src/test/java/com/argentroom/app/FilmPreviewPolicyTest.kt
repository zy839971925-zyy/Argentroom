/* Argentroom for Android — stock previews follow actual film and paper choices. GPLv3. */
package com.argentroom.app

import com.argentroom.app.look.*
import com.argentroom.app.silverphase.isAsShot
import com.argentroom.app.silverphase.withAsShot
import com.argentroom.engine.FilmRenderingParams
import com.argentroom.engine.HalationParams
import com.argentroom.engine.SpektraParams
import com.argentroom.libraw.WhiteBalance
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FilmPreviewPolicyTest {
    private val cine = SpektraParams(
        CINESTILL_800T, "kodak_2383",
        filmRender = FilmRenderingParams(halation = HalationParams(headroomEv = 4f)),
    )

    @Test
    fun cineStillDraftAndTileShowTheHaloWithoutChangingTheSettledRender() {
        for (edge in listOf(240, 384)) {
            val proof = cine.interactiveProof(edge)
            assertEquals(edge, proof.settings.previewMaxSize)
            assertEquals(cine.filmRender.halation, proof.filmRender.halation)
            assertFalse(proof.filmRender.grain.active)
            assertTrue(cine.filmRender.grain.active)
            assertNotEquals(proof, cine)
        }
        val off = cine.copy(filmRender = cine.filmRender.copy(halation = HalationParams(active = false)))
        assertFalse(off.interactiveProof(384, editingHalation = true).filmRender.halation.active)
    }

    @Test
    fun otherFilmsOnlyPayForHalationWhenDraggingIt() {
        val vision = cine.copy(filmProfile = "kodak_vision3_500t")
        assertFalse(vision.interactiveProof(384).filmRender.halation.active)
        assertTrue(vision.interactiveProof(384, editingHalation = true).filmRender.halation.active)
        assertTrue(vision.filmRender.halation.active)
    }

    @Test
    fun changingFilmAndExplicitlySelectingPaperSwitchesThePreviewRoute() {
        val di = FilmRoute(scanFilm = false, digitalIntermediate = true)
        assertEquals(di, di.changeFilm(oldPositive = false, newPositive = false))
        val scan = FilmRoute(scanFilm = true, digitalIntermediate = false)
        assertEquals(scan, scan.changeFilm(oldPositive = false, newPositive = false))
        val slide = di.changeFilm(oldPositive = false, newPositive = true)
        val slideProof = slide.proof(cine, "fujifilm_velvia_100", "kodak_2383", 240)
        assertTrue(slideProof.io.scanFilm)
        assertFalse(slideProof.io.digitalIntermediate)
        val back = slide.changeFilm(oldPositive = true, newPositive = false)
        val negativeProof = back.proof(slideProof.copy(filmRender = cine.filmRender), CINESTILL_800T, "kodak_2383", 240)
        assertFalse(negativeProof.io.scanFilm)
        assertTrue(negativeProof.filmRender.halation.active)
        val paper = FilmRoute.PRINT.proof(cine.copy(io = cine.io.copy(digitalIntermediate = true)), CINESTILL_800T, "kodak_2393", 240)
        assertFalse(paper.io.digitalIntermediate)
        assertFalse(paper.io.scanFilm)
        assertEquals("kodak_2393", paper.printProfile)
    }

    @Test
    fun explicitRestoreOnlyReplacesDisabledHaloSettings() {
        val custom = CineStillHalo(active = false, mode = "none", amount = 1.7f, headroomEv = 5f)
        assertFalse(custom.headroomEnabled)
        assertFalse(custom.copy(active = true).headroomEnabled)
        assertEquals(custom.copy(active = true, mode = "profile"), custom.restored())
        val zero = CineStillHalo(true, "profile", 0f, 0f)
        assertFalse(zero.headroomEnabled)
        assertEquals(CineStillHalo(true, "profile", 1f, 4f), zero.restored())
        assertTrue(zero.restored().headroomEnabled)
    }

    @Test fun zeroHeadroomKeepsTheReflectedHaloAndOtherSettings() {
        val state = ParamsState().apply {
            filmProfile = CINESTILL_800T
            printProfile = "kodak_2383"
            halationActive = true
            antihalationMode = "profile"
            halHalationAmount = .05f
            halScatterAmount = .7f
            halationHeadroomEv = 0f
        }
        val halo = checkNotNull(state.cineStillHalo())
        assertTrue(halo.canAdjustHeadroom)
        assertFalse(halo.headroomEnabled)
        val settings = state.toParams().filmRender.halation
        assertTrue(settings.active)
        assertEquals(0f, settings.headroomEv)
        assertEquals(settings, state.toParams().interactiveProof(384).filmRender.halation)
        for (mode in listOf("none", "weak", "strong")) {
            assertFalse(halo.copy(mode = mode, headroomEv = 4f).canAdjustHeadroom)
        }
        assertFalse(halo.copy(amount = 0f).canAdjustHeadroom)
        assertFalse(halo.copy(radius = 0f).canAdjustHeadroom)
        assertFalse(halo.copy(active = false).canAdjustHeadroom)
    }

    @Test fun positiveStrengthDoesNotScaleHeadroomAndAllCustomValuesSurviveRestore() {
        for (amount in listOf(.05f, .5f, 1f, 3.5f)) {
            for (ev in listOf(0f, 1f, 2.375f, 4f, 8f)) {
                val current = ParamsState().apply {
                    filmProfile = CINESTILL_800T
                    printProfile = "kodak_2383"
                    halationActive = true
                    halHalationAmount = amount
                    halationHeadroomEv = ev
                }
                val restored = ParamsState()
                Presets.decode(JSONObject(Presets.toJsonString(current)), restored)
                val halo = checkNotNull(restored.cineStillHalo())
                assertTrue(halo.canAdjustHeadroom)
                assertEquals(ev > 0f, halo.headroomEnabled)
                assertEquals(amount, restored.halHalationAmount)
                assertEquals(ev, restored.toParams().filmRender.halation.headroomEv)
                assertEquals(ev, restored.toParams().interactiveProof(320).filmRender.halation.headroomEv)
            }
        }
    }

    @Test fun zeroRadiusDisablesHeadroomWithoutChangingSavedRecipeAndRestoreRepairsOnlyDisabledControls() {
        val state = ParamsState().apply {
            filmProfile = CINESTILL_800T
            printProfile = "kodak_2383"
            antihalationMode = "profile"
            halationActive = true
            halHalationAmount = 1.7f
            halHalationSpatialScale = 0f
            halScatterAmount = .7f
            halationHeadroomEv = 2.374819f
        }
        val original = state.snapshot()
        val recipe = Presets.toJsonString(state)
        val halo = checkNotNull(state.cineStillHalo())
        assertTrue(halo.followsStock)
        assertTrue(halo.hasStrength)
        assertFalse(halo.hasRadius)
        assertFalse(halo.canAdjustHeadroom)
        assertFalse(halo.headroomEnabled)
        assertEquals(2.374819f, halo.headroomEv, 0f)
        assertEquals(original, state.snapshot())
        val reopened = ParamsState()
        Presets.decode(JSONObject(recipe), reopened)
        assertEquals(0f, reopened.toParams().filmRender.halation.halationSpatialScale, 0f)
        assertEquals(2.374819f, reopened.toParams().filmRender.halation.headroomEv, 0f)
        assertFalse(checkNotNull(reopened.cineStillHalo()).canAdjustHeadroom)
        reopened.restoreCineStillHalo()
        assertEquals(1f, reopened.halHalationSpatialScale, 0f)
        assertEquals(1.7f, reopened.halHalationAmount, 0f)
        assertEquals(.7f, reopened.halScatterAmount, 0f)
        assertEquals(2.374819f, reopened.halationHeadroomEv, 0f)
        assertTrue(checkNotNull(reopened.cineStillHalo()).headroomEnabled)
        assertEquals(recipe, Presets.toJsonString(state))
    }

    @Test fun attenuatedGateMatchesEngineQuarterUnitAndZeroEvDoesNotBecomeAReset() {
        val full = CineStillHalo(true, "profile", 1f, 4f, 1f)
        assertFalse(full.headroomAttenuated)
        for (v in listOf(.000001f, .01f, .125f, .24999f)) {
            assertTrue(full.copy(amount = v).headroomAttenuated)
            assertTrue(full.copy(radius = v).headroomAttenuated)
            assertTrue(full.copy(radius = v).canAdjustHeadroom)
        }
        assertFalse(full.copy(amount = .25f, radius = .25f).headroomAttenuated)
        assertFalse(full.copy(radius = 0f).headroomAttenuated)
        assertFalse(full.copy(amount = 0f).headroomEnabled)
        assertFalse(full.copy(radius = .01f, headroomEv = 0f).headroomAttenuated)
        assertTrue(full.copy(radius = .01f, headroomEv = 0f).canAdjustHeadroom)
        assertEquals(full.copy(radius = .18f), full.copy(radius = .18f).restored())
    }

    @Test fun oldUnmarkedZeroStillMigratesButOtherFilmsIgnore800tActions() {
        val original = ParamsState().apply { filmProfile = CINESTILL_800T; halationHeadroomEv = 0f }
        val legacy = Presets.encode(original)
        legacy.getJSONObject("halation").remove("headroomRev")
        val migrated = ParamsState()
        Presets.decode(legacy, migrated)
        assertEquals(SILVERPHASE_HEADROOM_EV, migrated.halationHeadroomEv)
        original.filmProfile = "kodak_vision3_500t"
        original.halationActive = false
        val before = original.snapshot()
        assertNull(original.cineStillHalo())
        original.restoreCineStillHalo { error("a different stock must not switch model") }
        assertEquals(before, original.snapshot())
    }

    @Test
    fun onlyExplicitBuiltInPrintLooksOverrideThePriorDigitalIntermediate() {
        val looks = json("engine/spektra-core/src/main/assets/spektra/presets.json").getJSONArray("presets")
        val cineLook = List(looks.length()) { looks.getJSONObject(it) }.single { it.getString("id") == CINESTILL_800T }
        assertTrue(cineLook.getJSONObject("params").requestsBuiltInPrint())
        assertFalse(JSONObject("""{"printProfile":"kodak_2383"}""").requestsBuiltInPrint())
        assertFalse(JSONObject("""{"io":{"scanFilm":false}}""").requestsBuiltInPrint())
        assertFalse(JSONObject("""{"printProfile":"kodak_2383","io":{"scanFilm":true}}""").requestsBuiltInPrint())
    }

    @Test
    fun rawAsShotToggleDoesNotMislabelTheDaylightOrTungstenPreset() {
        assertTrue(WhiteBalance.AS_SHOT.isAsShot)
        assertEquals(WhiteBalance.CUSTOM, WhiteBalance.AS_SHOT.withAsShot(false))
        assertTrue(WhiteBalance.CALIBRATED_AS_SHOT.isAsShot)
        assertEquals(WhiteBalance.CALIBRATED_AS_SHOT, WhiteBalance.CALIBRATED_AS_SHOT.withAsShot(true))
        assertEquals(WhiteBalance.CUSTOM, WhiteBalance.CALIBRATED_AS_SHOT.withAsShot(false))
        for (preset in listOf(WhiteBalance.DAYLIGHT, WhiteBalance.TUNGSTEN, WhiteBalance.CUSTOM)) {
            assertFalse(preset.isAsShot)
            assertEquals(WhiteBalance.AS_SHOT, preset.withAsShot(true))
            assertEquals(preset, preset.withAsShot(false))
        }
    }

    @Test
    fun shippedStockAndPaperChoicesRespectTheEngineProfiles() {
        val assets = "engine/spektra-core/src/main/assets/spektra"
        val catalog = json("$assets/catalog.json").getJSONObject("stocks")
        val phone = json("app/src/main/assets/silverphase/stock_catalog.json").getJSONArray("stocks")
        val stocks = List(phone.length()) { phone.getJSONObject(it) }
        val papers = stocks.filter { it.getString("stage") == "printing" }.map { it.getString("id") }
        val films = stocks.filter { it.getString("stage") == "filming" }
        assertTrue(films.any { it.getString("id") == CINESTILL_800T })
        assertTrue(papers.isNotEmpty())
        for (film in films) {
            val id = film.getString("id")
            val entry = catalog.getJSONObject(id)
            val info = json("$assets/profiles/$id.json").getJSONObject("info")
            assertEquals(id, film.getString("type") == "positive", entry.getString("group") == "color_reversal")
            assertEquals(id, info.getString("reference_illuminant") in setOf("T", "A", "TH-KG3"), entry.optString("balance") == "tungsten")
            if (!film.isNull("targetPrint")) {
                val target = film.getString("targetPrint")
                assertEquals(id, info.getString("target_print"), target)
                assertTrue(id, target in papers && SilverPrint.canPair(id, target))
            }
            for (paper in papers) {
                val compatible = film.getString("channelModel") != "bw" || catalog.getJSONObject(paper).optBoolean("monochrome")
                assertEquals("$id / $paper", compatible, SilverPrint.canPair(id, paper))
            }
        }
    }

    private fun json(path: String): JSONObject {
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, path).isFile }
        return JSONObject(File(root, path).readText())
    }
}

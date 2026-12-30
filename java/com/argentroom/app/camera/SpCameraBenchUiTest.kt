// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.*
import com.argentroom.app.look.LcPreset
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.app.ui.StudioChrome
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Host UI and file tests. No camera permission or real sensor is involved. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
class SpCameraBenchUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val proofs get() = File("build/reports/desk-proofs").takeIf {
        System.getenv("ARGENTROOM_DESK_PROOFS") == "1"
    }
    private var finder by mutableStateOf(Rect.Zero)
    private var thumb by mutableStateOf(Rect.Zero)
    private var contact by mutableFloatStateOf(-1f)
    private var curtain by mutableFloatStateOf(-1f)
    private var film by mutableFloatStateOf(0f)
    private var countdown by mutableIntStateOf(0)
    private var timer by mutableStateOf(ShotDelay.NOW)
    private var shots by mutableIntStateOf(0)
    private var open by mutableStateOf(false)
    private var square by mutableStateOf(false)
    private var lc by mutableStateOf(false)
    private var currentFilm by mutableStateOf("cinestill_800t")
    private var knobRotation by mutableFloatStateOf(0f)
    private var ratio by mutableFloatStateOf(1f)
    private val requests = mutableListOf<Float>()
    private var ratchets = 0
    private var adjustable by mutableStateOf(true)
    private var dismissals by mutableIntStateOf(0)
    private var reviewing by mutableStateOf(false)
    private var printReady by mutableStateOf(false)
    private var compensation by mutableStateOf(SensorExposure(0, -2, 2, 1f / 3f))
    private val shot = SpCameraShot(
        1L, Uri.parse("content://camera/private/1"), "1", "CineStill 800T", SpShotPhase.WAITING,
        null, null, null,
    )

    private fun mount(
        favorites: List<String> = emptyList(),
        prefs: SpCameraPrefs? = null,
    ) {
        SpText.bind(app.resources)
        val photo = (proofs?.resolve("source.png")?.takeIf(File::isFile)?.let { BitmapFactory.decodeFile(it.path) }
            ?: Bitmap.createBitmap(90, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }).asImageBitmap()
        val stock = SpCatalog.films(app)
        var recent by mutableStateOf(emptyList<String>())
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().background(SpStyle.canvas)) {
                        val latest = if (shots == 0) null else shot.copy(
                            phase = if (printReady) SpShotPhase.DONE else SpShotPhase.WAITING,
                            latent = photo,
                            developed = if (printReady) photo else null,
                        )
                        CameraBench(
                            index = shots.toLong(), square = square, reduce = true, filmEv = film,
                            modifier = Modifier.fillMaxSize().then(if (reviewing) Modifier.clearAndSetSemantics { } else Modifier),
                            back = {
                                SpRoundGlass {
                                    SpChromeButton(app.getString(R.string.spcam_back), SpGlyph.BACK, onClick = { dismissals++ })
                                }
                            },
                            tools = {
                                FlashButton(androidx.camera.core.ImageCapture.FLASH_MODE_OFF, true, 0f) { }
                                MeteringMenu(
                                    SpCameraMetering.MATRIX, true, 0f, compensation, false,
                                    { value -> compensation = compensation.copy(index = value) },
                                ) { }
                                CompositionMenu(GridMode.THIRDS, false, true, 0f, {}, {}, null, {})
                                CameraTimerButton(timer, true, 0f) { timer = timer.next() }
                            },
                            status = {
                                CameraStatus(SpDriveState(), 0, null, null, compensation, film, false, true, {}, { film = 0f })
                            },
                            finder = { landscape ->
                                CameraFinder(
                                    landscape, false, false, true, null, true, GridMode.THIRDS, false,
                                    0f, true, film, { film = it }, {}, { _, _ -> }, { finder = it },
                                    {}, countdown, { countdown = 0 }, null, square,
                                ) {
                                    Image(photo, null, Modifier.fillMaxSize().testTag("host.preview"), contentScale = ContentScale.Crop)
                                }
                                if (curtain >= 0f) CurtainDrawing(Modifier.fillMaxSize()) { curtain }
                            },
                            optics = {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SpRoundGlass {
                                        SpCamButton(app.getString(R.string.spcam_flip_to_front), SpCamGlyph.FLIP, true, 0f) { }
                                    }
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        CameraZoomRing(
                                            .55f, 8f, ratio, adjustable, 0f, true,
                                            onTick = { ratchets++ },
                                            physicalAnchors=listOf(.55f,1f,2f,5f).map { q->
                                                OpticAnchor(q,CameraHardwareLens("test$q","test$q",null,false,
                                                    null,null,emptyList(),emptyList(),null))
                                            },
                                            onSelectOptic={route->
                                                val value=route.logicalId.removePrefix("test").toFloat()
                                                requests+=value;ratio=value
                                            },
                                        ) { requests += it; ratio = it }
                                    }
                                    FrameMask(square, true, 0f, true) { square = !square }
                                }
                            },
                            strip = {
                                if (open) FilmStrip(
                                    stock, currentFilm, lc, adjustable, favorites, recent,
                                    onLook = { lc = true; prefs?.loaded(LcPreset.CARD) },
                                ) {
                                    currentFilm = it.id
                                    lc = false
                                    prefs?.loaded(it.id)
                                }
                            },
                            latest = {
                                LatestShot(
                                    latest, false,
                                    shots, null, 0f, true,
                                    Modifier.onGloballyPositioned { thumb = it.boundsInRoot() },
                                    onInspect = if (latest != null) { { reviewing = true } } else null,
                                ) { dismissals++ }
                            },
                            shutter = {
                                Shutter(true, false, countdown, true) {
                                    if (countdown > 0) countdown = 0
                                    else if (timer == ShotDelay.NOW) shots++
                                    else countdown = timer.seconds
                                }
                            },
                            film = {
                                FilmButton(
                                    stock.single { it.id == currentFilm }, open, adjustable, knobRotation, lc,
                                ) {
                                    if (!open) recent = prefs?.recentLoads.orEmpty()
                                    open = !open
                                }
                            },
                        )
                        if (contact in 0f..1f) ContactDrawing(photo, finder, thumb, Modifier.fillMaxSize()) { contact }
                        if (reviewing && latest != null) CameraLightbox(latest, true, onClose = { reviewing = false })
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        val dir = proofs ?: return
        dir.mkdirs()
        val img = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "camera-$name.png").outputStream().use { assertTrue(img.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun control(id: Int) = compose.onNodeWithContentDescription(app.getString(id))

    @Test fun longPressReviewsAndShortTapUsesExternalPreviewAfterDevelopment() {
        mount()
        control(R.string.spcam_latest).assertIsNotEnabled()
        compose.runOnIdle { shots = 1 }
        val framed = finder
        control(R.string.spcam_latest).performTouchInput { longClick() }
        val negative = compose.onNodeWithText(app.getString(R.string.camera_drive_camera_thumb))
        val print = compose.onNodeWithText(app.getString(R.string.camera_drive_print_thumb))
        negative.assertIsSelected()
        print.assertIsNotEnabled()
        control(R.string.spcam_shutter).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(reviewing)
            assertEquals(0, dismissals)
            printReady = true
        }
        print.assertIsEnabled().assertIsSelected()
        val gate = control(R.string.camera_drive_print_thumb).fetchSemanticsNode().boundsInRoot
        assertTrue("Landscape print should own its mount: $gate", gate.width / gate.height in 1.46f..1.54f)
        capture("lightbox")
        negative.performClick().assertIsSelected()
        assertEquals(gate, control(R.string.camera_drive_camera_thumb).fetchSemanticsNode().boundsInRoot)
        control(R.string.spcam_back).performClick()
        compose.runOnIdle {
            assertFalse(reviewing)
            assertEquals(framed, finder)
            assertEquals(1, shots)
            assertEquals(0, dismissals)
        }
        control(R.string.spcam_latest).performClick()
        compose.runOnIdle { assertFalse(reviewing); assertEquals(1, dismissals) }
    }

    @Test @Config(qualifiers = "zh-rCN-w600dp-h320dp-land-mdpi")
    fun landscapeProofTabsAreReachableWithoutActivatingTheShutterBehindTheScrim() {
        shots = 1
        printReady = true
        mount()
        control(R.string.spcam_latest).performTouchInput { longClick() }
        compose.onNodeWithText(app.getString(R.string.camera_drive_print_thumb)).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText(app.getString(R.string.camera_drive_camera_thumb)).assertIsDisplayed().performClick().assertIsSelected()
        compose.onRoot().performTouchInput { click(Offset(6f, centerY)) }
        compose.runOnIdle {
            assertFalse(reviewing)
            assertEquals(1, shots)
            assertEquals(0, dismissals)
        }
    }

    @Test fun offCentreTravelLeavesTheShutterTargetFixedAndCancellationSilent() {
        SpText.bind(app.resources)
        var exposures = 0
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSpReduceMotion provides false,
                    LocalStudioChrome provides StudioChrome(style = StudioStyle.GLASS, refract = true),
                ) {
                    Box(Modifier.fillMaxSize().background(SpStyle.canvas), contentAlignment = Alignment.Center) {
                        Shutter(true, false, 0, false) { exposures++ }
                    }
                }
            }
        }
        val release = control(R.string.spcam_shutter)
        val target = release.fetchSemanticsNode().boundsInRoot
        release.performTouchInput { down(Offset(width * .78f, height * .23f)) }
        compose.waitForIdle()
        assertEquals(0, exposures)
        assertEquals(target, release.fetchSemanticsNode().boundsInRoot)
        release.performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(0, exposures)
        release.performTouchInput { down(Offset(width * .27f, height * .78f)); up() }
        compose.waitForIdle()
        assertEquals(1, exposures)
        assertEquals(target, release.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun ringTapsAndRollingDoNotMoveTheFinderOrTripTheShutter() {
        mount()
        val initial = finder
        compose.onNodeWithContentDescription("2×").performClick()
        compose.runOnIdle { assertEquals(2f, ratio); assertEquals(1, ratchets) }
        val dial = control(R.string.camera_drive_zoom_roll)
        dial.performTouchInput { down(center); moveBy(Offset(32f, 0f)) }
        compose.waitForIdle()
        capture("zoom-roll")
        dial.performTouchInput { moveBy(Offset(32f, 0f)); up() }
        compose.runOnIdle {
            assertTrue(ratio > 3f)
            assertEquals(initial, finder)
            assertEquals(0, shots)
            assertTrue(requests.all { it in .55f..8f })
            adjustable = false
        }
        val count = compose.runOnIdle { requests.size }
        dial.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(count, requests.size); adjustable = true }
        dial.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) {
            assertTrue(it(1f))
        }
        compose.runOnIdle { assertEquals(1f, ratio); assertEquals(initial, finder) }
    }

    @Test fun centreMaskActuallyReframesAndTheFilmBankCannotMoveIt() {
        mount()
        val full = finder
        assertTrue(full.height > full.width)
        control(R.string.camera_drive_frame_square).performClick()
        compose.runOnIdle { assertTrue(square); assertEquals(finder.height, finder.width, 1f) }
        val mask = finder
        capture("square")
        control(R.string.spcam_choose_film).performClick()
        compose.onNodeWithText(app.getString(R.string.sp_filter_mono)).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.sp_filter_experimental)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(mask, finder) }
        capture("film-lab")
        control(R.string.spcam_choose_film).performClick()
        control(R.string.camera_drive_frame_full).performClick()
        compose.runOnIdle { assertFalse(square); assertEquals(full, finder) }
    }

    @Test fun aFavoriteLookCanStandAloneAndLoadingNeverReordersAnOpenCameraRoll() {
        val prefs = SpCameraPrefs(app)
        prefs.loaded("cinestill_800t")
        prefs.loaded("lab_quartz_25")
        prefs.loaded(LcPreset.CARD)
        assertEquals("lab_quartz_25", prefs.film)
        val editor = SpMaterialMemory(app)
        editor.toggleFavorite("kodak_2383")
        editor.toggleFavorite(LcPreset.CARD)
        editor.touch("kodak_2383")
        val book = CameraRollBook.load(app)
        mount(book.favorites, prefs)
        val full = finder
        val toggle = control(R.string.spcam_choose_film)
        toggle.performClick()
        fun tab(id: Int) = compose.onNodeWithText(app.getString(id)).performScrollTo()
        compose.onNodeWithTag("camera.roll.filter.favorites").assertIsDisplayed().performClick().assertIsOn()
        control(R.string.lab_filmic).assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Quartz 25").assertDoesNotExist()
        val label = requireNotNull(book.films.find { it.id == "cinestill_800t" }).name
        tab(R.string.sp_filter_recent).performClick().assertIsSelected()
        val quartz = compose.onNodeWithContentDescription("Quartz 25").assertIsDisplayed()
        val card = compose.onNodeWithContentDescription(label).assertIsDisplayed()
        val before = card.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { adjustable = false }
        card.assertIsNotEnabled()
        compose.runOnIdle { adjustable = true }
        card.performClick().assertIsSelected()
        control(R.string.lab_filmic).assertIsNotSelected()
        quartz.assertIsDisplayed()
        compose.runOnIdle { assertFalse(lc); assertEquals(full, finder) }
        assertEquals(before.center, card.fetchSemanticsNode().boundsInRoot.center)
        toggle.performClick()
        toggle.performClick()
        tab(R.string.sp_filter_recent).performClick()
        card.assertIsDisplayed().assertIsSelected()
        assertTrue(card.fetchSemanticsNode().boundsInRoot.left < quartz.fetchSemanticsNode().boundsInRoot.left)
        capture("roll-shelf")
        val restore = SpCameraPrefs(app)
        assertEquals(listOf("cinestill_800t", LcPreset.CARD, "lab_quartz_25"), restore.recentLoads)
        assertEquals("cinestill_800t", restore.film)
        assertEquals(listOf("kodak_2383"), SpMaterialMemory(app).recent.toList())
        assertEquals(book.favorites, SpMaterialMemory.favoriteIds(app))
    }

    @Test fun missingBasesUnknownMaterialsAndDuplicatesCannotMasqueradeAsCameraRolls() {
        val prefs = SpCameraPrefs(app)
        val films = SpCatalog.films(app)
        for (film in films.take(17)) prefs.loaded(film.id)
        assertEquals(films.take(17).takeLast(12).reversed().map { it.id }, SpCameraPrefs(app).recentLoads)
        assertEquals(0, cameraTabOffset(0, 320, 80, 72))
        assertEquals(64, cameraTabOffset(0, 320, 280, 104))
        assertEquals(50, cameraTabOffset(81, 320, 50, 70))
        assertEquals(47, cameraTabOffset(0, 100, 47, 160))
        val invalid = listOf("retired", "kodak_2383", "", LcPreset.CARD)
        val missingBase = cameraRollBanks(films.filterNot { it.id == LcPreset.BASE }, invalid, invalid, true)
        assertFalse(missingBase.containsKey(R.string.sp_filter_favorites))
        assertFalse(missingBase.containsKey(R.string.sp_filter_recent))
        assertTrue(missingBase.values.all { it.look == -1 })
        val dupes = invalid + listOf("lab_quartz_25", "lab_quartz_25", LcPreset.CARD)
        val banks = cameraRollBanks(films, dupes, dupes, true)
        val recent = banks.getValue(R.string.sp_filter_recent)
        assertEquals(listOf("lab_quartz_25"), recent.films.map { it.id })
        assertEquals(0, recent.look)
        assertEquals(1, banks.getValue(R.string.sp_filter_favorites).look)
        assertTrue(cameraRollBanks(films, dupes, dupes, false).values.all { it.look == -1 })
    }

    @Test fun aShotInFlightCannotShowAnActionableLookOrBankSelector() {
        mount()
        control(R.string.spcam_choose_film).performClick()
        val group = compose.onNodeWithText(app.getString(R.string.sp_filter_experimental))
        group.performScrollTo().performClick().assertIsSelected()
        val bounds = group.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Film Lab tab: $bounds", bounds.width >= 47.5f && bounds.height >= 47.5f)
        compose.runOnIdle { adjustable = false }
        group.assertIsNotEnabled()
        control(R.string.lab_filmic).assertIsNotEnabled().assertIsNotSelected()
        compose.runOnIdle { adjustable = true }
        control(R.string.lab_filmic).assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(lc) }
    }

    @Test fun lookHasItsOwnCameraCardAndTheNextFilmClearsIt() {
        mount()
        val full = finder
        control(R.string.spcam_choose_film).performClick()
        control(R.string.lab_filmic).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.sp_filter_experimental)).performScrollTo().performClick()
        control(R.string.lab_filmic).assertIsNotSelected().performClick().assertIsSelected()
        compose.runOnIdle { assertTrue(lc); assertEquals(full, finder) }
        capture("lc-enabled")
        control(R.string.spcam_choose_film).performClick()
        capture("lc-flag")
        control(R.string.spcam_choose_film).performClick()
        compose.onNodeWithText(app.getString(R.string.sp_filter_all)).performScrollTo().performClick()
        control(R.string.lab_filmic).assertIsSelected()
        compose.onNodeWithContentDescription("Quartz 25").assertIsNotSelected().performClick()
        compose.runOnIdle { assertFalse(lc); assertEquals(full, finder) }
        control(R.string.lab_filmic).assertIsNotSelected()
        control(R.string.spcam_choose_film).performClick()
        control(R.string.lab_filmic).assertDoesNotExist()
        val memo = control(R.string.spcam_choose_film)
        val grip = memo.assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
        assertTrue(grip.width >= 48f && grip.height >= 48f)
        memo.assertTextContains("Quartz 25")
        val quartzAsset = spCoverBitmapAsset(LAB_ART + "lab_quartz_25")
        // Previously the procedural cover painted synchronously. The package bitmap now
        // follows the same off-main decode as the inherited film covers; no test preload.
        compose.waitUntil(timeoutMillis = 5_000) { SpCovers.cached(quartzAsset, 96) != null }
        fun quartzInWindow(): Boolean {
            val pixels = memo.captureToImage().asAndroidBitmap()
            var turquoise = 0
            // The upper window only, excluding the caption. Check real artwork, not
            // just a changing state description next to a permanent generic icon.
            for (y in 0 until 44) for (x in 0 until pixels.width) {
                val c = pixels.getPixel(x, y)
                if (Color.green(c) > Color.red(c) + 24 && Color.blue(c) > Color.red(c) + 12) turquoise++
            }
            return turquoise > 12
        }
        assertTrue(quartzInWindow())
        capture("quartz-loaded")
        compose.runOnIdle { knobRotation = -90f }
        assertEquals(grip, memo.fetchSemanticsNode().touchBoundsInRoot)
        assertTrue(quartzInWindow())
        capture("quartz-rotated")
        compose.runOnIdle { assertEquals(full, finder); assertEquals(0, shots) }
    }

    @Test fun proofDeadlineOnlyGatesTheStartOfTheActualJpegAndNeverReplaysIt() {
        var serial by mutableStateOf(1L)
        var queued by mutableStateOf(false)
        var decoded by mutableStateOf(false)
        var hidden by mutableStateOf(false)
        var placed by mutableStateOf(true)
        val photo = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).asImageBitmap()
        val finderBox = Rect(10f, 10f, 370f, 420f)
        val receiver = Rect(30f, 705f, 100f, 775f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CaptureContact(
                serial, if (decoded) photo else null, finderBox, if (placed) receiver else Rect.Zero,
                Modifier.fillMaxSize().testTag("proof"), eligible = queued, suppressed = hidden,
            )
        }
        val view = compose.onNodeWithTag("proof")
        fun advance(ms: Long, update: () -> Unit = {}) {
            compose.runOnUiThread(update)
            compose.mainClock.advanceTimeBy(ms)
        }
        // The shutter is independent of the time needed to save the file.
        advance(2400)
        view.assertDoesNotExist()
        advance(1584) { queued = true }
        view.assertDoesNotExist()
        advance(400) { decoded = true }
        view.assertIsDisplayed() // now 1984ms after enqueue, 400ms into the 680ms flight
        advance(400)
        view.assertDoesNotExist()
        advance(96) { placed = false }
        advance(96) { placed = true }
        view.assertDoesNotExist()
        // Late geometry and a slow second decode must not launch stale frames.
        advance(2016) { serial++; placed = false }
        advance(128) { placed = true }
        view.assertDoesNotExist()
        advance(2016) { serial++; decoded = false }
        advance(128) { decoded = true }
        view.assertDoesNotExist()
        // Opening a higher-priority surface, or disabling motion, cancels
        // the flight. Only a fresh queue event may show the next frame.
        advance(128) { serial++ }
        view.assertIsDisplayed()
        advance(96) { hidden = true }
        view.assertDoesNotExist()
        advance(96) { hidden = false }
        view.assertDoesNotExist()
        advance(128) { serial++ }
        view.assertIsDisplayed()
        advance(96) { queued = false }
        view.assertDoesNotExist()
        advance(96) { queued = true }
        view.assertDoesNotExist()
    }

    @Test fun retainedOriginalThumbnailAdvertisesTheActualEditAndPreviewActions() {
        val app=RuntimeEnvironment.getApplication()
        var edits=0
        var compares=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                LatestShot(null,true,0,null,0f,true,Modifier,onInspect={compares++},onClick={edits++})
            }
        }
        val thumb=compose.onNodeWithContentDescription(app.getString(R.string.spcam_latest))
        thumb.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            app.getString(R.string.camera_gallery_archive)+" · "+app.getString(R.string.camera_drive_inspect_hint)))
        thumb.performClick()
        thumb.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        compose.runOnIdle { assertEquals(1,edits);assertEquals(1,compares) }
    }

    @Test fun shutterPreservesTheOpenFinderAndMovesOpaqueLeavesWithoutAFlash() {
        var t by mutableFloatStateOf(0f)
        compose.setContent {
            Box(
                Modifier.size(320.dp, 240.dp)
                    .background(androidx.compose.ui.graphics.Color.White).testTag("gate"),
            ) { CurtainDrawing(Modifier.fillMaxSize()) { t } }
        }
        fun exposure(at: Float): Bitmap {
            compose.runOnIdle { t = at }
            return compose.onNodeWithTag("gate").captureToImage().asAndroidBitmap()
        }
        val before = exposure(0f)
        assertEquals(Color.WHITE, before.getPixel(14, 15))
        val open = exposure(.16f)
        val w = open.width
        val h = open.height
        fun Bitmap.level(x: Int, y: Int) = Color.red(getPixel(x, y))
        assertEquals(Color.WHITE, open.getPixel(w / 2, h / 2))
        assertTrue(open.level(w / 3, h / 8) in 5..60)
        assertTrue(open.level(w / 3, h * 7 / 8) in 5..60)
        assertTrue(open.level(w / 3, h / 8) > open.level(w * 9 / 10, h / 8) + 5)
        val closed = exposure(.325f)
        for (y in 0 until h) assertTrue(closed.level(w / 3, y) < 68)
        val after = exposure(1f)
        for (y in 0 until h) assertEquals(Color.WHITE, after.getPixel(w / 3, y))
    }

    @Test fun twoShuttersCanPassThroughTheContactProofAndTimerCanCancel() {
        mount()
        assertTrue(finder.height >= 350f && thumb.width > 42f)
        capture("portrait")
        control(R.string.spcam_shutter).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, shots); curtain = .29f }
        capture("shutter")
        compose.runOnIdle { curtain = -1f; contact = .32f }
        capture("peel")
        val shutter = control(R.string.spcam_shutter).fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { click(shutter) }
        compose.runOnIdle { assertEquals(2, shots); contact = .68f }
        capture("wind")
        compose.runOnIdle { contact = -1f }
        control(R.string.camera_drive_timer_off).performClick()
        control(R.string.spcam_shutter).performClick()
        compose.runOnIdle { assertEquals(3, countdown) }
        capture("timer")
        compose.onNodeWithText(app.getString(R.string.camera_drive_cancel)).performClick()
        compose.runOnIdle { assertEquals(2, shots); assertEquals(0, countdown) }
    }

    @Test @Config(qualifiers = "en-rUS-w740dp-h360dp-land-mdpi")
    fun shortLandscapeUsesSideRailsKeepsFinderAndStockStripSeparate() {
        mount()
        val old = finder
        assertTrue("starved landscape finder: $finder", finder.width > 280f && finder.height >= 220f)
        assertTrue("thumb misplaced: $thumb", thumb.left >= finder.right)
        control(R.string.spcam_shutter).assertIsDisplayed()
        control(R.string.spcam_choose_film).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(open); assertEquals(old, finder) }
        capture("landscape-film")
        control(R.string.spcam_choose_film).performClick()
        compose.runOnIdle { assertFalse(open) }
        capture("landscape")
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun swipeAndCameraMeteringStaySeparateAndCanBothReset() {
        mount()
        compose.onNodeWithTag("host.preview", useUnmergedTree = true).performTouchInput {
            swipe(center + Offset(0f, 65f), center - Offset(0f, 65f), 1050)
        }
        compose.runOnIdle { assertTrue("film EV: $film", film > .9f); assertEquals(0, compensation.index) }
        capture("film-ev")
        control(R.string.spcam_ev_reset).performClick()
        control(R.string.spcam_metering).performClick()
        control(R.string.camera_drive_camera_step_up).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0f, film, 0f); assertEquals(1, compensation.index) }
        // The status strip and the open compensation menu both expose
        // the reset action. Drive the actual popup, not the obscured badge.
        val reset = hasContentDescription(app.getString(R.string.camera_drive_sensor_reset))
        compose.onAllNodes(reset).assertCountEquals(2)
        compose.onNode(reset and hasAnyAncestor(isPopup())).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, compensation.index) }
    }

    @Test fun hardwareReleaseHasARealFocusTargetAndLeavesAccessibleVolumeAlone() {
        val focus = FocusRequester()
        val latch = CameraKeyLatch()
        var available by mutableStateOf(true)
        var exploring = false
        compose.setContent {
            Box(Modifier.fillMaxSize().testTag("camera.keys").cameraReleaseKeys(
                focus, latch, available, accessibilityVolume = { exploring },
            ) { shots++ })
        }
        compose.runOnIdle { focus.requestFocus() }
        val target = compose.onNodeWithTag("camera.keys").assertIsFocused()
        target.performKeyInput { keyDown(Key.VolumeUp) }
        compose.runOnIdle { assertEquals(0, shots) }
        target.performKeyInput { keyUp(Key.VolumeUp) }
        compose.runOnIdle { assertEquals(1, shots); exploring = true }
        target.performKeyInput { pressKey(Key.VolumeDown); pressKey(Key.Camera) }
        compose.runOnIdle { assertEquals(2, shots); exploring = false }
        target.performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.VolumeUp)
            keyUp(Key.ShiftLeft)
            keyDown(Key.Camera)
        }
        compose.runOnIdle { assertEquals(2, shots); available = false }
        target.performKeyInput { keyUp(Key.Camera) }
        compose.runOnIdle { assertEquals(2, shots) }
    }

    @Test fun delayedRollFailureWinsOverAnotherSuccessButDoesNotReturn() {
        val next = shot.copy(id = 2)
        val inbox = RollNotices(listOf(shot, next))
        val finished = listOf(shot.copy(phase = SpShotPhase.RETAIN_FAILED), next.copy(phase = SpShotPhase.DONE))
        assertEquals(R.string.studio_camera_original_failed, inbox.read(finished))
        assertNull(inbox.read(finished))
        assertEquals(R.string.spcam_develop_failed, inbox.read(finished + shot.copy(id = 3, phase = SpShotPhase.FAILED)))
    }

    @Test fun neverNavigateToAnAbsentOrThirdPartyTemporaryOriginal() = kotlinx.coroutines.runBlocking {
        bindCameraTestProviders(app)
        assertFalse(SpCameraStorage.canOpenOriginal(app, Uri.parse("content://external/camera.jpg")))
        val files = SpCameraStorage.newCapture(app)
        try {
            val staged = SpCameraStorage.uriFor(app, files.jpeg)
            assertFalse(SpCameraStorage.canOpenOriginal(app, staged))
            files.jpeg.writeBytes(byteArrayOf())
            assertFalse(SpCameraStorage.canOpenOriginal(app, staged))
            files.jpeg.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(SpCameraStorage.canOpenOriginal(app, staged))
            val original = files.keepOriginal(false)
            try {
                assertFalse(SpCameraStorage.canOpenOriginal(app, staged))
                assertTrue(SpCameraStorage.canOpenOriginal(app, SpCameraStorage.uriFor(app, original)))
            } finally {
                original.delete()
            }
        } finally {
            files.discard()
        }
    }

    @Test fun fallingBackToJpegUsesTheRealFileAndTheFrontCameraExifOrder() {
        val file = File.createTempFile("iris", ".jpg", app.cacheDir)
        try {
            assertNull(file.inputStream().use(::cameraContactFrame))
            val src = Bitmap.createBitmap(1152, 768, Bitmap.Config.ARGB_8888)
            src.eraseColor(Color.BLUE)
            android.graphics.Canvas(src).drawRect(0f, 0f, 576f, 768f, android.graphics.Paint().apply { color = Color.RED })
            file.outputStream().use { assertTrue(src.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
            src.recycle()
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_TRANSPOSE.toString())
                saveAttributes()
            }
            val before = file.readBytes()
            val kept = File(file.parentFile, file.name + ".kept")
            val frame = file.inputStream().use { opened ->
                // Simulate a fast private original transfer before decoding.
                assertTrue(file.renameTo(kept))
                try {
                    requireNotNull(cameraContactFrame(opened))
                } finally {
                    assertTrue(kept.renameTo(file))
                }
            }
            assertEquals(256, frame.width)
            assertEquals(384, frame.height)
            assertTrue(Color.red(frame.getPixel(128, 25)) > 220)
            assertTrue(Color.blue(frame.getPixel(128, 353)) > 220)
            assertArrayEquals(before, file.readBytes())
            frame.recycle()
        } finally {
            file.delete()
        }
    }
}

class CameraMemoGeometryTest {
    @Test fun evenAnObliqueTurnKeepsTheReminderInsideTheOriginalDock() {
        for (degrees in -360..360) {
            val radians = Math.toRadians(degrees.toDouble())
            val a = kotlin.math.abs(kotlin.math.cos(radians))
            val b = kotlin.math.abs(kotlin.math.sin(radians))
            val k = cameraMemoScale(degrees.toFloat())
            assertTrue(k in .6f..1f)
            assertTrue(k * (58 * a + 32 * b) <= 64.0001)
            assertTrue(k * (32 * a + 58 * b) + 3.0 <= 44.0001)
        }
        assertEquals(1f, cameraMemoScale(0f), 0f)
    }
}

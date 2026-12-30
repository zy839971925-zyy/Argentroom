/* Argentroom for Android — same-frame highlight previews, consent and cancellation. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.argentroom.app.editor.editorHeadroomSession
import com.argentroom.app.look.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpHeadroomPhoto
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
class SpHeadroomPhotoUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val state = ParamsState().apply {
        filmProfile = CINESTILL_800T
        printProfile = "kodak_2383"
        scanFilm = true
        digitalIntermediate = false
        halHalationAmount = .6f
        halationHeadroomEv = 2.75f
        halScatterAmount = .44f
        grainActive = true
        balanceToFilmStock = true
    }
    private val epoch = mutableStateOf<Any?>(Any())
    private var valid = true
    private val inputs = mutableListOf<LinearImage>()
    private val requests = mutableListOf<SpektraParams>()
    private val applied = mutableListOf<Float>()
    private val lane = Mutex()

    private fun mount(hold: Boolean = false, fail: HeadroomDraft? = null) {
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSpReduceMotion provides true) {
                    val revision = epoch.value
                    val halo = checkNotNull(state.cineStillHalo())
                    val proof = LiveContact(
                        "same-uri", revision, lane, { valid && epoch.value === revision },
                        session = {
                            editorHeadroomSession(state, "same-uri", checkNotNull(revision)) {
                                val pixels = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder())
                                LinearImage(pixels, 1, 1).also { inputs += it }
                            }
                        },
                        render = { session, _, id ->
                            check(session.retarget == null)
                            requests += session.paramsFor(id)
                            if (hold) awaitCancellation()
                            if (id == fail?.name) error("missing draft")
                            Bitmap.createBitmap(24, 16, Bitmap.Config.ARGB_8888).asImageBitmap()
                        },
                    )
                    SpHeadroomPhoto(halo, proof, true) {
                        applied += it
                        state.halationHeadroomEv = it
                    }
                }
            }
        }
    }

    private fun label(id: Int) = compose.onNodeWithText(app.getString(id))
    private fun tile(id: Int) = compose.onNodeWithContentDescription(app.getString(id))
    private fun apply(ev: Int) = compose.onNodeWithText(app.getString(R.string.sp_800t_proof_apply, ev))
    private fun open() {
        label(R.string.sp_800t_proof).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(450)
        compose.waitForIdle()
    }

    @Test fun directPrintAndIntermediateKeepTheExactSettledEditExceptForProofPolicy() {
        state.filmEdge = state.filmEdge.copy(active = true, dateActive = true, dateText = "TEST")
        state.filmEdgeCapture = FilmEdgeCapture(stockNames = mapOf(CINESTILL_800T to "800T"))
        state.crop = true
        state.cropSize = .63f to .7f
        for (route in listOf(FilmRoute.PRINT, FilmRoute(true, false), FilmRoute(false, true))) {
            state.scanFilm = route.scanFilm
            state.digitalIntermediate = route.digitalIntermediate
            val expected = state.toParams().interactiveProof(STOCK_PREVIEW_EDGE)
            val render = expected.filmRender
            val session = editorHeadroomSession(state, "same-uri", route) { null }
            assertNull(session.retarget)
            state.halationHeadroomEv = 3.25f
            state.filmEdge = state.filmEdge.copy(dateText = "CHANGED")
            for (draft in HeadroomDraft.entries) {
                val actual = session.paramsFor(draft.name)
                assertEquals(expected.copy(filmRender = render.copy(
                    halation = render.halation.copy(headroomEv = draft.ev),
                )), actual)
                assertEquals("TEST", actual.camera.filmEdge.renderDateText)
                assertEquals("800T", actual.camera.filmEdge.edgeText)
            }
            state.halationHeadroomEv = 2.75f
            state.filmEdge = state.filmEdge.copy(dateText = "TEST")
        }
    }

    @Test fun threeRendersOneSourceNoEditUntilExplicitApply() {
        mount()
        compose.waitForIdle()
        assertTrue(inputs.isEmpty())
        open()
        assertEquals(1, inputs.size)
        assertThrows(IllegalStateException::class.java) { inputs.single().acquireDataLease() }
        assertEquals(listOf(0f, 1f, 4f), requests.map { it.filmRender.halation.headroomEv })
        val base = requests.first()
        assertEquals(CINESTILL_800T, base.filmProfile)
        assertEquals("kodak_2383", base.printProfile)
        assertTrue(base.io.scanFilm)
        assertFalse(base.filmRender.grain.active)
        assertEquals(.6f, base.filmRender.halation.halationAmount)
        assertEquals(STOCK_PREVIEW_EDGE, base.settings.previewMaxSize)
        for (p in requests) {
            val h = p.filmRender.halation
            assertEquals(base, p.copy(filmRender = p.filmRender.copy(halation = h.copy(headroomEv = 0f))))
        }
        tile(R.string.sp_800t_ev_soft).assertIsSelected()
        repeat(3) {
            tile(R.string.sp_800t_ev_default).performClick()
            tile(R.string.sp_800t_ev_recorded).performClick()
        }
        tile(R.string.sp_800t_ev_recorded).assertIsSelected()
        assertEquals(3, requests.size)
        assertTrue(applied.isEmpty())
        assertEquals(2.75f, state.halationHeadroomEv)
        apply(0).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(0f), applied)
        assertEquals(0f, state.halationHeadroomEv)
        assertEquals(.6f, state.halHalationAmount)
        assertEquals(.44f, state.halScatterAmount)
        assertTrue(state.grainActive)
        assertTrue(state.balanceToFilmStock)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun compactCancelAndSameUriRebindKeepCustomHeadroom() {
        mount()
        open()
        tile(R.string.sp_800t_ev_default).performScrollTo().performClick()
        label(R.string.editor_cancel).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(2.75f, state.halationHeadroomEv)
        open()
        assertEquals(2, inputs.size)
        compose.runOnIdle { epoch.value = Any() }
        compose.waitForIdle()
        tile(R.string.sp_800t_ev_soft).assertDoesNotExist()
        assertEquals(2.75f, state.halationHeadroomEv)
        assertTrue(applied.isEmpty())
    }

    @Test fun revocationBeforeTheNextCompositionRejectsTheApplyEvent() {
        mount()
        open()
        compose.runOnIdle { valid = false }
        apply(1).performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(applied.isEmpty())
        assertEquals(2.75f, state.halationHeadroomEv)
        assertEquals(3, requests.size)
    }

    @Test fun anUnavailableOptionNeverUsesTheWrongImage() {
        mount(fail = HeadroomDraft.SOFT)
        open()
        apply(1).assertIsNotEnabled()
        label(R.string.sp_800t_proof_failed).assertExists()
        tile(R.string.sp_800t_ev_default).performClick()
        apply(4).assertIsEnabled()
        assertTrue(applied.isEmpty())
    }

    @Test fun pauseClosesTheInFlightSourceWithoutWaitingForAFrameOrReopening() {
        mount(hold = true)
        open()
        assertEquals(1, requests.size)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
            compose.mainClock.advanceTimeBy(1, ignoreFrameDuration = true)
            compose.runOnUiThread {
                assertThrows(IllegalStateException::class.java) { inputs.single().acquireDataLease() }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        label(R.string.editor_cancel).assertDoesNotExist()
        assertEquals(1, requests.size)
        assertTrue(applied.isEmpty())
    }
}

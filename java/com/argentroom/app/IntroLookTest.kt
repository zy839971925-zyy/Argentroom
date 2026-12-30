// Argentroom · production controls in the first-light rehearsal. GPLv3.
// These replace checks on the removed illustration's synthetic colour matrices.
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.settings.StartScreen
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.settings.WelcomeFlow
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpText
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IntroLookTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val calls = mutableListOf<String>()
    private fun text(id: Int) = compose.onNodeWithText(res.getString(id))
    private fun label(name: String) = compose.onNodeWithTag("first_light.$name")

    @Before fun bind() = SpText.bind(res)

    private fun mount(
        font: Float = 1f, camera: Boolean = true, canOpen: Boolean = true,
        reduce: Boolean = true, style: StudioStyle = StudioStyle.GLASS,
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, font),
                LocalSpReduceMotion provides reduce,
            ) {
                SpektraTheme(dark = false, dynamicColor = false, studioStyle = style) {
                    WelcomeFlow(
                        onFinish = { calls.add("finish") },
                        onPick = if (canOpen) ({ calls.add("pick") }) else null,
                        onCamera = if (camera && canOpen) ({ calls.add("camera") }) else null,
                    )
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(res.getString(R.string.guide_neon))
                .fetchSemanticsNodes().size == 1
        }
        compose.waitForIdle()
        assertTrue("The demo must not launch anything on entry", calls.isEmpty())
    }

    private fun proof(name: String) {
        if (System.getenv("ARGENTROOM_DESK_PROOFS") != "1") return
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/reports/desk-proofs").apply { mkdirs() }
        dir.resolve("guide-$name.png").outputStream().use { out ->
            check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    }

    @Test fun platesAreRegisteredButNotTheSameExposure() {
        val options = BitmapFactory.Options().apply { inScaled = false }
        val original = BitmapFactory.decodeResource(res, R.drawable.guide_harbour, options)!!
        val film = BitmapFactory.decodeResource(res, R.drawable.guide_harbour_800t, options)!!
        try {
            assertEquals(542, original.width)
            assertEquals(509, original.height)
            assertEquals(original.width, film.width)
            assertEquals(original.height, film.height)
            assertFalse(original.sameAs(film))
            assertTrue(original.allocationByteCount + film.allocationByteCount < 3 * 1024 * 1024)
        } finally {
            original.recycle()
            film.recycle()
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    fun compareAndExportAreLiveButNeverTouchAnyPhotoOrFile() {
        mount(reduce = false)
        label("primary").assertIsDisplayed()
        label("camera").assertIsDisplayed()
        text(R.string.sp_stage_film).assertIsSelected()
        proof("zh-film")
        val frame = label("frame").fetchSemanticsNode().boundsInRoot
        val pages = label("pages").fetchSemanticsNode().boundsInRoot
        fun registered() {
            assertEquals(frame, label("frame").fetchSemanticsNode().boundsInRoot)
            assertEquals(pages, label("pages").fetchSemanticsNode().boundsInRoot)
        }
        val film = label("frame").captureToImage().asAndroidBitmap()
        text(R.string.sp_state_original).performClick().assertIsSelected()
        compose.waitForIdle()
        assertFalse(film.sameAs(label("frame").captureToImage().asAndroidBitmap()))
        compose.onNodeWithText("Velvia 50").performClick().assertIsSelected()
        text(R.string.lab_proof_show).performClick().assertIsSelected()
        val wipe = compose.onNodeWithContentDescription(res.getString(R.string.tool_viewer_compare_desc))
        wipe.assertIsDisplayed().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.39f)) }
        assertEquals(.39f, wipe.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .0001f)
        registered()
        proof("zh-compare")
        text(R.string.sp_export).performClick().assertIsSelected()
        label("format").assertIsDisplayed()
        registered()
        proof("zh-export")
        text(R.string.tool_export_format_jpeg).performClick()
        text(R.string.tool_export_format_png).performClick()
        text(R.string.guide_png).assertIsDisplayed()
        registered()
        assertTrue(calls.isEmpty())
        label("primary").performClick()
        assertEquals(listOf("pick"), calls)
    }

    @Test fun skipDoesNotAskForCameraOrSelectAnImage() {
        mount()
        proof("en-film")
        text(R.string.screen_welcome_skip).assertIsDisplayed().performClick()
        assertEquals(listOf("finish"), calls)
    }

    @Test fun incomingOrReplayedGuideCannotOverrideThePhoto() {
        mount(canOpen = false)
        label("camera").assertDoesNotExist()
        text(R.string.editor_open_photo).assertDoesNotExist()
        repeat(2) { label("primary").performClick() }
        assertTrue(calls.isEmpty())
        text(R.string.sp_export).assertIsSelected()
        label("primary").performClick()
        assertEquals(listOf("finish"), calls)
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h600dp-port-mdpi")
    fun largeTypeKeepsAWorkingShortcutWithoutCameraHardware() {
        mount(camera = false, font = 1.75f, style = StudioStyle.MATERIAL)
        label("camera").assertDoesNotExist()
        label("primary").assertIsDisplayed().assertHasClickAction()
        proof("large-type")
        val pages = label("pages").getUnclippedBoundsInRoot()
        val last = text(R.string.sp_export).getUnclippedBoundsInRoot()
        assertTrue("Last lesson should fit before scrolling", last.right.value <= pages.right.value + 1f)
        val explanation = label("explanation").getUnclippedBoundsInRoot()
        val primary = label("primary").getUnclippedBoundsInRoot()
        assertTrue("Instructions should clear the pinned button", explanation.bottom <= primary.top)
        val selector = label("stock").getUnclippedBoundsInRoot()
        assertTrue("Both film choices should be in view", selector.bottom.value <= primary.top.value - 8f)
        text(R.string.sp_export).performClick()
        label("format").performScrollTo().assertIsDisplayed()
        label("primary").assertIsDisplayed().performClick()
        assertEquals(listOf("pick"), calls)
    }

    @Test
    @Config(qualifiers = "en-rUS-w844dp-h390dp-land-mdpi")
    fun shortLandscapeCanStartTheCameraWithoutFinishingAForcedTour() {
        mount()
        proof("landscape")
        label("frame").assertIsDisplayed()
        label("camera").assertIsDisplayed().performClick()
        assertEquals(listOf("camera"), calls)
    }

    @Test
    fun firstRunAllowsChoosingStartupScreenWithoutMovingThePlate() {
        var chosen by mutableStateOf(StartScreen.LIBRARY)
        val picked = mutableListOf<StartScreen>()
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalSpReduceMotion provides true,
            ) {
                SpektraTheme(dark = false, dynamicColor = false, studioStyle = StudioStyle.MATERIAL) {
                    WelcomeFlow(
                        onFinish = { calls.add("finish") },
                        onPick = { calls.add("pick") },
                        onCamera = { calls.add("camera") },
                        startScreen = chosen,
                        onStartScreen = { chosen = it; picked += it },
                    )
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(res.getString(R.string.guide_neon))
                .fetchSemanticsNodes().size == 1
        }
        compose.waitForIdle()
        val frame = label("frame").fetchSemanticsNode().boundsInRoot
        val pages = label("pages").fetchSemanticsNode().boundsInRoot
        label("start_screen").performScrollTo().assertIsDisplayed()
        compose.onNode(
            hasText(res.getString(R.string.start_screen_camera)) and
                hasAnyAncestor(hasTestTag("first_light.start_screen")),
        ).performClick().assertIsSelected()
        assertEquals(listOf(StartScreen.CAMERA), picked)
        assertEquals(frame, label("frame").fetchSemanticsNode().boundsInRoot)
        assertEquals(pages, label("pages").fetchSemanticsNode().boundsInRoot)
        text(R.string.sp_export).performClick().assertIsSelected()
        assertEquals(frame, label("frame").fetchSemanticsNode().boundsInRoot)
        assertEquals(pages, label("pages").fetchSemanticsNode().boundsInRoot)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The host supplies small fixtures, not a sensor, real file provider or gallery. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
class SpCameraInspectionUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val proofs get() = File("build/reports/desk-proofs").takeIf {
        System.getenv("ARGENTROOM_DESK_PROOFS") == "1"
    }
    private val sample by lazy {
        (proofs?.resolve("source.png")?.takeIf(File::isFile)?.let { BitmapFactory.decodeFile(it.path) }
            ?: Bitmap.createBitmap(90, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }).asImageBitmap()
    }
    private val shot = SpCameraShot(
        7L, Uri.parse("content://camera/original/7.dng"), "7.dng", "CineStill 800T",
        SpShotPhase.WAITING, latent = null, developed = null, resultUri = null,
    )
    private var frame by mutableStateOf(shot)
    private var live: SpCameraShot? = null
    private val opened = mutableListOf<Uri>()
    private var closed = false

    private fun mount(initial: SpCameraShot, scale: Float = 1f, reduce: Boolean = true) {
        frame = initial
        live = initial
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSpReduceMotion provides reduce,
                    LocalDensity provides Density(1f, scale),
                ) {
                    Box(Modifier.fillMaxSize().background(SpStyle.canvas)) {
                        CameraLightbox(
                            frame, reduce, onClose = { closed = true },
                            onEditOriginal = { reviewed -> reviewed.reviewOriginalIfCurrent(live)?.let { opened.add(it) } },
                        )
                    }
                }
            }
        }
    }

    private fun control(id: Int) = compose.onNodeWithText(app.getString(id))
    private fun status(id: Int) = control(id).assertIsDisplayed().assert(
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
    )
    private fun capture(name: String) {
        val dir = proofs ?: return
        dir.mkdirs()
        val img = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "camera-proof-$name.png").outputStream().use { assertTrue(img.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun queuedOriginalWaitsAndACompletedPrintCanLackAThumbnail() {
        mount(shot.copy(latent = sample), reduce = false)
        val edit = control(R.string.camera_proof_edit)
        status(R.string.camera_proof_waiting)
        edit.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { frame = frame.copy(phase = SpShotPhase.DEVELOPING) }
        status(R.string.camera_proof_developing)
        edit.assertIsNotEnabled()
        compose.runOnIdle { frame = frame.copy(phase = SpShotPhase.DONE); live = frame }
        status(R.string.camera_proof_no_preview)
        control(R.string.camera_drive_camera_thumb).assertIsSelected()
        control(R.string.camera_drive_print_thumb).assertIsNotEnabled()
        edit.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(shot.original), opened) }
    }

    @Test fun aDevelopedFrameStillEditsOnlyItsOwnOriginalEvenIfTheRollChangesFirst() {
        val print = Uri.parse("content://media/print/77")
        mount(shot.copy(phase = SpShotPhase.DONE, latent = sample, developed = sample, resultUri = print))
        status(R.string.camera_proof_ready)
        control(R.string.camera_drive_print_thumb).assertIsSelected()
        val edit = control(R.string.camera_proof_edit)
        for (other in listOf(null, frame.copy(id = 8), frame.copy(original = print),
            frame.copy(phase = SpShotPhase.WAITING), frame.copy(phase = SpShotPhase.RETAIN_FAILED))) {
            compose.runOnIdle { live = other }
            edit.performClick()
        }
        compose.runOnIdle {
            assertTrue(opened.isEmpty())
            live = frame
        }
        edit.performClick()
        compose.runOnIdle { assertEquals(listOf(shot.original), opened) }
        compose.onNodeWithContentDescription(app.getString(R.string.spcam_back)).performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun theMessageSurvivesTheNoticeAndEditingIsAvailableAfterFailureOrCancellation() {
        mount(shot.copy(phase = SpShotPhase.FAILED, latent = sample, failed = true), scale = 1.6f)
        compose.mainClock.advanceTimeBy(3_500)
        status(R.string.camera_proof_failed)
        control(R.string.camera_drive_print_thumb).assertIsNotEnabled()
        val edit = control(R.string.camera_proof_edit)
        edit.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        capture("failed")
        edit.performClick()
        compose.runOnIdle {
            assertEquals(listOf(shot.original), opened)
            frame = frame.copy(phase = SpShotPhase.RETAIN_FAILED)
        }
        edit.assertDoesNotExist()
        assertNull(frame.reviewOriginalIfCurrent(frame))
    }

    @Test @Config(qualifiers = "de-w600dp-h320dp-land-mdpi")
    fun aPrivateCaptureReportsRecipeFallbackInLargeLandscapeText() {
        mount(shot.copy(phase = SpShotPhase.APP_ONLY, latent = sample), scale = 1.6f)
        status(R.string.camera_proof_private)
        compose.runOnIdle { frame = frame.copy(failed = true); live = frame }
        status(R.string.camera_proof_partial)
        val thumb = compose.onNodeWithContentDescription(app.getString(R.string.camera_drive_camera_thumb))
        thumb.assertIsDisplayed().assertHeightIsAtLeast(60.dp)
        control(R.string.camera_drive_camera_thumb).assertIsDisplayed().assertIsSelected()
        capture("private")
        control(R.string.camera_proof_edit).assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf(shot.original), opened) }
    }

    @Test fun thumbnailTapReviewsOnlyPendingPixelsAndNeverAutoOpensWhenDevelopmentFinishes() {
        var inspections = 0
        var taps = 0
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                LatestShot(
                    shot = frame, waiting = if (frame.phase.inProgress) 1 else 0, progress = null,
                    rotation = 0f, reduceMotion = true, modifier = Modifier,
                    onInspect = if (frame.latent != null) ({ inspections++ }) else null,
                    onClick = { taps++ },
                )
            }
        }
        val button = compose.onNodeWithContentDescription(app.getString(R.string.spcam_latest))
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            app.getString(R.string.camera_proof_waiting))).performClick()
        compose.runOnIdle {
            assertEquals(0, inspections)
            assertEquals(1, taps) // The caller explains an unavailable preview.
            frame = shot.copy(phase = SpShotPhase.DEVELOPING, latent = sample)
        }
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            app.getString(R.string.camera_proof_developing))).performClick()
        compose.runOnIdle {
            assertEquals(1, inspections)
            assertEquals(1, taps)
            frame = frame.copy(phase = SpShotPhase.APP_ONLY)
        }
        compose.runOnIdle { assertEquals(1, taps) }
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            app.getString(R.string.camera_proof_private))).performClick()
        compose.runOnIdle {
            assertEquals(1, inspections)
            assertEquals(2, taps)
        }
    }

    @Test fun reviewingOneShotDoesNotHideFailureOfAnOlderShotOrTemporaryRecovery() {
        val other = shot.copy(id = 8)
        val notices = RollNotices(listOf(shot, other))
        val failed = shot.copy(phase = SpShotPhase.FAILED, failed = true)
        assertNull(notices.read(listOf(failed, other), reviewedId = shot.id))
        assertNull(notices.read(listOf(failed, other)))
        val interrupted = other.copy(phase = SpShotPhase.RETAIN_FAILED)
        assertEquals(R.string.studio_camera_original_failed,
            notices.read(listOf(failed, interrupted), reviewedId = other.id))
        val pair = RollNotices(listOf(shot, other))
        assertEquals(R.string.spcam_develop_failed,
            pair.read(listOf(failed, other.copy(phase = SpShotPhase.DONE)), reviewedId = other.id))
    }
}

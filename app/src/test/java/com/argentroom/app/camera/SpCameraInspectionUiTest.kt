// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.export.BatchExportSource
import com.argentroom.app.export.ownEditFor
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.source.SourceKind
import kotlinx.coroutines.runBlocking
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

    @Test fun missingExplicitRawClearlyShowsTheUnprintedCompanionAndLateRawReplacesOnlyEditorTarget() {
        val jpeg=shot.copy(original=Uri.parse("content://camera/original/7.jpg"),name="7.jpg",
            phase=SpShotPhase.FAILED,failed=true,rawUnavailable=true,latent=sample)
        mount(jpeg,scale=2f)
        status(R.string.camera_raw_companion_kept)
        assertEquals(R.string.camera_raw_companion_kept,RollNotices(emptyList()).read(listOf(jpeg)))
        control(R.string.camera_proof_edit).assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(listOf(jpeg.original),opened)
            frame=jpeg.copy(original=shot.original,name=shot.name,rawUnavailable=false,retainOnlyRaw=true)
            live=frame
        }
        status(R.string.camera_proof_raw_retained)
        control(R.string.camera_proof_edit).assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(jpeg.original,shot.original),opened) }
        capture("strict-raw-companion")
    }

    @Test fun publishedPrintWithoutItsExactSidecarRemainsPublishedButShowsAWarning() {
        val result = Uri.parse("content://media/external/images/media/205")
        val saved = shot.published(result, sample, shot.original)
        assertEquals(SpShotPhase.DONE, saved.phase)
        assertFalse(saved.failed)
        assertEquals(R.string.camera_proof_ready, saved.reviewStatus())
        val missing = shot.published(result, sample, null)
        val different = shot.published(result, sample, Uri.parse("content://camera/original/8.dng"))
        for (partial in listOf(missing, different)) {
            assertEquals(SpShotPhase.DONE, partial.phase)
            assertEquals(result, partial.resultUri)
            assertEquals(shot.original, partial.reviewOriginalIfCurrent(partial))
            assertEquals(R.string.camera_proof_partial, partial.reviewStatus())
            assertEquals(R.string.studio_camera_recipe_failed, RollNotices(listOf(shot)).read(listOf(partial)))
        }
        mount(missing)
        status(R.string.camera_proof_partial)
    }

    @Test fun aFreshRollListsPrivateOriginalsButDoesNotDecodeOrRevealThePreviousImage() {
        bindCameraTestProviders(app)
        val first = SpCameraStorage.newCapture(app, 1714356000000)
        val staged = SpCameraStorage.newCapture(app, 1714356001000)
        val second = SpCameraStorage.newCapture(app, 1714356002000)
        first.jpeg.writeBytes(byteArrayOf(41))
        val jpeg = first.keepOriginal(false)
        try {
            staged.jpeg.writeBytes(byteArrayOf(42))
            second.dng.writeBytes(byteArrayOf(43))
            val raw = second.keepOriginal(true)
            try {
                val expected = listOf(raw, jpeg).map { SpCameraStorage.uriFor(app, it) }
                var result: List<Uri> = emptyList()
                compose.setContent {
                    val recent = rememberCameraRoll()
                    androidx.compose.runtime.SideEffect { result = recent }
                    SpektraTheme(dark = true, dynamicColor = false) {
                        LatestShot(
                            shot = null, hasPrevious = recent.isNotEmpty(), waiting = 0, progress = null,
                            rotation = 0f, reduceMotion = true, modifier = Modifier,
                        ) { recent.firstOrNull()?.let(opened::add) }
                    }
                }
                compose.waitUntil(10_000L) { result.isNotEmpty() }
                compose.runOnIdle { assertEquals(expected, result) }
                compose.onNodeWithContentDescription(app.getString(R.string.spcam_latest)).assert(
                    SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, app.getString(R.string.camera_gallery_archive)),
                ).performClick()
                compose.runOnIdle { assertEquals(listOf(expected.first()), opened) }
            } finally {
                raw.delete()
            }
        } finally {
            jpeg.delete()
            listOf(first, second, staged).forEach { it.discard() }
        }
    }

    @Test fun guardedRawUsesSameMeterOnReopenAndNeverAddsFilmEv() {
        val jpeg = File.createTempFile("paired", ".jpg", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(118, 118, 118))
            jpeg.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            bitmap.recycle()
            val profiles = listOf("kodak_portra_400", "kodak_portra_endura")
            val edit = ownEditFor(null, profiles) { state, _ ->
                state.filmProfile = profiles.first()
                state.printProfile = profiles.last()
                state.autoExposure = true
                state.autoExposureMethod = "center_weighted"
            }
            val plan = CameraDevelopPlan(edit, false)
            plan.decoded(edit.state, 4f / 3f)
            val bytes = java.nio.ByteBuffer.allocateDirect(12).order(java.nio.ByteOrder.nativeOrder())
            bytes.asFloatBuffer().put(floatArrayOf(.01f, .01f, .01f))
            com.argentroom.engine.LinearImage(bytes, 1, 1).use { image ->
                checkCameraRawMeter(edit.state, image, jpeg) {
                    if (it.camera.autoExposureMethod == "center") 3.9638 else 2.0240
                }
                val recorded = ParamsState()
                Presets.decode(Presets.parseImportJson(plan.recipeJson()), recorded)
                assertEquals("center", recorded.autoExposureMethod)
                assertEquals(0f, recorded.exposureCompensationEv, 0f)
                checkCameraRawMeter(recorded, image, jpeg) { throw AssertionError("metered twice") }
                assertEquals("center", recorded.toParams().camera.autoExposureMethod)
            }
        } finally {
            jpeg.delete()
        }
    }

    @Test fun rawFailureAndJpegFallbackShareOneLookAndTheSidecarRecordsActualDimensions() {
        val raw = BatchExportSource(shot.original, "7.dng", SourceKind.RAW)
        val jpg = BatchExportSource(Uri.parse("content://camera/capture/7.jpg"), "7.jpg", SourceKind.PHOTO)
        val profiles = listOf("cinestill_800t", "kodak_2383")
        var reads = 0
        var selectedPaper = profiles.last()
        val edit = ownEditFor(null, profiles) { state, _ ->
            reads++
            state.filmProfile = profiles.first()
            state.printProfile = selectedPaper
            state.exposureCompensationEv = .75f
            state.creativeWbTint = -9f
            applyCameraFilmFormat(state, 4f / 3f, true)
        }
        val plan = CameraDevelopPlan(edit, square = true)
        val first = runBlocking { plan.source.editFor(raw) }
        selectedPaper = "different_paper"
        val fallback = runBlocking { plan.source.editFor(jpg) }
        assertSame(first, fallback)
        assertEquals(.75f to .75f, first.state.cropSize)
        plan.decoded(fallback.state, 2f / 3f)
        val recorded = ParamsState()
        Presets.decode(Presets.parseImportJson(plan.recipeJson()), recorded)
        assertEquals(1, reads)
        assertEquals("kodak_2383", recorded.printProfile)
        assertEquals(-9f, recorded.creativeWbTint)
        assertEquals(2f / 3f, recorded.cropSize.first, .00001f)
        assertEquals(Presets.toJsonString(fallback.state), Presets.toJsonString(recorded))
    }

    @Test fun thumbnailShortTapUsesPreviewAndLongPressReviewNeverAutoOpensAnEditor() {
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
        button.performClick()
        compose.runOnIdle {
            assertEquals(0, inspections); assertEquals(1, taps)
            frame = shot.copy(phase = SpShotPhase.DEVELOPING, latent = sample)
        }
        button.performClick()
        compose.runOnIdle { assertEquals(0, inspections); assertEquals(2, taps) }
        button.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, inspections); assertEquals(2, taps)
            frame = frame.copy(phase = SpShotPhase.DONE, resultUri = Uri.parse("content://media/external/images/media/55"))
        }
        compose.runOnIdle { assertEquals(2, taps) }
        val actions=button.fetchSemanticsNode().config
        assertEquals(app.getString(R.string.camera_latest_edit_original),actions[SemanticsActions.OnClick].label)
        assertEquals(app.getString(R.string.camera_drive_inspect),actions[SemanticsActions.OnLongClick].label)
        button.performClick()
        compose.runOnIdle { assertEquals(1, inspections); assertEquals(3, taps) }
        button.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(2, inspections); assertEquals(3, taps) }
    }

    @Test fun pendingOriginalNoticeIsPersistentCancellableAndLeavesShutterReachableAtLargeType(){
        var waiting by mutableStateOf(true)
        var canceled=0;var shots=0;var opens=0
        fun cancel(){waiting=false;canceled++}
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    Box(Modifier.fillMaxSize().background(SpStyle.canvas)){
                        LatestShot(shot.copy(phase=SpShotPhase.DEVELOPING,latent=sample),waiting=1,progress=.33f,
                            rotation=0f,reduceMotion=true,modifier=Modifier.align(Alignment.BottomStart).padding(8.dp),
                            awaitingEditor=waiting,onClick={if(waiting)cancel()else{opens++;waiting=true}})
                        Box(Modifier.align(Alignment.BottomCenter).padding(8.dp)){
                            Shutter(true,false,0,true){shots++}
                        }
                        if(waiting)CameraEditorWaitNotice(Modifier.align(Alignment.Center).padding(8.dp),::cancel)
                    }
                }
            }
        }
        val thumb=compose.onNodeWithContentDescription(app.getString(R.string.spcam_latest))
        val shutter=compose.onNodeWithContentDescription(app.getString(R.string.spcam_shutter))
        val text=control(R.string.camera_latest_edit_waiting)
        val cancel=control(R.string.camera_latest_edit_cancel)
        text.assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion,LiveRegionMode.Polite))
        cancel.assertIsDisplayed()
        assertEquals(app.getString(R.string.camera_latest_edit_cancel),thumb.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        shutter.assertIsEnabled().performTouchInput{click()}
        compose.runOnIdle{assertEquals(1,shots);assertTrue(waiting)}
        capture("editor-wait-large")
        cancel.performClick()
        compose.runOnIdle{assertFalse(waiting);assertEquals(1,canceled)}
        text.assertDoesNotExist()
        assertEquals(app.getString(R.string.camera_latest_edit_original),thumb.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        thumb.performClick()
        compose.runOnIdle{assertTrue(waiting);assertEquals(1,opens)}
        thumb.performClick()
        compose.runOnIdle{assertFalse(waiting);assertEquals(2,canceled)}
        text.assertDoesNotExist()
    }

    @Test fun postCaptureHintExplainsDirectEditorAndComparisonAtLargeType() {
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)) {
                    CameraStatus(SpDriveState(),0,null,null,null,0f,false,false,null,null,reviewHint=true)
                }
            }
        }
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        compose.onNodeWithText(app.getString(R.string.camera_drive_inspect_hint)).assertIsDisplayed()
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

    @Test fun experimentalFinderHasImmediateOrdinaryReturnActionWithoutASecondShutter(){
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        var reset=0
        compose.setContent{
            com.argentroom.app.ui.SpektraTheme(dark=true,dynamicColor=false){
                CameraStatus(SpDriveState(),0,null,null,null,0f,false,false,null,null,
                    sourceLabel="RAW",onReturnOrdinary={reset++})
            }
        }
        val ordinary=compose.onNodeWithText(app.getString(R.string.camera_compat_experiments_reset))
        ordinary.assertIsDisplayed().assertHasClickAction().performClick()
        compose.runOnIdle{org.junit.Assert.assertEquals(1,reset)}
    }


    @Test fun failedShutterOffersAnExplicitNextConnectionWithoutTakingAnotherPhoto(){
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        var route by mutableStateOf(false)
        var chooses=0
        val failed=checkNotNull(SpDriveState().issue()).finish(1,null,CameraCaptureFailure.REJECTED)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    CameraStatus(failed,0,null,null,null,0f,false,false,null,null,
                        sourceLabel=if(route)app.getString(R.string.camera_compat_basic_label)else "RAW",
                        failureLabel=if(route)null else app.getString(cameraFailureLabel(failed.failure)),
                        connectionAction=if(route)R.string.camera_compat_retry_raw else R.string.camera_compat_try_jpeg,
                        onConnectionAction={route=!route;chooses++})
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.camera_compat_try_jpeg)).assertIsDisplayed().performClick()
        compose.runOnIdle{assertTrue(route);assertEquals(1,chooses)}
        compose.onNodeWithText(app.getString(R.string.camera_compat_retry_raw)).assertIsDisplayed().performClick()
        compose.runOnIdle{assertFalse(route);assertEquals(2,chooses);assertEquals(1L,failed.serial)}
    }

}

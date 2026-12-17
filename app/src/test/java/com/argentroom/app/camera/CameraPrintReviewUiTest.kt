// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.argentroom.app.AppDispatchers
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.LauncherShortcut
import com.argentroom.app.R
import com.argentroom.app.editor.EditorIncomingImageEffects
import com.argentroom.app.editor.PrintChoice
import com.argentroom.app.editor.enqueuePickedImage
import com.argentroom.app.editor.prepareIncomingImage
import com.argentroom.app.editor.reviewCameraPrint
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.source.LatestSourceMutationGate
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.app.source.SourceMetadata
import com.argentroom.app.source.needsImageOnlyFallback
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Production inbound effect and dialog, real private providers and generated JPEGs.
 * Stops at the editor acquisition boundary. No physical camera or device performance claims. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
class CameraPrintReviewUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var retained: File
    private lateinit var negative: Uri
    private lateinit var print: Uri
    private lateinit var originalSha: ByteArray
    private lateinit var prepared: SharedSourceCopies.Imported
    private val gate = LatestSourceMutationGate()
    private val adopted = mutableListOf<Uri>()
    private val sha get() = MessageDigest.getInstance("SHA-256")

    @Before fun fixture() {
        bindCameraTestProviders(app)
        val files = SpCameraStorage.newCapture(app, 1725123456789)
        val proof = File(File(app.filesDir, SharedSourceCopies.DIR), "fixture.jpg")
        proof.parentFile!!.mkdirs()
        fun jpeg(file: File, ink: Int) {
            val image = Bitmap.createBitmap(IntArray(240 * 160) {
                if (it % 240 in (it / 240)..(it / 240 + 36)) Color.WHITE else ink
            }, 240, 160, Bitmap.Config.ARGB_8888)
            try {
                file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            } finally {
                image.recycle()
            }
        }
        jpeg(files.jpeg, Color.DKGRAY)
        jpeg(proof, Color.rgb(24, 112, 108))
        retained = files.keepOriginal(false)
        originalSha = sha.digest(retained.readBytes())
        negative = SpCameraStorage.uriFor(app, retained)
        print = FileProvider.getUriForFile(app, SharedSourceCopies.authority(app), proof)
        val recipe = Presets.toJsonString(ParamsState().apply { exposureCompensationEv = .5f })
        assertTrue(Recipes.saveJson(app, checkNotNull(Recipes.keyFor(negative)), recipe, retained.name))
        val ledger = CameraPrintLedger(app)
        val record = checkNotNull(ledger.prepare(
            negative, recipe, proof.length(), ExportCache.hex(sha.digest(proof.readBytes())),
        ))
        assertTrue(ledger.seal(record, negative))
        prepared = prepareIncomingImage(app, print, preferOriginal = true) { true }
        assertEquals(CameraPrintMatch(negative), prepared.cameraPrint)
    }

    @After fun releaseImport() { SharedSourceCopies.pendingImport.value = null }

    private fun recordPrint(name: String, target: SemanticsNodeInteraction) {
        if (System.getenv("ARGENTROOM_DESK_PROOFS") != "1") return
        val image = target.captureToImage().asAndroidBitmap()
        val dir = File("build/reports/desk-proofs").also { it.mkdirs() }
        File(dir, "print-$name.png").outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private var returned = 0
    private fun mount(
        scale: Float = 1f,
        origin: SharedSourceCopies.Origin? = SharedSourceCopies.Origin.INBOUND,
    ) {
        if (origin != null) {
            SharedSourceCopies.pendingImport.value = SharedSourceCopies.PendingImport(
                gate.begin(), CompletableDeferred(prepared), origin,
            )
        } else {
            checkNotNull(SharedSourceCopies.pendingImport.value)
        }
        // Android's popup and dialog roots get density from the host configuration.
        // A LocalDensity override alone can leave the floated content at 1x.
        RuntimeEnvironment.setFontScale(scale)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                    EditorIncomingImageEffects(
                        incomingImageIntent = remember { mutableStateOf<Intent?>(null) },
                        launcherShortcut = remember { mutableStateOf<LauncherShortcut?>(null) },
                        ctx = app,
                        dispatchers = remember { AppDispatchers() },
                        sourceMutationGate = gate,
                        photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {},
                        adoptIncomingImage = { uri, _, _, copy -> assertNull(copy); adopted.add(uri) },
                        setStatus = { fail(it) },
                        onCloseLibraryPrint = { ++returned },
                        openUnlabelledPhotoPick = { _, _ -> fail("not an unlabelled photo") },
                    )
                }
            }
        }
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithContentDescription(app.getString(R.string.camera_drive_print_thumb))
                .fetchSemanticsNodes().size == 1
        }
        assertTrue(adopted.isEmpty())
    }

    private fun row(id: Int) = compose.onNodeWithText(app.getString(id))
    private fun click(id: Int) {
        row(id).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    }

    private fun settled() {
        compose.waitUntil(10_000L) { SharedSourceCopies.pendingImport.value == null }
        compose.waitForIdle()
        compose.onNode(isDialog()).assertDoesNotExist()
        if (retained.exists()) assertArrayEquals(originalSha, sha.digest(retained.readBytes()))
    }

    @Test fun editAdoptsTheVerifiedOriginalOnlyAfterTheUserAccepts() {
        mount()
        row(R.string.camera_print_linked).assertIsDisplayed()
        recordPrint("review", compose.onNode(isDialog()))
        click(R.string.camera_proof_edit)
        settled()
        assertEquals(listOf(negative), adopted)
    }

    @Test fun aLargeTypeExplicitNewImageUsesThePrintAndNotItsNegative() {
        enqueuePickedImage(app, AppDispatchers(), gate, print, imageOnly = true)
        assertEquals(SharedSourceCopies.Origin.PHOTO_PICKER, SharedSourceCopies.pendingImport.value?.origin)
        mount(1.8f, origin = null)
        row(R.string.spcam_back).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_print_new), useUnmergedTree = true)
            .assertHeightIsAtLeast(28.dp)
        recordPrint("new-large", compose.onNode(isDialog()))
        click(R.string.camera_print_new)
        settled()
        assertEquals(listOf(print), adopted)
    }

    @Test fun disappearingOriginalWhileReviewingNeverDevelopsThePrintByDefault() {
        mount()
        assertTrue(retained.delete())
        click(R.string.camera_proof_edit)
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText(app.getString(R.string.camera_print_unlinked))
                .fetchSemanticsNodes().size == 1
        }
        row(R.string.camera_proof_edit).assertDoesNotExist()
        click(R.string.spcam_back)
        settled()
        assertTrue(adopted.isEmpty())
        assertEquals(0, returned)
    }

    @Test fun closingFromGridReturnsToTheGridWithoutAdoptingAnything() {
        mount(origin = SharedSourceCopies.Origin.LIBRARY)
        click(R.string.spcam_back)
        settled()
        assertEquals(1, returned)
        assertTrue(adopted.isEmpty())
    }

    @Test fun aJpegFromTheRawDocumentPickerIsReviewedBeforeItCanReachTheEditor() {
        enqueuePickedImage(app, AppDispatchers(), gate, print, imageOnly = false)
        val pending = checkNotNull(SharedSourceCopies.pendingImport.value)
        assertEquals(SharedSourceCopies.Origin.INBOUND, pending.origin)
        // A cancelled picker must not advance the gate or dismiss another import.
        enqueuePickedImage(app, AppDispatchers(), gate, null, imageOnly = true)
        assertTrue(gate.isCurrent(pending.selection))
        assertTrue(pending === SharedSourceCopies.pendingImport.value)
        mount(origin = null)
        assertTrue(adopted.isEmpty())
        click(R.string.camera_proof_edit)
        settled()
        assertEquals(listOf(negative), adopted)
        assertEquals(0, returned)
    }

    @Test fun imageOnlyFallbackIsNeverUsedForAKnownRawOrAnotherDocument() {
        assertTrue(SourceMetadata("42", null).needsImageOnlyFallback())
        assertTrue(SourceMetadata("42", "application/octet-stream").needsImageOnlyFallback())
        assertFalse(SourceMetadata("camera.dng", null).needsImageOnlyFallback())
        assertFalse(SourceMetadata("42", "image/x-adobe-dng").needsImageOnlyFallback())
        assertFalse(SourceMetadata("negative.TIFF", null).needsImageOnlyFallback())
        assertFalse(SourceMetadata("42", "video/mp4").needsImageOnlyFallback())
        assertFalse(SourceMetadata("42", "application/pdf").needsImageOnlyFallback())
    }

    @Test fun supersededSelectionCannotAdoptEitherFile() {
        mount(origin = SharedSourceCopies.Origin.LIBRARY)
        gate.begin()
        click(R.string.camera_proof_edit)
        settled()
        assertEquals(0, returned)
        assertTrue(adopted.isEmpty())
    }

    @Test fun cancellationDuringVerificationIsNotAnOfferToReapplyFilm() = runBlocking {
        var prompted = 0
        var checks = 0
        val result = reviewCameraPrint(app, prepared, Dispatchers.IO, { ++checks < 5 }) {
            assertTrue(it)
            ++prompted
            PrintChoice.NEGATIVE
        }
        assertNull(result)
        assertEquals(1, prompted)
    }

    @Test fun lightboxCanInspectActualPrintPixelsThenReturnWithoutChangingTheSource() {
        val data = checkNotNull(app.contentResolver.openInputStream(print)).use { it.readBytes() }
        val thumb = checkNotNull(SpCameraDevelop.decodeThumb(app, print, 96))
        assertEquals(96, thumb.width)
        val fingerprint = CameraPrintIdentity(data.size.toLong(), ExportCache.hex(sha.digest(data)))
        val frame = SpCameraShot(
            id = 17L, original = negative, name = retained.name, filmName = "800T",
            phase = SpShotPhase.DONE, latent = thumb, developed = thumb, resultUri = print,
            printIdentity = fingerprint,
        )
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CameraLightbox(frame, reduced = true, onClose = { fail("inspection cannot close the camera") })
            }
        }
        compose.onNodeWithText(app.getString(R.string.camera_proof_input, "JPEG")).assertIsDisplayed()
        fun photo() = compose.onNodeWithContentDescription(app.getString(R.string.camera_drive_print_thumb))
        val detail = app.getString(R.string.camera_proof_pixel)
        val actual = app.getString(R.string.camera_proof_dimensions, 240, 160)
        photo().assertHasClickAction().performClick()
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasStateDescription(actual)).fetchSemanticsNodes().size == 1
        }
        recordPrint("detail", compose.onRoot())
        compose.onNodeWithContentDescription(detail).assertIsDisplayed().performClick()
        photo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.camera_drive_camera_thumb)).performClick()
        compose.onNodeWithContentDescription(app.getString(R.string.camera_drive_camera_thumb))
            .assertHasNoClickAction()
        assertArrayEquals(originalSha, sha.digest(retained.readBytes()))
        assertTrue(adopted.isEmpty())
    }
}

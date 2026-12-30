/* Argentroom — reopening a photograph must not detach the editable negative. GPLv3. */
package com.argentroom.app.camera

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.editor.EditorSession
import com.argentroom.app.editor.prepareIncomingImage
import com.argentroom.app.export.SourceDigests
import com.argentroom.app.export.batchFrameNumber
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FilmBorderGeometry
import com.argentroom.app.look.FrameLook
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.LcPreset
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.settings.forAppExport
import com.argentroom.app.source.AndroidUriGrantBackend
import com.argentroom.app.source.SharedPreferencesSourceRefStore
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.app.source.SourceAccessCoordinator
import com.argentroom.app.source.SourceRestoreResult
import com.argentroom.app.ui.incomingImageUri
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraOriginalContinuityTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun bindProviders() = bindCameraTestProviders(app)

    private fun jpeg(file: File) {
        val colours = intArrayOf(Color.BLACK, Color.RED, Color.DKGRAY, Color.GREEN, Color.LTGRAY, Color.BLUE, Color.WHITE)
        val pixels = IntArray(384 * 288) { i ->
            val x = i % 384
            when {
                i < 384 * 240 -> colours[x * colours.size / 384]
                x % 4 < 2 -> Color.BLACK
                else -> Color.WHITE
            }
        }
        val image = Bitmap.createBitmap(pixels, 384, 288, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        } finally {
            image.recycle()
        }
    }

    private fun hash(uri: Uri) = checkNotNull(app.contentResolver.openInputStream(uri)).use {
        MessageDigest.getInstance("SHA-256").digest(it.readBytes())
    }

    private fun open(uri: Uri): SharedSourceCopies.Imported {
        // Same unflagged ACTION_VIEW as "open original" in the camera roll.
        val intent = Intent(Intent.ACTION_VIEW, uri)
        return prepareIncomingImage(app, checkNotNull(incomingImageUri(intent)), SharedSourceCopies.grantIsPersistable(intent)) { true }
    }

    private fun checkReopen(original: File, state: ParamsState) {
        val originalUri = SpCameraStorage.uriFor(app, original)
        val before = hash(originalUri)
        val key = checkNotNull(Recipes.keyFor(originalUri))
        val snapshot = Presets.toJsonString(state)
        assertTrue(Recipes.saveJson(app, key, snapshot, original.name))
        try {
            val imported = open(originalUri)
            try {
                assertArrayEquals(before, hash(imported.source))
                val newKey = Recipes.keyFor(imported.source)
                assertEquals("same bytes, copied=${imported.copied}, recipe visible=${Recipes.exists(app, newKey)}", key, newKey)
                assertEquals(originalUri, imported.source)
                assertFalse(imported.copied)
                assertFalse(imported.copyFailed)
                // Reconstruct the source coordinator and the editor from persisted state. This
                // does not simulate an OS process kill or exercise the Android JNI library.
                val refStore = SharedPreferencesSourceRefStore(app)
                fun coordinator() = SourceAccessCoordinator(AndroidUriGrantBackend(app), refStore)
                try {
                    val ref = coordinator().acquire(
                        imported.source.toString(), imported.metadata.kind.name, imported.metadata.name,
                    )
                    assertEquals(SourceRestoreResult.Ready(ref), coordinator().restore())
                    val session = EditorSession(null, 0)
                    val restored = session.params
                    restored.previewMaxSize = state.previewMaxSize
                    restored.gpuEngine = state.gpuEngine
                    assertTrue(Recipes.load(app, newKey, restored))
                    assertEquals(snapshot, Presets.toJsonString(restored))
                    val expected = state.toParams().forAppExport(fastNoise = true, fastRender = true)
                    assertEquals(expected, restored.toParams().forAppExport(fastNoise = true, fastRender = true))
                    session.committedSnapshot.value = session.snapshot()
                    restored.exposureCompensationEv += .25f
                    assertNotEquals(snapshot, Presets.toJsonString(restored))
                    assertNotNull(session.undo())
                    assertEquals(snapshot, Presets.toJsonString(restored))
                    assertArrayEquals(before, hash(originalUri))
                } finally {
                    refStore.clear()
                }
            } finally {
                if (imported.copied) SharedSourceCopies.delete(app, imported.source)
            }
        } finally {
            Recipes.delete(app, key)
        }
    }

    @Test fun temporaryAndRetainedCameraFramesMatchTheEditorWithoutTouchingOrdinaryBatches() {
        val files = SpCameraStorage.newCapture(app, 1_720_000_000_000L)
        try {
            jpeg(files.jpeg)
            val temporary = SpCameraStorage.uriFor(app, files.jpeg)
            val before = hash(temporary)
            val digest = SourceDigests.of(app, temporary)?.first
            val frames = listOf(
                FrameSpec(FilmBorder.STRIP_135), FrameSpec(FilmBorder.ROLL_120),
                FrameSpec(FilmBorder.HALF_FRAME), FrameSpec(FilmBorder.ROUGH_FILED),
                // A fixed strip number is irrelevant to the filed edge's shape.
                FrameSpec(FilmBorder.ROUGH_FILED, FrameLook(frameNumber = 9)),
            )
            var reads = 0
            val first = frames.map { frame ->
                val number = batchFrameNumber(app, temporary, frame) { reads++; digest }
                FilmBorderGeometry.layout(frame, 768, 576, number)
            }
            assertEquals(frames.size, reads)
            val retained = files.keepOriginal(false)
            try {
                val retainedUri = SpCameraStorage.uriFor(app, retained)
                assertNotEquals(temporary, retainedUri)
                assertArrayEquals(before, hash(retainedUri))
                val editor = SourceDigests.of(app, retainedUri)?.first
                assertEquals(digest, editor)
                frames.forEachIndexed { index, frame ->
                    val number = FilmBorderGeometry.frameNumberFor(editor)
                    assertEquals(number, batchFrameNumber(app, retainedUri, frame) { editor })
                    assertEquals(FilmBorderGeometry.layout(frame, 768, 576, number), first[index])
                    val ordinary = Uri.parse("content://media/external/images/media/741")
                    assertEquals(
                        FilmBorderGeometry.frameNumberFor(ordinary.toString()),
                        batchFrameNumber(app, ordinary, frame) { error("unexpected read") },
                    )
                }
                for (frame in listOf(
                    FrameSpec.NONE, FrameSpec(FilmBorder.PRINT_WHITE),
                    FrameSpec(FilmBorder.STRIP_135, FrameLook(frameNumber = 9)),
                )) batchFrameNumber(app, retainedUri, frame) { error("unexpected read") }
            } finally {
                retained.delete()
            }
        } finally {
            files.discard()
        }
    }

    @Test fun developedJpegKeepsItsFrameAndFilmWhenOpenedInTheEditor() {
        val files = SpCameraStorage.newCapture(app)
        try {
            jpeg(files.jpeg)
            val settings = AppSettings.from(app)
            runBlocking { withTimeout(15000L) { settings.awaitLoaded() } }
            val shot = SpCameraDevelop.cameraEdit(
                app, SpCameraRecipe("cinestill_800t", SpCameraMetering.HIGHLIGHT_WEIGHTED, 1.25f, square = true),
                listOf("cinestill_800t", "kodak_2383"), settings, captureAspect = 4f / 3f,
            ).state
            assertEquals("cinestill_800t", shot.filmProfile)
            assertTrue(shot.crop)
            val retained = files.keepOriginal(false)
            try {
                checkReopen(retained, shot)
            } finally {
                retained.delete()
            }
        } finally {
            files.discard()
        }
    }

    @Test fun editedReversalFilmKeepsItsWhiteBalanceFinishAndExifWithoutBaking() {
        val files = SpCameraStorage.newCapture(app)
        try {
            jpeg(files.jpeg)
            ExifInterface(files.jpeg).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val retained = files.keepOriginal(false)
            try {
                val state = ParamsState().apply {
                    filmProfile = LcPreset.BASE
                    scanFilm = true
                    filmicLc = true
                    creativeWbTemp = -20f
                    creativeWbTint = 7f
                    grainAmount = .42f
                    scanUnsharpMask = .4f to .9f
                }
                checkReopen(retained, state)
                assertEquals(
                    ExifInterface.ORIENTATION_ROTATE_90,
                    ExifInterface(retained).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1),
                )
            } finally {
                retained.delete()
            }
        } finally {
            files.discard()
        }
    }

    @Test fun onlyRealRetainedFilesBypassTheWorkingCopy() {
        val files = SpCameraStorage.newCapture(app)
        try {
            jpeg(files.jpeg)
            val staged = SpCameraStorage.uriFor(app, files.jpeg)
            assertFalse(SpCameraStorage.isRetainedReference(app, staged))
            val temporary = open(staged)
            try {
                assertTrue(temporary.copied)
                assertArrayEquals(hash(staged), hash(temporary.source))
            } finally {
                if (temporary.copied) SharedSourceCopies.delete(app, temporary.source)
            }
            val retained = files.keepOriginal(false)
            try {
                val original = SpCameraStorage.uriFor(app, retained)
                assertTrue(SpCameraStorage.isRetainedOriginal(app, original))
                for (other in listOf(
                    original.buildUpon().authority("other.camera").build(),
                    original.buildUpon().appendQueryParameter("copy", "1").build(),
                    original.buildUpon().fragment("alias").build(),
                    Uri.withAppendedPath(original, retained.name),
                )) assertFalse(SpCameraStorage.isRetainedReference(app, other))
                retained.writeBytes(byteArrayOf())
                assertFalse(SpCameraStorage.isRetainedOriginal(app, original))
            } finally {
                retained.delete()
            }
            assertFalse(SpCameraStorage.isRetainedOriginal(app, SpCameraStorage.uriFor(app, retained)))
        } finally {
            files.discard()
        }
    }

    @Test fun incompleteShutterRecoversOriginalFilmAndCropWithoutCreatingAPrintOrOverwritingReset() {
        val capture = SpCameraStorage.newCapture(app)
        val profile = "fujifilm_velvia_100"
        val framing = CameraRawFraming(2f, listOf(128 to 96))
        val snap = CameraShotSettings(profile,"kodak_2383",com.argentroom.app.look.ColourIntent.CLASSIC,
            com.argentroom.engine.ColorSpace.SRGB,95,FrameSpec(FilmBorder.STRIP_135),false,true,false,
            rawFraming=framing)
        val recipe = SpCameraRecipe(profile,SpCameraMetering.HIGHLIGHT_WEIGHTED,1.25f,square=false,shotSettings=snap)
        capture.recordShutter(SpCameraDevelop.shutterRequest(recipe,true,false))
        // Self-created 16-bit CFA DNG with real disk bytes and metadata. This
        // verifies retained URI/EXIF/recipe routing, not Android JNI rendering.
        val tags=14
        val mosaic=8+2+12*tags+4
        val b=java.nio.ByteBuffer.allocate(mosaic+128*96*2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put(0x49.toByte()).put(0x49.toByte()).putShort(42.toShort()).putInt(8).putShort(tags.toShort())
        fun tag(id:Int,type:Int,count:Int,value:Int) { b.putShort(id.toShort()).putShort(type.toShort()).putInt(count).putInt(value) }
        tag(256,4,1,128); tag(257,4,1,96); tag(258,3,1,16); tag(259,3,1,1); tag(262,3,1,32803)
        tag(273,4,1,mosaic); tag(274,3,1,6); tag(277,3,1,1); tag(278,4,1,96); tag(279,4,1,128*96*2)
        tag(284,3,1,1); tag(33421,3,2,0x00020002); tag(33422,1,4,0x02010100); tag(50706,1,4,0x00000401)
        b.putInt(0); repeat(128*96) { b.putShort((it%12000).toShort()) }
        capture.dng.writeBytes(b.array())
        val retained = checkNotNull(capture.retainAvailablePrivate(preferRaw=true))
        val uri = SpCameraStorage.uriFor(app,retained)
        val key = checkNotNull(Recipes.keyFor(uri)); val before = hash(uri)
        assertFalse(Recipes.exists(app,key)); assertNull(capture.readQueued())
        assertEquals(uri,open(uri).source)
        val state=ParamsState(); assertTrue(Recipes.load(app,key,state))
        assertEquals(profile,state.filmProfile); assertEquals(1.25f,state.exposureCompensationEv)
        assertTrue(state.crop); assertEquals(.375f,state.cropSize.first,0.001f); assertEquals(.5f,state.cropSize.second,0.001f)
        assertEquals(FilmBorder.STRIP_135,state.cameraOutputFrame?.style)
        assertArrayEquals(before,hash(uri))
        assertNull(CameraPrintLedger(app).latestPublishedForOriginal(uri))
        Recipes.delete(app,key); assertEquals(uri,open(uri).source)
        assertFalse(Recipes.exists(app,key)); assertTrue(Recipes.wasCleared(app,key))
        assertArrayEquals(before,hash(uri))
    }

    @Test fun retainedDngRoutesToItsOwnRecipeWithoutADuplicate() {
        val files = SpCameraStorage.newCapture(app)
        try {
            // Routing only; this eight-byte TIFF header is not a sensor decode test.
            files.dng.writeBytes(byteArrayOf(73, 73, 42, 0, 8, 0, 0, 0))
            val retained = files.keepOriginal(true)
            try {
                checkReopen(retained, ParamsState().apply { exposureCompensationEv = -.75f })
            } finally {
                retained.delete()
            }
        } finally {
            files.discard()
        }
    }
    @Test fun actualBayerSubIfdRestoresCorrectFrozenCropAndRefusesExifOnlyLargerSize(){
        val root=publicDngGeometryFixtures()
        val input=root.resolve("indoor-merged.dng")
        val derivative=File(app.cacheDir,"recovery-exif-only-larger.dng")
        conflictingRecoveryExif(input,derivative)
        // Actual locked AndroidX behavior, not an assumed root IFD selection:
        // generic EXIF pixel dimensions may override the real CFA size.
        val exif=ExifInterface(derivative)
        val oldWidth=exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH,0)
        val oldHeight=exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH,0)
        assertEquals(8192,oldWidth);assertEquals(6144,oldHeight)
        val correct=CameraRawFraming(3.4f,listOf(4048 to 3044),4.67f,true,6)
        val wrong=CameraRawFraming(2f,listOf(8192 to 6144),4.67f,true,6)
        assertTrue(wrong.matchesFullFrame(oldWidth,oldHeight))
        assertTrue(wrong.matchesFocalLength(CameraDngMetadata.read(derivative).focalMm))
        println("AndroidX generic dimensions $oldWidth x $oldHeight contradicted actual LibRaw/RAW IFD; old recovery would crop again.")
        fun recover(source:File,framing:CameraRawFraming,expectedCrop:Boolean){
            val capture=SpCameraStorage.newCapture(app)
            val before=shaGeometry(source)
            val film="fujifilm_velvia_100"
            val snapshot=CameraShotSettings(film,"kodak_2383",com.argentroom.app.look.ColourIntent.CLASSIC,
                com.argentroom.engine.ColorSpace.SRGB,95,FrameSpec(FilmBorder.STRIP_135),false,true,false,rawFraming=framing)
            val recipe=SpCameraRecipe(film,SpCameraMetering.HIGHLIGHT_WEIGHTED,1.25f,square=false,shotSettings=snapshot)
            capture.recordShutter(SpCameraDevelop.shutterRequest(recipe,true,false));source.copyTo(capture.dng)
            val retained=checkNotNull(capture.retainAvailablePrivate(preferRaw=true));val uri=SpCameraStorage.uriFor(app,retained)
            val key=checkNotNull(Recipes.keyFor(uri))
            try{
                assertFalse(Recipes.exists(app,key));assertEquals(uri,open(uri).source)
                val state=ParamsState();assertTrue(Recipes.load(app,key,state));assertEquals(expectedCrop,state.crop)
                if(expectedCrop){assertEquals((3020f/4032f)/3.4f,state.cropSize.first,.00001f);assertEquals(1f/3.4f,state.cropSize.second,.00001f)}
                assertEquals(film,state.filmProfile);assertEquals(1.25f,state.exposureCompensationEv,0f)
                assertEquals(FilmBorder.STRIP_135,state.cameraOutputFrame?.style)
                assertEquals(before,shaGeometry(retained));assertNull(CameraPrintLedger(app).latestPublishedForOriginal(uri))
                val saved=Presets.toJsonString(state);assertEquals(uri,open(uri).source)
                val again=ParamsState();assertTrue(Recipes.load(app,key,again));assertEquals(saved,Presets.toJsonString(again))
                assertEquals(before,shaGeometry(source))
            }finally{Recipes.delete(app,key);retained.delete();capture.discard()}
        }
        try{
            recover(input,correct,true)
            recover(derivative,wrong,false)
            // A real full-size CFA with a contradictory EXIF preview number
            // still preserves the actual admitted frame, never clipping twice.
            recover(derivative,correct,true)
        }finally{derivative.delete()}
    }
}

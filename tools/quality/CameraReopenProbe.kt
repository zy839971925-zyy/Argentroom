// SPDX-License-Identifier: GPL-3.0-only
// Standalone host proof. Deliberately outside app source sets and normal unit tests.
// The I/O boundary is adapted from Argentroom's ExportLocationHandoffTest.
package com.argentroom.app.camera

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.AppDispatchers
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.editor.EditorSession
import com.argentroom.app.editor.EditorSourceLoader
import com.argentroom.app.editor.PrintChoice
import com.argentroom.app.editor.prepareIncomingImage
import com.argentroom.app.editor.reviewCameraPrint
import com.argentroom.app.editor.startEditorExport
import com.argentroom.app.export.*
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.app.render.SingleFlight
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.app.source.SourceKind
import com.argentroom.engine.SpektraEngine
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraReopenProbe {
    @get:Rule(order = -1) val tmp = TemporaryFolder()
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var permission: ManagedActivityResultLauncher<String, Boolean>
    private lateinit var uiScope: CoroutineScope

    @Before fun bindProviders() = bindCameraTestProviders(app)

    // A private simulated MediaStore. No device, network, chooser or personal files.
    private class Rows(app: Application, private val dir: File) : ContentProvider() {
        data class Row(val file: File, val mime: String, var pending: Boolean = true, var name: String? = null)
        val media = linkedMapOf<Uri, Row>()
        private val resolver = shadowOf(app.contentResolver)

        init {
            attachInfo(app, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
            ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, this)
        }

        override fun onCreate() = true
        override fun getType(uri: Uri) = media[uri]?.mime

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            requireNotNull(values)
            check(values.getAsInteger(MediaStore.Images.Media.IS_PENDING) == 1)
            val key = (100 + media.size).toString()
            val dest = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, key)
            val row = Row(File(dir, key), requireNotNull(values.getAsString(MediaStore.Images.Media.MIME_TYPE)))
            media[dest] = row
            resolver.registerOutputStreamSupplier(dest) { check(row.pending); row.file.outputStream() }
            resolver.registerInputStreamSupplier(dest) {
                row.file.inputStream()
            }
            return dest
        }

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ) = MatrixCursor(requireNotNull(projection)).apply {
            // AndroidPendingExportBackend queries the row through
            // MediaStore.setIncludePending. Its query flag does not name
            // a different file. Keep the authority and the whole row path.
            val key = uri.buildUpon().clearQuery().build()
            if (key == MediaStore.Images.Media.EXTERNAL_CONTENT_URI) {
                media.forEach { (id, row) ->
                    if (row.pending) addRow(arrayOf(checkNotNull(id.lastPathSegment).toLong()))
                }
            } else {
                media[key]?.let { r ->
                    addRow(projection.map { col -> when (col) {
                        OpenableColumns.SIZE -> r.file.length()
                        OpenableColumns.DISPLAY_NAME -> r.name ?: "fixture.jpg"
                        MediaStore.Images.Media.IS_PENDING -> if (r.pending) 1 else 0
                        MediaStore.Images.Media.MIME_TYPE -> r.mime
                        MediaStore.Images.Media._ID -> checkNotNull(key.lastPathSegment).toLong()
                        else -> null
                    } }.toTypedArray<Any?>())
                }
            }
        }

        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
        ): Int {
            check(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING) == 0)
            val row = media.getValue(uri)
            check(row.pending && row.file.length() > 0)
            row.name = values.getAsString(MediaStore.Images.Media.DISPLAY_NAME)
            row.pending = false
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            check(media.getValue(uri).pending)
            check(media.remove(uri)!!.file.delete())
            return 1
        }
    }


    /** Non-symmetric for EXIF: neutral, foliage, skin-like swatches, then a step and bars. */
    private fun target(file: File, turn: Int) {
        val tiles = intArrayOf(
            0x101010, 0x272727, 0x474747, 0x787878, 0x959595, 0xc8c8c8, 0xf0f0f0, 0xffffff,
            0x236e40, 0x488624, 0x91a72b, 0x3d5935, 0xc38966, 0x894830, 0xcf7654, 0xeda989,
            0x608ec0, 0x173b90, 0x19b0b5, 0xd4c867, 0xbe3428, 0x782042, 0x31a866, 0xf9ba11,
        )
        val pixels = IntArray(384 * 288) { i ->
            val x = i % 384
            val y = i / 384
            0xff000000.toInt() or when {
                y < 192 -> tiles[x / 48 + 8 * (y / 64)]
                y < 240 -> if (x < 192 + (y - 216) / 8) 0x242424 else 0xdadada
                x / (1 shl ((y - 240) / 12)) % 2 == 0 -> 0x202020
                else -> 0xd0d0d0
            }
        }
        val image = Bitmap.createBitmap(pixels, 384, 288, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        } finally {
            image.recycle()
        }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, turn.toString())
            setAttribute(ExifInterface.TAG_MAKE, "Fixture")
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2001:01:02 03:04:05")
            saveAttributes()
        }
    }

    private data class Capture(
        val film: String, val turn: Int, val shape: Pair<Int, Int>,
        val square: Boolean = false, val lc: Boolean = false,
    )

    private fun digest(file: File) = MessageDigest.getInstance("SHA-256")
        .digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private fun pixels(file: File, shape: Pair<Int, Int>): IntArray {
        val b = checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
        return try {
            assertEquals(shape, b.width to b.height)
            IntArray(b.width * b.height).apply { b.getPixels(this, 0, b.width, 0, 0, b.width, b.height) }
        } finally {
            b.recycle()
        }
    }

    private var serial = 1200L
    private val options = ExportOptions(ExportFormat.JPEG, 94, ExportSize.FULL, 0, "{name}_{film}")
    private class Output(val uri: Uri, val file: File)

    private fun output(rows: Rows, outcome: ExportTerminalOutcome, before: Int): Output {
        if (outcome is ExportTerminalOutcome.Failure) throw outcome.cause
        val done = outcome as ExportTerminalOutcome.Success
        done.bitmap?.recycle()
        val uri = Uri.parse(checkNotNull(done.publishedUri))
        val row = rows.media.getValue(uri)
        assertEquals(before + 1, rows.media.size)
        assertEquals("image/jpeg", row.mime)
        assertFalse(row.pending)
        return Output(uri, row.file)
    }

    /** Same entry used by SpCameraDevelop, minus actual capture, queue and scheduler. */
    private fun develop(
        rows: Rows, engine: SpektraEngine, input: Uri, name: String, source: BatchEditSource,
        prepared: ((Long, String) -> Unit)? = null, decoded: ((ParamsState, Float) -> Unit)? = null,
    ): Output {
        val before = rows.media.size
        val outcome = runBlocking {
            runBatchExport(
                app, engine, listOf(BatchExportSource(input, name, SourceKind.PHOTO, onPrepared = prepared)),
                source, options, false, System.currentTimeMillis(), BatchExportStart(1, name).bind(serial++),
                onImageDecoded = decoded,
            )
        }
        return output(rows, outcome, before)
    }

    /** Call the editor's real single-image export, not the batch path a second time. */
    private fun export(
        rows: Rows, engine: SpektraEngine, input: Uri, name: String,
        edit: BatchPhotoEdit, state: ParamsState,
    ): Output {
        val vm = ExportViewModel()
        val pvm = ExportPresetViewModel(FileExportPresetRepository(File(tmp.root, "presets.json")), Dispatchers.IO)
        val d = AppDispatchers()
        val before = rows.media.size
        val status = mutableListOf<String>()
        val auth = ExportSourceIdentityAuthority.bind(input.toString(), SourceKind.PHOTO, false)
        val loader = EditorSourceLoader(
            app, uiScope, d, state, true, mutableStateOf(input), mutableStateOf(SourceKind.PHOTO),
            mutableStateOf(edit.rotation), DecodedSourceCache(), DecodedSourceCache(),
            SingleFlight<Unit>(), SingleFlight<Unit>(), mutableStateOf(false),
        )
        compose.runOnIdle {
            vm.onAction(ExportAction.SetOptions(options))
            assertEquals(options, vm.current.options)
            startEditorExport(
                d, vm, pvm, app, uiScope, state, engine, true, input, name, auth,
                ExportPresetDocument(), SnackbarHostState(), permission,
                mediaLocationPermissionMissing = { false },
                currentSourceDecodeRequest = loader::currentSourceDecodeRequest,
                checkpointEditorSession = { true }, onSettingsAction = {},
                setStatus = { status.add(it) }, rememberPreset = false,
            )
        }
        val id = checkNotNull(vm.current.runtimeRunId) { "Launch failed: $status" }
        compose.waitUntil(70_000L) {
            (ExportWorkRuntime.state.value as? ExportRuntimeState.Finished)?.runId == id
        }
        val outcome = checkNotNull(ExportWorkRuntime.claimFinished(id))
        val result = output(rows, outcome, before)
        // A cache hit is useful for the user but would not establish rendering parity here.
        check(outcome.renderId > 0) { "A fresh render is required for this proof" }
        println("EDITOR run=$id renderId=${outcome.renderId}")
        return result
    }

    private fun checkFrame(
        root: File, rows: Rows, engine: SpektraEngine, settings: AppSettings,
        profiles: List<String>, index: Int, sample: Capture,
    ) {
        val dir = File(root, index.toString()).apply { check(mkdir()) }
        val ledger = CameraPrintLedger(app)
        val files = SpCameraStorage.newCapture(app)
        target(files.jpeg, sample.turn)
        val sourceSha = digest(files.jpeg)
        files.jpeg.copyTo(File(dir, "negative.jpg"))
        val shot = SpCameraRecipe(
            sample.film, SpCameraMetering.HIGHLIGHT_WEIGHTED, .25f, square = sample.square, filmicLc = sample.lc,
        )
        val edit = SpCameraDevelop.cameraEdit(app, shot, profiles, settings, 4f / 3f)
        val plan = CameraDevelopPlan(edit, shot.square)
        val retained = SpCameraStorage.uriFor(app, files.original(false))
        var pending: CameraPrintLedger.Pending? = null
        val first = develop(
            rows, engine, SpCameraStorage.uriFor(app, files.jpeg), files.jpeg.name, plan.source,
            { len, sha -> pending = ledger.prepare(retained, plan.recipeJson(), len, sha) }, plan::decoded,
        )
        val marker = checkNotNull(pending)
        val original = files.keepOriginal(false)
        val key = checkNotNull(Recipes.keyFor(retained))
        val recipe = plan.recipeJson()
        try {
            assertEquals(sourceSha, digest(original))
            assertEquals(retained, SpCameraStorage.uriFor(app, original))
            assertTrue(Recipes.saveJson(app, key, recipe, original.name))
            ledger.notePublication(marker, first.uri)
            assertTrue(ledger.seal(marker, retained))
            val imported = prepareIncomingImage(app, first.uri, false) { true }
            assertEquals(retained, imported.cameraPrint?.original)
            fun choose(choice: PrintChoice) = checkNotNull(runBlocking {
                reviewCameraPrint(app, imported, Dispatchers.IO, { true }) { editable ->
                    assertTrue(editable)
                    choice
                }
            }).source
            val input = choose(PrintChoice.NEGATIVE)
            assertEquals(retained, input)
            assertNotEquals(first.uri, input)
            val session = EditorSession(null, 0)
            val state = session.params
            state.previewMaxSize = edit.state.previewMaxSize
            state.gpuEngine = edit.state.gpuEngine
            assertTrue(Recipes.load(app, key, state))
            assertEquals(recipe, Presets.toJsonString(state))
            assertEquals(sample.film, state.filmProfile)
            assertEquals(sample.lc, state.filmicLc)
            fun replay() = export(rows, engine, input, original.name, edit, state)
            session.committedSnapshot.value = session.snapshot()
            val same = replay()
            state.exposureCompensationEv += .5f
            val plus = replay()
            assertNotNull(session.undo())
            assertEquals(recipe, Presets.toJsonString(state))
            val undo = replay()

            // Negative control only. Reapply to the public JPEG by explicit choice,
            // without re-cropping a frame that is already square.
            val baked = choose(PrintChoice.NEW_IMAGE)
            assertNotEquals(retained, baked)
            val second = ParamsState()
            assertTrue(Recipes.load(app, key, second))
            second.crop = false
            val twice = develop(
                rows, engine, baked, original.name,
                BatchEditSource.OwnEdits { BatchPhotoEdit(second, edit.rotation, edit.adjustments) },
            )

            val reference = pixels(first.file, sample.shape)
            val outputs = linkedMapOf("first" to first, "same" to same, "plus" to plus, "undo" to undo, "twice" to twice)
            for ((role, out) in outputs) {
                val actual = pixels(out.file, sample.shape)
                val changed = actual.indices.count { actual[it] != reference[it] }
                out.file.copyTo(File(dir, "$role.jpg"))
                if (role == "twice" || role == "plus") {
                    assertTrue("The $role control must differ", changed > 0)
                } else {
                    assertEquals(role, 0, changed)
                    assertArrayEquals(role, first.file.readBytes(), out.file.readBytes())
                }
                println(
                    "RESULT case=$index film=${sample.film} lc=${sample.lc} turn=${sample.turn} " +
                        "square=${sample.square} role=$role sha256=${digest(out.file)} changed=$changed",
                )
            }
            assertEquals(sourceSha, digest(original))
            if (sample.lc) {
                // Same Provia base, not two different captures or orientations.
                assertEquals(digest(File(root, "2/negative.jpg")), sourceSha)
                assertFalse(pixels(File(root, "2/first.jpg"), sample.shape).contentEquals(reference))
            }
            println("VERIFIED case=$index source=$sourceSha")
            if (imported.copied) SharedSourceCopies.delete(app, imported.source)
        } finally {
            Recipes.delete(app, key)
            original.delete()
            files.discard()
        }
    }

    @Test fun cameraReceiptRoundTrip() {
        compose.setContent {
            permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                error("A synthetic API 35 host needs no storage permission")
            }
            uiScope = rememberCoroutineScope()
        }
        compose.waitForIdle()
        val rows = Rows(app, tmp.newFolder())
        val settings = AppSettings.from(app)
        runBlocking { withTimeout(15_000L) { settings.awaitLoaded() } }
        val exact = checkNotNull(System.getProperty("argentroom.exact")).toBooleanStrict()
        if (exact) {
            settings.exactExport = true
            settings.fastExportNoise = false
            runBlocking { withTimeout(10_000L) { while (settings.fastRender || settings.fastExportNoise) delay(25) } }
        }
        assertEquals(!exact, settings.fastRender)
        assertEquals(!exact, settings.fastExportNoise)
        val root = File(checkNotNull(System.getProperty("argentroom.artifacts")))
        val samples = listOf(
            Capture("cinestill_800t", 1, 288 to 288, square = true),
            Capture("kodak_portra_400", 6, 288 to 384),
            Capture("fujifilm_provia_100f", 2, 384 to 288),
            Capture("fujifilm_provia_100f", 2, 384 to 288, lc = true),
        )
        SpektraEngine(checkNotNull(System.getProperty("argentroom.assets"))).use { engine ->
            val profiles = engine.listProfiles()
            println("PROBE exact=$exact fastNoise=${settings.fastExportNoise} profiles=${profiles.size}")
            samples.forEachIndexed { i, frame -> checkFrame(root, rows, engine, settings, profiles, i, frame) }
        }
    }
}

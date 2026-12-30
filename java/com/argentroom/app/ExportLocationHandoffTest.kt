/*
 * Argentroom for Android. File-level export and share contract. GPLv3.
 * No photos, external providers, chooser launches or personal data are used.
 */
package com.argentroom.app

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.editor.EditorExportPhase
import com.argentroom.app.editor.EditorExportState
import com.argentroom.app.export.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import org.junit.Assert.*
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
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportLocationHandoffTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()

    /** Only MediaStore is replaced: byte streams, EXIF rewrite and publication are real. */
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
                // Provider verification is pre-commit. Never accept a
                // possibly location-redacted stream as post-commit proof.
                check(row.pending)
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
                media[key]?.let { addRow(arrayOf(if (it.pending) 1 else 0)) }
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

    private fun digest(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    // Exact scan values (float32) from the native engine, not an oracle for film accuracy.
    // 96×64 direct Provia 100F, Fast; eight 12-px columns of linear ProPhoto RGB:
    // (6,6,6) (36,36,36) (100,100,100) (70,39,18) (16,42,20) (20,35,52)
    // (38,21,29) (60,53,22) / 100. halo_profile with auto, spatial effects, EDR,
    // grain, unsharp, glare and scanner blur off; vary only encoded output space.
    private fun transparency(space: ColorSpace): SimResult {
        val colors = when (space) {
            ColorSpace.SRGB -> floatArrayOf(
                0.206700042f, 0.20394595f, 0.207076997f,
                0.675793529f, 0.669472337f, 0.667510808f,
                0.873456001f, 0.873146594f, 0.872798741f,
                0.854354799f, 0.700733602f, 0.518378377f,
                0.273741782f, 0.586888492f, 0.478118032f,
                0.316235602f, 0.586539805f, 0.679938257f,
                0.725883484f, 0.550202847f, 0.605133653f,
                0.825722575f, 0.762197196f, 0.567348719f,
            )
            ColorSpace.REC2020 -> floatArrayOf(
                0.143957019f, 0.142288402f, 0.144932479f,
                0.637593031f, 0.633744001f, 0.63149929f,
                0.858212113f, 0.857960284f, 0.857616901f,
                0.772431791f, 0.678776801f, 0.498595476f,
                0.364122003f, 0.526145458f, 0.435758084f,
                0.39498359f, 0.52970618f, 0.631991386f,
                0.633212268f, 0.520233154f, 0.560801864f,
                0.772585869f, 0.738053322f, 0.550367057f,
            )
            else -> error("No captured strip for $space")
        }
        val data = ByteBuffer.allocateDirect(96 * 64 * 12).order(ByteOrder.nativeOrder())
        val pixels = data.asFloatBuffer()
        repeat(96 * 64) { pixels.put(colors, (it % 96 / 12) * 3, 3) }
        return SimResult.fromExternalBuffer(data, 96, 64, space) {}
    }

    // A dim, neutral top rail makes it impossible for a legitimate scene highlight
    // to look like a missing/white pixel. Row 8 is intentionally different; the bottom
    // checkerboard exercises JPEG block tails. Verify the final MediaStore bytes after
    // the real encoder and EXIF handling, not a preview or the pre-compression bitmap.
    @Test fun finalEncodedTopRailStaysOpaqueOnOddWidthAndShortJpegBlocks() = runBlocking {
        val rows = Rows(app, tmp.newFolder())
        val w = 513
        val h = 259
        val input = ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        val samples = input.asFloatBuffer()
        for (y in 0 until h) for (x in 0 until w) {
            val value = when {
                y < 8 -> (50 + x * 50 / (w - 1)) / 255f
                y < 16 -> 0.52f
                (x / 19 + y / 17) % 2 == 0 -> 0.32f
                else -> 0.75f
            }
            repeat(3) { samples.put(value) }
        }
        SimResult.fromExternalBuffer(input, w, h, ColorSpace.SRGB) {}.use { result ->
            val bitmap = simResultToBitmapGradedForExport(
                result, true, 0f, 0f, 0f, emptyList(), ProcessDispatchers.default,
            )
            try {
                val expected = IntArray(w*8)
                bitmap.getPixels(expected,0,w,0,0,w,8)
                for (p in expected) assertTrue((p and 255) in 48..102)
                assertEquals(ExportEdgeEvidence.Rail(w*8,0,0,0,0),
                    requireNotNull(ExportEdgeEvidence.scanBitmap(bitmap)).top)
                for (format in listOf(ExportFormat.PNG, ExportFormat.JPEG)) {
                    val descriptor = ExportOptions(format,95,ExportSize.FULL,0,"edge")
                        .outputDescriptor(ColorSpace.SRGB,true,35)
                    var encoded: com.argentroom.app.camera.CaptureExtent? = null
                    val uri = savePreparedToGallery(app, bitmap, descriptor, displayName = "edge_$format",
                        onEncodedGeometry = { encoded = it }, diagnosticRenderId = result.renderId,
                        diagnosticTraceId = ExportEdgeEvidence.newTraceId())
                    assertEquals(com.argentroom.app.camera.CaptureExtent(w,h),encoded)
                    val row = rows.media.getValue(uri)
                    assertFalse(row.pending)
                    val decoded = checkNotNull(BitmapFactory.decodeFile(row.file.path))
                    try {
                        assertEquals(w,decoded.width);assertEquals(h,decoded.height)
                        assertEquals(ExportEdgeEvidence.Rail(w*8,0,0,0,0),
                            requireNotNull(ExportEdgeEvidence.scanBitmap(decoded)).top)
                        val actual = IntArray(w*8)
                        decoded.getPixels(actual,0,w,0,0,w,8)
                        val tolerance = if (format == ExportFormat.PNG) 0 else 5
                        for (i in actual.indices) for (shift in 0..16 step 8) {
                            val a = (actual[i] ushr shift) and 255
                            val e = (expected[i] ushr shift) and 255
                            assertTrue("top (${i%w},${i/w}) $format got $a expected $e",
                                kotlin.math.abs(a-e)<=tolerance)
                        }
                    } finally { decoded.recycle() }
                }
            } finally { bitmap.recycle() }
        }
    }

    @Test fun optedInPublishedProbeUsesSameFinalArtifactAndConsumesExactlyOnce() = runBlocking {
        val rows = Rows(app, tmp.newFolder())
        val bitmap=Bitmap.createBitmap(513,259,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(80,80,80))
        for(y in 23..28) for(x in 71..113) bitmap.setPixel(x,y,android.graphics.Color.WHITE)
        val photo=com.argentroom.app.look.BorderRect(23,23,490,236)
        val log=com.argentroom.app.diagnostics.DiagLog
        log.init(app)
        fun probeLines()=log.read(app,128*1024).lineSequence().filter{"export-edge-probe " in it}.toList()
        try {
            for(format in listOf(ExportFormat.PNG,ExportFormat.JPEG)) {
                val descriptor=ExportOptions(format,95,ExportSize.FULL,0,"edge")
                    .outputDescriptor(ColorSpace.SRGB,true,35)
                ExportEncodedProbe.disarm()
                val before=probeLines().size
                val ordinaryTrace=ExportEdgeEvidence.newTraceId()
                val ordinary=savePreparedToGallery(app,bitmap,descriptor,displayName="private-normal",
                    diagnosticRenderId=1, diagnosticTraceId=ordinaryTrace,diagnosticPhotoRect=photo)
                assertNull(ExportEncodedProbe.pendingRequest.value)
                ExportEncodedProbe.arm()
                val armedTrace=ExportEdgeEvidence.newTraceId()
                var staged:ByteArray?=null
                val diagnosed=savePreparedToGallery(app,bitmap,descriptor,displayName="private-probed",
                    diagnosticRenderId=1, diagnosticTraceId=armedTrace,diagnosticPhotoRect=photo,
                    diagnosticProbeRequest=ExportEncodedProbe.requestFor(format),
                    onStaged={file,_,_->staged=digest(file)})
                assertNull(ExportEncodedProbe.pendingRequest.value)
                val afterTrace=ExportEdgeEvidence.newTraceId()
                val next=savePreparedToGallery(app,bitmap,descriptor,displayName="private-next",
                    diagnosticRenderId=1, diagnosticTraceId=afterTrace,diagnosticPhotoRect=photo)
                val normalFile=rows.media.getValue(ordinary).file
                val inspectedFile=rows.media.getValue(diagnosed).file
                assertArrayEquals(digest(normalFile),digest(inspectedFile))
                assertArrayEquals(staged,digest(inspectedFile))
                assertArrayEquals(digest(inspectedFile),digest(rows.media.getValue(next).file))
                var lines=probeLines()
                for(n in 0 until 200) {
                    if(lines.any{"trace=$armedTrace " in it})break
                    Thread.sleep(10)
                    lines=probeLines()
                }
                assertEquals(before+1,lines.size)
                val only=lines.single{"trace=$armedTrace " in it}
                assertTrue(only, "status=ok framed=true" in only)
                assertTrue(only, "bitmap-photo=" in only && "encoded-photo=" in only)
                assertFalse("private-" in only || ".part" in only)
                assertFalse(lines.any{"trace=$ordinaryTrace " in it || "trace=$afterTrace " in it})
                println("published-proof format=$format bytes=${inspectedFile.length()} $only")
            }
        } finally {ExportEncodedProbe.disarm(); bitmap.recycle()}
        // Keep the same Robolectric application and process-local diagnostic
        // writer while proving the two post-commit failure boundaries.
        proveDeniedProbeAndCancelAfterGalleryCommitLeavePublishedBytesIntact()
    }

    private suspend fun proveDeniedProbeAndCancelAfterGalleryCommitLeavePublishedBytesIntact() = coroutineScope {
        val rows=Rows(app,tmp.newFolder())
        val bitmap=Bitmap.createBitmap(129,65,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(76,76,76))
        val descriptor=ExportOptions(ExportFormat.PNG,95,ExportSize.FULL,0,"proof")
            .outputDescriptor(ColorSpace.SRGB,true,35)
        val engine=com.argentroom.engine.SpektraEngine
        val log=com.argentroom.app.diagnostics.DiagLog
        log.init(app)
        // The host engine's original limit may be unsigned UINT64_MAX; the largest
        // accepted signed Kotlin value is still effectively unlimited for all tests.
        val oldLimit=org.json.JSONObject(engine.memoryBudgetSnapshotJson())
            .optLong("limit_bytes",Long.MAX_VALUE).takeIf{it>0}?:Long.MAX_VALUE
        try {
            ExportEncodedProbe.disarm()
            val original=savePreparedToGallery(app,bitmap,descriptor,displayName="baseline")
            val expected=digest(rows.media.getValue(original).file)
            ExportEncodedProbe.arm()
            val deniedTrace=ExportEdgeEvidence.newTraceId()
            var committed:Uri?=null
            var stageDigest:ByteArray?=null
            val denied=savePreparedToGallery(app,bitmap,descriptor,displayName="denied",
                diagnosticRenderId=1,diagnosticTraceId=deniedTrace,
                diagnosticProbeRequest=ExportEncodedProbe.requestFor(ExportFormat.PNG),
                onCommitted={uri->committed=uri; engine.configureMemoryBudget(1)},
                onStaged={file,_,_->stageDigest=digest(file)})
            engine.configureMemoryBudget(oldLimit)
            assertEquals(committed,denied)
            assertFalse(rows.media.getValue(denied).pending)
            assertArrayEquals(expected,digest(rows.media.getValue(denied).file))
            assertArrayEquals(expected,stageDigest)
            assertNull(ExportEncodedProbe.pendingRequest.value)
            var deniedLog=""
            for(n in 0 until 200){
                deniedLog=log.read(app,128*1024).lineSequence().firstOrNull{"export-edge-probe trace=$deniedTrace " in it}.orEmpty()
                if(deniedLog.isNotBlank())break
                Thread.sleep(10)
            }
            assertTrue(deniedLog,"status=memory" in deniedLog)
            // Cancel the exporter from the real post-commit callback. This job may
            // no longer return a URI, but must not remove the committed gallery row
            // or consume the ticket on a cancelled diagnostic.
            ExportEncodedProbe.arm()
            val ticket=requireNotNull(ExportEncodedProbe.requestFor(ExportFormat.PNG))
            val cancelledTrace=ExportEdgeEvidence.newTraceId()
            var cancelledUri:Uri?=null
            val task=async {
                val job=currentCoroutineContext().job
                savePreparedToGallery(app,bitmap,descriptor,displayName="cancelled",
                    diagnosticRenderId=1,diagnosticTraceId=cancelledTrace,
                    diagnosticProbeRequest=ticket,
                    onCommitted={uri->cancelledUri=uri;job.cancel()})
            }
            assertTrue(runCatching{task.await()}.exceptionOrNull() is java.util.concurrent.CancellationException)
            val published=requireNotNull(cancelledUri)
            assertFalse(rows.media.getValue(published).pending)
            assertArrayEquals(expected,digest(rows.media.getValue(published).file))
            assertEquals(ticket,ExportEncodedProbe.pendingRequest.value)
            assertFalse(log.read(app,128*1024).contains("export-edge-probe trace=$cancelledTrace "))
            println("published-denial-proof status=memory unchangedBytes=${rows.media.getValue(denied).file.length()} cancelledAfterCommit=true")
        }finally{
            engine.configureMemoryBudget(oldLimit)
            ExportEncodedProbe.disarm()
            bitmap.recycle()
        }
    }

    @Test fun lcIsVisibleInTheSrgbJpegButNotBakedIntoOtherSpaces() = runBlocking {
        val rows = Rows(app, tmp.newFolder())
        val options = ExportOptions(ExportFormat.JPEG, 95, ExportSize.FULL, 0, "proof")
        suspend fun jpeg(space: ColorSpace, lc: Boolean): IntArray {
            val output = options.outputDescriptor(space, true, 35)
            val bitmap = transparency(space).use {
                simResultToBitmapGradedForExport(
                    it, requireNotNull(output.engineCctfEncoding), 0f, 0f, 0f,
                    emptyList(), ProcessDispatchers.default, filmicLc = lc,
                )
            }
            val uri = try {
                saveToGallery(app, bitmap, output, displayName = "proof")
            } finally {
                bitmap.recycle()
            }
            val row = rows.media.getValue(uri)
            assertFalse(row.pending)
            assertEquals("image/jpeg", row.mime)
            val info = BitmapFactory.Options()
            val decoded = checkNotNull(BitmapFactory.decodeFile(row.file.path, info))
            return try {
                assertEquals(row.mime, info.outMimeType)
                assertEquals(96, decoded.width)
                assertEquals(64, decoded.height)
                IntArray(96 * 64).also { decoded.getPixels(it, 0, 96, 0, 0, 96, 64) }
            } finally {
                decoded.recycle()
            }
        }
        val plain = jpeg(ColorSpace.SRGB, false)
        val lc = jpeg(ColorSpace.SRGB, true)
        assertTrue(plain.indices.count { plain[it] != lc[it] } > plain.size / 2)
        assertArrayEquals(jpeg(ColorSpace.REC2020, false), jpeg(ColorSpace.REC2020, true))
        assertArrayEquals(lc, jpeg(ColorSpace.SRGB, true))
        // Archive encoders read the float buffer directly. Same LC rule, no JPEG packing.
        suspend fun samples(space: ColorSpace, lc: Boolean) = transparency(space).use {
            val output = options.copy(format = ExportFormat.PNG16).outputDescriptor(space, true, 35)
            it.withExportGrade(
                requireNotNull(output.engineCctfEncoding), 0f, 0f, 0f,
                emptyList(), ProcessDispatchers.default, filmicLc = lc,
            ) { data -> ByteArray(data.remaining()).also { dst -> data.duplicate().get(dst) } }
        }
        assertFalse(samples(ColorSpace.SRGB, false).contentEquals(samples(ColorSpace.SRGB, true)))
        assertArrayEquals(samples(ColorSpace.REC2020, false), samples(ColorSpace.REC2020, true))
    }

    @Test fun cameraPrintReservationMatchesFinalPostExifBytesBeforePublication() = runBlocking {
        val rows = Rows(app, tmp.newFolder())
        val descriptor = ExportOptions(ExportFormat.JPEG, 94, ExportSize.FULL, 0, "sample")
            .outputDescriptor(ColorSpace.SRGB, true, 35)
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff429670.toInt()) }
        val events = mutableListOf<String>()
        var reserved: Pair<Long, String>? = null
        val uri = try {
            savePreparedToGallery(
                app, bitmap, descriptor,
                sourceExif = SourceExif(mapOf(ExifInterface.TAG_MODEL to "Synthetic lamp")),
                displayName = "print",
                onPrepared = { size, hash ->
                    assertTrue(rows.media.isEmpty())
                    reserved = size to hash
                    events += "prepared"
                },
                onCommitted = { events += "committed" },
            )
        } finally {
            bitmap.recycle()
        }
        val row = rows.media.getValue(uri)
        assertFalse(row.pending)
        assertEquals(listOf("prepared", "committed"), events)
        assertEquals(row.file.length() to ExportCache.hex(digest(row.file)), reserved)
        assertEquals("Synthetic lamp", ExifInterface(row.file).getAttribute(ExifInterface.TAG_MODEL))
    }

    @Test fun editorOptOutThenFormatSwitchSharesOnlyNewBytes() = runHandoff(global = false)
    @Test fun globalOptOutRetiresAnOtherwiseReusableGpsFile() = runHandoff(global = true)

    private fun runHandoff(global: Boolean) = runBlocking {
        val launches = mutableListOf<Intent>()
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                launches += intent // capture the real handoff, never send
            }
        }
        val rows = Rows(app, tmp.newFolder())
        val source = tmp.newFile("synthetic.jpg")
        val sourceUri = Uri.parse("content://test.lamp/fixture")
        val bitmap = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff275986.toInt())
        try {
            source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            val fictional = doubleArrayOf(-3.125, -177.875)
            ExifInterface(source).apply {
                setAttribute(ExifInterface.TAG_MODEL, "Synthetic lamp")
                setLatLong(fictional[0], fictional[1])
                setAltitude(456.0)
                saveAttributes()
            }
            val inputHash = digest(source)
            shadowOf(app.contentResolver).registerInputStreamSupplier(sourceUri) { source.inputStream() }
            val jpeg = ExportOptions(ExportFormat.JPEG, 94, ExportSize.FULL, 0, "sample")
            val oldPreset = ExportPreset("First", jpeg, true)
            val vm = ExportViewModel().apply {
                restore(EditorExportState(false, jpeg, true, EditorExportPhase.IDLE, null))
            }
            suspend fun write(runId: Long): Pair<String, String> {
                val state = vm.current
                val descriptor = state.options.outputDescriptor(ColorSpace.SRGB, true, 35)
                vm.onAction(ExportAction.Running(runId))
                val tags = readExportSourceExif(
                    app, sourceUri, descriptor, state.options.effectiveFrame(), state.keepGps,
                )
                val uri = saveToGallery(app, bitmap, descriptor, sourceExif = tags, displayName = "sample")
                val file = uri.toString() to descriptor.format.mime
                vm.onAction(ExportAction.Terminal(EditorExportPhase.SUCCESS))
                vm.onAction(ExportAction.SetShare(file))
                return file
            }
            val first = write(1)
            val original = rows.media.getValue(Uri.parse(first.first))
            assertFalse(original.pending)
            assertEquals("image/jpeg", original.mime)
            val oldHash = digest(original.file)
            // A positive control: prove these exact bytes actually have GPS.
            val originalTags = ExifInterface(original.file)
            assertArrayEquals(fictional, requireNotNull(originalTags.latLong), .00001)
            assertEquals(456.0, originalTags.getAltitude(-1.0), .001)
            assertEquals(first, vm.savedShareOrRequestRender(true, oldPreset))
            if (!global) {
                vm.onAction(ExportAction.OpenWithPreset(oldPreset))
                vm.onAction(ExportAction.SetKeepGps(false))
                vm.onAction(ExportAction.CloseSheet)
            }
            for (format in listOf(ExportFormat.JPEG, ExportFormat.PNG)) {
                if (format == ExportFormat.PNG) {
                    vm.onAction(ExportAction.OpenWithPreset(oldPreset))
                    vm.onAction(ExportAction.SetOptions(jpeg.copy(format = format)))
                    vm.onAction(ExportAction.CloseSheet)
                }
                assertNull(vm.savedShareOrRequestRender(!global, oldPreset))
                assertFalse(vm.current.keepGps)
                assertTrue(vm.current.shareWhenDone)
                assertEquals(format, vm.current.options.format)
                val result = write(rows.media.size.toLong() + 1)
                assertEquals(ExportHandoff.STALE, vm.claimResult(first, !global))
                assertEquals(ExportHandoff.SHARE, vm.claimResult(result, !global))
                assertTrue(shareExportedFile(context, result.first, result.second))

                val chooser = launches.single()
                launches.clear()
                assertEquals(Intent.ACTION_CHOOSER, chooser.action)
                val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
                assertEquals(Intent.ACTION_SEND, send.action)
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags and
                    (Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                val uri = requireNotNull(send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
                assertEquals(result.first, uri.toString())
                send.clipData?.let { clip ->
                    assertEquals(1, clip.itemCount)
                    assertEquals(uri, clip.getItemAt(0).uri)
                }
                assertNotEquals(first.first, uri.toString())
                val row = rows.media.getValue(uri)
                assertFalse(row.pending)
                assertEquals(format.mime, send.type)
                assertEquals(send.type, row.mime)
                assertTrue(row.name.orEmpty().endsWith("." + format.ext))
                val expected = if (format == ExportFormat.JPEG) {
                    byteArrayOf(-1, -40, -1)
                } else {
                    byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
                }
                assertArrayEquals(expected, row.file.readBytes().copyOf(expected.size))
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(row.file.absolutePath, bounds)
                assertEquals(send.type, bounds.outMimeType)
                assertEquals(bitmap.width, bounds.outWidth)
                assertEquals(bitmap.height, bounds.outHeight)
                val tags = ExifInterface(row.file)
                assertNull(tags.latLong)
                for (tag in listOf(
                    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
                    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
                    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
                )) assertNull(tag, tags.getAttribute(tag))
                if (format == ExportFormat.JPEG) {
                    // Location off must not erase ordinary attribution.
                    assertEquals("Synthetic lamp", tags.getAttribute(ExifInterface.TAG_MODEL))
                }
                assertArrayEquals(oldHash, digest(original.file))
                assertArrayEquals(inputHash, digest(source))
            }
            assertEquals(3, rows.media.size)
        } finally {
            bitmap.recycle()
        }
    }
}

/* Argentroom for Android — cached MediaStore publication vs cancellation. GPLv3. */
package com.argentroom.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.export.*
import com.argentroom.engine.ColorSpace
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/** A controlled provider, not a simulated success path: staging, digest, journal and job are real. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExportRuntimeCancellationTest {
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun explicitUltraHdrWithNoMapNeverPublishesOrEntersTheEncodedCache() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val gallery = installGallery()
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val descriptor = OutputDescriptor.rendered(
            ExportFormat.ULTRA_HDR, ColorSpace.SRGB, outputCctfEncoding = true, bitDepth = OutputBitDepth.UINT8,
        )
        val callbacks = mutableListOf<String>()
        try {
            assertFalse(bitmap.hasGainmap())
            val outcome = runCatching {
                saveToGallery(
                    app, bitmap, descriptor, displayName = "missing-map",
                    onCommitted = { callbacks += "committed" },
                    onStaged = { _, _, _ -> callbacks += "adopted" },
                )
            }
            assertTrue("unexpected: $outcome", outcome.exceptionOrNull() is UltraHdrAttachmentException)
            assertTrue(callbacks.isEmpty())
            assertEquals(0, gallery.inserts)
            assertEquals(0, gallery.publishes)
            assertEquals(0, gallery.deletes)
            assertTrue(SharedPreferencesPendingExportJournal(app).tokens().isEmpty())
            assertTrue(requireNotNull(app.cacheDir.listFiles()).none {
                it.name.startsWith("argentroom-export-") && it.name.endsWith(".part")
            })
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun cancelDuringReadbackCleansThePendingRowAndKeepsTheCachedFile() =
        cancelAtProvider(afterPublication = false)

    @Test fun cancelDuringPublishRetainsTheOneConfirmedRowAndItsShareHandle() =
        cancelAtProvider(afterPublication = true)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun jpegCacheReceiptDescribesTheRewrittenFile() = checkBitmapPublication(ExportFormat.JPEG)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pngCacheReceiptDescribesTheEncoderBytes() = checkBitmapPublication(ExportFormat.PNG)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rewrittenJpegFailsClosedOnChangedReadback() =
        checkBitmapPublication(ExportFormat.JPEG, flipReadbackBit = true)

    /** Native Bitmap.compress, real EXIF and commit transaction. Only MediaStore is substituted. */
    private fun checkBitmapPublication(format: ExportFormat, flipReadbackBit: Boolean = false) = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val gallery = installGallery(readback = { row ->
            if (!flipReadbackBit) row.readback() else {
                val bytes = row.row.readBytes()
                val i = bytes.size / 2
                bytes[i] = (bytes[i].toInt() xor 1).toByte()
                bytes.inputStream()
            }
        })
        val bitmap = Bitmap.createBitmap(519, 269, Bitmap.Config.ARGB_8888)
        val descriptor = OutputDescriptor.rendered(
            format, ColorSpace.SRGB, outputCctfEncoding = true, bitDepth = OutputBitDepth.UINT8,
        )
        val jpeg = format == ExportFormat.JPEG
        try {
            val pixels = IntArray(bitmap.width * bitmap.height) { -0x1000000 or (it * 109871 and 0xFFFFFF) }
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val raw = ByteArrayOutputStream()
            assertTrue(bitmap.compress(
                if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, if (jpeg) 95 else 100, raw,
            ))
            val callbacks = mutableListOf<String>()
            var staged: File? = null
            val outcome = runCatching {
                saveToGallery(
                    app, bitmap, descriptor, displayName = "test",
                    sourceExif = SourceExif(mapOf(ExifInterface.TAG_MODEL to "Sample")),
                    onCommitted = { assertEquals(gallery.uri, it); callbacks += "committed" },
                    onStaged = { file, size, sha ->
                        val bytes = gallery.row.readBytes()
                        staged = file
                        assertArrayEquals(bytes, file.readBytes())
                        assertEquals(bytes.size.toLong(), size)
                        assertEquals(ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(bytes)), sha)
                        callbacks += "adopted"
                    },
                )
            }
            if (flipReadbackBit) {
                val failure = outcome.exceptionOrNull()
                assertTrue("unexpected result: $outcome", failure is IOException &&
                    failure.message.orEmpty().contains("readback digest"))
                assertEquals(0, gallery.publishes)
                assertEquals(1, gallery.deletes)
                assertFalse(gallery.row.exists())
                assertTrue(callbacks.isEmpty())
            } else {
                assertEquals(gallery.uri, outcome.getOrThrow())
                assertEquals(1, gallery.publishes)
                assertEquals(listOf("committed", "adopted"), callbacks)
                assertFalse(requireNotNull(staged).exists())
                if (jpeg) {
                    assertFalse(raw.toByteArray().contentEquals(gallery.row.readBytes()))
                    val exif = ExifInterface(gallery.row)
                    assertEquals(EXPORT_BRAND, exif.getAttribute(ExifInterface.TAG_SOFTWARE))
                    assertEquals("Sample", exif.getAttribute(ExifInterface.TAG_MODEL))
                } else {
                    assertArrayEquals(raw.toByteArray(), gallery.row.readBytes())
                }
            }
            assertEquals(1, gallery.inserts)
            assertTrue(SharedPreferencesPendingExportJournal(app).tokens().isEmpty())
            assertTrue(requireNotNull(app.cacheDir.listFiles()).none {
                it.name.startsWith("argentroom-export-") && it.name.endsWith(".part")
            })
        } finally {
            bitmap.recycle()
        }
    }

    private fun installGallery(
        pauseAfterPublish: Boolean? = null,
        readback: (Gallery) -> InputStream = { it.readback() },
    ): Gallery {
        val app = RuntimeEnvironment.getApplication()
        val gallery = Gallery(File(app.cacheDir, "row.jpg"), pauseAfterPublish)
        gallery.attachInfo(app, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, gallery)
        // Real file streams exercise digest/close and fsync without Robolectric reflecting
        // into java.io.FileDescriptor when Android's ParcelFileDescriptor is closed.
        shadowOf(app.contentResolver).apply {
            registerOutputStreamSupplier(gallery.uri) { gallery.row.outputStream() }
            registerInputStreamSupplier(gallery.uri) { readback(gallery) }
        }
        return gallery
    }

    @Test fun clearingAnInFlightReadoutDoesNotUndoTheFileOrResurrectItsTiming() =
        cancelAtProvider(afterPublication = true, clearReading = true)

    private fun cancelAtProvider(afterPublication: Boolean, clearReading: Boolean = false) = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val gallery = installGallery(afterPublication)

        val bytes = ByteArray(270_000) { (it * 17).toByte() }
        val cache = ExportCache(File(app.cacheDir, "cache"), contractVersion = "test")
        assertTrue(cache.put("entry") { it.write(bytes) })
        val entry = requireNotNull(cache.get("entry"))
        val publication = ExportCommitLinearization()
        val callbacks = AtomicInteger()
        val format = ExportFormat.JPEG
        val runtime = ExportWorkRuntime
        val trace = EditorExportTrace { android.os.SystemClock.elapsedRealtime() }.apply {
            route = EditorExportTrace.Route.ENCODED_CACHE
        }
        val run = requireNotNull(runtime.launch(
            app, format, System.currentTimeMillis(), ExportSourceIdentity.UNBOUND,
            trace,
        ) {
            try {
                trace.enter(EditorExportTrace.Step.ENCODE_PUBLISH)
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext().job
                    publishCachedExport(
                        app, entry, "photo.jpg", format.mime,
                        isCancelled = { !job.isActive },
                        onCommitted = { uri ->
                            publication.markPublished(uri?.toString())
                            trace.published()
                            callbacks.incrementAndGet()
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                if (!publication.isPublished) throw cancelled
            }
            ExportTerminalOutcome.Success(
                format, 0L, null, 0L, ExportPhaseSnapshot(0L, 0L, 0L, 0L, 0L, 0L),
                publication.contentUri, format.mime,
            )
        })
        try {
            withTimeout(12_000) {
                while (!gallery.reached.await(50, TimeUnit.MILLISECONDS)) {
                    val terminal = (runtime.state.value as? ExportRuntimeState.Finished)?.outcome
                    if (terminal != null) throw AssertionError(
                        "provider did not reach pause point: $terminal",
                        (terminal as? ExportTerminalOutcome.Failure)?.cause,
                    )
                    kotlinx.coroutines.yield()
                }
            }
            // This path reuses a cached JPEG, so it goes straight into the real
            // gallery transaction. It must not imply that encoding is happening.
            assertEquals(ActiveExportStage(run, ExportStage.PUBLISH), runtime.activeStage.value)
            assertTrue(runtime.cancel(run))
            assertEquals(ActiveExportStage(run, ExportStage.PUBLISH, cancellationRequested = true), runtime.activeStage.value)
            // The Job is now !isActive. Its in-flight provider still owns the generation.
            assertNull(runtime.launch(app, format, System.currentTimeMillis()) {
                error("a replacement must not start during cleanup")
            })
            assertEquals(ExportReading.Running, sessionExportTiming.value.value)
            if (clearReading) sessionExportTiming.clear()
        } finally {
            gallery.resume.countDown()
        }
        withTimeout(10_000) { runtime.state.first { it is ExportRuntimeState.Finished } }
        val outcome = runtime.claimFinished(run)
        assertNull(runtime.activeStage.value)
        assertNull(runtime.claimFinished(run))
        assertFalse(runtime.cancel(run))
        assertTrue(SharedPreferencesPendingExportJournal(app).tokens().isEmpty())
        assertArrayEquals(bytes, requireNotNull(cache.get("entry")).payload.readBytes())
        assertEquals(1, gallery.inserts)
        val reading = sessionExportTiming.value.value
        when {
            clearReading -> assertNull(reading)
            afterPublication -> {
                val saved = reading as ExportReading.Saved
                assertEquals(EditorExportTrace.Route.ENCODED_CACHE, saved.route)
                assertNull(saved.output)
                assertFalse(saved.toString().contains(gallery.uri.toString()))
            }
            else -> assertEquals(ExportReading.Cancelled, reading)
        }
        if (afterPublication) {
            assertEquals(1, callbacks.get())
            assertEquals(1, gallery.publishes)
            assertEquals(0, gallery.deletes)
            assertArrayEquals(bytes, gallery.row.readBytes())
            assertEquals(gallery.uri.toString(), (outcome as ExportTerminalOutcome.Success).publishedUri)
        } else {
            assertTrue("unexpected terminal outcome: $outcome", outcome is ExportTerminalOutcome.Cancelled)
            assertFalse(publication.isPublished)
            assertEquals(0, callbacks.get())
            assertEquals(0, gallery.publishes)
            assertEquals(1, gallery.deletes)
            assertFalse(gallery.row.exists())
        }
    }

    private class Gallery(val row: File, val pauseAfterPublish: Boolean?) : ContentProvider() {
        val uri: Uri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "42")
        val reached = CountDownLatch(1)
        val resume = CountDownLatch(1)
        var inserts = 0
        var publishes = 0
        var deletes = 0
        private var pending: Int? = null

        private fun pause() {
            reached.countDown()
            check(resume.await(15, TimeUnit.SECONDS)) { "provider pause timed out" }
        }

        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/jpeg"

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            check(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING) == 1)
            inserts++
            pending = 1
            return this.uri
        }

        fun readback(): java.io.InputStream {
            if (pauseAfterPublish == false) pause()
            return row.inputStream()
        }

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor = MatrixCursor(requireNotNull(projection)).apply {
            // The recovery query enumerates only pending rows; the item query reads state.
            val value = pending
            if (uri.lastPathSegment == "42" && value != null) addRow(arrayOf(value))
            else if (value == 1) addRow(arrayOf(42L))
        }

        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
        ): Int {
            check(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING) == 0)
            pending = 0
            publishes++
            if (pauseAfterPublish == true) pause()
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            check(pending == 1)
            deletes++
            pending = null
            row.delete()
            return 1
        }
    }
}

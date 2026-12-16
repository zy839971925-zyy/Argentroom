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
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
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

/* Argentroom for Android — provider labels, MIME routing and source ownership. GPLv3. */
package com.argentroom.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import com.argentroom.app.editor.prepareIncomingImage
import com.argentroom.app.export.resolveBatchSources
import com.argentroom.app.source.LatestSourceMutationGate
import com.argentroom.app.source.SourceFileKind
import com.argentroom.app.source.readSourceMetadata
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class SourceMetadataTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val uri = Uri.parse("content://org.example.documents/document/42")
    private val documents = Documents()
    private var streamsOpened = 0

    @Before fun installProvider() {
        val id = requireNotNull(uri.authority)
        documents.attachInfo(app, ProviderInfo().apply { authority = id })
        ShadowContentResolver.registerProviderInternal(id, documents)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            streamsOpened++
            ByteArrayInputStream(byteArrayOf(1, 2, 3))
        }
    }

    @Test fun opaqueVideoAndDocumentIdsDoNotCopyOrFeedTheBatchDecoder() {
        for ((name, kind) in listOf(
            "clip.mov" to SourceFileKind.VIDEO,
            "../DCIM/clip.mcraw" to SourceFileKind.MCRAW,
            "report.PDF" to SourceFileKind.UNSUPPORTED,
        )) {
            documents.label = name
            val result = prepareIncomingImage(app, uri, preferOriginal = false) { true }
            assertEquals(kind, result.metadata.kind)
            assertFalse(result.copied || result.copyFailed)
            assertTrue(resolveBatchSources(app, listOf(uri)).isEmpty())
        }
        assertEquals(0, streamsOpened)
    }

    @Test fun originalIdentitySurvivesUntrustedLabelsAndNoMetadataNeedsASecondStream() {
        documents.label = "../../private\\DCIM/Grand\nCanyon.DNG"
        documents.mime = "image/jpeg" // Some providers report the embedded preview.
        val imported = prepareIncomingImage(app, uri, preferOriginal = true) { true }
        assertEquals(uri, imported.source)
        assertEquals("GrandCanyon.DNG", imported.metadata.name)
        assertEquals(SourceFileKind.RAW, imported.metadata.kind)
        assertEquals(1, documents.queries)
        assertEquals(1, documents.mimeReads)
        assertEquals(0, streamsOpened)
    }

    @Test fun providersCanOmitEitherHintAndLongDisplayNamesKeepTheirDecoderSuffix() {
        documents.label = "景".repeat(550) + ".jpeg"
        documents.mime = null
        val named = readSourceMetadata(app.contentResolver, uri)
        assertEquals(512, named.name.length)
        assertTrue(named.name.endsWith(".jpeg"))
        assertEquals(SourceFileKind.PHOTO, named.kind)
        documents.rejectQuery = true
        documents.mime = "image/heif"
        assertEquals(SourceFileKind.PHOTO, readSourceMetadata(app.contentResolver, uri).kind)
        documents.mime = null
        val anonymous = readSourceMetadata(app.contentResolver, uri)
        assertEquals("42", anonymous.name)
        assertEquals(SourceFileKind.RAW, anonymous.kind)
    }

    @Test fun selectionChangedDuringMetadataQueryStartsNoTransfer() {
        val gate = LatestSourceMutationGate()
        val old = gate.begin()
        documents.label = "still.dng"
        documents.afterQuery = { gate.begin() }
        val result = prepareIncomingImage(app, uri, preferOriginal = false) { gate.isCurrent(old) }
        assertFalse(gate.isCurrent(old))
        assertFalse(result.copied || result.copyFailed)
        assertEquals(0, streamsOpened)
    }

    private class Documents : ContentProvider() {
        var label: String? = null
        var mime: String? = "application/octet-stream"
        var mimeReads = 0
        var queries = 0
        var rejectQuery = false
        var afterQuery: () -> Unit = {}
        override fun onCreate() = true
        override fun getType(uri: Uri): String? {
            mimeReads++
            return mime
        }
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor {
            queries++
            if (rejectQuery) throw UnsupportedOperationException("not queryable")
            afterQuery()
            return MatrixCursor(arrayOf("_id", OpenableColumns.DISPLAY_NAME)).apply {
                addRow(arrayOf("42", label))
            }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri = error("read only")
        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
        ): Int = error("read only")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("read only")
    }
}

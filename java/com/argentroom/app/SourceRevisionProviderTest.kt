/* Argentroom for Android · MediaStore revision admission. GPLv3. */
package com.argentroom.app

import android.database.MatrixCursor
import android.net.Uri
import com.argentroom.app.export.SourceDigests
import com.argentroom.app.export.SourceMediaRevision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceRevisionProviderTest {
    private val item = "content://media/external/images/media/42"

    @Test fun onlyOneExactPlatformRowCanSupplyTheHint() {
        var rows = 0
        val actual = SourceDigests.mediaRevision(
            Uri.parse(item),
            query = { columns ->
                rows++
                assertEquals(listOf("_id", "volume_name", "generation_modified"), columns.toList())
                MatrixCursor(columns).apply { addRow(arrayOf<Any>(42L, "card", 51L)) }
            },
            version = { volume -> assertEquals("card", volume); "catalog" },
        )
        assertEquals(SourceMediaRevision("card", "catalog", 51L), actual)
        assertEquals(1, rows)
    }

    @Test fun pickerDocumentsAndTransformsDoNotConsultMediaStore() {
        for (uri in listOf(
            "content://other/external/images/media/42",
            "content://1@media/external/images/media/42",
            "content://media/picker/0/provider/media/42",
            "content://media/external/video/media/42",
            "content://media/external/images/media/not-a-row",
            "content://media/external/images/media/42/thumbnail",
            "$item?transform=1", "$item#preview", "file:///external/images/media/42",
        )) {
            assertNull(SourceDigests.mediaRevision(
                Uri.parse(uri), { error("unexpected provider call") }, { error("unexpected epoch") },
            ))
        }
    }

    @Test fun incompleteAmbiguousOrWrongVolumeResultsCloseTheCursorAndDoNotAuthorizeReuse() {
        for ((uri, row) in listOf(
            item to arrayOf<Any?>(null, "card", 40L),
            item to arrayOf<Any?>(43L, "card", 40L),
            item to arrayOf<Any?>(42L, null, 40L),
            item to arrayOf<Any?>(42L, "", 40L),
            item to arrayOf<Any?>(42L, "card", 0L),
            item to arrayOf<Any?>(42L, "card", null),
            "content://media/primary/images/media/42" to arrayOf<Any?>(42L, "other", 99L),
        )) {
            lateinit var result: MatrixCursor
            assertNull(SourceDigests.mediaRevision(
                Uri.parse(uri),
                query = { columns -> MatrixCursor(columns).apply { result = this; addRow(row) } },
                version = { error("should not resolve an ambiguous volume") },
            ))
            assertTrue(result.isClosed)
        }
        for (n in listOf(0, 2)) {
            val revision = SourceDigests.mediaRevision(
                Uri.parse(item),
                query = { columns ->
                    MatrixCursor(columns).apply { repeat(n) { addRow(arrayOf<Any>(42L, "card", 12L)) } }
                },
                version = { error("only one row may be trusted") },
            )
            assertNull(revision)
        }
    }

    @Test fun missingRevisionOrDatabaseEpochFallsBackToFullByteChecks() {
        val uri = Uri.parse(item)
        assertNull(SourceDigests.mediaRevision(uri, { null }, { "" }))
        assertNull(SourceDigests.mediaRevision(uri, { throw IllegalArgumentException() }, { "" }))
        assertNull(SourceDigests.mediaRevision(uri, {
            MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf<Any>(42L)) }
        }, { "catalog" }))
        for (epoch in listOf("", " ", null)) {
            assertNull(SourceDigests.mediaRevision(uri, { columns ->
                MatrixCursor(columns).apply { addRow(arrayOf<Any>(42L, "card", 12L)) }
            }, { epoch }))
        }
        assertThrows(SecurityException::class.java) {
            SourceDigests.mediaRevision(uri, { throw SecurityException() }, { "catalog" })
        }
    }

    @Config(sdk = [24])
    @Test fun preGenerationApiNeverQueriesUnsupportedColumns() {
        assertNull(SourceDigests.mediaRevision(
            Uri.parse(item), { error("unsupported") }, { error("unsupported") },
        ))
    }
}

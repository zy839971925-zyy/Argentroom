// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import com.argentroom.app.library.PhoneGallery
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class GalleryCatalogLimitTest {
    private val collection = Uri.parse("content://media/external/images/media")
    private fun cursor(n: Int) = MatrixCursor(arrayOf(
        "_id", "_display_name", "mime_type", "datetaken", "date_modified", "_size",
        "width", "height", "orientation", "generation_modified", "volume_name",
    ), n).apply {
        repeat(n) { i ->
            val id=(i+1).toLong()
            val raw=i%7==0
            addRow(arrayOf<Any?>(id,if(raw)"IMG_$id.dng" else "IMG_$id.jpg",
                if(raw)"image/x-adobe-dng" else "image/jpeg",
                1_800_000_000_000L-i*1000L,1_800_000_000L-i,1_000_000L+id,
                4032,3024,if(i%2==0)90 else 0,id,"external_primary"))
        }
    }

    @Test fun realAndroidCursorRetainsAllFiftyThousandMetadataRowsOnNormalDevice() {
        cursor(50_000).use { c ->
            var epochs = 0
            val listing = PhoneGallery.readRows(collection,c,CancellationSignal(),limit=PhoneGallery.catalogLimit(false)) {
                epochs++; "epoch"
            }
            assertEquals(50_000,listing.entries.size)
            assertEquals(50_000,listing.aspects.size)
            assertTrue(listing.entries.any { it.documentUri.endsWith("/50000") })
            assertEquals(7143,listing.entries.count { it.isRaw })
            assertFalse(listing.truncated)
            assertEquals(1,epochs)
            assertEquals(3024f/4032f,listing.aspects["$collection/1"]!!,1e-6f)
        }
    }

    @Test fun conservativeLowRamCatalogAndActualRemainingRowsAreExplicit() {
        cursor(50_000).use { c ->
            val listing=PhoneGallery.readRows(collection,c,CancellationSignal(),limit=PhoneGallery.catalogLimit(true)) { "epoch" }
            assertEquals(20_000,listing.entries.size)
            assertTrue(listing.truncated)
            assertFalse(listing.entries.any { it.documentUri.endsWith("/50000") })
        }
        cursor(60_001).use { c ->
            val listing=PhoneGallery.readRows(collection,c,CancellationSignal(),limit=PhoneGallery.catalogLimit(false)) { "epoch" }
            assertEquals(60_000,listing.entries.size)
            assertTrue(listing.truncated)
        }
        cursor(2).use { c ->
            assertFalse(PhoneGallery.readRows(collection,c,CancellationSignal(),limit=2) { "epoch" }.truncated)
        }
    }

    @Test fun restrictedAccessRetainsOnlyListingScopeAndCancellationDoesNotReturnPartialRows() {
        cursor(5).use { c ->
            val listing=PhoneGallery.readRows(collection,c,CancellationSignal(),restricted=true,limit=2) {
                error("restricted listing must not share a previous volume epoch")
            }
            assertEquals(2,listing.entries.size)
            assertTrue(listing.truncated)
            assertTrue(listing.entries.all { it.sourceRevision?.listing != null })
        }
        cursor(3).use { c ->
            val signal=CancellationSignal().apply { cancel() }
            assertThrows(OperationCanceledException::class.java) {
                PhoneGallery.readRows(collection,c,signal) { error("cancelled") }
            }
        }
    }
}

/* Argentroom for Android — real cursor and app-private recipe checks. GPLv3. */
package com.argentroom.app

import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class LibraryProviderTest {
    private val collection = Uri.parse("content://media/external/images/media")
    private val columns = arrayOf(
        "_id", "_display_name", "mime_type", "datetaken", "date_modified", "_size", "width", "height", "orientation",
    )

    private fun scan(
        generation: Long? = 7,
        owner: String = "external_primary",
        restricted: Boolean = false,
        version: (String) -> String? = { "A" },
    ): GalleryListing {
        val docs = MatrixCursor(arrayOf(*columns, "generation_modified", "volume_name"))
        repeat(40) { id ->
            docs.addRow(arrayOf<Any?>(id + 1, "IMG_$id.jpg", "image/jpeg", 999L, 13L, 2000L, 400, 300, 90, generation, owner))
        }
        return docs.use { PhoneGallery.readRows(collection, it, CancellationSignal(), restricted=restricted, version=version) }
    }

    @Test fun aCaptureDateIsNotTheRevisionAndEpochIsQueriedOncePerVolume() {
        val requests = mutableListOf<String>()
        val listing = scan { requests += it; "A" }
        assertEquals(listOf("external_primary"), requests)
        assertEquals(40, listing.entries.size)
        val one = listing.entries.first()
        assertEquals(999L, one.modifiedMs)
        assertEquals(0.75f, listing.aspects[one.documentUri])
        val frame = one.browseFrame()
        assertEquals(LibraryRevision(13_000L, 7, "A", "external_primary"), frame.revision)
        assertEquals(frame, scan().entries.first().browseFrame())
        assertNotEquals(frame, scan(generation = 8).entries.first().browseFrame())
        assertNotEquals(frame, scan { "B" }.entries.first().browseFrame())
        assertNotEquals(frame, scan(owner = "sd-card").entries.first().browseFrame())
    }

    @Test fun missingGenerationMissingEpochAndPartialAccessNeverReuseAnotherListing() {
        var attempts = 0
        val unknown = scan { attempts++; null }
        assertEquals(1, attempts)
        assertNotEquals(unknown.entries.first().browseFrame(), scan { null }.entries.first().browseFrame())
        fun unversioned() = scan(generation = null) { error("no generation") }.entries.first().browseFrame()
        fun partial() = scan(restricted = true) { error("no cross-grant cache") }.entries.first().browseFrame()
        assertNotEquals(unversioned(), unversioned())
        assertNotEquals(partial(), partial())
        assertSame(unknown.entries[0].sourceRevision!!.listing, unknown.entries[1].sourceRevision!!.listing)
    }

    @Config(sdk = [24])
    @Test fun oldMediaStoreProjectionHandlesDuplicateAndNullRowsWithoutFreshnessClaims() {
        fun read(): GalleryListing = MatrixCursor(columns).use { docs ->
            for (id in listOf(1, 1, null)) {
                docs.addRow(arrayOf<Any?>(id, "x.jpg", "image/jpeg", null, 2L, 42L, 12, 6, 180))
            }
            PhoneGallery.readRows(collection, docs, CancellationSignal()) { error("no provider epoch") }
        }
        val list = read()
        val photo = list.entries.single()
        assertEquals(2_000L, photo.modifiedMs)
        assertEquals(2f, list.aspects[photo.documentUri])
        assertNotEquals(photo.browseFrame(), read().entries.single().browseFrame())
    }

    @Test fun cancelledQueryNeverPublishesAPartialRoll() {
        val signal = CancellationSignal().apply { cancel() }
        MatrixCursor(columns).use {
            assertThrows(OperationCanceledException::class.java) {
                PhoneGallery.readRows(collection, it, signal) { null }
            }
        }
    }

    @Test fun actualSaveResetAndResaveAreVisibleDuringOneListing() {
        val app = RuntimeEnvironment.getApplication()
        val uri = "content://Example.Provider/tree/DCIM%2F夏日/IMG_001.DNG"
        val key = checkNotNull(Recipes.keyFor(Uri.parse(uri)))
        val json = Presets.toJsonString(ParamsState())
        val probe = LibraryViewModel.androidEditLookup(app).forListing(100)
        assertFalse(probe(uri))
        assertTrue(Recipes.saveJson(app, key, json, "example.dng"))
        assertTrue(probe(uri))
        assertFalse(probe(uri.lowercase()))
        Recipes.delete(app, key)
        assertFalse(probe(uri))
        assertTrue(Recipes.saveJson(app, key, json, "example.dng"))
        assertTrue(probe(uri))
    }
}

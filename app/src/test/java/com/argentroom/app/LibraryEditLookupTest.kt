/* Argentroom for Android — saved-edit badge regression checks. GPLv3. */
package com.argentroom.app

import com.argentroom.app.library.*
import com.argentroom.app.look.Recipes
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryEditLookupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val uri = "content://Example.Provider/tree/DCIM%2F夏日/IMG_001.DNG"
    private fun file(dir: File, document: String) = File(dir, Recipes.keyForDocumentUri(document) + ".json")

    @Test fun keyIsExactlyTheOldHashIncludingCaseEscapesAndUtf8() {
        assertEquals("bdcbbfd16d2c95a93fc2303b660adc47fd130276683fccefd72690e855aaf996", Recipes.keyForDocumentUri(uri))
        assertNotEquals(Recipes.keyForDocumentUri(uri), Recipes.keyForDocumentUri(uri.lowercase()))
        assertNotEquals(Recipes.keyForDocumentUri(uri), Recipes.keyForDocumentUri(uri.replace("%2F", "/")))
        assertNull(Recipes.keyForDocumentUri("  "))
    }

    @Test fun aLargeListingEnumeratesOnceAndOnlyMatchesRealFiles() {
        val dir = tmp.newFolder()
        val rows = List(200) { LibraryEntry("$uri/$it", "$it.jpg", "image/jpeg", it.toLong(), 1L) }
        fun target(n: Int) = file(dir, rows[n].documentUri)
        target(7).writeText("not parsed here")
        target(72).mkdirs()
        File(target(99).path + ".tmp").writeText("interrupted")
        File(target(101).path + ".bad").writeText("quarantined")
        var scans = 0
        var singles = 0
        val lookup = SavedEditLookup({ scans++; dir }) { singles++; false }
        val marked = markEdited(rows, hasEdit = lookup)
        assertEquals(listOf("7.jpg"), marked.filter { it.edited }.map { it.name })
        assertSame(rows[8], marked[8])
        assertEquals(1, scans)
        assertEquals(0, singles)
    }

    @Test fun aSmallListingNeverScansAnUnrelatedLargeDirectory() {
        val lookup = SavedEditLookup({ error("unnecessary directory scan") }) { it == uri }
        assertTrue(lookup.forListing(31)(uri))
    }

    @Test fun aFailedOrChangingScanFallsBackToASingleLookup() {
        val dir = tmp.newFolder()
        var writes = 0L
        val failed = SavedEditLookup({ File(dir, "missing") }) { true }
        val denied = SavedEditLookup({ throw SecurityException("denied") }) { true }
        val changed = SavedEditLookup({ writes++; dir }, { writes }) { true }
        for (lookup in listOf(failed, denied, changed)) assertTrue(lookup.forListing(32)(uri))
    }

    @Test fun aWriteOrDeleteInvalidatesAListingWithoutLeakingBetweenOwners() {
        val first = tmp.newFolder()
        val second = tmp.newFolder()
        var writes = 0L
        fun lookup(dir: File) = SavedEditLookup({ dir }, { writes }) { file(dir, it).isFile }
        val frozen = lookup(first).forListing(40)
        assertFalse(frozen(uri))
        file(first, uri).writeText("{}"); writes++
        assertTrue(frozen(uri))
        assertFalse(lookup(second).forListing(40)(uri))
        val again = lookup(first).forListing(40)
        assertTrue(again(uri))
        assertTrue(file(first, uri).delete())
        assertFalse(again(uri))
        writes++
        assertFalse(frozen(uri))
    }

    @Test fun aValidOrDanglingLinkMatchesTheOriginalIsFileContract() {
        val dir = tmp.newFolder()
        val target = tmp.newFile().apply { writeText("{}") }
        Files.createSymbolicLink(file(dir, uri).toPath(), target.toPath())
        val lookup = SavedEditLookup({ dir }) { error("unexpected fallback") }.forListing(32)
        assertTrue(lookup(uri))
        assertTrue(target.delete())
        assertFalse(lookup(uri))
    }

    @Test fun cancellationStopsTheRemainingBadgeProbes() {
        val owner = Job()
        var checks = 0
        val rows = List(1_000) { LibraryEntry("$uri/$it", "$it.jpg", "image/jpeg", 1L, 1L) }
        assertThrows(CancellationException::class.java) {
            markEdited(rows, owner) { if (++checks == 9) owner.cancel(); false }
        }
        assertEquals(9, checks)
    }
}

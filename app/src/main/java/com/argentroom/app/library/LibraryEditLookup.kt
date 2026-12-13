/*
 * Argentroom for Android — one disk listing for the Library's Edited badges. GPLv3.
 * The badges are hints. Opening, saving and deleting still go through Recipes.
 */
package com.argentroom.app.library

import com.argentroom.app.look.Recipes
import java.io.File

internal fun interface LibraryEditLookup {
    operator fun invoke(documentUri: String): Boolean

    /** Fresh per listing, on IO. Never cache a list of private filenames across refreshes. */
    fun forListing(count: Int): LibraryEditLookup = this
}

internal class SavedEditLookup(
    private val directory: () -> File,
    private val revision: () -> Long = { Recipes.directoryRevision },
    private val single: LibraryEditLookup,
) : LibraryEditLookup {
    override fun invoke(documentUri: String): Boolean = single(documentUri)

    override fun forListing(count: Int): LibraryEditLookup {
        // A few files are cheaper to stat directly than enumerating a large recipe folder.
        if (count < 32) return this
        val before = revision()
        val dir: File
        val files: Array<String>
        try {
            dir = directory()
            files = dir.list { _, name -> name.length == 69 && name.endsWith(".json") } ?: return this
        } catch (_: SecurityException) {
            return this
        }
        if (before != revision()) return this
        // Most photos have no edits. Only a hit checks the actual file; old quarantines,
        // directories and interrupted writes must not turn on a badge.
        val candidates = files.toHashSet()
        return LibraryEditLookup { uri ->
            // An edit landed during this listing. Its new filename might not be in the set.
            if (before != revision()) return@LibraryEditLookup single(uri)
            if (candidates.isEmpty()) return@LibraryEditLookup false
            val key = Recipes.keyForDocumentUri(uri) ?: return@LibraryEditLookup false
            val name = "$key.json"
            name in candidates && File(dir, name).isFile
        }
    }
}

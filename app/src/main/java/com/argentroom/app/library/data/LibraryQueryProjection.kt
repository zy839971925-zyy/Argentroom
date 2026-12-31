// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.ui.SpectraLoadingIndicator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val ASYNC_QUERY_THRESHOLD = 2048
internal val libraryQueryLane = ProcessDispatchers.default.limitedParallelism(1)

/** The source listing is an immutable view-model snapshot, not a structural
 * key that could compare 60k entries during every composition. The view style
 * changes row packing, not search/filter/order. */
internal class LibraryProjectionKey(
    private val listing: List<LibraryEntry>,
    query: LibraryQuery,
) {
    private val criteria = query.copy(view = LibraryView.JUSTIFIED)
    override fun equals(other: Any?) =
        other is LibraryProjectionKey && listing === other.listing && criteria == other.criteria
    override fun hashCode() = 31 * System.identityHashCode(listing) + criteria.hashCode()
}

internal class LibraryQueryProjection(
    private val key: LibraryProjectionKey,
    /** null means pending, not an empty completed selection. */
    val entries: List<LibraryEntry>?,
) {
    fun current(listing: List<LibraryEntry>, query: LibraryQuery): List<LibraryEntry>? =
        entries?.takeIf { key == LibraryProjectionKey(listing,query) }
}

/**
 * Large directories sort/filter on one cancellable background lane. A new
 * listing or filter gets an independent result state immediately. Never display
 * or act on another generation's rows; same criteria with just a view-layout
 * change reuse the verified projection. Small lists remain immediate.
 */
@Composable
internal fun rememberLibraryQueryProjection(
    listing: List<LibraryEntry>,
    query: LibraryQuery,
    worker: CoroutineDispatcher = libraryQueryLane,
): LibraryQueryProjection {
    val key = LibraryProjectionKey(listing,query)
    val result = remember(key) {
        mutableStateOf(if (listing.size <= ASYNC_QUERY_THRESHOLD) applyLibraryQuery(listing,query) else null)
    }
    LaunchedEffect(key,worker) {
        if (result.value == null) {
            val projected = withContext(worker) {
                val context = currentCoroutineContext()
                applyLibraryQuery(listing,query) { context.ensureActive() }
            }
            // withContext's prompt cancellation and this key-specific slot
            // both prevent a late projection from replacing a newer result.
            result.value = projected
        }
    }
    val entries = result.value
    return remember(key,entries) { LibraryQueryProjection(key,entries) }
}

@Composable
internal fun LibraryQueryPending(modifier: Modifier = Modifier) {
    val text = stringResource(R.string.library_loading)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        SpectraLoadingIndicator(color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { contentDescription = text })
    }
}

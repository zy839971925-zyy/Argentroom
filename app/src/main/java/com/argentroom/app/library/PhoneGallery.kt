/*
 * Argentroom for Android -- the Library's Gallery tab: the phone's own photos. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Read from MediaStore with READ_MEDIA_IMAGES (READ_EXTERNAL_STORAGE up to Android 12). On
 * Android 14 the user may allow only a selection of photos (READ_MEDIA_VISUAL_USER_SELECTED);
 * MediaStore then returns just those, and the tab says so and offers to change the selection.
 */
package com.argentroom.app.library

import com.argentroom.app.diagnostics.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.galleryPermissionsFor
import android.Manifest
import android.app.ActivityManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** How much of the phone's photos the app may read. */
internal enum class GalleryAccess { FULL, PARTIAL, NONE }

/** One listing: the frames, and the shapes MediaStore already knows (no file is opened). */
internal data class GalleryListing(
    val entries: List<LibraryEntry>,
    val aspects: Map<String, Float>,
    /** More provider rows existed beyond the bounded metadata catalog. */
    val truncated: Boolean = false,
)

internal fun interface GalleryLister {
    /** Blocking; called on the IO dispatcher. */
    fun list(signal: CancellationSignal): GalleryListing
}

internal data class GalleryUiState(
    val access: GalleryAccess = GalleryAccess.NONE,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val entries: List<LibraryEntry> = emptyList(),
    val catalogTruncated: Boolean = false,
)

internal object PhoneGallery {
    // Both columns exist since API 1 under ImageColumns and since 29 under MediaColumns too;
    // named once here so neither deprecation nor an ambiguous inherited constant gets in.
    private const val COLUMN_DATE_TAKEN = "datetaken"
    private const val COLUMN_ORIENTATION = "orientation"

    /** Bound metadata, not decoded pixels. A normal phone roll may exceed 50k.
     * Only low-RAM devices retain the previous conservative 20k row cap. */
    const val MAX_FRAMES = 60_000
    const val LOW_RAM_MAX_FRAMES = 20_000
    internal fun catalogLimit(lowRam: Boolean): Int = if (lowRam) LOW_RAM_MAX_FRAMES else MAX_FRAMES

    /** The permissions to ask for: Android 14 adds the partial "selected photos" one. */
    fun permissions(): Array<String> = galleryPermissionsFor(Build.VERSION.SDK_INT).toTypedArray()

    fun access(context: Context): GalleryAccess {
        fun granted(permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_MEDIA_IMAGES) ->
                GalleryAccess.FULL
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> GalleryAccess.PARTIAL
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_EXTERNAL_STORAGE) ->
                GalleryAccess.FULL
            else -> GalleryAccess.NONE
        }
    }

    /**
     * A MediaStore photo the app can read again after a restart: an external-volume item while
     * the app holds a photos permission. Not a photo picker URI (content://media/picker/...),
     * whose grant is per pick. Partial access counts too: the editor then keeps the photo's own
     * URI (and so one recipe for it whatever the access), and if the user later drops it from
     * the selection, restoring asks for the photo again like any revoked source.
     */
    fun isReadable(context: Context, uri: String): Boolean =
        uri.startsWith("content://media/external") && access(context) != GalleryAccess.NONE

    /** Width over height as shown, from MediaStore's size and rotation; null when unknown. */
    internal fun aspectOf(width: Int, height: Int, orientation: Int): Float? {
        if (width <= 0 || height <= 0) return null
        val turned = orientation % 180 != 0
        return if (turned) height.toFloat() / width else width.toFloat() / height
    }

    fun androidLister(context: Context): GalleryLister {
        val app = context.applicationContext
        return GalleryLister { signal ->
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                COLUMN_DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT,
                COLUMN_ORIENTATION,
            )
            fun query(columns: Array<String>) = app.contentResolver.query(
                collection, columns, null, null, "${MediaStore.Images.Media.DATE_MODIFIED} DESC", signal,
            )
            val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    query(arrayOf(*projection, MediaStore.MediaColumns.GENERATION_MODIFIED, MediaStore.MediaColumns.VOLUME_NAME))
                } catch (_: IllegalArgumentException) {
                    // An older vendor provider can reject the optional revision columns.
                    signal.throwIfCanceled()
                    query(projection)
                }
            } else {
                query(projection)
            } ?: error("provider returned no cursor")
            val lowRam = runCatching { app.getSystemService(ActivityManager::class.java)?.isLowRamDevice }
                .getOrNull() ?: true // unknown device budget remains conservative
            cursor.use {
                readRows(collection, it, signal, restricted = access(app) != GalleryAccess.FULL,
                    limit = catalogLimit(lowRam)) { volume ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        runCatching { MediaStore.getVersion(app, volume) }.getOrNull()
                    } else null
                }
            }
        }
    }

    /** A volume can be rebuilt with reused ids and generations. Read its epoch once per query. */
    internal fun readRows(
        collection: Uri,
        c: Cursor,
        signal: CancellationSignal,
        restricted: Boolean = false,
        limit: Int = MAX_FRAMES,
        version: (String) -> String?,
    ): GalleryListing {
        val id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val name = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
        val mime = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
        val taken = c.getColumnIndexOrThrow(COLUMN_DATE_TAKEN)
        val modified = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
        val size = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
        val width = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
        val height = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
        val orientation = c.getColumnIndexOrThrow(COLUMN_ORIENTATION)
        val generation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            c.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED)
        } else -1
        val volume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
        } else -1
        val rows = ArrayList<LibraryEntry>()
        val aspects = HashMap<String, Float>()
        val versions = HashMap<String, String?>()
        val scope = LibraryRevision.ListingScope()
        require(limit in 1..MAX_FRAMES)
        while (rows.size < limit) {
            signal.throwIfCanceled()
            if (!c.moveToNext()) break
            if (c.isNull(id)) continue
            val uri = ContentUris.withAppendedId(collection, c.getLong(id)).toString()
            val seconds = if (c.isNull(modified)) 0L else c.getLong(modified)
            val modifiedMs = if (seconds in 1L..(Long.MAX_VALUE / 1000L)) seconds * 1000L else 0L
            val gen = if (generation < 0 || c.isNull(generation)) null else c.getLong(generation).takeIf { it >= 0L }
            val owner = if (volume < 0) null else c.getString(volume)?.takeIf { it.isNotBlank() }
            val epoch = if (restricted || gen == null || owner == null) null else {
                if (owner !in versions) versions[owner] = version(owner)?.takeIf { it.isNotBlank() }
                versions[owner]
            }
            val rev = LibraryRevision(
                modifiedMs, gen, epoch, owner ?: collection.toString(), listing = if (epoch == null) scope else null,
            )
            rows += LibraryEntry(
                documentUri = uri,
                name = c.getString(name) ?: uri.substringAfterLast('/'),
                mimeType = c.getString(mime),
                modifiedMs = if (!c.isNull(taken) && c.getLong(taken) > 0L) c.getLong(taken) else modifiedMs,
                sizeBytes = if (c.isNull(size)) -1L else c.getLong(size),
                sourceRevision = rev,
            )
            aspectOf(c.getInt(width), c.getInt(height), c.getInt(orientation))?.let { aspects.putIfAbsent(uri, it) }
        }
        signal.throwIfCanceled()
        // Distinguish an exact-size result from actual unexamined provider
        // rows, without collecting more metadata or opening another image.
        val truncated = rows.size == limit && c.moveToNext()
        signal.throwIfCanceled()
        return GalleryListing(libraryEntriesOf(rows), aspects, truncated)
    }
}

/**
 * The Gallery tab's state: what access the app has, and the phone's photos when it has any.
 * Selection works as in the folder grid. [access] is read again on every [refresh], since the
 * user can change it in system settings at any time.
 */
internal class GalleryViewModel(
    private val lister: GalleryLister,
    private val access: () -> GalleryAccess,
    private val io: CoroutineDispatcher,
    private val hasEdit: LibraryEditLookup = LibraryEditLookup { false },
    private val onAccessLimited: () -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(GalleryUiState(access = runCatching(access).getOrDefault(GalleryAccess.NONE)))
    val state: StateFlow<GalleryUiState> = _state.asStateFlow()

    private val _aspects = MutableStateFlow<Map<String, Float>>(emptyMap())
    val aspects: StateFlow<Map<String, Float>> = _aspects.asStateFlow()

    private val _selection = MutableStateFlow<Set<String>>(emptySet())
    val selection: StateFlow<Set<String>> = _selection.asStateFlow()

    private var loadJob: Job? = null

    private fun clearRows(now: GalleryAccess, failed: Boolean = false) {
        _selection.value = emptySet()
        _aspects.value = emptyMap()
        _state.value = GalleryUiState(access = now, failed = failed)
        onAccessLimited()
    }

    fun refresh() {
        loadJob?.cancel()
        val now = runCatching(access).getOrDefault(GalleryAccess.NONE)
        // Partial → partial can mean an entirely different set of photos. Remove the
        // previous frames before a slow provider starts, not only once it answers.
        if (now != GalleryAccess.FULL || now != _state.value.access) clearRows(now)
        if (now == GalleryAccess.NONE) return
        val previousRows = _state.value.entries
        _state.value = _state.value.copy(access = now, loading = true, failed = false)
        loadJob = viewModelScope.launch {
            val owner = coroutineContext[Job]
            val listing = try {
                readFromProvider(io) { signal ->
                    val raw = lister.list(signal)
                    signal.throwIfCanceled()
                    val frames = markEdited(raw.entries, owner, hasEdit)
                    raw.copy(entries = reuseEqualLibraryRows(previousRows, frames) { owner?.ensureActive() })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Diag.w("gallery listing failed: ${failure.javaClass.simpleName}")
                null
            }
            ensureActive()
            val granted = runCatching(access).getOrDefault(GalleryAccess.NONE)
            if (listing == null || granted != now) {
                clearRows(granted, failed = granted != GalleryAccess.NONE)
                return@launch
            }
            _aspects.value = listing.aspects
            _selection.value = retainedSelection(_selection.value, listing.entries, _state.value.entries)
            _state.value = GalleryUiState(access = now, entries = listing.entries, catalogTruncated = listing.truncated)
        }
    }

    fun retainVisible(shown: List<LibraryEntry>) {
        _selection.value = retainedSelection(_selection.value, shown)
    }

    fun toggleSelected(uri: String) {
        _selection.value = _selection.value.let { if (uri in it) it - uri else it + uri }
    }

    fun selectAll(uris: Collection<String>) { _selection.value = LinkedHashSet(uris) }

    fun selectRange(shown: List<LibraryEntry>, anchor: String, to: String, base: Set<String>) {
        _selection.value = selectionRange(shown, anchor, to, base)
    }

    fun toggleDay(uris: Collection<String>) {
        val current = _selection.value
        _selection.value = if (uris.all { it in current }) current - uris.toSet() else current + uris
    }

    fun clearSelection() { _selection.value = emptySet() }
}

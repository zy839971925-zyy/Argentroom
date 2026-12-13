/* Argentroom for Android — provider metadata for one selected still. GPLv3. */
package com.argentroom.app.source

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.argentroom.app.AtomicJsonStore

/** Display/routing hints only. Neither value is a filesystem path or a cache identity. */
internal data class SourceMetadata(val name: String, val mime: String?) {
    val kind: SourceFileKind get() = detectSourceKind(name, mime)
}

private val unsafeLabelChars = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")

private fun sourceLabel(raw: String?): String? {
    val label = raw?.substringAfterLast('/')?.substringAfterLast('\\')
        ?.replace(unsafeLabelChars, "")?.trim()?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        ?: return null
    // Bound the stored display name without losing the extension that chooses the decoder.
    if (label.length <= 512) return label
    val dot = label.lastIndexOf('.')
    val suffix = if (dot >= label.length - 16) label.substring(dot) else ""
    return AtomicJsonStore.truncateUtf16Safely(label, 512 - suffix.length) + suffix
}

/**
 * Blocking: call on I/O. Opaque /document/42 and picker IDs frequently have no extension.
 * Some providers omit one of the two metadata calls; query them independently. Do not
 * reopen a cloud stream or start decoding merely to choose the route.
 */
internal fun readSourceMetadata(resolver: ContentResolver, uri: Uri): SourceMetadata {
    val displayName = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getString(index) else null
        }
    } catch (_: RuntimeException) {
        null
    }
    val mime = try {
        resolver.getType(uri)
    } catch (_: RuntimeException) {
        null
    }
    return SourceMetadata(sourceLabel(displayName) ?: sourceLabel(uri.lastPathSegment) ?: "photo", mime)
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.export.EXPORT_BRAND
import com.argentroom.app.source.ShotExif
import java.io.File
import java.util.Properties

/**
 * Keep only public shooting fields from the JPEG taken at this very same RAW shutter.
 * RAW pixels/metadata are never rewritten. Do not keep a second full-resolution JPEG.
 * No timestamp, GPS, serials, names/comments or image bytes are persisted here. This
 * mirrors the already-existing use of the paired JPEG for live RAW development.
 */
internal object SpCaptureShotExif {
    private const val DIR = "shot-exif"
    private const val LIMIT = 8_192L

    private fun file(cameraDirectory: File, fileName: String): File =
        File(File(cameraDirectory, DIR), fileName.substringBeforeLast('.') + ".properties")

    fun retain(cameraDirectory: File, selected: File, jpeg: File) {
        if (!selected.extension.equals("dng", true) || !jpeg.isFile || jpeg.length() <= 0L) return
        val target = file(cameraDirectory, selected.name)
        runCatching {
            val tags = ShotExif.read(ExifInterface(jpeg.absolutePath))
            if (tags.isEmpty()) return
            val atomic = AtomicFile(target)
            val stream = atomic.startWrite()
            try {
                Properties().apply { putAll(tags) }.store(stream, null)
                atomic.finishWrite(stream)
            } catch (failure: Exception) {
                atomic.failWrite(stream)
                throw failure
            }
        }
    }

    fun portableFile(cameraDirectory:File,selected:File):File=file(cameraDirectory,selected.name)

    /** Only the allowlisted fields from that verified project. The source
     * image is untouched; this is the same optional auxiliary JPEG metadata. */
    fun restorePortable(cameraDirectory:File,selected:File,tags:Map<String,String>) {
        if(tags.isEmpty()) return
        require(selected.extension=="dng" && tags==ShotExif.validated(tags))
        val target=portableFile(cameraDirectory,selected)
        check(!target.exists())
        val parent=checkNotNull(target.parentFile)
        check(parent.isDirectory||parent.mkdirs()||parent.isDirectory)
        val atomic=AtomicFile(target)
        val stream=atomic.startWrite()
        try {
            Properties().apply { putAll(tags) }.store(stream,null)
            atomic.finishWrite(stream)
        } catch(failure:Exception) {
            atomic.failWrite(stream)
            throw failure
        }
    }

    /** Only this app's camera, exact retained/staged paths and matching timestamped stem.
     * If the matching negative was deleted, stale data may not be used. */
    fun resolve(app: Context, uri: Uri, primaryTags: Map<String, String>): Map<String, String> {
        if (!SpCameraStorage.isCapture(app, uri)) return primaryTags
        val name = uri.lastPathSegment ?: return primaryTags
        if (SpCameraCaptureFiles.shutterDate(name, EXPORT_BRAND) == null) return primaryTags
        val dir = SpCameraStorage.directory(app)
        val staged = File(dir, "staging")
        val path = if (SpCameraStorage.isRetainedReference(app, uri)) {
            File(dir, name)
        } else {
            val candidate = File(staged, name)
            if (runCatching { SpCameraStorage.uriFor(app, candidate) }.getOrNull() != uri) return primaryTags
            candidate
        }
        if (!path.isFile || path.length() <= 0L) return primaryTags
        fun fromSibling(extension: String): Map<String, String> {
            val sibling = File(staged, path.nameWithoutExtension + "." + extension)
            return runCatching { ShotExif.read(ExifInterface(sibling.absolutePath)) }.getOrDefault(emptyMap())
        }
        val preserved = if (path.parentFile == dir && path.extension == "dng") runCatching {
            val saved = file(dir, name)
            if (saved.length() !in 1..LIMIT) return@runCatching emptyMap()
            AtomicFile(saved).openRead().use { input ->
                val p = Properties().apply { load(input) }
                ShotExif.tags.mapNotNull { key -> p.getProperty(key)?.let { key to it } }.toMap()
            }
        }.getOrDefault(emptyMap()) else emptyMap()
        // The in-app camera currently uses the paired JPEG as live RAW metadata. Complete
        // that representation with real RAW tags when they were not present in the JPEG.
        val preferred = when {
            preserved.isNotEmpty() -> preserved
            path.parentFile == staged && path.extension == "dng" -> fromSibling("jpg")
            else -> emptyMap()
        }
        val fallback = if (path.parentFile == staged && path.extension == "jpg" && !ShotExif.complete(primaryTags))
            fromSibling("dng") else emptyMap()
        if (preferred.isEmpty() && fallback.isEmpty()) return primaryTags
        val shot = ShotExif.fill(ShotExif.fill(preferred, primaryTags), fallback).filterKeys { it in ShotExif.tagSet }
        // Keep the canonical shot tags as groups; never import location/timestamp/serial from
        // a different representation. Protect all unrelated output EXIF tags verbatim.
        return (primaryTags - ShotExif.tagSet) + shot
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.argentroom.app.AtomicJsonStore
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.EXPORT_BRAND
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.Recipes
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

/** Only a verified link can point back to the original. A print without one stays a
 * print: it is safe to view, or explicitly select as a new image, never silently rerun. */
internal data class CameraPrintMatch(val original: Uri?)

/**
 * Private camera receipts. No image, path, gallery ID, location, recipe settings or preview
 * is added to the public JPEG. The exact *post-EXIF* digest is already available at encode.
 *
 * A directory is the intent record, created before publication. A seal is added only after
 * publication, retention and sidecar save. A crash in between, a damaged receipt or another
 * exposure producing the exact same print therefore cannot pick the wrong negative. No
 * recovery step republishes anything. Everything here does blocking IO on a worker.
 */
internal class CameraPrintLedger(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "camera-prints-v1")

    internal class Pending internal constructor(
        internal val directory: File,
        internal val original: Uri,
        internal val recipeDigest: String,
        internal val printBytes: Long,
        internal val printDigest: String,
    )

    /** Metadata lookup and a mkdir only. Never read the negative or rehash the JPEG here. */
    fun prepare(original: Uri, recipeJson: String, printBytes: Long, printDigest: String): Pending? =
        runCatching {
            require(SpCameraStorage.isRetainedReference(app, original))
            require(printBytes > 0 && SHA.matches(printDigest))
            val source = checkNotNull(Recipes.keyFor(original))
            val recipe = digest(recipeJson)
            val pending = File(File(File(root, printBytes.toString()), printDigest), binding(source, recipe))
            check(pending.isDirectory || pending.mkdirs() || pending.isDirectory)
            Pending(pending, original, recipe, printBytes, printDigest)
        }.onFailure { Diag.w("camera receipt unavailable: ${it.javaClass.simpleName}") }.getOrNull()

    /** Run after the terminal update on a single background lane. No bitmap, editor or
     * renderer is retained. A link is bound to both files, never just to a URI or name. */
    fun seal(pending: Pending, retained: Uri, isCurrent: () -> Boolean = { true }): Boolean =
        runCatching {
            check(isCurrent() && retained == pending.original && SpCameraStorage.isRetainedOriginal(app, retained))
            val name = checkNotNull(retained.lastPathSegment)
            val file = File(SpCameraStorage.directory(app), name)
            val bytes = file.length()
            val sha = file.inputStream().use { checkNotNull(cameraPayloadSha256(it, bytes, isCurrent)) }
            val key = checkNotNull(Recipes.keyFor(retained))
            check(isCurrent() && pending.directory.name == binding(key, pending.recipeDigest))
            val seal = File(pending.directory, SEAL)
            val json = JSONObject()
                .put("version", 1)
                .put("negative", name)
                .put("sourceKey", key)
                .put("recipeDigest", pending.recipeDigest)
                .put("negativeBytes", bytes)
                .put("negativeDigest", sha)
                .put("printDigest", pending.printDigest)
                .put("printBytes", pending.printBytes)
            AtomicJsonStore.writeUtf8(seal, json.toString(), MAX_BYTES)
            true
        }.onFailure { Diag.w("camera receipt not sealed: ${it.javaClass.simpleName}") }.getOrDefault(false)

    /** A MediaStore row can be redacted, edited in place or reused. Keep only a
     * hashed local hint. It can veto an edit; it can NEVER grant one. */
    private fun hintFile(uri: Uri): File? {
        if (uri.scheme != "content" || uri.authority != "media") return null
        return File(root, "published-" + digest(uri.toString()))
    }

    fun notePublication(pending: Pending, published: Uri) {
        val marker = hintFile(published) ?: return
        runCatching { AtomicJsonStore.writeUtf8(marker, pending.printDigest, MAX_BYTES) }
            .onFailure { Diag.w("camera publication hint unavailable: ${it.javaClass.simpleName}") }
    }

    fun lookup(print: Uri, isCurrent: () -> Boolean): CameraPrintMatch? =
        lookupSelection(print, print, isCurrent)

    /** Examine only the selected bytes. [incoming] may be the MediaStore origin
     * of a private picker copy. The name/size/URI is never proof of a link. */
    fun lookupSelection(print: Uri, incoming: Uri, isCurrent: () -> Boolean): CameraPrintMatch? {
        if (!isCurrent() || SpCameraStorage.isCapture(app, print) || !root.isDirectory) return null
        val hint = hintFile(incoming)?.takeIf { it.isFile }
        fun unverified() = if (hint != null && isCurrent()) CameraPrintMatch(null) else null
        val length = runCatching {
            app.contentResolver.query(print, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                val size = it.getColumnIndex(OpenableColumns.SIZE)
                if (size < 0 || !it.moveToFirst() || it.isNull(size)) null else it.getLong(size)
            }
        }.getOrNull()?.takeIf { it > 0 } ?: return unverified()
        val sameSize = File(root, length.toString())
        if (!isCurrent()) return null
        if (!sameSize.isDirectory) return unverified()
        val hash = runCatching {
            app.contentResolver.openInputStream(print)?.use { cameraPayloadSha256(it, length, isCurrent) }
        }.getOrNull() ?: return unverified()
        if (!isCurrent()) return null
        if (hint != null && runCatching { AtomicJsonStore.readUtf8(hint, MAX_BYTES) }.getOrNull() != hash) {
            return unverified()
        }
        val matches = File(sameSize, hash)
        if (!matches.isDirectory) return unverified()
        val original = runCatching {
            val entry = matches.listFiles()?.singleOrNull() ?: return@runCatching null
            val seal = File(entry, SEAL)
            if (!seal.isFile) return@runCatching null
            val data = AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(seal, MAX_BYTES))
            val name = data.getString("negative")
            if (data.getInt("version") != 1 || data.getLong("printBytes") != length ||
                data.getString("printDigest") != hash || SpCameraCaptureFiles.shutterDate(name, EXPORT_BRAND) == null
            ) return@runCatching null
            val file = File(SpCameraStorage.directory(app), name)
            val uri = SpCameraStorage.uriFor(app, file)
            val key = checkNotNull(Recipes.keyFor(uri))
            val recipe = data.getString("recipeDigest")
            if (!SHA.matches(recipe) || key != data.getString("sourceKey") || entry.name != binding(key, recipe) ||
                !SpCameraStorage.isRetainedOriginal(app, uri) || uri.lastPathSegment != name ||
                file.length() != data.getLong("negativeBytes") || !isCurrent()
            ) return@runCatching null
            val sha = file.inputStream().use { cameraPayloadSha256(it, file.length(), isCurrent) }
            if (sha != data.getString("negativeDigest") || !isCurrent()) return@runCatching null
            // The user's CURRENT edit can differ from the exposure recipe. Never undo it,
            // restore a deliberate clear, or replace a future/corrupt sidecar by defaults.
            if (Recipes.peek(app, key) == null || matches.listFiles()?.singleOrNull() != entry) return@runCatching null
            uri
        }.getOrNull()
        return if (isCurrent()) CameraPrintMatch(original) else null
    }

    private fun binding(key: String, recipe: String): String = digest("$key:$recipe")

    private fun digest(value: String): String =
        ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

    private companion object {
        const val MAX_BYTES = 4096
        const val SEAL = "receipt.json"
        val SHA = Regex("[0-9a-f]{64}")
    }
}

internal fun cameraPayloadSha256(input: InputStream, bytes: Long, isCurrent: () -> Boolean): String? {
    if (bytes <= 0L) return null
    val hash = MessageDigest.getInstance("SHA-256")
    val block = ByteArray(64 * 1024)
    var left = bytes
    while (left > 0 && isCurrent()) {
        val count = input.read(block, 0, minOf(left, block.size.toLong()).toInt())
        if (count <= 0) return null
        hash.update(block, 0, count)
        left -= count
    }
    if (left != 0L || !isCurrent() || input.read() != -1) return null
    return ExportCache.hex(hash.digest())
}

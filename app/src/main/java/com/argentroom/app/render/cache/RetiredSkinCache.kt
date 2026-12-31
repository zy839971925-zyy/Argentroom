// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import java.io.File
import java.security.MessageDigest

/** One-time compatible upgrade cleanup. Never recursively remove the private
 * directory, partial data, an unknown file, or user photographs. */
internal object RetiredSkinCache {
    private const val NAME = "selfie_multiclass_256x256.tflite"
    private const val BYTES = 16_371_837L
    private const val SHA = "c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0"

    fun clear(noBackup: File, expectedBytes: Long = BYTES, expectedSha: String = SHA): Boolean = runCatching {
        val root = noBackup.canonicalFile
        val folder = File(root, "skinmodel")
        val target = File(folder, NAME)
        if (folder.canonicalFile != folder || target.canonicalFile != target ||
            !target.isFile || target.length() != expectedBytes) return@runCatching false
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().buffered().use { input ->
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                if (count > 0) digest.update(chunk, 0, count)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != expectedSha) return@runCatching false
        val removed = target.delete()
        if (removed && folder.list()?.isEmpty() == true) folder.delete()
        removed
    }.getOrDefault(false)
}

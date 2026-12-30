// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.storage

import java.io.File
import java.io.IOException

/** Explicit positive allowlist of completed internal cache leaves. Never walks arbitrary
 * directories, follows a link, or accepts a provider URI / saved photograph. */
internal object DisposableCacheArea {
    data class Result(val bytes: Long = 0, val skipped: Boolean = false)
    fun inspect(root: File, clear: Boolean, owns: (String) -> Boolean): Result {
        if (!root.exists()) return Result()
        val base = root.canonicalFile
        val parent = root.absoluteFile.parentFile ?: throw IOException("cache has no parent")
        if (base != File(parent.canonicalFile, root.name)) throw IOException("unexpected cache root")
        val files = root.listFiles() ?: throw IOException("cache directory unavailable")
        var measured = 0L
        var skipped = false
        for (file in files) {
            if (!owns(file.name) || file.canonicalFile != File(base, file.name) || !file.isFile) continue
            val bytes = file.length()
            if (!clear || file.delete()) measured += bytes
            else if (file.exists()) skipped = true
        }
        return Result(measured, skipped)
    }
}

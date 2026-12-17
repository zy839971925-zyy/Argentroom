// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.baselineprofile

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileNotFoundException

/**
 * A single synthetic sRGB image in the test APK's cache, shared through
 * Argentroom's normal VIEW path. No storage permission, device photograph,
 * release-only override, reset of app preferences or external file path.
 * Nothing provided by a caller becomes a file name.
 */
class BenchmarkFrameProvider : ContentProvider() {
    override fun onCreate() = true

    private fun frame(uri: Uri): File {
        val app = checkNotNull(context)
        if (uri != fixtureUri(app)) throw FileNotFoundException("Only the editor fixture is available")
        return prepareFrame(app)
    }

    override fun getType(uri: Uri): String? = if (uri == fixtureUri(checkNotNull(context))) MIME else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only fixture")
        return ParcelFileDescriptor.open(frame(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): Cursor {
        val image = frame(uri)
        val cols = projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols.toTypedArray(), 1).also { cursor ->
            val row = cursor.newRow()
            cols.forEach { name ->
                row.add(when (name) {
                    OpenableColumns.DISPLAY_NAME -> FRAME_NAME
                    OpenableColumns.SIZE -> image.length()
                    else -> null
                })
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}

private const val MIME = "image/png"
internal const val FRAME_STEM = "ArFrame2048"
private const val FRAME_NAME = "$FRAME_STEM.png"
private fun fixtureUri(app: Context): Uri = Uri.parse("content://${app.packageName}.benchframe/editor.png")

@Synchronized
private fun prepareFrame(app: Context): File {
    val dest = File(app.cacheDir, FRAME_NAME)
    if (dest.isFile && dest.length() > 0L) return dest
    val temp = File.createTempFile("ar-bench-", ".png", app.cacheDir)
    val image = Bitmap.createBitmap(2048, 1366, Bitmap.Config.ARGB_8888)
    try {
        val row = IntArray(image.width)
        repeat(image.height) { y ->
            for (x in row.indices) {
                // Smooth ramps, dark and bright texture, hard edges, and
                // chromatic boundaries. Independent of fonts, random and time.
                val r = x shr 3
                val g = y * 255 / (image.height - 1)
                val b = (x xor (y * 3) xor ((x * y) shr 9)) and 255
                row[x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }
            image.setPixels(row, 0, row.size, 0, y, row.size, 1)
        }
        temp.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        check(temp.renameTo(dest)) { "Could not materialise the editor fixture" }
    } finally {
        image.recycle()
        temp.delete()
    }
    return dest
}

internal fun editorFixture(): Intent {
    val app = InstrumentationRegistry.getInstrumentation().context
    val uri = fixtureUri(app)
    prepareFrame(app)
    // The shell launches the activity; the owning test app, not the
    // shell, grants read access. No prefix, write or persistable flag.
    app.grantUriPermission(TARGET_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return Intent(Intent.ACTION_VIEW).setPackage(TARGET_PACKAGE).setDataAndType(uri, MIME)
}

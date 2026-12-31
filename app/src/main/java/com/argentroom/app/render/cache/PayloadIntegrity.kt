// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import android.os.Build
import java.io.EOFException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.json.JSONObject

/** Detect accidental same-length cache corruption, not a security or authentication boundary.
 * Reuses a duplicate view for each transfer. Old Android (24/25) uses one small scratch slab. */
internal class PayloadIntegrity(private val modern: Boolean = Build.VERSION.SDK_INT >= 26) {
    private val crc = CRC32()
    private var scratch: ByteArray? = null
    val value: Long get() = crc.value

    fun add(bytes: ByteBuffer) {
        if (bytes.hasArray()) {
            crc.update(bytes.array(), bytes.arrayOffset() + bytes.position(), bytes.remaining())
        } else if (modern) {
            crc.update(bytes) // API 26; view belongs to the I/O loop, not the caller's render buffer.
        } else {
            val slab = scratch ?: ByteArray(32 * 1024).also { scratch = it }
            while (bytes.hasRemaining()) {
                val n = minOf(bytes.remaining(), slab.size)
                bytes.get(slab, 0, n)
                crc.update(slab, 0, n)
            }
        }
    }
}

internal fun JSONObject.payloadChecksum(key: String): Long? =
    (opt(key) as? Number)?.toLong()?.takeIf { it in 0L..0xffff_ffffL }

/** A cached scene only needs one 64 KiB conversion slab besides its final luminance array. */
internal object SceneCacheIO {
    private const val FLOATS = 16 * 1024
    fun write(file: File, pixels: FloatArray): Long {
        val bytes = ByteArray(minOf(pixels.size, FLOATS) * 4)
        val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val crc = CRC32()
        file.outputStream().use { out ->
            var at = 0
            while (at < pixels.size) {
                val count = minOf(FLOATS, pixels.size - at)
                floats.clear()
                floats.put(pixels, at, count)
                out.write(bytes, 0, count * 4)
                crc.update(bytes, 0, count * 4)
                at += count
            }
        }
        return crc.value
    }

    fun read(file: File, count: Int, expected: Long): FloatArray? {
        require(count > 0 && file.length() == count.toLong() * 4)
        val pixels = FloatArray(count)
        val bytes = ByteArray(minOf(count, FLOATS) * 4)
        val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val crc = CRC32()
        file.inputStream().use { input ->
            var at = 0
            while (at < count) {
                val n = minOf(FLOATS, count - at)
                var have = 0
                while (have < n * 4) {
                    val got = input.read(bytes, have, n * 4 - have)
                    if (got <= 0) throw EOFException("incomplete luminance tap")
                    have += got
                }
                crc.update(bytes, 0, n * 4)
                floats.clear()
                floats.get(pixels, at, n)
                at += n
            }
            if (input.read() != -1) return null
        }
        return pixels.takeIf { crc.value == expected }
    }
}

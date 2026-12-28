// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Caller-owned private capture staging. A successful encoder result is
 * never moved into MediaStore here; the existing original archive must
 * seal it. Incomplete output remains explicitly staged, never mislabeled.
 */
internal sealed interface FreshDngStage {
    data class Complete(val file: File, val bytes: Long, val sha256: String) : FreshDngStage
    data class Incomplete(val file: File?, val failure: String) : FreshDngStage
}

internal object FreshDngStageWriter {
    /** The source image remains alive for the complete synchronous callback. */
    fun write(
        directory: File,
        maxBytes: Long = 512L * 1024 * 1024,
        cancelled: () -> Boolean = { false },
        reserve: (() -> File)? = null,
        encode: (OutputStream) -> Unit,
    ): FreshDngStage {
        require(maxBytes in 1..512L * 1024 * 1024)
        var file: File? = null
        return try {
            if (cancelled()) return FreshDngStage.Incomplete(null, "cancelled")
            require(directory.isDirectory && directory.canonicalFile == directory.absoluteFile)
            // Unique, private file created with exclusive semantics.
            val stage = reserve?.invoke() ?: File.createTempFile("fresh-dng-", ".part", directory)
            file = stage
            require(stage.parentFile==directory&&stage.canonicalFile==stage.absoluteFile&&stage.isFile&&stage.length()==0L)
            val md = MessageDigest.getInstance("SHA-256")
            val count = FileOutputStream(stage).use { fd ->
                var written = 0L
                val out = object : OutputStream() {
                    private fun accept(amount: Int) {
                        if (cancelled()) throw IOException("cancelled")
                        if (amount < 0 || amount > maxBytes - written) throw IOException("output limit")
                    }
                    override fun write(b: Int) {
                        accept(1)
                        fd.write(b)
                        md.update(b.toByte())
                        written++
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        require(off >= 0 && len >= 0 && off <= b.size - len)
                        accept(len)
                        fd.write(b, off, len)
                        md.update(b, off, len)
                        written += len
                    }
                    override fun flush() = fd.flush()
                    // The caller, not the encoder, owns this descriptor.
                    override fun close() = flush()
                }
                encode(out)
                // Even if cancellation arrived after the complete write,
                // preserve the original privately and let the caller decide
                // whether to develop. Do not discard a potentially good DNG.
                out.flush()
                fd.fd.sync()
                written
            }
            require(count >= 8 && stage.length() == count)
            val header = ByteArray(4)
            val read = FileInputStream(stage).use { it.read(header) }
            require(read == 4 && ((header[0] == 0x49.toByte() && header[1] == 0x49.toByte() &&
                header[2] == 42.toByte() && header[3] == 0.toByte()) ||
                (header[0] == 0x4d.toByte() && header[1] == 0x4d.toByte() &&
                    header[2] == 0.toByte() && header[3] == 42.toByte())))
            // A TIFF header alone isn't a decoded RAW assertion. A genuine
            // DngCreator completion and later existing RAW precision/receipt
            // validation are still mandatory on the product path.
            FreshDngStage.Complete(stage, count, md.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
        } catch (failure: Exception) {
            // Do not expose sensitive paths in diagnostics. An unknown partial
            // in this owned capture directory is never reported completed.
            FreshDngStage.Incomplete(file, failure.javaClass.simpleName)
        }
    }
}

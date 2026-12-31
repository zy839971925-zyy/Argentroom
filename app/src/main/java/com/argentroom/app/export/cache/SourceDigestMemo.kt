/*
 * Argentroom for Android — confirmed source identity memo (perf r5). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Every export and every idle pre-render keys its caches on the SHA-256 of the whole source
 * file (ExportCacheKey.digestSource). That is a full read of a 25-80 MB RAW per export, even when
 * the same source was hashed seconds earlier by the pre-render. This memo keeps the digest of a
 * source whose identity was CONFIRMED by a full hash, and serves it again only when a fresh
 * fingerprint of the file still matches the one taken around that full hash.
 *
 * A stable URI alone says nothing about its current bytes. Ordinary providers must supply
 * a regular descriptor and a matching full read bracketed by unchanged stats. With no such
 * evidence, skip reusable caches. Only a versioned MediaStore row with subsecond change
 * metadata can use the sampled fast path: volume, database epoch and generation must match,
 * along with length, inode, device, timestamps and both ends of the file.
 *
 * This is not a lock on an outside editor. Always recheck the source around actual reads,
 * including when an export joins an idle job. No check can exclude a provider swapping A
 * to B and back to A between observations.
 */
package com.argentroom.app.export

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

internal data class SourceMediaRevision(val volume: String, val epoch: String, val generation: Long)

/** What fstat says about an open source; any field the platform cannot give is 0. */
internal data class SourceStat(
    val length: Long,
    val mtimeSeconds: Long,
    val device: Long,
    val inode: Long,
    val changeSeconds: Long = 0L,
    val mtimeNanos: Long = 0L,
    val changeNanos: Long = 0L,
    val revision: SourceMediaRevision? = null,
)

internal class SourceDigestMemo(
    private val capacity: Int = 4,
    private val sampleBytes: Int = 64 * 1024,
) {
    private data class Fingerprint(val stat: SourceStat, val sampleSha: String)
    private class Entry(val fingerprint: Fingerprint, val sha256: String, val bytes: Long)

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>(capacity * 2, 0.75f, true)

    /** Full digests actually computed, for tests and diagnostics. */
    @Volatile var fullDigests: Int = 0
        private set

    /**
     * A reusable identity for a provider URI, or null to skip both caches and idle work.
     * Never memoize just on an opaque provider's length, timestamps or sampled ends.
     */
    fun confirmed(
        key: String,
        stat: () -> SourceStat?,
        open: () -> InputStream?,
        isCancelled: () -> Boolean = { false },
    ): Pair<String, Long>? {
        fun readStat(): SourceStat? {
            checkActive(isCancelled)
            val observed = try {
                stat()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            checkActive(isCancelled)
            return observed
        }
        val before = readStat()
        if (before == null || before.length <= 0 || before.device == 0L || before.inode == 0L) {
            forget(key)
            return null
        }
        val revision = before.revision
        val versioned = revision != null && revision.volume.isNotBlank() &&
            revision.epoch.isNotBlank() && revision.generation > 0 &&
            before.changeSeconds > 0 && before.changeNanos in 1L..999_999_999L
        // Keep the first fstat for the initial sample. A later probe must never reuse it.
        var first = true
        val value = if (versioned) {
            digest(key, { if (first) { first = false; before } else readStat() }, open, isCancelled)
        } else {
            digest(null, { null }, open, isCancelled)
        }
        checkActive(isCancelled)
        if (value == null || value.second != before.length || before != readStat()) {
            forget(key)
            return null
        }
        checkActive(isCancelled)
        return value
    }

    /**
     * The low-level memo. Only [confirmed] admits an outside source to either export cache.
     * A null key forces a complete hash, including for coarse clocks or unknown providers.
     */
    fun digest(
        key: String?,
        stat: () -> SourceStat?,
        open: () -> InputStream?,
        isCancelled: () -> Boolean = { false },
    ): Pair<String, Long>? {
        val before = key?.let { fingerprint(stat, open, isCancelled) }
        if (key != null && before != null) {
            synchronized(lock) { entries[key] }?.let { hit ->
                if (hit.fingerprint == before) {
                    checkActive(isCancelled)
                    return hit.sha256 to hit.bytes
                }
            }
        }
        synchronized(lock) { fullDigests++ }
        val full = ExportCacheKey.digestSource(isCancelled, open) ?: return null
        checkActive(isCancelled)
        if (key == null || before == null) return full
        val after = fingerprint(stat, open, isCancelled)
        if (after != before || full.second != before.stat.length) {
            forget(key)
            return null
        }
        checkActive(isCancelled)
        synchronized(lock) {
            entries[key] = Entry(before, full.first, full.second)
            while (entries.size > capacity) entries.remove(entries.keys.first())
        }
        return full
    }

    private fun checkActive(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("export source probe cancelled")
    }

    fun forget(key: String) = synchronized(lock) { entries.remove(key); Unit }

    private fun fingerprint(
        stat: () -> SourceStat?,
        open: () -> InputStream?,
        isCancelled: () -> Boolean,
    ): Fingerprint? =
        runCatching {
            if (isCancelled()) throw CancellationException("export source probe cancelled")
            val s = stat() ?: return null
            if (s.length <= 0L) return null
            val md = MessageDigest.getInstance("SHA-256")
            md.update("len=${s.length};".toByteArray())
            val stream = open() ?: return null
            stream.use { input ->
                val buffer = ByteArray(sampleBytes)
                val want = minOf(sampleBytes.toLong(), s.length).toInt()
                val head = readFully(input, buffer, want, isCancelled)
                if (head != want) return null
                md.update(buffer, 0, head)
                val tailStart = maxOf(head.toLong(), s.length - sampleBytes)
                if (tailStart < s.length) {
                    if (!skipFully(input, tailStart - head, buffer, isCancelled)) return null
                    val tailLength = (s.length - tailStart).toInt()
                    val tail = readFully(input, buffer, tailLength, isCancelled)
                    if (tail != tailLength) return null
                    md.update("tail@$tailStart;".toByteArray())
                    md.update(buffer, 0, tail)
                }
            }
            Fingerprint(s, ExportCache.hex(md.digest()))
        }.getOrElse { failure ->
            if (failure is CancellationException) throw failure
            null
        }

    private fun readFully(
        input: InputStream,
        buffer: ByteArray,
        want: Int,
        isCancelled: () -> Boolean,
    ): Int {
        var got = 0
        while (got < want) {
            checkActive(isCancelled)
            val n = input.read(buffer, got, want - got)
            if (n <= 0) break
            got += n
        }
        return got
    }

    private fun skipFully(
        input: InputStream,
        count: Long,
        scratch: ByteArray,
        isCancelled: () -> Boolean,
    ): Boolean {
        var left = count
        while (left > 0) {
            if (isCancelled()) throw CancellationException("export source probe cancelled")
            val n = input.skip(left)
            if (n <= 0) {
                // A provider may implement skip() as a no-op. Do not turn a 50 MB RAW
                // into fifty million single-byte provider calls just to sample its tail.
                val read = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
                if (read <= 0) return false
                left -= read
            } else {
                left -= n
            }
        }
        return true
    }
}

/** No path, grant, filename or content digest is ever put in this message. */
internal class ExportSourceChangedException : java.io.IOException("Source changed or became unavailable")

/** Shared by the file, encoded-cache, idle and restored-payload paths. */
internal fun requireSameExportSource(
    expected: Pair<String, Long>,
    current: Pair<String, Long>?,
) {
    if (expected != current) throw ExportSourceChangedException()
}

/** Process-wide memo shared by the export and the idle pre-render. Worker use only. */
internal object SourceDigests {
    private val memo = SourceDigestMemo()

    fun of(
        context: Context,
        uri: Uri,
        isCancelled: () -> Boolean = { false },
    ): Pair<String, Long>? {
        val resolver = context.contentResolver
        return memo.confirmed(
            key = uri.toString(),
            stat = {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val st = android.system.Os.fstat(pfd.fileDescriptor)
                    if (!android.system.OsConstants.S_ISREG(st.st_mode)) {
                        null // Pipes and virtual streams do not establish reusable identity.
                    } else if (Build.VERSION.SDK_INT >= 27) {
                        SourceStat(
                            st.st_size, st.st_mtime, st.st_dev, st.st_ino, st.st_ctime,
                            st.st_mtim.tv_nsec, st.st_ctim.tv_nsec,
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && st.st_ctim.tv_nsec > 0) {
                                mediaRevision(
                                    uri,
                                    query = { columns -> resolver.query(uri, columns, null, null, null) },
                                    version = { volume -> MediaStore.getVersion(context, volume) },
                                )
                            } else null,
                        )
                    } else {
                        SourceStat(st.st_size, st.st_mtime, st.st_dev, st.st_ino, st.st_ctime)
                    }
                }
            },
            open = { resolver.openInputStream(uri) },
            isCancelled = isCancelled,
        )
    }

    /** Real MediaStore image rows only, not picker, document or transformed provider URLs. */
    internal fun mediaRevision(
        uri: Uri,
        query: (Array<String>) -> android.database.Cursor?,
        version: (String) -> String?,
    ): SourceMediaRevision? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uri.scheme != "content" ||
            uri.authority != MediaStore.AUTHORITY || uri.query != null || uri.fragment != null
        ) return null
        val parts = uri.pathSegments
        if (parts.size != 4 || parts[1] != "images" || parts[2] != "media") return null
        val id = parts[3].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        val columns = arrayOf(
            android.provider.BaseColumns._ID, MediaStore.MediaColumns.VOLUME_NAME,
            MediaStore.MediaColumns.GENERATION_MODIFIED,
        )
        return try {
            query(columns)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val row = cursor.getColumnIndexOrThrow(columns[0])
                val volume = cursor.getColumnIndexOrThrow(columns[1])
                val generation = cursor.getColumnIndexOrThrow(columns[2])
                if (cursor.isNull(row) || cursor.getLong(row) != id ||
                    cursor.isNull(volume) || cursor.isNull(generation)
                ) return null
                val owner = cursor.getString(volume) ?: return null
                val revision = cursor.getLong(generation)
                if (cursor.moveToNext() || owner.isBlank() || revision <= 0 ||
                    (parts[0] != MediaStore.VOLUME_EXTERNAL && parts[0] != owner)
                ) return null
                val epoch = version(owner)?.takeIf { it.isNotBlank() } ?: return null
                SourceMediaRevision(owner, epoch, revision)
            }
        } catch (_: IllegalArgumentException) {
            null // Optional columns unavailable: verify the complete file instead.
        }
    }
}

/*
 * Argentroom for Android — on-disk cache of the decoded preview proxy (#288). GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.render

import com.argentroom.app.storage.DisposableCacheArea

import android.content.Context
import android.net.Uri
import android.os.Build
import com.argentroom.engine.LinearImage
import com.argentroom.app.export.SourceDigests
import com.argentroom.app.source.SourceKind
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Persists the bounded linear preview proxy (the [LinearImage] the preview and zoom paths feed
 * the engine) in `cacheDir`, so reopening a recent source, or coming back after process death,
 * skips LibRaw / the platform codec, the linearisation and the rotation.
 *
 * The cached bytes are the decoded float32 buffer itself, not a re-encoding, so a hit hands the
 * engine exactly what a fresh decode would have: the render is unchanged.
 *
 * Identity covers every decode-affecting input, the complete confirmed source SHA-256
 * and length, the cache format, and the installed app build. The same source
 * identity contract as the export cache may reuse a digest only for a versioned
 * MediaStore row bracketed by genuine descriptor/stat evidence. Arbitrary
 * providers without that evidence require a full read or receive no disk cache.
 * Head/tail sampling alone cannot establish source identity.
 *
 * Bounded: an LRU by file mtime, trimmed to [MAX_TOTAL_BYTES] after each write. Only proxies at
 * or below [MAX_EDGE_PX] are cached; full-resolution export decodes never are. Every failure is
 * a miss: a corrupt, truncated or foreign file is deleted and the source decoded normally.
 */
internal object ProxyDiskCache {
    internal const val FORMAT_VERSION = 4
    // Keep one bounded LRU storage bucket across header revisions. Old
    // format keys cannot alias new ones and their bytes remain trim-able.
    private const val DIR_NAME = "proxy-cache-v1"
    internal const val MAX_TOTAL_BYTES = 256L * 1024 * 1024

    class Hit(val image: LinearImage, val usedPlatformFallback: Boolean,val jpegHdrEvidence:JpegHdrInputEvidence)

    /** Cache key for [request] on [uri], or null when this decode must not be cached. */
    fun keyFor(ctx: Context, uri: Uri, request: DecodedSourceCache.Request,
               isCancelled:()->Boolean={false}): String? {
        if (!eligible(request)) return null
        return keyForConfirmed(ctx,request,SourceDigests.of(ctx,uri,isCancelled))
    }

    internal fun eligible(request:DecodedSourceCache.Request):Boolean =
        !request.authorizationRequired && request.maxEdge <= MAX_EDGE_PX

    /** Reuse a full digest already obtained by a live source-revision check. */
    internal fun keyForConfirmed(ctx:Context,request:DecodedSourceCache.Request,
                                 digest:Pair<String,Long>?):String? {
        if (!eligible(request)) return null
        val (sha,bytes)=digest?:return null
        val app=appBuildIdentity(ctx)?:return null
        return cacheKey(request,"bytes=$bytes;sha256=$sha",app)
    }

    fun read(ctx: Context, key: String): Hit? {
        val file = File(dir(ctx), "$key.bin")
        if (!file.isFile) return null
        val hit = runCatching { readFile(file) }.getOrNull()
        if (hit == null) {
            file.delete()
            return null
        }
        file.setLastModified(System.currentTimeMillis())
        return hit
    }

    /** Store [image] under [key]. Never throws; a failed write leaves no partial file behind. */
    fun write(ctx: Context, key: String, image: LinearImage, usedPlatformFallback: Boolean,
              jpegHdrEvidence:JpegHdrInputEvidence=JpegHdrInputEvidence.UNKNOWN) {
        val dir = dir(ctx)
        if (!dir.isDirectory && !dir.mkdirs()) return
        val target = File(dir, "$key.bin")
        val temp = File(dir, "$key.${android.os.Process.myPid()}.${Thread.currentThread().id}.part")
        try {
            image.acquireDataLease().use { lease ->
                val bytes=image.width.toLong()*image.height*3*Float.SIZE_BYTES
                if(bytes<=0L||bytes>MAX_TOTAL_BYTES-ProxyHeader.FIXED_BYTES-256L)return
                val header = encodeHeader(
                    ProxyHeader(image.width, image.height, image.colorSpace, usedPlatformFallback,jpegHdrEvidence),
                )
                val payload = lease.data.duplicate().order(ByteOrder.nativeOrder())
                RandomAccessFile(temp, "rw").use { raf ->
                    raf.setLength(0)
                    val channel = raf.channel
                    while (header.hasRemaining()) channel.write(header)
                    while (payload.hasRemaining()) channel.write(payload)
                }
            }
            if (!temp.renameTo(target)) temp.delete()
        } catch (_: Throwable) {
            temp.delete()
            return
        }
        trim(dir, MAX_TOTAL_BYTES)
    }

    private val completedName = Regex("[0-9a-f]{64}\\.bin")
    // Reads fault to a fresh decode; live .part writes are never selected.
    fun maintain(context: Context, clear: Boolean) =
        DisposableCacheArea.inspect(dir(context), clear, completedName::matches)

    private fun dir(ctx: Context) = File(ctx.cacheDir, DIR_NAME)

    private fun readFile(file: File): Hit? = RandomAccessFile(file, "r").use { raf ->
        val channel = raf.channel
        val fixed = ByteBuffer.allocate(ProxyHeader.FIXED_BYTES)
        while (fixed.hasRemaining()) if (channel.read(fixed) < 0) return null
        fixed.flip()
        val csLen = ProxyHeader.colorSpaceLength(fixed) ?: return null
        val whole = ByteBuffer.allocate(ProxyHeader.FIXED_BYTES + csLen)
        fixed.rewind()
        whole.put(fixed)
        while (whole.hasRemaining()) if (channel.read(whole) < 0) return null
        whole.flip()
        val header = decodeHeader(whole) ?: return null
        val payloadBytes = header.payloadBytes()
        // A private proxy is bounded by the same complete LRU budget; do
        // not allocate a giant corrupt entry just because its length matches.
        if (payloadBytes<=0L||payloadBytes>MAX_TOTAL_BYTES-whole.capacity())return null
        if (raf.length() != whole.capacity().toLong() + payloadBytes) return null
        val data = ByteBuffer.allocateDirect(payloadBytes.toInt()).order(ByteOrder.nativeOrder())
        while (data.hasRemaining()) if (channel.read(data) < 0) return null
        data.flip()
        Hit(LinearImage(data, header.width, header.height, colorSpace = header.colorSpace),header.usedPlatformFallback,
            header.jpegHdrEvidence)
    }

    /** Delete least-recently-used entries (by mtime) until the directory fits [maxBytes]. */
    internal fun trim(dir: File, maxBytes: Long) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        // Stale temp files from a killed write are always garbage once older than a minute.
        val now = System.currentTimeMillis()
        files.filter { it.name.endsWith(".part") && now - it.lastModified() > 60_000L }
            .forEach { it.delete() }
        val entries = files.filter { it.name.endsWith(".bin") && it.exists() }
            .sortedBy { it.lastModified() }
        var total = entries.sumOf { it.length() }
        for (entry in entries) {
            if (total <= maxBytes) break
            val size = entry.length()
            if (entry.delete()) total -= size
        }
    }

    private fun appBuildIdentity(ctx: Context): String? = runCatching {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        // The SDR wide-profile route is gated on Android 11. A system
        // upgrade must not resurrect a pre-upgrade clipped sRGB proxy.
        "app=$code@${info.lastUpdateTime}/api${Build.VERSION.SDK_INT}"
    }.getOrNull()

    /** Pure: the canonical key for one decode request on one source in one app build. */
    internal fun cacheKey(request: DecodedSourceCache.Request, sourceIdentity: String, appIdentity: String): String {
        val canonical = buildString {
            append("format=").append(FORMAT_VERSION).append('\n')
            append(appIdentity).append('\n')
            append(sourceIdentity).append('\n')
            append("uri=").append(request.uri).append('\n')
            append("kind=").append(request.kind).append('\n')
            if (request.kind == SourceKind.PHOTO.name) append("photoIcc=").append(ORDINARY_PHOTO_ICC_CONTRACT).append('\n')
            append("wb=").append(request.whiteBalance.name).append('\n')
            append("temp=").append(request.temperature.toRawBits()).append('\n')
            append("tint=").append(request.tint.toRawBits()).append('\n')
            append("ctemp=").append(request.creativeTemp.toRawBits()).append('\n')
            append("ctint=").append(request.creativeTint.toRawBits()).append('\n')
            append("film=").append(request.filmBalance).append('\n')
            append("rot=").append(request.rotationDegrees).append('\n')
            append("edge=").append(request.maxEdge).append('\n')
            // #259 clean-up lines only when on: every pre-#259 proxy keeps its key.
            if (request.hotPixels) append("hot=1").append('\n')
            if (request.jpegBaseOnly) append("jpegBase=1").append('\n')
            if (request.rawCropFit) append("rawCropFit=1\n")
            if (request.rawAreaPreview) append("rawAreaPreview=1").append('\n')
            if (request.chromaNoise > 0f) {
                append("cnr=").append(request.chromaNoise.toRawBits()).append('\n')
            }
            // Straighten likewise only when non-zero.
            if (request.straightenDegrees != 0f) {
                append("str=").append(request.straightenDegrees.toRawBits()).append('\n')
            }
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return hash.toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    internal fun encodeHeader(header: ProxyHeader): ByteBuffer = header.encode()

    internal fun decodeHeader(buffer: ByteBuffer): ProxyHeader? = ProxyHeader.decode(buffer)
}

/**
 * The cache file header: magic, format, dimensions, flags, colour-space name, byte order.
 * The float32 payload follows immediately and must be exactly width*height*3*4 bytes.
 */
internal data class ProxyHeader(
    val width: Int,
    val height: Int,
    val colorSpace: String,
    val usedPlatformFallback: Boolean,
    val jpegHdrEvidence:JpegHdrInputEvidence=JpegHdrInputEvidence.UNKNOWN,
) {
    fun payloadBytes(): Long = width.toLong() * height.toLong() * 3L * Float.SIZE_BYTES

    fun encode(): ByteBuffer {
        val cs = colorSpace.toByteArray(StandardCharsets.UTF_8)
        val buffer = ByteBuffer.allocate(FIXED_BYTES + cs.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(MAGIC)
        buffer.putInt(ProxyDiskCache.FORMAT_VERSION)
        buffer.putInt(width)
        buffer.putInt(height)
        buffer.putInt((if (usedPlatformFallback) 1 else 0) or (jpegHdrEvidence.cacheCode shl 1))
        buffer.putInt(if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) LITTLE else BIG)
        buffer.putInt(cs.size)
        buffer.put(cs)
        buffer.flip()
        return buffer
    }

    companion object {
        private val MAGIC = "SPKPRXY\u0000".toByteArray(StandardCharsets.US_ASCII)
        private const val LITTLE = 0x4C
        private const val BIG = 0x42
        private const val MAX_COLOR_SPACE_BYTES = 256
        private const val MAX_EDGE = 1 shl 15
        const val FIXED_BYTES = 8 + 4 * 6

        /** Colour-space name length from a fixed-size prefix, or null if it is not ours. */
        fun colorSpaceLength(fixed: ByteBuffer): Int? {
            if (fixed.remaining() < FIXED_BYTES) return null
            val b = fixed.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(MAGIC.size).also { b.get(it) }
            if (!magic.contentEquals(MAGIC)) return null
            b.position(b.position() + 4 * 5)
            val len = b.int
            return len.takeIf { it in 0..MAX_COLOR_SPACE_BYTES }
        }

        fun decode(buffer: ByteBuffer): ProxyHeader? {
            val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            if (b.remaining() < FIXED_BYTES) return null
            val magic = ByteArray(MAGIC.size).also { b.get(it) }
            if (!magic.contentEquals(MAGIC)) return null
            if (b.int != ProxyDiskCache.FORMAT_VERSION) return null
            val width = b.int
            val height = b.int
            val flags = b.int
            val order = b.int
            val csLen = b.int
            if (width !in 1..MAX_EDGE || height !in 1..MAX_EDGE) return null
            if(flags<0)return null
            val hdr=JpegHdrInputEvidence.fromCacheCode(flags ushr 1)?:return null
            val native = if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) LITTLE else BIG
            if (order != native) return null
            if (csLen !in 0..MAX_COLOR_SPACE_BYTES || b.remaining() != csLen) return null
            val cs = ByteArray(csLen).also { b.get(it) }
            return ProxyHeader(width,height,String(cs,StandardCharsets.UTF_8),(flags and 1)==1,hdr)
        }
    }
}

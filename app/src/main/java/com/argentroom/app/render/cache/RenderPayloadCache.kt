/*
 * Argentroom for Android — idle pre-render payload store (issue #179). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The export cache in ExportCache.kt keys FINISHED CONTAINER BYTES, so it only pays off on an
 * export the user has already performed once. This store covers the other half of #179: the
 * expensive part of a first export is decode (~0.98 s) plus the engine (~5 s on BASE, ~13.5 s
 * on HEAVY), and both are already done while the editor sits idle. Keeping the engine's float
 * output means the export still runs the real encoder, so the published bytes are produced by
 * exactly the same code as an uncached export — the pre-render can never make the file differ.
 *
 * One entry, deliberately. The user exports what is on screen; a second slot would cost another
 * ~150 MB of storage to serve an edit state they have already navigated away from.
 */
package com.argentroom.app.render

import com.argentroom.app.storage.DisposableCacheArea

import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.export.*
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.NativeBufferOwner
import com.argentroom.engine.SimResult
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.CancellationException
import org.json.JSONObject

/** A payload buffer and the one call that gives its memory back. */
internal class OwnedPayload(val data: ByteBuffer, val release: () -> Unit)

// A full 6K float payload is hundreds of MiB. Avoid a single uninterruptible read/write
// holding the cache lock while a different edit or a verified encoded hit is waiting.
private const val PAYLOAD_IO_WINDOW = 4 shl 20
private const val STAGED_PAYLOAD = "payload.tmp"

private inline fun ByteBuffer.transferPayload(
    isCancelled: () -> Boolean,
    transfer: (ByteBuffer) -> Int,
): Long {
    val crc = PayloadIntegrity()
    val window = duplicate()
    val end = limit()
    while (position() < end) {
        if (isCancelled()) throw CancellationException("render payload transfer cancelled")
        val start = position()
        limit(start + minOf(end - start, PAYLOAD_IO_WINDOW))
        if (transfer(this) <= 0) throw java.io.IOException("render payload transfer was incomplete")
        // Channels may transfer less than the requested window. Hash only bytes actually
        // read/written and never change the position owned by FileChannel or the caller.
        window.clear()
        window.position(start)
        window.limit(position())
        crc.add(window)
    }
    if (isCancelled()) throw CancellationException("render payload transfer cancelled")
    return crc.value
}

/**
 * The production payload buffer: coordinator-admitted native memory (#176), so a 150 MB
 * restore is counted against the process ceiling and freed exactly when the restored
 * [SimResult]'s last lease closes, instead of whenever a mapping happens to be collected.
 */
internal fun nativeOwnedPayload(bytes: Long): OwnedPayload {
    val owner = NativeBufferOwner.allocate(bytes)
    val lease = try {
        owner.acquireDataLease()
    } finally {
        // The lease is the only remaining authority over the allocation.
        owner.close()
    }
    // Creating the callback or wrapper can still fail after native admission.
    return handoffOrClose(lease) { retained ->
        OwnedPayload(retained.data) { retained.close() }
    }
}

internal class RenderPayloadCache(
    private val root: File,
    private val contractVersion: String,
    private val maxAgeMillis: Long = 24L * 60 * 60 * 1000,
    private val allocate: (Long) -> OwnedPayload = ::nativeOwnedPayload,
    private val log: (String, Throwable?) -> Unit = { message, failure ->
        if (failure == null) Diag.i(message) else Diag.w("$message: $failure")
    },
) {
    private val lock = Any()

    private val payloadFile get() = File(root, "payload.bin")
    private val metaFile get() = File(root, "payload.json")
    private val sceneFile get() = File(root, "scene.bin")

    /**
     * perf r5: the parsed metadata, kept so the idle pass's [holds] probe, the export's [get]
     * and [getScene] do not each re-read and re-parse payload.json. Every write and discard of
     * the metadata goes through this class (it lives in the app-private cache dir), and both
     * clear this; the file's length and mtime are still compared so an outside change re-reads.
     */
    private var metaMemo: Triple<Long, Long, JSONObject>? = null

    private fun readMeta(): JSONObject? {
        if (!metaFile.isFile) { metaMemo = null; return null }
        val length = metaFile.length()
        val modified = metaFile.lastModified()
        metaMemo?.let { (l, m, json) -> if (l == length && m == modified) return json }
        val json = JSONObject(metaFile.readText())
        metaMemo = Triple(length, modified, json)
        return json
    }

    /**
     * The stored render for [key], or null on a miss. A cancelled lookup propagates without
     * evicting another run's valid payload or falling back to a full re-render.
     *
     * The payload is read into a private buffer of its own (never mapped), so the export can
     * grade it in place for the native writers without those writes reaching the file, and the
     * buffer is released through the returned [SimResult]'s close, not by the collector.
     */
    fun get(key: String, isCancelled: () -> Boolean = { false }): SimResult? = synchronized(lock) {
        runCatching { read(key, isCancelled) }.getOrElse { failure ->
            if (failure is CancellationException) throw failure
            log("pre-render payload unreadable; re-rendering", failure)
            discard()
            null
        }
    }

    private class PayloadHeader(
        val width: Int,
        val height: Int,
        val bytes: Long,
        val colorSpace: ColorSpace,
        val checksum: Long,
    )

    /**
     * A stale or truncated record must not suppress the next idle render. Use the same
     * cheap checks before deciding to skip work and before allocating for a real restore.
     * Called under [lock]; only a restore may discard a broken record. A readiness probe
     * never opens the pixel file or mutates the on-disk cache.
     */
    private fun readableHeader(key: String, discardInvalid: Boolean): PayloadHeader? {
        if (!payloadFile.isFile) return null
        val meta = readMeta() ?: return null
        if (meta.optString("key") != key || meta.optString("contract") != contractVersion) return null
        if (System.currentTimeMillis() - metaFile.lastModified() > maxAgeMillis) {
            if (discardInvalid) discard()
            return null
        }
        val width = meta.optInt("width")
        val height = meta.optInt("height")
        val bytes = meta.optLong("bytes")
        if (width <= 0 || height <= 0) return null
        // Divide the byte count, not just the first two dimensions in a product:
        // even two positive Int dimensions times 12 can overflow Long.
        if (bytes != payloadFile.length() || bytes % 12L != 0L || bytes / 12L != width.toLong() * height) {
            if (discardInvalid) discard()
            return null
        }
        if (bytes > RenderStorageBudget.MAX_BYTES) {
            if (discardInvalid) discard()
            return null
        }
        val colorSpace = runCatching { ColorSpace.valueOf(meta.optString("color_space")) }
            .getOrNull() ?: return null
        val checksum = meta.payloadChecksum("rgb_crc32") ?: return null
        return PayloadHeader(width, height, bytes, colorSpace, checksum)
    }

    private fun read(key: String, isCancelled: () -> Boolean): SimResult? {
        if (isCancelled()) throw CancellationException("render payload lookup cancelled")
        val header = readableHeader(key, discardInvalid = true) ?: return null
        val bytes = header.bytes
        // #176: a plain read into an explicitly owned buffer replaced a PRIVATE mapping whose
        // release callback was empty. The export grades in place, so a mapping paid the
        // copy-on-write for every page anyway; this pays one copy and gets a real release.
        // RandomAccessFile rather than FileChannel.open because minSdk is 24.
        val owned = allocate(bytes)
        try {
            val target = owned.data.duplicate().order(ByteOrder.nativeOrder())
            target.position(0)
            target.limit(bytes.toInt())
            val actual = java.io.RandomAccessFile(payloadFile, "r").use { file ->
                val channel: FileChannel = file.channel
                target.transferPayload(isCancelled) { channel.read(it) }
            }
            check(actual == header.checksum) { "render payload integrity mismatch" }
            return SimResult.fromExternalBuffer(owned.data, header.width, header.height, header.colorSpace) {
                owned.release()
            }
        } catch (failure: Throwable) {
            owned.release()
            throw failure
        }
    }

    /** Consumes the sole fresh engine owner. A successful offer also moves outcome reporting. */
    fun deliverOrStore(
        key: String,
        fresh: SimResult,
        scene: SceneLuma?,
        offer: (SimResult, SceneLuma?) -> Boolean,
        isCancelled: () -> Boolean,
    ): Boolean {
        var moved = false
        try {
            if (isCancelled()) throw CancellationException("pre-render cancelled")
            moved = offer(fresh, scene)
            if (moved) return true
            val stored = put(key, fresh, scene, isCancelled)
            fresh.reportOutcome(if (stored) AppRenderOutcome.CONSUMED else AppRenderOutcome.FAILED)
            return stored
        } catch (cancelled: CancellationException) {
            fresh.reportOutcome(AppRenderOutcome.CANCELLED)
            throw cancelled
        } finally {
            if (!moved) fresh.close()
        }
    }

    /**
     * Store [result] under [key], replacing whatever was there. Metadata is written LAST, so a
     * process killed mid-write leaves a payload no reader will accept rather than a valid-looking
     * entry holding a partial image.
     */
    fun put(
        key: String,
        result: SimResult,
        scene: SceneLuma? = null,
        isCancelled: () -> Boolean = { false },
    ): Boolean = synchronized(lock) {
        runCatching { write(key, result, scene, isCancelled) }.getOrElse { failure ->
            if (failure is CancellationException) {
                // The swap has not begun: retain any previously completed payload and tap.
                File(root, STAGED_PAYLOAD).delete()
                throw failure
            }
            log("pre-render payload not stored", failure)
            discard()
            false
        }
    }

    private fun write(
        key: String,
        result: SimResult,
        scene: SceneLuma?,
        isCancelled: () -> Boolean,
    ): Boolean {
        if (isCancelled()) throw CancellationException("render payload store cancelled")
        val payloadBytes = RenderStorageBudget.rgbBytes(result.width, result.height) ?: return false
        if (!root.isDirectory && !root.mkdirs()) return false
        val free = root.usableSpace
        if (!RenderStorageBudget.fits(payloadBytes, free)) return false
        // A scene tap is optional: keep a useful RGB payload even if the tap will not fit.
        val admittedScene = scene?.takeIf {
            val bytes = RenderStorageBudget.sceneBytes(it.width, it.height)
            bytes != null && bytes == it.y.size.toLong() * 4L &&
                RenderStorageBudget.fits(payloadBytes + bytes, free)
        }
        val staging = File(root, STAGED_PAYLOAD)
        val checksum = result.acquireDataLease().use { lease ->
            val source = lease.data.duplicate().order(ByteOrder.nativeOrder())
            source.position(0)
            source.limit(payloadBytes.toInt())
            // FileOutputStream truncates on open and needs no java.nio.file (API 26).
            java.io.FileOutputStream(staging).use { out ->
                source.transferPayload(isCancelled) { out.channel.write(it) }
            }
        }
        // Once the complete temporary file is closed, invalidate the old metadata and
        // finish this short swap without polling cancellation in the middle.
        if (metaFile.exists() && !metaFile.delete()) {
            staging.delete()
            return false
        }
        metaMemo = null
        sceneFile.delete()
        if (!staging.renameTo(payloadFile)) {
            staging.delete()
            return false
        }
        val meta = JSONObject()
            .put("key", key)
            .put("contract", contractVersion)
            .put("width", result.width)
            .put("height", result.height)
            .put("bytes", payloadBytes)
            .put("rgb_crc32", checksum)
            .put("color_space", result.colorSpace.name)
        // The Ultra HDR scene tap needs the DECODE, which a restored payload no longer has, so it
        // is stored with the render it belongs to. Optional: a payload without it is still valid.
        if (admittedScene != null) runCatching { SceneCacheIO.write(sceneFile, admittedScene.y) }.getOrNull()?.let {
            meta.put("scene_width", admittedScene.width).put("scene_height", admittedScene.height).put("scene_crc32", it)
        }
        metaFile.writeText(meta.toString())
        metaMemo = null
        return true
    }

    /**
     * The scene tap stored with [key]'s payload (see [put]), or null when there is none or any
     * doubt. Never throws: a miss only means the export re-decodes for it.
     */
    fun getScene(key: String): SceneLuma? = synchronized(lock) {
        runCatching {
            if (!metaFile.isFile || !sceneFile.isFile) return@runCatching null
            val meta = readMeta() ?: return@runCatching null
            if (meta.optString("key") != key || meta.optString("contract") != contractVersion) {
                return@runCatching null
            }
            val w = meta.optInt("scene_width")
            val h = meta.optInt("scene_height")
            val bytes = RenderStorageBudget.sceneBytes(w, h) ?: return@runCatching null
            val rgb = meta.optLong("bytes", -1L)
            if (rgb !in 1..RenderStorageBudget.MAX_BYTES ||
                bytes > RenderStorageBudget.MAX_BYTES - rgb || sceneFile.length() != bytes) return@runCatching null
            val expected = meta.payloadChecksum("scene_crc32") ?: return@runCatching null
            val y = SceneCacheIO.read(sceneFile, w * h, expected) ?: return@runCatching null
            SceneLuma(w, h, y)
        }.getOrNull()
    }

    fun maintain(clear: Boolean): DisposableCacheArea.Result = synchronized(lock) {
        // put() holds this same per-store lock throughout staging and promotion. An exact
        // staging leaf still present under the lock is debris from an interrupted process,
        // not a live write. Other temporary files and source photos never match this list.
        val names = setOf("payload.bin", "scene.bin", "payload.json", STAGED_PAYLOAD)
        if (clear) metaMemo = null
        DisposableCacheArea.inspect(root, clear, names::contains)
    }

    fun discard() = synchronized(lock) {
        metaMemo = null
        metaFile.delete()
        payloadFile.delete()
        sceneFile.delete()
        File(root, STAGED_PAYLOAD).delete()
        Unit
    }

    /** Metadata-only readiness check for [key]. Actual transfer can still fail at read time. */
    fun holds(key: String): Boolean = synchronized(lock) {
        runCatching { readableHeader(key, discardInvalid = false) != null }.getOrDefault(false)
    }

    /** Bytes currently held, for diagnostics. */
    fun sizeBytes(): Long = if (payloadFile.isFile) payloadFile.length() else 0L
}

internal object RenderPayloads {
    private const val DIR = "prerender"
    @Volatile private var instance: RenderPayloadCache? = null

    /** The pre-render in flight, which an export joins or cancels (#270). */
    val flight = PrerenderFlight(
        mayStart = { ExportWorkRuntime.state.value !is ExportRuntimeState.Running },
    )

    // Reuse the already admitted allocation only. Fail closed on unknown pressure.
    fun handoffBudget(context: android.content.Context): Long = runCatching {
        val manager = context.getSystemService(android.app.ActivityManager::class.java)
            ?: return 0L
        val info = android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        handoffBudgetBytes(info.availMem, info.threshold, info.lowMemory)
    }.getOrDefault(0L)

    /**
     * No new render allocation is made here. Require a separate 512 MiB system
     * margin AND reserve headroom for twice the already-admitted output bytes.
     * The upper cap prevents a very large result from forcing a long-lived
     * in-memory export. Unknown or inconsistent readings use the disk path.
     */
    fun handoffBudgetBytes(available: Long, lowThreshold: Long, lowMemory: Boolean): Long {
        if (lowMemory || lowThreshold <= 0 || available <= lowThreshold) return 0L
        val headroom = available - lowThreshold
        if (headroom <= PRERENDER_MEMORY_MARGIN_BYTES) return 0L
        return minOf(320L shl 20, (headroom - PRERENDER_MEMORY_MARGIN_BYTES) / 2L)
    }

    /** Avoid an unnecessary idle re-render after a large Fast export. */
    val reusePolicy = ExportReusePolicy()

    /** How long the editor must sit still before speculating a full-resolution render. */
    const val IDLE_DEBOUNCE_MS = 5_000L

    // Android's Thermal API recommends avoiding frequent forecast requests.
    // The two memory readings live only three seconds apart; a fresh second
    // query can return NaN and erase a useful first measurement.
    private val thermalHeadroom = ThermalHeadroomCache()


    /**
     * Whether speculative work is appropriate right now. A pre-render costs ~6 s of all-core
     * engine time and ~1.5 GB of peak RSS for an export the user may never ask for, so it is
     * skipped on a hot, memory-pressured or power-saving device — where the cost is real and the
     * saving is hypothetical.
     */
    fun shouldPrerender(context: android.content.Context, sourcePixels: Long? = null): Boolean {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val battery = context.getSystemService(android.os.BatteryManager::class.java)
        val charging = battery?.isCharging == true
        // This policy is never consulted by the explicit export path. On unknown power
        // state a charging-only preference declines speculation, not capture or export.
        if (!com.argentroom.app.settings.AppSettings.from(context).exportPreparation.maySpeculate(charging)) return false
        val conditions = PrerenderConditions(
            powerSave = power?.isPowerSaveMode == true,
            thermalStatus = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                power?.currentThermalStatus ?: 0
            } else 0,
            // Forecast 10 s ahead: about one pre-render. NaN when unsupported.
            thermalHeadroom = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                thermalHeadroom.read(android.os.SystemClock.elapsedRealtime()) {
                    runCatching { power?.getThermalHeadroom(10) ?: Float.NaN }.getOrDefault(Float.NaN)
                }
            } else Float.NaN,
            batteryPercent = battery?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?: -1,
            charging = charging,
        )
        conditions.refusal()?.let { reason ->
            Diag.i("pre-render skipped: $reason")
            return false
        }
        val activity = context.getSystemService(android.app.ActivityManager::class.java)
            ?: return true
        val info = android.app.ActivityManager.MemoryInfo()
        activity.getMemoryInfo(info)
        if (info.lowMemory) return false
        val allowed = prerenderMemoryAllows(info.availMem, info.threshold, sourcePixels ?: PRERENDER_UNKNOWN_PIXELS)
        if (!allowed) {
            Diag.i(
                "pre-render skipped for memory: avail=${info.availMem shr 20} MiB " +
                    "threshold=${info.threshold shr 20} MiB pixels=${sourcePixels ?: -1}",
            )
        }
        return allowed
    }

    /** Check actual live state DURING a speculative render. Do not subtract
     * its estimated allocation a second time; its memory is already reflected
     * in the system's available memory. Never deny an explicit export here. */
    fun continuePrerender(context: android.content.Context): Boolean {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val battery = context.getSystemService(android.os.BatteryManager::class.java)
        val charging = battery?.isCharging == true
        // This policy is never consulted by the explicit export path. On unknown power
        // state a charging-only preference declines speculation, not capture or export.
        if (!com.argentroom.app.settings.AppSettings.from(context).exportPreparation.maySpeculate(charging)) return false
        val conditions = PrerenderConditions(
            powerSave = power?.isPowerSaveMode == true,
            thermalStatus = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
                power?.currentThermalStatus ?: 0 else 0,
            thermalHeadroom = Float.NaN, // Forecast is only the admission probe.
            batteryPercent = battery?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1,
            charging = charging,
        )
        if (conditions.refusal() != null) return false
        val manager = context.getSystemService(android.app.ActivityManager::class.java) ?: return true
        return !android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo).lowMemory
    }

    /**
     * Whether a speculative full-resolution render fits: what it is expected to take
     * ([PRERENDER_PEAK_BYTES_PER_PIXEL] per source pixel) must leave the system's
     * low-memory threshold plus [PRERENDER_MEMORY_MARGIN_BYTES] available, or the
     * low-memory killer starts taking background apps for work the user may never use.
     */
    fun prerenderMemoryAllows(availMem: Long, lowMemoryThreshold: Long, sourcePixels: Long): Boolean {
        val need = sourcePixels.coerceAtLeast(0L) * PRERENDER_PEAK_BYTES_PER_PIXEL
        return availMem - need >= lowMemoryThreshold + PRERENDER_MEMORY_MARGIN_BYTES
    }

    /**
     * System memory a full-resolution render takes per source pixel, GPU included. Defined
     * once in [EngineMemoryModel] (AppMemoryBudget.kt) so a new engine measurement is a
     * one-line change.
     */
    const val PRERENDER_PEAK_BYTES_PER_PIXEL = EngineMemoryModel.FULL_RES_PEAK_BYTES_PER_PIXEL

    /** Gap between the two MemAvailable readings that must both pass. */
    const val PRERENDER_RECHECK_MS = 3_000L
    const val PRERENDER_MEMORY_MARGIN_BYTES = 512L shl 20

    /** Pixels assumed when the source's size is unknown: a 48 MP phone RAW. */
    const val PRERENDER_UNKNOWN_PIXELS = 48_000_000L

    /** How long the preview must have been idle before a pre-render starts. */
    const val PREVIEW_SETTLE_MS = 2_000L

    /** Longest wait for the first preview; past it the pre-render is skipped. */
    const val PREVIEW_SETTLE_TIMEOUT_MS = 60_000L

    /**
     * perf r5: largest export render kept for reuse ([storeExportRender]): 64 MP of float RGB.
     * Beyond it the disk write costs more export time than a re-export is likely to save.
     */
    const val EXPORT_REUSE_MAX_BYTES = RenderStorageBudget.MAX_BYTES

    /**
     * Keep the engine output a just-finished export rendered (before its in-place grade), so
     * re-exporting the same edit with only container, JPEG quality, name, resize, sharpening,
     * border, colour grade or local masks changed restores it instead of running the film
     * simulation again, and the idle pre-render finds it held instead of rendering it a second
     * time. Keyed by the same [key] as the pre-render, which covers every engine input, so any
     * physical edit (stock, exposure, halation, decode settings, source bytes) misses.
     * Returns whether it was stored; never throws.
     */
    fun storeExportRender(
        context: android.content.Context,
        key: String,
        result: SimResult,
        scene: SceneLuma?,
        isCancelled: () -> Boolean = { false },
    ): Boolean = runCatching {
        if (RenderStorageBudget.rgbBytes(result.width, result.height) == null) return@runCatching false
        val store = of(context)
        if (store.holds(key)) return@runCatching false
        // All paths, including idle development, use the same allowance inside put().
        val t0 = System.currentTimeMillis()
        store.put(key, result, scene, isCancelled).also { stored ->
            if (stored) Diag.i("export render kept for reuse in ${System.currentTimeMillis() - t0} ms")
        }
    }.getOrElse { failure ->
        if (failure is CancellationException) throw failure
        false
    }

    fun of(context: android.content.Context): RenderPayloadCache {
        val app = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: RenderPayloadCache(
                root = File(app.cacheDir, DIR),
                contractVersion = ExportCaches.contractVersionOf(app),
            ).also { instance = it }
        }
    }

    /**
     * The pre-render key. Deliberately NOT the export cache key: this payload is pre-encode, so
     * it is independent of container, quality, resize and the post-engine grade — the same
     * payload serves a JPEG and a TIFF of the same edit.
     */
    fun key(
        source: ExportCacheKey.Source,
        params: com.argentroom.engine.SpektraParams,
        engineColorSpace: ColorSpace?,
        contractVersion: String,
    ): String = ExportCacheKey.sha256Hex(
        buildString {
            append("prerender-v1\n")
            append("source=").append(source.contentSha256).append('\n')
            append("bytes=").append(source.bytes).append('\n')
            append("edge=").append(source.decodeMaxEdge).append('\n')
            append("decode=").append(source.decodeIdentity).append('\n')
            append("params=").append(params.toString()).append('\n')
            append("engine_cs=").append(engineColorSpace?.name ?: "null").append('\n')
            append("contract=").append(ExportCacheKey.pixelContract(contractVersion, params.settings.fastRender)).append('\n')
        }.toByteArray(Charsets.UTF_8)
    )
}

/** Keep sampling cadence independent of edit storms and the memory-recheck interval.
 * Current thermal status remains uncached; an unsupported forecast stays unknown. */
internal class ThermalHeadroomCache(private val minimumIntervalMs: Long = 10_000L) {
    private var lastAt: Long? = null
    private var lastValue = Float.NaN

    @Synchronized
    fun read(now: Long, sample: () -> Float): Float {
        val previous = lastAt
        if (previous != null && now >= previous && now - previous < minimumIntervalMs) return lastValue
        lastAt = now
        lastValue = sample()
        return lastValue
    }
}

/**
 * Device-state half of the speculative pre-render gate. Current status, battery and
 * free-memory observations remain fresh even when the thermal forecast is cached.
 * A forecast alone cannot establish that a device is actually throttling.
 */
internal data class PrerenderConditions(
    val powerSave: Boolean,
    /** PowerManager.THERMAL_STATUS_*; 0 when unknown. */
    val thermalStatus: Int,
    /** PowerManager.getThermalHeadroom: 1.0 = severe throttling; NaN when unsupported. */
    val thermalHeadroom: Float,
    /** 0..100, or negative when unknown. */
    val batteryPercent: Int,
    val charging: Boolean,
) {
    fun refusal(): String? = when {
        powerSave -> "power save"
        thermalStatus > THERMAL_STATUS_LIGHT -> "thermal status $thermalStatus"
        !thermalHeadroom.isNaN() && thermalHeadroom >= MAX_THERMAL_HEADROOM -> "thermal headroom $thermalHeadroom"
        !charging && batteryPercent in 0 until MIN_BATTERY_PERCENT -> "battery $batteryPercent%"
        else -> null
    }

    companion object {
        /** PowerManager.THERMAL_STATUS_LIGHT. */
        const val THERMAL_STATUS_LIGHT = 1
        /** Forecast headroom at which the pre-render would likely push the SoC into throttling. */
        const val MAX_THERMAL_HEADROOM = 0.85f
        const val MIN_BATTERY_PERCENT = 20
    }
}

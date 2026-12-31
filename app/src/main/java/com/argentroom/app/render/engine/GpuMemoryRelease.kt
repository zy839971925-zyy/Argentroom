/*
 * Argentroom for Android. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.render

import com.argentroom.app.diagnostics.*
import com.argentroom.engine.SpektraEngine

/**
 * Return the GPU context's grow-only buffers to the process memory budget after a
 * full-resolution render (#269).
 *
 * The Vulkan kernels keep their staging/work buffers sized for the largest frame
 * they have seen. On SM-S948W one 12.5 MP export left ~1.1 GiB of gpu_host reserved
 * afterwards, leaving the 1.5 GiB budget ~380 MiB for everything that followed, and a
 * later export in the same session failed with "native allocation failed". Releasing
 * is output-neutral (test_gpu_host gates byte-identity across a release). Normal
 * retirement now keeps idle compiled pipelines; actual allocation failure still
 * performs a hard release to maximize available memory.
 *
 * Call from a background thread: it waits for the GPU lock if a render holds it.
 */
internal fun releaseGpuAfterFullResRender(reason: String, hard: Boolean = false) {
    // Normal trim returns all tracked GPU-domain bytes without recompiling pipelines.
    // Hard reclaim drops even untracked pipeline resources; a zero budget does not mean
    // there is no compiled driver state left to reclaim.
    val snapshot = runCatching { SpektraEngine.memoryBudgetSnapshotJson() }.getOrNull()
    if (!hard && !gpuReleaseWorthwhile(snapshot)) {
        Diag.i("gpu release skipped before/after $reason: no gpu-domain bytes held")
        return
    }
    runCatching { if (hard) SpektraEngine.releaseGpuResources() else SpektraEngine.trimIdleGpuBuffers() }
        .onSuccess { released ->
            if (released) Diag.i(if (hard) "gpu hard reclaim after $reason" else "gpu idle storage retired after $reason")
        }
        .onFailure { Diag.w("gpu resource release after $reason failed: ${it.message}") }
}

/**
 * Whether [releaseGpuAfterFullResRender] can return anything: true unless the engine's memory
 * budget snapshot is readable AND shows zero current bytes in both GPU domains (`gpu_host`,
 * `gpu_device`). Any doubt (no snapshot, unknown schema) keeps the old always-release behaviour.
 */
internal fun gpuReleaseWorthwhile(snapshotJson: String?): Boolean {
    if (snapshotJson == null) return true
    return runCatching {
        val json = org.json.JSONObject(snapshotJson)
        if (json.optString("schema") != "spk.memory_budget.v1") return true
        val domains = json.getJSONArray("domains")
        var seen = 0
        var gpuBytes = 0L
        for (i in 0 until domains.length()) {
            val d = domains.getJSONObject(i)
            val name = d.optString("name")
            if (name == "gpu_host" || name == "gpu_device") {
                seen++
                gpuBytes += d.getLong("current_bytes")
            }
        }
        seen < 2 || gpuBytes > 0L
    }.getOrDefault(true)
}

/** True for the failures a reclaim can plausibly cure: budget denial or a native/ART OOM. */
internal fun isMemoryExhaustion(failure: Throwable): Boolean =
    failure is OutOfMemoryError ||
        (failure is RuntimeException &&
            failure.message?.contains("native allocation failed") == true)

/** Engine budget snapshot for a failure log; never throws. */
internal fun memoryBudgetSnapshotForLog(): String =
    runCatching { SpektraEngine.memoryBudgetSnapshotJson() }.getOrElse { "unavailable (${it.message})" }

/**
 * Run a full-resolution render, and if it runs out of memory, reclaim once and retry once
 * (#269).
 *
 * #258's export failed with ~470 MB of GPU host memory still reserved from earlier renders and
 * ~40 MB left for the CPU fallback. [reclaim] (by default: release the GPU context's buffers,
 * which is output-neutral, then ask ART to collect) gives that memory back before the single
 * retry. A second failure is thrown with the first attached as suppressed, and both are
 * logged with the engine's budget snapshot so a report carries it without a diagnostics dump.
 * Cancellation is never retried.
 */
internal suspend fun <T> retryOnceAfterMemoryReclaim(
    reason: String,
    reclaim: () -> Unit = {
        releaseGpuAfterFullResRender("$reason out of memory", hard = true)
        Runtime.getRuntime().gc()
    },
    log: (String) -> Unit = { Diag.w(it) },
    snapshot: () -> String = ::memoryBudgetSnapshotForLog,
    block: suspend () -> T,
): T {
    val first = try {
        return block()
    } catch (failure: Throwable) {
        if (failure is kotlinx.coroutines.CancellationException || !isMemoryExhaustion(failure)) {
            throw failure
        }
        failure
    }
    log("$reason ran out of memory (${first.message}); reclaiming and retrying once; budget=${snapshot()}")
    reclaim()
    return try {
        block()
    } catch (second: Throwable) {
        if (second !== first) second.addSuppressed(first)
        if (isMemoryExhaustion(second)) {
            log("$reason retry also ran out of memory (${second.message}); budget=${snapshot()}")
        }
        throw second
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.export

/** One render only. These request flags make no claims about what ran. */
internal data class ExportRouteProof(
    val longEdge: Int?,
    val fast: Boolean,
    val fastNoise: Boolean,
    val gpu: Boolean,
    val measured: ObservedRoutes? = null,
)

/**
 * Bounded numeric copy of the native stage record. Never retain the string,
 * a GPU reason, an input name, a scene, a render ID, or any recipe fields.
 * GPU events are operation outcomes accumulated across bands, NOT dispatches.
 */
internal data class ObservedRoutes(
    val cpuFast: CpuFast?,
    val gpuFilm: Usage?,
    val gpuHalation: Usage?,
    val gpuDir: Usage?,
) {
    data class CpuFast(val exposure: Long, val development: Long, val grain: Long)
    data class Usage(val engaged: Long, val attempts: Long)
}

/**
 * Parse only the counters from runtime/stage_timer.h. Presence matters: an
 * absent counter cannot be displayed as zero. This receives the native value
 * directly (already checked against EXPORT and renderId in nativeExportStageSummary),
 * never a line picked out of a global diagnostic log.
 */
internal object ExportRouteDecoder {
    private val cpu = Regex("""exp([0-9]{1,10})/dev([0-9]{1,10})/grain([0-9]{1,10})""")
    private val film = Regex("""ok([0-9]{1,10})/calls([0-9]{1,10})/first:[^/ ]+:[^/ ]+""")
    private val count = Regex("[0-9]{1,10}")

    fun read(native: String): ObservedRoutes? {
        // The JNI buffer is 1900 bytes including NUL. Ignore ambiguous truncation.
        if (native.length !in 1..1898 || native.any { it.code !in 32..126 }) return null
        var fast: ObservedRoutes.CpuFast? = null
        var gpu: ObservedRoutes.Usage? = null
        var halo: ObservedRoutes.Usage? = null
        var dir: ObservedRoutes.Usage? = null
        for (token in native.split(' ')) {
            when (token.substringBefore('=')) {
                "fast_film" -> {
                    if (fast != null) return null
                    val match = cpu.matchEntire(token.substringAfter('=')) ?: return null
                    val (e, d, g) = match.destructured
                    fast = ObservedRoutes.CpuFast(counter(e) ?: return null, counter(d) ?: return null, counter(g) ?: return null)
                }
                "gpu_film" -> {
                    if (gpu != null) return null
                    val match = film.matchEntire(token.substringAfter('=')) ?: return null
                    val (ok, calls) = match.destructured
                    gpu = usage(ok, calls) ?: return null
                }
                "gpu_halation" -> {
                    if (halo != null) return null
                    halo = spatial(token.substringAfter('=')) ?: return null
                }
                "gpu_dir" -> {
                    if (dir != null) return null
                    dir = spatial(token.substringAfter('=')) ?: return null
                }
            }
        }
        if (fast == null && gpu == null && halo == null && dir == null) return null
        return ObservedRoutes(fast, gpu, halo, dir)
    }

    private fun counter(text: String): Long? {
        if (!count.matches(text)) return null
        return text.toLongOrNull()?.takeIf { it <= 0xffffffffL }
    }

    private fun usage(ok: String, all: String): ObservedRoutes.Usage? {
        val engaged = counter(ok) ?: return null
        val calls = counter(all) ?: return null
        if (engaged > calls) return null
        return ObservedRoutes.Usage(engaged, calls)
    }

    private fun spatial(field: String): ObservedRoutes.Usage? {
        // The first word describes the last call, not the entire export. Only
        // use the accumulated /callsN/engM/ pair, with no duplicate counters.
        val parts = field.split('/')
        if (parts.first() != "engaged" && parts.first() != "fallback") return null
        val calls = parts.singleOrNull { it.startsWith("calls") } ?: return null
        val engaged = parts.drop(1).singleOrNull { it.startsWith("eng") } ?: return null
        val i = parts.indexOf(calls)
        if (i < 2 || i + 2 >= parts.size || parts[i + 1] != engaged) return null
        return usage(engaged.drop(3), calls.drop(5))
    }
}

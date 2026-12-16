/* Argentroom · consecutive single-photo timing, in RAM only. GPLv3. */
package com.argentroom.app.export

import com.argentroom.engine.SpektraParams

/**
 * An opaque equality token, NOT a cache key. Private value only, no toString
 * representation, no persistence or logging. Compare requests using the
 * full encoded-artifact contract with just fastRender held constant. In
 * particular leave noise, engine/grade, source bytes & development, scaling,
 * output profile, JPEG quality and metadata policy alone.
 */
internal class ExportPairSeal private constructor(private val canonical: String) {
    fun matches(other: ExportPairSeal): Boolean = canonical == other.canonical

    companion object {
        fun capture(
            params: SpektraParams,
            actualArtifactKey: String,
            artifactKey: (SpektraParams) -> String,
        ): ExportPairSeal {
            val base = if (!params.settings.fastRender) actualArtifactKey
            else artifactKey(params.copy(settings = params.settings.copy(fastRender = false)))
            return ExportPairSeal(base)
        }
    }
}

/** Timing and geometry only. The seal never enters the public readout. */
internal class FreshExport private constructor(
    private val seal: ExportPairSeal,
    private val format: ExportFormat,
    private val decoded: ExportReading.Pixels,
    private val rendered: ExportReading.Pixels,
    private val output: ExportReading.Pixels,
    private val longEdge: Int?,
    private val gpu: Boolean,
    private val fastNoise: Boolean,
    private val fast: Boolean,
    private val ms: Long,
) {
    fun compare(previous: FreshExport?): ExportReading.PairTiming? {
        if (previous == null || !seal.matches(previous.seal) || fast == previous.fast ||
            decoded != previous.decoded || rendered != previous.rendered || output != previous.output ||
            format != previous.format || longEdge != previous.longEdge ||
            gpu != previous.gpu || fastNoise != previous.fastNoise
        ) return null
        return if (fast) ExportReading.PairTiming(ms, previous.ms)
        else ExportReading.PairTiming(previous.ms, ms)
    }

    companion object {
        fun from(seal: ExportPairSeal?, saved: ExportReading.Saved): FreshExport? {
            if (seal == null || saved.joined || saved.route != EditorExportTrace.Route.RENDER ||
                saved.toSaveMs <= 0L || saved.steps.none { it.part == ExportReading.Part.RENDER && it.ms > 0L }
            ) return null
            val proof = saved.proof ?: return null
            return FreshExport(
                seal, saved.format,
                saved.decoded ?: return null, saved.rendered ?: return null, saved.output ?: return null,
                proof.longEdge, proof.gpu, proof.fastNoise, proof.fast, saved.toSaveMs,
            )
        }
    }
}

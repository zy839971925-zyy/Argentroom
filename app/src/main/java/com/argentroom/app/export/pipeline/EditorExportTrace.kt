/* Argentroom for Android — single-photo export timing. GPLv3. */
package com.argentroom.app.export

import com.argentroom.app.export.ExportReading.Part

/** Mutated sequentially by one export, including across its awaited dispatcher hops. */
internal class EditorExportTrace(
    private val diagnostic: (String) -> Unit,
    private val monotonicMs: () -> Long,
) {
    constructor(monotonicMs: () -> Long) : this({}, monotonicMs)

    enum class Step(val label: String) {
        SETUP("setup"), GPU_BEFORE("gpuBefore"), IDENTITY("identity"),
        ENCODED_LOOKUP("encodedLookup"), FLIGHT("flight"), PAYLOAD_READ("payloadRead"),
        DECODE("decode"), METADATA("metadata"), SIMULATE("simulate"), HDR_TAP("hdrTap"),
        PAYLOAD_STORE("payloadStore"), GRADE("grade"), ENCODE_PUBLISH("encodePublish"),
        AFTER_COMMIT("afterCommit"), CLEANUP("cleanup"), GPU_AFTER("gpuAfter"),
    }

    enum class Route { PENDING, ENCODED_CACHE, PAYLOAD_CACHE, RENDER, SCENE_LINEAR }

    var route = Route.PENDING
    var joined = false
    var payloadStored = false
    // True memory handoff is not a disk cache hit; keep the legacy route enum
    // while exposing the exact no-copy payload byte count in diagnostics.
    var freshHandoffBytes = 0L
    var skippedLargeFastStore = false
    // Display-only dimensions observed on this path. Reserved for the in-memory readout.
    var inputWidth = 0
    var inputHeight = 0
    var outputWidth = 0
    var outputHeight = 0
    var renderWidth = 0
    var renderHeight = 0
    var proof: ExportRouteProof? = null
    // Never add the seal to finish(), Saved or the shareable diagnostics.
    var comparisonSeal: ExportPairSeal? = null
    private val start = monotonicMs()
    private var last = 0L
    private var active = Step.SETUP
    private val times = LongArray(Step.entries.size)
    private var publishedMs = -1L

    fun elapsedMs(): Long = monotonicMs() - start

    /** Segments are disjoint. A second visit to the same segment contributes to its sum. */
    fun enter(next: Step) {
        val now = elapsedMs()
        times[active.ordinal] += now - last
        val changed = active != next
        active = next
        last = now
        if (changed) record("step=${next.label} elapsedMs=$now")
    }

    /** Allowlisted events only. No source title, row, URI, or exception text. */
    fun queued(format: ExportFormat) = record("format=${format.name} event=queued")

    fun completed(outcome: ExportTerminalOutcome) {
        val event = when (outcome) {
            is ExportTerminalOutcome.Success -> "status=success published=${outcome.publishedUri != null}"
            is ExportTerminalOutcome.Cancelled -> "status=cancelled"
            is ExportTerminalOutcome.Failure -> {
                val category = when (outcome.cause) {
                    is SecurityException -> "security"
                    is java.io.IOException -> "io"
                    is OutOfMemoryError -> "memory"
                    is LinkageError -> "linkage"
                    is IllegalStateException -> "state"
                    is IllegalArgumentException -> "argument"
                    else -> "other"
                }
                "status=failure category=$category"
            }
        }
        record("event=worker_outcome $event elapsedMs=${elapsedMs()}")
    }

    private fun record(event: String) {
        runCatching { diagnostic("export-journey $event") }
    }

    /** Time at the irreversible Gallery commit, not at a later dispatcher return. */
    fun published() {
        if (publishedMs < 0) {
            enter(Step.AFTER_COMMIT)
            publishedMs = last
        }
    }

    /** Called once after GPU cleanup. No source identifiers or user-supplied text. */
    fun finish(runId: Long, success: Boolean): String {
        enter(Step.CLEANUP)
        return buildString {
            append("export timeline ms run=").append(runId)
            append(" success=").append(success).append(" route=").append(route)
            append(" render=").append(renderWidth).append('x').append(renderHeight)
            append(" joined=").append(joined).append(" stored=").append(payloadStored)
            if (freshHandoffBytes > 0) append(" freshHandoffBytes=").append(freshHandoffBytes)
            if (skippedLargeFastStore) append(" storeSkip=largeFast")
            for (step in Step.entries) append(' ').append(step.label).append('=').append(times[step.ordinal])
            append(" toGallery=").append(publishedMs).append(" total=").append(last)
        }
    }

    /** Snapshot after finish(). No rounding, image access or extension of the existing log. */
    fun reading(format: ExportFormat): ExportReading.Saved? {
        if (publishedMs < 0 || last < publishedMs || route == Route.PENDING) return null

        fun pixels(w: Int, h: Int) = if (w > 0 && h > 0) ExportReading.Pixels(w, h) else null
        val sums = LongArray(Part.entries.size)
        for (step in Step.entries) {
            val group = when (step) {
                Step.SETUP, Step.GPU_BEFORE, Step.IDENTITY, Step.ENCODED_LOOKUP, Step.PAYLOAD_READ -> Part.PREPARE
                Step.FLIGHT -> Part.WAIT
                Step.DECODE, Step.METADATA -> Part.READ
                Step.SIMULATE -> Part.RENDER
                Step.HDR_TAP, Step.GRADE -> Part.FINISH
                Step.PAYLOAD_STORE -> Part.CACHE
                Step.ENCODE_PUBLISH -> Part.WRITE
                Step.AFTER_COMMIT, Step.CLEANUP, Step.GPU_AFTER -> null
            }
            if (group != null) sums[group.ordinal] += times[step.ordinal]
        }
        // Keep the save marker even if an unexpected phase transition makes the
        // attribution ambiguous. Never display a partial chart as the full total.
        val steps = if (times.all { it >= 0 } && times.sum() == last && sums.sum() == publishedMs) {
            Part.entries.mapNotNull { part ->
                val ms = sums[part.ordinal]
                if (ms > 0) ExportReading.Section(part, ms) else null
            }
        } else emptyList()

        return ExportReading.Saved(
            format, route, joined,
            pixels(inputWidth, inputHeight), pixels(renderWidth, renderHeight), pixels(outputWidth, outputHeight),
            publishedMs, last - publishedMs, steps,
            proof = if (route == Route.RENDER) proof else null,
        )
    }
}

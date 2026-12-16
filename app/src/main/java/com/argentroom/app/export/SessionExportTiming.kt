/* Argentroom · one in-memory readout for a single-photo export. GPLv3. */
package com.argentroom.app.export

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only numbers and fixed labels cross this boundary. Never hold an outcome, URI, bitmap or error. */
internal sealed interface ExportReading {
    data object Running : ExportReading
    data object Cancelled : ExportReading
    data object Failed : ExportReading
    data object Unconfirmed : ExportReading
    data object SavedWithoutTiming : ExportReading

    data class Saved(
        val format: ExportFormat,
        val route: EditorExportTrace.Route,
        val joined: Boolean,
        val decoded: Pixels?,
        val rendered: Pixels?,
        val output: Pixels?,
        val toSaveMs: Long,
        val afterSaveMs: Long,
        val steps: List<Section>,
        val proof: ExportRouteProof? = null,
        val consecutive: PairTiming? = null,
    ) : ExportReading

    data class PairTiming(val fastMs: Long, val exactMs: Long)

    data class Pixels(val width: Int, val height: Int)
    data class Section(val part: Part, val ms: Long)
    enum class Part { PREPARE, WAIT, READ, RENDER, FINISH, CACHE, WRITE }
}

/**
 * Called only for admitted jobs and their matching terminal generation under the runtime
 * lock. A rejected launch changes nothing. Batch, pair and camera jobs retire an old card.
 * Clearing during work changes Running to null; that result cannot revive the cleared card.
 */
internal class ExportReadingSlot {
    private val current = MutableStateFlow<ExportReading?>(null)
    val value: StateFlow<ExportReading?> = current.asStateFlow()

    private var previous: FreshExport? = null

    @Synchronized fun begin(singlePhoto: Boolean) {
        if (!singlePhoto || current.value !is ExportReading.Saved) previous = null
        current.value = if (singlePhoto) ExportReading.Running else null
    }

    @Synchronized fun complete(
        outcome: ExportTerminalOutcome,
        saved: ExportReading.Saved?,
        seal: ExportPairSeal? = null,
    ) {
        if (current.value != ExportReading.Running) return
        val fresh = if (outcome is ExportTerminalOutcome.Success && saved != null) FreshExport.from(seal, saved) else null
        val terminal = when (outcome) {
            is ExportTerminalOutcome.Success -> saved?.let {
                val pairing = fresh?.compare(previous)
                if (it.consecutive == pairing) it else it.copy(consecutive = pairing)
            } ?: ExportReading.SavedWithoutTiming
            is ExportTerminalOutcome.Cancelled -> ExportReading.Cancelled
            is ExportTerminalOutcome.Failure -> {
                if (outcome.cause is ExportReconciliationPendingException) ExportReading.Unconfirmed
                else ExportReading.Failed
            }
        }
        previous = fresh
        current.value = terminal
    }

    @Synchronized fun clear() {
        previous = null
        current.value = null
    }
}

internal val sessionExportTiming = ExportReadingSlot()

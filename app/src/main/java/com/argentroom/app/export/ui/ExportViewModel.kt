/*
 * Argentroom for Android. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 *
 * Editor export state holder (#272, second ViewModel slice). The export sheet's choices and
 * the editor's export phase machine used to be six independent `remember` vars inside the
 * 6,000-line EditorScreen, written from a dozen effects and callbacks. They now live in one
 * immutable [ExportUiState], changed only through [ExportAction]s by a pure [reduce], so the
 * transitions are unit-testable on the JVM.
 *
 * Restoration authority is unchanged (docs/EDITOR_SESSION.md): the session document stays
 * the single source a new editor composition starts from. Every EditorScreen composition
 * calls [restore] with its reconciled checkpoint, so this ViewModel never resurrects state
 * the session document does not hold. It is a state holder, not a second store.
 */
package com.argentroom.app.export

import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Armed by a tap, then bound exactly once to the admitted run. Not persisted. */
internal data class DeferredExportShare(val runId: Long? = null) {
    fun forRun(id: Long): DeferredExportShare? = when (runId) {
        null -> DeferredExportShare(id)
        id -> this
        else -> null
    }
}

internal data class ExportUiState(
    val sheetOpen: Boolean,
    val options: ExportOptions,
    val keepGps: Boolean,
    val phase: EditorExportPhase,
    val runtimeRunId: Long?,
    /**
     * #162: content URI + OutputDescriptor MIME of the export this editor claimed; drives the
     * result mask's Share action. Session-local by design: [restore] clears it, so a recreated
     * Activity restoring SUCCESS still shows the result, just without one-tap share.
     */
    val lastShare: Pair<String, String>?,
    /**
     * The pill's Share half started this run: open the share sheet when it lands instead of
     * the "Saved" snackbar. Session-local like [lastShare], never journaled.
     */
    val deferredShare: DeferredExportShare? = null,
    /** A lost observation, not a provider error or a terminal result. Session-only. */
    val displacedNotice: Long? = null,
    /** Session-only. A late preset must not overwrite a sheet the user already saw. */
    val canSeedPreset: Boolean = true,
) {
    // #161: busy/done are DERIVED from the one export state machine, never parallel flags.
    val inFlight: Boolean get() = phase == EditorExportPhase.RUNNING
    val done: Boolean get() = phase == EditorExportPhase.SUCCESS
    val maskVisible: Boolean get() = inFlight || done
    val shareWhenDone: Boolean get() = deferredShare != null

    /** What the session checkpoint journals. [lastShare] is deliberately not part of it. */
    fun toSessionState() = EditorExportState(
        sheetOpen = sheetOpen,
        options = options,
        keepGps = keepGps,
        phase = phase,
        runtimeRunId = runtimeRunId,
    )

    companion object {
        fun from(restored: EditorExportState) = ExportUiState(
            sheetOpen = restored.sheetOpen,
            options = restored.options,
            keepGps = restored.keepGps,
            phase = restored.phase,
            runtimeRunId = restored.runtimeRunId,
            canSeedPreset = !restored.sheetOpen && restored.phase == EditorExportPhase.IDLE,
            lastShare = null,
        )
    }
}

/** The terminal Compose effect can still hold a URI from the previous frame. */
internal enum class ExportHandoff { STALE, SAVED, SHARE, LOCATION_CHANGED }

internal sealed interface ExportAction {
    /** Explicit toolbar tap. Use one atomic snapshot, never an asynchronous late write. */
    data class OpenWithPreset(val lastUsed: ExportPreset?) : ExportAction
    /** Review the choices that actually failed. Do not reapply a different preset. */
    data object OpenSheet : ExportAction
    data object CloseSheet : ExportAction
    data class SetOptions(val value: ExportOptions) : ExportAction
    data class SetKeepGps(val value: Boolean) : ExportAction

    /** This editor launched, or adopted, the process-owned run [runId]. */
    data class Running(val runId: Long) : ExportAction

    /** The runtime went idle; a RECONCILING editor no longer tracks any run id. */
    data object RuntimeIdle : ExportAction

    /**
     * Run [runId] is no longer this editor's to publish (source identity changed or its result
     * was discarded). Only acts if it is the run this editor tracks.
     */
    data class RunDisowned(val runId: Long) : ExportAction

    /** The tracked run reached a terminal outcome: stop tracking it and show [phase]. */
    data class Terminal(val phase: EditorExportPhase, val runId: Long? = null) : ExportAction

    /** Refine the shown phase without touching run tracking (e.g. SUCCESS -> RECONCILING). */
    data class SetPhase(val phase: EditorExportPhase) : ExportAction

    data class SetShare(val value: Pair<String, String>?) : ExportAction

    /** The user dismissed the result mask. */
    data object DismissResult : ExportAction

    /** The pill's Share half asked for the next result to go to the share sheet. */
    data class ShareWhenDone(val lastUsed: ExportPreset? = null) : ExportAction

    /** The pending share was handed to the share sheet (or can no longer happen). */
    data object ShareHandled : ExportAction
}

internal class ExportViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(
        ExportUiState(
            sheetOpen = false,
            options = ExportOptions(ExportFormat.JPEG, 95, ExportSize.FULL, 2048, ""),
            keepGps = false,
            phase = EditorExportPhase.IDLE,
            runtimeRunId = null,
            lastShare = null,
        ),
    )
    val uiState: StateFlow<ExportUiState> = _uiState.asStateFlow()

    /**
     * The latest state, read synchronously. Effects and callbacks read this rather than the
     * Compose-collected copy, which trails a write by one dispatch: a checkpoint taken right
     * after an action must journal the new phase, not the previous one.
     */
    val current: ExportUiState get() = _uiState.value

    /** Start a new editor composition from its reconciled session checkpoint. */
    fun restore(restored: EditorExportState, seedPreset: Boolean = true) {
        val state = ExportUiState.from(restored)
        _uiState.value = if (seedPreset) state else state.copy(canSeedPreset = false)
    }

    /**
     * A changed setting can invalidate the cached file before even opening a
     * sheet. Never treat a GPS-capable file as redacted. On the main thread
     * immediately before a toolbar action or a deferred Share handoff.
     */
    fun respectLocationOptOut(allowed: Boolean): Boolean {
        val state = current
        if (allowed || !state.keepGps || state.inFlight) return false
        onAction(ExportAction.SetKeepGps(false))
        return true
    }

    /**
     * Called after the toolbar has checked the source and idle state. Only a
     * still-current, permitted file can take the fast path. Otherwise the
     * caller must export using the current choices, not the old URI or MIME.
     */
    fun savedShareOrRequestRender(locationAllowed: Boolean, lastUsed: ExportPreset?): Pair<String, String>? {
        respectLocationOptOut(locationAllowed)
        val state = current
        if (state.done && state.lastShare != null) return state.lastShare
        onAction(ExportAction.ShareWhenDone(lastUsed))
        return null
    }

    /** Claim a share intent only for the exact file whose handoff is on screen. */
    fun claimResult(file: Pair<String, String>, locationAllowed: Boolean): ExportHandoff {
        val state = current
        if (!state.done || state.lastShare != file) return ExportHandoff.STALE
        if (state.deferredShare?.runId == null) return ExportHandoff.SAVED
        if (respectLocationOptOut(locationAllowed)) return ExportHandoff.LOCATION_CHANGED
        onAction(ExportAction.ShareHandled)
        return ExportHandoff.SHARE
    }

    fun onAction(action: ExportAction) {
        _uiState.update { reduce(it, action) }
    }

    companion object {
        // Reusing a preset automatically (especially one-tap Share) must never
        // opt a user back into location metadata. Explicit selection or the GPS
        // switch can still turn it on, subject to the normal permission checks.
        private fun ExportUiState.withImplicitPreset(preset: ExportPreset?): ExportUiState {
            val seed = preset.takeIf { canSeedPreset && phase == EditorExportPhase.IDLE }
            return copy(
                options = seed?.options ?: options,
                keepGps = keepGps && seed?.keepGps != false,
                canSeedPreset = false,
            )
        }

        // Output options are not part of the photo's edit history. Its
        // watcher cannot notice a GPS opt-out, a new crop border or a
        // different output format. Invalidate the saved-file shortcut in
        // the same reducer step, before a quick Share can see the old URI.
        private fun ExportUiState.review(
            nextOptions: ExportOptions = options,
            nextGps: Boolean = keepGps,
        ): ExportUiState {
            if (inFlight) return this
            val changed = nextOptions != options || nextGps != keepGps
            val base = if (changed && done) reduce(this, ExportAction.DismissResult) else this
            return base.copy(options = nextOptions, keepGps = nextGps, canSeedPreset = false)
        }

        fun reduce(state: ExportUiState, action: ExportAction): ExportUiState = when (action) {
            // Export through the sheet is a plain save: it never inherits a pending share.
            ExportAction.OpenSheet ->
                if (state.inFlight) state
                else state.copy(sheetOpen = true, deferredShare = null, displacedNotice = null, canSeedPreset = false)
            is ExportAction.OpenWithPreset -> {
                // Opening may race the first disk read. Once a sheet is visible,
                // late IO may update the chips, never replace the user's choices.
                if (state.sheetOpen || state.inFlight) state
                else state.withImplicitPreset(action.lastUsed).copy(
                    sheetOpen = true, deferredShare = null, displacedNotice = null,
                )
            }
            is ExportAction.ShareWhenDone ->
                if (state.sheetOpen || state.inFlight) state
                else state.withImplicitPreset(action.lastUsed).copy(deferredShare = DeferredExportShare())
            ExportAction.CloseSheet -> state.copy(sheetOpen = false)
            is ExportAction.SetOptions -> state.review(nextOptions = action.value)
            is ExportAction.SetKeepGps -> state.review(nextGps = action.value)
            // A new run replaces the previous result: Share must wait for THIS run's file,
            // never pick up the one before it.
            is ExportAction.Running -> state.copy(
                phase = EditorExportPhase.RUNNING,
                runtimeRunId = action.runId,
                deferredShare = state.deferredShare?.forRun(action.runId),
                displacedNotice = null,
                lastShare = null,
            )
            ExportAction.RuntimeIdle ->
                if (state.phase == EditorExportPhase.RECONCILING) state.copy(runtimeRunId = null) else state
            is ExportAction.RunDisowned ->
                if (state.runtimeRunId == action.runId) {
                    // Never pass a pending Share gesture to the next file.
                    state.copy(
                        phase = EditorExportPhase.RECONCILING,
                        runtimeRunId = null,
                        displacedNotice = action.runId,
                        lastShare = null,
                        deferredShare = null,
                    )
                } else {
                    state
                }
            // A failed or cancelled run has nothing to share; only SUCCESS keeps the request
            // alive until the editor hands the file to the share sheet.
            is ExportAction.Terminal -> state.copy(
                phase = action.phase,
                runtimeRunId = null,
                displacedNotice = null,
                // The old result can be awaiting a checkpoint or its Compose handoff
                // when a successor goes directly to Finished, without a Running sample.
                deferredShare = state.deferredShare?.takeIf {
                    action.phase == EditorExportPhase.SUCCESS &&
                        (action.runId == null || it.runId == action.runId)
                },
            )
            is ExportAction.SetPhase -> state.copy(
                phase = action.phase,
                deferredShare = state.deferredShare?.takeIf {
                    action.phase == EditorExportPhase.RUNNING || action.phase == EditorExportPhase.SUCCESS
                },
            )
            is ExportAction.SetShare -> state.copy(lastShare = action.value)
            ExportAction.DismissResult -> state.copy(
                lastShare = null,
                phase = EditorExportPhase.IDLE,
                runtimeRunId = null,
                displacedNotice = null,
                deferredShare = null,
            )
            ExportAction.ShareHandled -> state.copy(deferredShare = null)
        }
    }
}

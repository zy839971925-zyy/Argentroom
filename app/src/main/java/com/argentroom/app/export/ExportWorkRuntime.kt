/*
 * Argentroom for Android — process-owned export execution and durable UI handoff. GPLv3.
 */
package com.argentroom.app.export

import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import android.content.Context
import android.graphics.Bitmap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.launch

internal data class ExportPhaseSnapshot(
    val setupMs: Long,
    val decodeMs: Long,
    val exifMs: Long,
    val simulateMs: Long,
    val gradeMs: Long,
    val encodeMs: Long,
)

internal sealed interface ExportTerminalOutcome {
    val format: ExportFormat
    val renderId: Long

    data class Success(
        override val format: ExportFormat,
        override val renderId: Long,
        val bitmap: Bitmap?,
        val totalMs: Long,
        val phases: ExportPhaseSnapshot,
        // #162: the published MediaStore row and its OutputDescriptor-derived MIME type,
        // so the result UI can open/share the exact exported row by content URI without
        // guessing from filesystem paths or re-querying MediaStore. Null when publication
        // committed but the row identity was lost (crash-window success) or pre-API-29.
        val publishedUri: String? = null,
        val publishedMimeType: String? = null,
    ) : ExportTerminalOutcome

    data class Failure(
        override val format: ExportFormat,
        override val renderId: Long,
        val elapsedMs: Long,
        val cause: Throwable,
    ) : ExportTerminalOutcome

    data class Cancelled(
        override val format: ExportFormat,
        override val renderId: Long,
        val elapsedMs: Long,
    ) : ExportTerminalOutcome
}

internal sealed interface ExportRuntimeState {
    data object Idle : ExportRuntimeState
    data class Running(
        val runId: Long,
        val format: ExportFormat,
        val sourceIdentity: ExportSourceIdentity = ExportSourceIdentity.UNBOUND,
    ) : ExportRuntimeState
    data class Finished(
        val runId: Long,
        val outcome: ExportTerminalOutcome,
        val sourceIdentity: ExportSourceIdentity = ExportSourceIdentity.UNBOUND,
    ) : ExportRuntimeState
}

internal data class ExportSourceIdentity(
    val uri: String?,
    val kind: SourceKind?,
    val authorizationRequired: Boolean,
    val generation: Long,
) {
    companion object {
        val UNBOUND = ExportSourceIdentity(null, null, false, 0L)
    }
}

/** Process-wide identity authority survives Activity recreation and fences stale Activities. */
internal object ExportSourceIdentityAuthority {
    private val lock = Any()
    private var current = ExportSourceIdentity.UNBOUND
    private var generation = 0L

    fun bind(uri: String?, kind: SourceKind, authorizationRequired: Boolean): ExportSourceIdentity =
        synchronized(lock) {
            if (
                current.generation != 0L &&
                current.uri == uri &&
                current.kind == kind &&
                current.authorizationRequired == authorizationRequired
            ) return@synchronized current
            generation++
            ExportSourceIdentity(uri, kind, authorizationRequired, generation).also {
                current = it
            }
        }

    fun isCurrent(identity: ExportSourceIdentity): Boolean = synchronized(lock) {
        identity == ExportSourceIdentity.UNBOUND ||
            (identity == current && !identity.authorizationRequired)
    }

    /** The exact live binding, for a probe that must launch as the current generation. */
    fun current(): ExportSourceIdentity = synchronized(lock) { current }

    /** True only for the exact live binding — never for UNBOUND, unlike [isCurrent]. */
    fun isCurrentBinding(identity: ExportSourceIdentity): Boolean = synchronized(lock) {
        identity != ExportSourceIdentity.UNBOUND && identity == current
    }
}

/**
 * The run belongs to this editor's exact current source binding. Ownership tracks the durable
 * export cursor (a revoked source still remembers its own in-flight run so recovery can
 * reconcile it); it never authorizes publication — pixels and MediaStore adoption stay behind
 * [exportPublicationAuthorized], which additionally demands an authorization-free source.
 */
internal fun exportRunOwnedByEditor(
    runtimeIdentity: ExportSourceIdentity,
    editorIdentity: ExportSourceIdentity,
): Boolean = runtimeIdentity == editorIdentity &&
    ExportSourceIdentityAuthority.isCurrentBinding(editorIdentity)

internal fun exportPublicationAuthorized(
    runtimeIdentity: ExportSourceIdentity,
    editorIdentity: ExportSourceIdentity,
): Boolean = runtimeIdentity == editorIdentity &&
    !editorIdentity.authorizationRequired &&
    ExportSourceIdentityAuthority.isCurrent(editorIdentity)

internal fun recycleUnpublishedExport(outcome: ExportTerminalOutcome) {
    (outcome as? ExportTerminalOutcome.Success)?.bitmap?.let { bitmap ->
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}

/**
 * Activity recreation must not own or cancel a durable MediaStore transaction. This process
 * singleton owns the coroutine and retains its terminal result until a recreated UI acknowledges
 * it. The foreground service owns scheduling/kill resistance; this runtime owns the actual work.
 */
internal object ExportWorkRuntime {
    private val scope = CoroutineScope(SupervisorJob() + ProcessDispatchers.default)
    private val ids = AtomicLong(0L)
    private val lock = Any()
    private val mutableState = MutableStateFlow<ExportRuntimeState>(ExportRuntimeState.Idle)
    private var activeJob: Job? = null
    private var terminalExpiryJob: Job? = null

    val state: StateFlow<ExportRuntimeState> = mutableState.asStateFlow()

    private val mutableProgress = MutableStateFlow(0f)

    /**
     * #466: fraction (0..1) of the running export, stage-weighted (ExportProgress.kt), never
     * decreasing within a run. Reset to 0 when a run launches; meaningful only while [state]
     * is Running.
     */
    val progress: StateFlow<Float> = mutableProgress.asStateFlow()

    private val mutableStage = MutableStateFlow<ActiveExportStage?>(null)
    val activeStage: StateFlow<ActiveExportStage?> = mutableStage.asStateFlow()

    // A synchronous writer may be called both by this runtime and by a benchmark or
    // recovery code. The coroutine context propagates ownership through IO dispatches;
    // unrelated publishers must never write into whichever export happens to be active.
    private val reportingRun = ThreadLocal<Long>()
    private val progressModel = ExportProgressModel()
    private var engineTicker: Job? = null
    private var engineSerialAtSimulate = 0L
    private var editorDiagnosticRun: Long? = null

    /** Records entry into real work, independently of the estimated progress meter. */
    fun reportStage(stage: ExportStage) {
        val runId = reportingRun.get() ?: return
        val reportEditorStage = synchronized(lock) {
            val current = activeExportStageFor(runId, mutableStage.value) ?: return
            if (current.cancellationRequested || current.stage == stage) return
            mutableStage.value = current.copy(stage = stage)
            progressModel.stage(stage, android.os.SystemClock.elapsedRealtime())
            mutableProgress.value = maxOf(mutableProgress.value, progressModel.value)
            when (stage) {
                ExportStage.SIMULATE -> {
                    // Ignore readings from a previous render until the new serial arrives.
                    engineSerialAtSimulate = engineProgressSerial()
                    startEngineTicker(sampleEngine = true)
                }
                ExportStage.ENCODE -> startEngineTicker(sampleEngine = false)
                else -> stopEngineTicker()
            }
            runId == editorDiagnosticRun
        }
        if (reportEditorStage) runCatching { Diag.i("export-journey phase=${stage.name}") }
        runCatching { DiagLog.memory("export ${stage.name}") }
    }

    /** This report begins one actual batch item, including a same-item RAW-to-JPEG retry. */
    fun reportBatchPhoto(index: Int, total: Int) {
        val runId = reportingRun.get() ?: return
        synchronized(lock) {
            val current = activeExportStageFor(runId, mutableStage.value) ?: return
            if (current.cancellationRequested) return
            stopEngineTicker()
            progressModel.photo(index, total, retry = true)
            mutableStage.value = current.copy(stage = null)
            mutableProgress.value = maxOf(mutableProgress.value, progressModel.value)
        }
    }

    private fun startEngineTicker(sampleEngine: Boolean) {
        engineTicker?.cancel()
        engineTicker = scope.launch {
            while (true) {
                delay(ENGINE_POLL_MS)
                synchronized(lock) {
                    if (mutableState.value !is ExportRuntimeState.Running) return@launch
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (sampleEngine) {
                        val fresh = engineProgressSerial() != engineSerialAtSimulate
                        progressModel.engine(if (fresh) engineProgress() else 0f, now)
                    } else {
                        progressModel.encodeTick(now)
                    }
                    mutableProgress.value = maxOf(mutableProgress.value, progressModel.value)
                }
            }
        }
    }

    private fun stopEngineTicker() {
        engineTicker?.cancel()
        engineTicker = null
    }

    private fun engineProgress(): Float =
        runCatching { com.argentroom.engine.SpektraEngine.exportProgress() }.getOrDefault(0f)

    private fun engineProgressSerial(): Long =
        runCatching { com.argentroom.engine.SpektraEngine.exportProgressSerial() }.getOrDefault(0L)

    fun launch(
        context: Context,
        format: ExportFormat,
        startedAtMillis: Long,
        work: suspend () -> ExportTerminalOutcome,
    ): Long? = launch(context, format, startedAtMillis, ExportSourceIdentity.UNBOUND, work)

    fun launch(
        context: Context,
        format: ExportFormat,
        startedAtMillis: Long,
        sourceIdentity: ExportSourceIdentity,
        work: suspend () -> ExportTerminalOutcome,
    ): Long? = launch(context, format, startedAtMillis, sourceIdentity, null) { prepareRender ->
        prepareStandalone(prepareRender)
        work()
    }

    private suspend fun prepareStandalone(prepareRender: suspend () -> Unit) {
        // A batch, pair or camera run cannot reuse an editor's single-image pre-render.
        // Wait for cancellation and GPU cleanup before allocating its first full-size input.
        RenderPayloads.flight.settle(null)
        prepareRender()
    }

    /** The visible stop action and every count are issued to this job, not to the export slot. */
    fun launchBatch(
        context: Context,
        format: ExportFormat,
        startedAtMillis: Long,
        batch: BatchExportStart,
        work: suspend (BatchExportProgress) -> ExportTerminalOutcome,
    ): Long? = launchJob(
        context, format, startedAtMillis, ExportSourceIdentity.UNBOUND, null, batch,
    ) { progress, prepareRender ->
        prepareStandalone(prepareRender)
        work(checkNotNull(progress))
    }

    // Preserve the existing launch signatures for single images and instrumentation.
    fun launch(
        context: Context,
        format: ExportFormat,
        startedAtMillis: Long,
        sourceIdentity: ExportSourceIdentity,
        trace: EditorExportTrace?,
        work: suspend (prepareRender: suspend () -> Unit) -> ExportTerminalOutcome,
    ): Long? = launchJob(context, format, startedAtMillis, sourceIdentity, trace, null) { _, prepareRender ->
        work(prepareRender)
    }

    private fun launchJob(
        context: Context,
        format: ExportFormat,
        startedAtMillis: Long,
        sourceIdentity: ExportSourceIdentity,
        trace: EditorExportTrace?,
        batch: BatchExportStart?,
        work: suspend (BatchExportProgress?, prepareRender: suspend () -> Unit) -> ExportTerminalOutcome,
    ): Long? = synchronized(lock) {
        // A cancelling Job is already !isActive while it still owns native buffers, the
        // foreground generation and possibly a provider commit. Admit its successor only
        // after publishFinished has reconciled all three, including a late success.
        if (mutableState.value is ExportRuntimeState.Running) return@synchronized null
        terminalExpiryJob?.cancel()
        terminalExpiryJob = null
        (mutableState.value as? ExportRuntimeState.Finished)
            ?.outcome
            ?.let { previous ->
                if (previous is ExportTerminalOutcome.Success) previous.bitmap?.recycle()
            }
        val runId = ids.incrementAndGet()
        val appContext = context.applicationContext
        stopEngineTicker()
        progressModel.reset()
        mutableProgress.value = 0f
        mutableStage.value = ActiveExportStage(runId)
        sessionExportTiming.begin(singlePhoto = trace != null)
        mutableState.value = ExportRuntimeState.Running(runId, format, sourceIdentity)
        editorDiagnosticRun = runId.takeIf { trace != null }
        trace?.queued(format)
        ExportForegroundService.start(appContext, runId, startedAtMillis)
        // Publish before dispatch, not after launch returns: a very short run can finish first.
        val first = batch?.bind(runId)?.also(BatchExportTracker::publish)
        val job = scope.launch(reportingRun.asContextElement(runId)) {
            var renderPermit: AutoCloseable? = null
            val outcome = try {
                work(first) {
                    // Retire preview buffers before allocating full-res data (#258).
                    // A validated container hit never allocates any: do not wait behind
                    // the GPU lock or discard a warm preview context on that route.
                    check(renderPermit == null) { "render preparation already performed" }
                    trace?.enter(EditorExportTrace.Step.GPU_BEFORE)
                    renderPermit = exportPreviewBudgetGate.acquireExport()
                    releaseGpuAfterFullResRender("before export")
                    trace?.enter(EditorExportTrace.Step.SETUP)
                }
            } catch (_: CancellationException) {
                ExportTerminalOutcome.Cancelled(
                    format = format,
                    renderId = 0L,
                    elapsedMs = System.currentTimeMillis() - startedAtMillis,
                )
            } catch (failure: Throwable) {
                ExportTerminalOutcome.Failure(
                    format = format,
                    renderId = 0L,
                    elapsedMs = System.currentTimeMillis() - startedAtMillis,
                    cause = failure,
                )
            } finally {
                // Keep previews paused until the full-size workers and GPU cleanup are done.
                renderPermit?.let { permit ->
                    try {
                        trace?.enter(EditorExportTrace.Step.GPU_AFTER)
                        releaseGpuAfterFullResRender("export")
                    } finally {
                        permit.close()
                    }
                }
            }
            trace?.completed(outcome)
            if (trace != null) runCatching {
                Diag.i(trace.finish(runId, outcome is ExportTerminalOutcome.Success))
            }
            val reading = if (trace != null && outcome is ExportTerminalOutcome.Success) {
                runCatching { trace.reading(format) }.getOrNull()
            } else null
            publishFinished(runId, sourceIdentity, outcome, reading, trace?.comparisonSeal)
        }
        activeJob = job
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                publishFinished(
                    runId,
                    sourceIdentity,
                    ExportTerminalOutcome.Cancelled(
                        format = format,
                        renderId = 0L,
                        elapsedMs = System.currentTimeMillis() - startedAtMillis,
                    ),
                )
            }
            // No external stop command: the service observes this runtime's state and stops
            // itself on the terminal transition (#153), which cannot race startForeground.
            synchronized(lock) {
                if (activeJob === job) activeJob = null
            }
        }
        runId
    }

    /** Requests cancellation only for the currently running generation. */
    fun cancel(runId: Long): Boolean {
        val job = synchronized(lock) {
            val current = mutableState.value
            if (current !is ExportRuntimeState.Running || current.runId != runId) {
                return false
            }
            activeJob?.also {
                val snapshot = activeExportStageFor(runId, mutableStage.value)
                if (snapshot != null) {
                    mutableStage.value = snapshot.copy(cancellationRequested = true)
                    stopEngineTicker()
                }
            }
        } ?: return false
        job.cancel(CancellationException("export cancelled by user"))
        return true
    }

    /** Atomically transfers a retained terminal outcome (and its bitmap) to exactly one UI. */
    fun claimFinished(runId: Long): ExportTerminalOutcome? = synchronized(lock) {
        val current = mutableState.value
        if (current !is ExportRuntimeState.Finished || current.runId != runId) {
            return@synchronized null
        }
        terminalExpiryJob?.cancel()
        terminalExpiryJob = null
        mutableState.value = ExportRuntimeState.Idle
        current.outcome
    }

    private fun publishFinished(
        runId: Long,
        sourceIdentity: ExportSourceIdentity,
        outcome: ExportTerminalOutcome,
        reading: ExportReading.Saved? = null,
        seal: ExportPairSeal? = null,
    ) {
        synchronized(lock) {
            val current = mutableState.value
            if (current !is ExportRuntimeState.Running || current.runId != runId) return
            editorDiagnosticRun = null
            stopEngineTicker()
            if (outcome is ExportTerminalOutcome.Success) mutableProgress.value = 1f
            // Same generation check as the terminal outcome. This also handles a
            // cancellation before the job first ran, without reviving a cleared card.
            sessionExportTiming.complete(outcome, reading, seal)
            BatchExportTracker.settleIfPending(runId, outcome)
            mutableState.value = ExportRuntimeState.Finished(runId, outcome, sourceIdentity)
            mutableStage.value = null
            terminalExpiryJob?.cancel()
            terminalExpiryJob = scope.launch {
                delay(TERMINAL_RETENTION_MS)
                synchronized(lock) {
                    val retained = mutableState.value
                    if (retained is ExportRuntimeState.Finished && retained.runId == runId) {
                        val success = retained.outcome as? ExportTerminalOutcome.Success
                        success?.bitmap?.recycle()
                        mutableState.value = ExportRuntimeState.Idle
                        terminalExpiryJob = null
                    }
                }
            }
        }
    }

    private const val TERMINAL_RETENTION_MS = 5 * 60 * 1_000L
    private const val ENGINE_POLL_MS = 250L
}

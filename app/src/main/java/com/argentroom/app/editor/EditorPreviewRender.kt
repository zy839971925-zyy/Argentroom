/*
 * Argentroom for Android — editor preview render passes. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The three preview LaunchedEffect bodies of EditorScreen, moved verbatim (#273): the live
 * DRAFT pass, the crisp FINAL pass on settle, and the experimental GPU LUT feed. Each runs in
 * the LaunchedEffect's own scope. The editor `var`s they read and write are passed as their
 * MutableState holders and re-bound as local delegates, so every read is live, exactly as the
 * closures were.
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import com.argentroom.app.ui.*
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.SimResult
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private class PreviewSamplingChanged : CancellationException("Decoded preview source changed")

/** Match all bytes-producing inputs to the engine/grade key, not just
 * RAW area sampling. The cache may have acquired a newer artistic value
 * while a debounce/coroutine reached the loader; do not poison the older
 * render's grade-cache key or its comparison reference.
 */
internal fun DecodedSourceCache.Request.matchesGradeDecode(k:GradeCache.DecodeKey):Boolean=
    !authorizationRequired&&uri==k.uri&&kind==k.kind&&whiteBalance==k.whiteBalance&&
    temperature==k.temperature&&tint==k.tint&&creativeTemp==k.creativeTemp&&creativeTint==k.creativeTint&&
    filmBalance==k.filmBalance&&rotationDegrees==k.rotationDegrees&&maxEdge==k.maxEdge&&
    hotPixels==k.hotPixels&&chromaNoise==k.chromaNoise&&straightenDegrees==k.straightenDegrees&&
    jpegBaseOnly==k.jpegBaseOnly&&rawAreaPreview==k.rawAreaPreview&&rawCropFit==k.rawCropFit

/** On the UI thread, ensure an already finishing old kernel cannot publish
 * after the preference changed but before Compose launches the next revision. */
private fun ParamsState.matchesRawSampling(key: GradeCache.DecodeKey): Boolean {
    val expected = rawAreaPreviewAllowed(
        if (key.kind == SourceKind.RAW.name) SourceKind.RAW else SourceKind.PHOTO,
        rawAreaPreview,rawChromaNoise,key.maxEdge,
    )
    return key.rawAreaPreview == expected
}

/** Live DRAFT pass; see the comment at its LaunchedEffect in EditorScreen. */
internal suspend fun CoroutineScope.runDraftPreviewPass(
    dispatchers: AppDispatchers,
    editingHalation: Boolean,
    /** True while an on-photo tool or before/after compare is up: no draft pass then. */
    draftSuppressed: () -> Boolean,
    ctx: Context,
    state: ParamsState,
    sourceRenderAllowed: Boolean,
    previewRevision: Long,
    publicationGate: RenderPublicationGate,
    gradeCache: GradeCache,
    interacting: MutableState<Boolean>,
    settings: AppSettings,
    sourceCache: DecodedSourceCache,
    gradeCacheKey: (Int) -> GradeCache.Key,
    cachedSourceDecodeRequest: suspend (DecodedSourceCache, Int) -> CachedSourceDecodeRequest,
    engineState: State<SpektraEngine?>,
    previewState: MutableState<Bitmap?>,
) {
    val engine by engineState
    var preview by previewState
    if (!sourceRenderAllowed) return
    val publicationTicket = publicationGate.begin(
        previewRevision,
        RenderPublicationPriority.DRAFT,
    )
    val e = engine ?: return
    if (draftSuppressed()) return
    // Lightroom's ICBSliderTrackingBegin/End gate. `interacting` has been
    // written by SliderInteraction since the widget shipped but was never
    // read, so the draft pass fired on EVERY edit — including discrete ones
    // (a switch, a dropdown, applying a preset), where it buys nothing: the
    // crisp settle pass is already only 500 ms away, so the draft just burns
    // a render and flashes a soft frame before the sharp one lands.
    //
    // Reading it here is what the widget's own doc comment always described:
    // draft while a slider is actually moving, straight to crisp otherwise.
    if (!interacting.value) return
    val fullEdge = state.previewMaxSize.coerceAtLeast(256)
    // Grade-only edit? Re-grade the retained full-quality settle result in
    // pure Kotlin — zero native work, and it beats a low-res draft on quality.
    val key = gradeCacheKey(fullEdge)
    val grade = state.captureInteractiveRenderSnapshot(previewRevision.hashCode(), key.engineParams)
    val adjustments = grade.localAdjustments
    gradeCache.lookup(key)?.let { pristine ->
        val gradeResult = try {
            runCatching {
                withOwnedContext(
                    context = dispatchers.default,
                    dispose = { bitmap: Bitmap ->
                        if (!bitmap.isRecycled) bitmap.recycle()
                    },
                ) {
                    pristine.withScratch { scratch ->
                        gradeBufferToBitmap(scratch, pristine.width,
                            pristine.height, pristine.colorSpace, grade.cctfEncoded,
                            grade.saturation, grade.vibrance, grade.gamutCompress,
                            adjustments, filmicLc = grade.filmicLc)
                    }
                }
            }
        } finally {
            pristine.close()
        }
        gradeResult.onSuccess { bmp ->
            withContext(dispatchers.main) {
                if (state.matchesRawSampling(key.decode) && publicationGate.tryClaim(publicationTicket)) {
                    preview = bmp
                } else if (!bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
            .onFailure { Diag.w("render mode=draft failed: ${it.message}") }
        return
    }
    // Progressive ladder rung. The edge is a setting rather than a constant
    // so the coarse/fine trade can be swept on a real device: lower = the
    // image tracks the finger more closely, higher = the live frame is closer
    // to what the settle pass will show. Defaults to DRAFT_RENDER_MAX_PX, so
    // an untouched install renders exactly as before.
    val draftEdge = minOf(settings.effectiveDraftEdge(), fullEdge)
    if (draftEdge >= fullEdge) return // no meaningful step-down to draft
    // Use the same main-thread snapshot as the lookup. A concurrent edit must not
    // mix one film's decode with another film's parameters on the render thread.
    val draftParams = key.engineParams.interactiveProof(draftEdge, editingHalation)
    val proxyRequest = cachedSourceDecodeRequest(sourceCache, key.decode.maxEdge)
    if (!proxyRequest.ticket.request.matchesGradeDecode(key.decode)) return
    val proxyLease = sourceCache.acquire(
        proxyRequest.ticket,
    ) ?: return                      // proxy not cached yet — settle owns the decode
    var renderId = 0L
    val draftResult = proxyLease.use { lease ->
        runCatching {
            withOwnedContext(
                context = dispatchers.default,
                dispose = { bitmap: Bitmap ->
                    if (!bitmap.isRecycled) bitmap.recycle()
                },
            ) {
                runCancellableNative(
                    onLateResult = { late ->
                        late.reportOutcome(AppRenderOutcome.SUPERSEDED)
                        late.close()
                    },
                ) { cancellation ->
                    val draftStartNs = System.nanoTime()
                    e.simulatePreview(
                        lease.image,
                        draftParams,
                        cancellation = cancellation,
                    ).also {
                        // Only a completed native render reaches here (cancel/failure
                        // throws), so the calibrator never learns from a cut-short run.
                        settings.recordDraftTiming(
                            draftEdge,
                            (System.nanoTime() - draftStartNs) / 1_000_000L,
                        )
                    }
                }.use { res ->
                    renderId = res.renderId
                    simResultToBitmapGraded(res, grade.cctfEncoded, grade.saturation, grade.vibrance, grade.gamutCompress, adjustments, filmicLc = grade.filmicLc)
                }
            }
        }
    }
    if (!isActive || !state.matchesRawSampling(key.decode) || !publicationGate.tryClaim(publicationTicket)) {
        SimResult.reportOutcome(renderId, AppRenderOutcome.SUPERSEDED)
        draftResult.getOrNull()?.let { if (!it.isRecycled) it.recycle() }
        return
    }
    draftResult.onSuccess { bmp ->
        try {
            withContext(dispatchers.main) { preview = bmp }
            SimResult.reportOutcome(renderId, AppRenderOutcome.CONSUMED)
        } catch (cancelled: CancellationException) {
            SimResult.reportOutcome(renderId, AppRenderOutcome.SUPERSEDED)
            if (!bmp.isRecycled) bmp.recycle()
            throw cancelled
        }
    }.onFailure {
        SimResult.reportOutcome(renderId, AppRenderOutcome.FAILED)
        Diag.w("render mode=draft failed: ${it.message}")
    }
}

/** Crisp FINAL preview render on settle; see the comment at its LaunchedEffect in EditorScreen. */
internal suspend fun CoroutineScope.runFinalPreviewPass(
    dispatchers: AppDispatchers,
    ctx: Context,
    state: ParamsState,
    sourceRenderAllowed: Boolean,
    previewRevision: Long,
    settleDelayMs: Long,
    publishedTone: () -> Unit,
    publicationGate: RenderPublicationGate,
    gradeCache: GradeCache,
    zoomPrewarmEligible: Boolean,
    gradeCacheKey: (Int) -> GradeCache.Key,
    loadSourceCachedForPreview: suspend (Int) -> DecodedSourceCache.Lease,
    retireSourceResources: () -> Unit,
    scheduleZoomPrewarm: () -> Unit,
    engineState: State<SpektraEngine?>,
    previewState: MutableState<Bitmap?>,
    beforePreviewState: MutableState<OriginalPreview?>,
    cropFreePreviewState: MutableState<CropSurface?>,
    decodingState: MutableState<Boolean>,
    previewBusyState: MutableState<Boolean>,
    renderErrState: MutableState<String?>,
    statusState: MutableState<String>,
    sourceState: State<EditorSourceState>,
    requireSourceAuthorization: () -> Unit,
) {
    val engine by engineState
    var preview by previewState
    var beforePreview by beforePreviewState
    var decoding by decodingState
    var previewBusy by previewBusyState
    var renderErr by renderErrState
    var status by statusState
    if (!sourceRenderAllowed) return
    val e = engine ?: return
    val previewProbeLabel = editorProbe.sourceProbeLabel(sourceState.value.uri)
    // Settle debounce, raised from 350ms. Each preview render maxes all CPU cores for
    // ~1s, so waiting a bit longer for the user to pause means fewer renders that start
    // then get cancelled mid-flight on the next edit ("coroutine scope left the
    // composition" in the logcat) — wasted all-core CPU that drains battery.
    delay(settleDelayMs)
    val publicationTicket = publicationGate.begin(
        previewRevision,
        RenderPublicationPriority.SETTLE,
    )
    previewBusy = true
    renderErr = null
    status = ctx.getString(R.string.editor_status_rendering_preview)
    // Every reset below used to be a plain statement. Cancellation skips every
    // statement after the suspension point it unwinds from, so a render cancelled
    // mid-flight left decoding/previewBusy set and the status pinned to
    // "rendering preview…" — with no work running, all engine threads idle,
    // and nothing to restart the effect (its keys are previewTick and
    // sourceRenderAllowed). The editor sat there permanently. Observed on a
    // 4080x3060 DNG after a speculative export pre-render exhausted the memory
    // budget. A finally runs on cancellation, which is the whole point.
    var settled = false
    try {
        val renderStart = System.currentTimeMillis()
        val fullEdge = state.previewMaxSize.coerceAtLeast(256)
        // Key built on MAIN (reads Compose state); the same snapshot renders below,
        // so the key and the render can never disagree.
        val cacheKey = gradeCacheKey(fullEdge)
        val grade = state.captureInteractiveRenderSnapshot(previewRevision.hashCode(), cacheKey.engineParams)
        val adjustments = grade.localAdjustments
        val cacheStoreTicket = gradeCache.beginStore(cacheKey)
        val cached = gradeCache.lookup(cacheKey)
        val prevBefore = beforePreview
        var renderId = 0L
        var completionProbeHandled = false
        val result = try {
            runCatching {
                withOwnedContext(
                    context = dispatchers.default,
                    dispose = SettledPreview::discard,
                ) {
                    if (cached != null && prevBefore != null && prevBefore.canRegrade(cacheKey)) {
                        // Grade-only edit (identical engine inputs): re-grade the retained
                        // pristine engine result — ZERO native work. The ungraded `before`
                        // is unchanged by construction.
                        var after: Bitmap? = null
                        var transferred = false
                        try {
                            val rendered = cached.withScratch { scratch ->
                                gradeBufferToBitmap(scratch, cached.width,
                                    cached.height, cached.colorSpace, grade.cctfEncoded,
                                    grade.saturation, grade.vibrance, grade.gamutCompress,
                                    adjustments, filmicLc = grade.filmicLc)
                            }
                            after = rendered
                            val submission = SettledPreview(prevBefore, rendered, prevBefore)
                            transferred = true
                            submission
                        } finally {
                            if (!transferred) after?.let { if (!it.isRecycled) it.recycle() }
                        }
                    } else {
                        decoding = true
                    // The live DRAFT effect above already paints a fast low-res proxy during the
                    // edit, so this settle pass goes straight to the crisp full render (no separate
                    // coarse pass / extra fresh decode). Cached proxy source — re-decodes only when
                    // a decode-affecting key (URI/kind/WB/temp/tint/rotation/edge) changed;
                    // look-param edits reuse it.
                        var before: Bitmap? = null
                        var after: Bitmap? = null
                        var transferred = false
                        var completionProbeHeld = false
                        try {
                            val submission = loadSourceCachedForPreview(cacheKey.decode.maxEdge).use { lease ->
                                if (!lease.request.matchesGradeDecode(cacheKey.decode)) throw PreviewSamplingChanged()
                                decoding = false
                                // Compare/peek uses the same immutable source and engine crop
                                // (#254). A look change should not rematrix the original.
                                val original = OriginalPreview.prepare(lease, cacheKey, prevBefore) {
                                    ensureActive()
                                }
                                if (original.bitmap !== prevBefore?.bitmap) before = original.bitmap
                                // The settled fit keeps the full grain/halo settings. Render
                                // with cacheKey.engineParams — the exact snapshot the key hashed.
                                val ownedAfter = runCancellableNative(
                                    onLateResult = { late ->
                                        late.reportOutcome(AppRenderOutcome.SUPERSEDED)
                                        late.close()
                                    },
                                ) { cancellation ->
                                    e.simulatePreview(
                                        lease.image,
                                        cacheKey.engineParams,
                                        cancellation = cancellation,
                                    )
                                }.use { res ->
                                    renderId = res.renderId
                                    // Retain the PRISTINE engine output BEFORE the grade mutates it.
                                    res.acquireDataLease().use { resultLease ->
                                        val cacheOutcome = storeGradeCacheBestEffort {
                                            gradeCache.store(
                                                cacheStoreTicket,
                                                cacheKey,
                                                resultLease.data,
                                                res.width,
                                                res.height,
                                                res.colorSpace,
                                            )
                                        }
                                        if (cacheOutcome == GradeCacheStoreOutcome.CAPACITY_DENIED) {
                                            Diag.w("grade cache skipped: memory admission denied")
                                        }
                                    }
                                    val rendered = simResultToBitmapGraded(
                                        res,
                                        grade.cctfEncoded,
                                        grade.saturation,
                                        grade.vibrance,
                                        grade.gamutCompress,
                                        adjustments,
                                        filmicLc = grade.filmicLc,
                                    ).also { bitmap -> after = bitmap }
                                    // The test seam is exactly the completed native settle's
                                    // production completion-before-publication boundary. The
                                    // SimResult and decoded-source lease remain owned here.
                                    completionProbeHeld = editorProbe
                                        .awaitCompletedPreviewBeforePublication(previewProbeLabel)
                                    rendered
                                }
                                SettledPreview(original, ownedAfter, prevBefore)
                            }
                            if (completionProbeHeld) {
                                // B cancels this LaunchedEffect while A is held. Complete the
                                // actual gate decision and full resource cleanup synchronously
                                // here, before withOwnedContext's prompt-cancellation return can
                                // discard the pending preview. This branch is test-armed only.
                                val claimed = publicationGate.tryClaim(publicationTicket)
                                editorProbe.publishPreviewDecision(
                                    previewProbeLabel,
                                    claimed,
                                )
                                SimResult.reportOutcome(renderId, AppRenderOutcome.SUPERSEDED)
                                submission.discard()
                                completionProbeHandled = true
                                editorProbe.publishPreviewCleanup(previewProbeLabel)
                            }
                            transferred = true
                            submission
                        } finally {
                            if (!transferred) {
                                after?.let { if (!it.isRecycled) it.recycle() }
                                before?.let { if (!it.isRecycled) it.recycle() }
                            }
                        }
                    }
                }
            }
        } finally {
            cached?.close()
        }
        decoding = false
        if (completionProbeHandled) return
        if (result.exceptionOrNull() is PreviewSamplingChanged) return
        val publicationClaimed = state.matchesRawSampling(cacheKey.decode) && publicationGate.tryClaim(publicationTicket)
        editorProbe.publishPreviewDecision(
            previewProbeLabel,
            publicationClaimed && isActive,
        )
        if (!isActive || !publicationClaimed) {
            SimResult.reportOutcome(renderId, AppRenderOutcome.SUPERSEDED)
            result.getOrNull()?.discard()
            editorProbe.publishPreviewCleanup(previewProbeLabel)
            return
        }
        result.onSuccess { submission ->
            val after = submission.after
            submission.before.markSettled(previewRevision)
            beforePreview = submission.before
            preview = after
            publishedTone()
            // The Crop tab draws on this frame only when it was rendered without the crop.
            cropFreePreviewState.value = if (!cacheKey.engineParams.io.crop) {
                CropSurface(after, cacheKey.decode)
            } else null
            SimResult.reportOutcome(renderId, AppRenderOutcome.CONSUMED)
            editorProbe.publishLivePreview(previewProbeLabel)
            val lastRenderMs = System.currentTimeMillis() - renderStart
            Diag.i("render mode=preview ${after.width}x${after.height} ${after.width * after.height}px ${lastRenderMs}ms")
            if (zoomPrewarmEligible) scheduleZoomPrewarm()
            renderErr = null
            status = ctx.getString(R.string.editor_status_preview_ready)
        }.onFailure {
            SimResult.reportOutcome(renderId, AppRenderOutcome.FAILED)
            Diag.w("render mode=preview failed after ${System.currentTimeMillis() - renderStart}ms: ${it.message}")
            if (sourceState.value.kind != SourceKind.DEMO && it.isSourceAuthorizationFailure()) {
                retireSourceResources()
                requireSourceAuthorization()
                renderErr = ctx.getString(R.string.editor_render_error_auth_required)
                status = ctx.getString(R.string.editor_status_source_expired)
            } else if(it is com.argentroom.app.export.ExportSourceChangedException){
                // Keep the last confirmed photo, if any; retiring here would
                // silently let a different revision become this editor's source.
                val message=ctx.getString(R.string.editor_msg_source_revision_changed)
                renderErr=message
                status=message
            } else {
                renderErr = it.message?.take(60)
                status = ctx.getString(R.string.editor_status_preview_error, it.message)
            }
        }
        previewBusy = false
        settled = true
    } finally {
        decoding = false
        previewBusy = false
        // Not settled means cancelled, not finished. When a NEWER render caused the
        // cancellation it overwrites this within a frame; when nothing did, this is
        // the difference between a recoverable editor and a dead one.
        if (!settled) status = ctx.getString(R.string.editor_status_preview_interrupted)
    }
}

/** GPU LUT preview feed (experimental); see the comment at its LaunchedEffect in EditorScreen. */
internal suspend fun CoroutineScope.runGpuPreviewFeed(
    dispatchers: AppDispatchers,
    state: ParamsState,
    sourceKind: SourceKind,
    sourceRenderAllowed: Boolean,
    gpuEnabled: Boolean,
    revision: Long,
    ready: (Long) -> Unit,
    loadSourceCachedForPreview: suspend (Int) -> DecodedSourceCache.Lease,
    engineState: State<SpektraEngine?>,
    gpuGainState: MutableFloatState,
    gpuLutState: MutableState<CubeLut?>,
    gpuProxyLeaseState: MutableState<DecodedSourceCache.Lease?>,
) {
    val engine by engineState
    var gpuGain by gpuGainState
    var gpuLut by gpuLutState
    var gpuProxyLease by gpuProxyLeaseState
    if (!gpuEnabled || !sourceRenderAllowed) {
        ready(0L)
        gpuLut = null
        gpuProxyLease?.close()
        gpuProxyLease = null
        gpuGain = 1f
        return
    }
    val e = engine ?: return
    delay(380)
    val gpuMaxEdge = state.previewMaxSize.coerceAtLeast(256)
    val gpuParams = state.toParams()
    var lutRenderId = 0L
    val bakeResult = runCatching {
        withOwnedContext(
            context = dispatchers.default,
            dispose = { submission: Triple<DecodedSourceCache.Lease, CubeLut?, Float> ->
                submission.first.close()
            },
        ) {
            val lease = loadSourceCachedForPreview(gpuMaxEdge)
            try {
                // SHAPER_SRGB is REQUIRED here, not optional: LutGpuPreview's shader
                // always indexes through the sRGB transfer, so a LUT baked on the linear
                // lattice would be sampled at the wrong cell entirely — mid-grey 0.18
                // looking up at 0.46, i.e. overexposed and flat. The only unshaped bake
                // is the user-facing .cube export, which no shader consumes.
                val bake = runCancellableNative(
                    onLateResult = { late ->
                        late.reportOutcome(AppRenderOutcome.SUPERSEDED)
                    },
                ) { cancellation ->
                    e.bakeCubeLut(
                        gpuParams,
                        33,
                        SpektraEngine.SHAPER_SRGB,
                        cancellation,
                    )
                }
                lutRenderId = bake.renderId
                val lut = CubeLut.parse(bake.text)
                // The bake emits the pointwise transform at UNITY gain (a 3D LUT
                // cannot carry auto-exposure), so meter the SAME proxy through the
                // engine's own metering and hand the gain to the shader. Without it
                // the GPU preview renders dark with lifted shadows — the scene lands
                // in the film curve's toe. Metering is cheap next to the bake.
                val gain = runCancellableNative { cancellation ->
                    e.exposureGain(lease.image, gpuParams, cancellation)
                }
                Triple(lease, lut, gain)
            } catch (failure: Throwable) {
                lease.close()
                throw failure
            }
        }
    }
    val completedLease = bakeResult.getOrNull()?.first
    val expectedSampling = rawAreaPreviewAllowed(
        sourceKind, state.rawAreaPreview, state.rawChromaNoise, gpuMaxEdge,
    )
    if (!isActive || (completedLease != null && completedLease.rawAreaPreview != expectedSampling)) {
        SimResult.reportOutcome(lutRenderId, AppRenderOutcome.SUPERSEDED)
        completedLease?.close()
        return
    }
    bakeResult.onSuccess { (lease, lut, gain) ->
        if (lut != null) {
            val previous = gpuProxyLease
            gpuProxyLease = lease
            previous?.close()
            gpuLut = lut; gpuGain = gain
            ready(revision)
            SimResult.reportOutcome(lutRenderId, AppRenderOutcome.CONSUMED)
            Diag.i("gpu lut baked ${lut.size}^3 gain=%.3f — fit preview runs on GPU".format(gain))
        } else {
            lease.close()
            SimResult.reportOutcome(lutRenderId, AppRenderOutcome.FAILED)
            Diag.w("gpu lut parse failed -> CPU preview")
        }
    }.onFailure {
        SimResult.reportOutcome(lutRenderId, AppRenderOutcome.FAILED)
        Diag.w("gpu lut bake failed: ${it.message} -> CPU preview")
    }
}

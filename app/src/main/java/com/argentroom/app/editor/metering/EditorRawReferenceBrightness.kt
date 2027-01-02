// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.argentroom.app.AppDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.SourceDigests
import com.argentroom.app.library.OpenPlaceholder
import com.argentroom.app.library.placeholderTransform
import com.argentroom.app.render.*
import com.argentroom.app.source.RawCameraPreview
import com.argentroom.app.source.SourceKind
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.LinearImage
import com.argentroom.engine.NativeBufferOwner
import com.argentroom.engine.RenderKind
import com.argentroom.engine.SimResult
import com.argentroom.engine.SpektraEngine
import com.argentroom.engine.SpektraParams
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.math.abs

/** UI-only action, deliberately not a new persisted exposure-meter ID. */
internal const val RAW_REFERENCE_BRIGHTNESS_ACTION = "action:raw_reference_brightness"
private const val REFERENCE_WORK_MS = 20_000L

private class ReferenceRefused(val messageId: Int) : Exception()

/** One explicit, reversible film-EV edit. The actual independently embedded
 * JPEG must belong to the byte-confirmed RAW already shown by the settled
 * editor. No app-rendered thumbnail or previous frame is ever a reference. */
internal fun requestRawReferenceBrightness(
    context: Context, scope: CoroutineScope, dispatchers: AppDispatchers,
    screen: EditorScreenState, session: EditorSession, tools: EditorToolViewModel,
    engine: () -> SpektraEngine?, currentRevision: () -> Long,
    canRun: () -> Boolean, onApplied: (Float, Boolean) -> Unit,
) {
    if (screen.referenceBrightnessBusyState.value) {
        screen.cancelReferenceBrightness()
        screen.grayPointGate.invalidate()
        return
    }
    screen.matrixMeterJob?.cancel()
    screen.cancelReferenceBrightness()
    screen.grayPointGate.invalidate()
    val source = session.source.value
    val uri = source.uri?.let(Uri::parse)
    val edit = runCatching { session.snapshot() }.getOrNull()
    fun message(id: Int) = scope.showEditorMessage(screen.snackbarHost, context.getString(id))
    if (uri == null || source.kind != SourceKind.RAW || source.authorizationRequired || edit == null ||
        !canRun() || tools.current.cropOpen) {
        message(R.string.raw_reference_unavailable)
        return
    }
    val input = session.params.toParams()
    val originalEv = input.camera.exposureCompensationEv
    if (!originalEv.isFinite() || originalEv !in -4f..4f || input.io.digitalIntermediateMaster ||
        session.params.straightenDegrees != 0f) {
        message(R.string.raw_reference_geometry)
        return
    }
    val rotation = session.rotation.value
    val ticket = screen.grayPointGate.begin(screen.metadataEpoch.longValue, source, edit)
    val serial = screen.referenceBrightnessSerial
    fun ownsRequest() = runCatching {
        serial == screen.referenceBrightnessSerial && canRun() && !tools.current.cropOpen &&
            screen.grayPointGate.accepts(ticket, screen.metadataEpoch.longValue, session.source.value, session.snapshot())
    }.getOrDefault(false)
    fun anchorNow() = screen.beforePreviewState.value
        ?.graySamplingAnchor(source.uri, source.kind.name, currentRevision())
        ?.takeIf { it.matchesCurrent(session, context, tools.current.cropOpen) }
    screen.referenceBrightnessBusyState.value = true
    screen.referenceBrightnessJob = scope.launch {
        try {
            if (anchorNow() == null || engine() == null) {
                withTimeoutOrNull(METER_REFERENCE_WAIT_MS) {
                    snapshotFlow {
                        !ownsRequest() || screen.renderErrState.value != null ||
                            (anchorNow() != null && engine() != null)
                    }.first { it }
                }
            }
            if (!ownsRequest()) return@launch
            val anchor = anchorNow() ?: throw ReferenceRefused(R.string.raw_reference_unavailable)
            val processor = engine() ?: throw ReferenceRefused(R.string.raw_reference_unavailable)
            // A platform/embedded-preview RAW fallback is not an independent
            // RAW source; never compare the displayed JPEG against itself.
            if (!anchor.frame.nativeRaw) throw ReferenceRefused(R.string.raw_reference_unavailable)
            // A crop-fit RAW proxy has no independently proven full geometry.
            if (anchor.decode.rawCropFit) throw ReferenceRefused(R.string.raw_reference_geometry)
            val digest = screen.sourceRevision.expected(source.uri, source.kind)
                ?: throw ReferenceRefused(R.string.raw_reference_unavailable)
            val result = withTimeoutOrNull(REFERENCE_WORK_MS) {
                coroutineScope {
                    val owner = currentCoroutineContext()[Job]!!
                    val watcher = launch {
                        snapshotFlow { !ownsRequest() || anchorNow() != anchor }.first { it }
                        owner.cancel(CancellationException("RAW brightness reference superseded"))
                    }
                    try {
                        val lease = screen.sourceCache.acquire(anchor.frame)
                            ?: throw ReferenceRefused(R.string.raw_reference_unavailable)
                        lease.use { pixels ->
                            val region = beforeFrameBox(pixels.image, input)
                            if (region != anchor.region || pixels.identity !== anchor.frame ||
                                pixels.image.colorSpace != "ProPhoto RGB") {
                                throw ReferenceRefused(R.string.raw_reference_geometry)
                            }
                            val target = readEmbeddedBrightnessReference(context, uri, rotation,
                                pixels.image.width, pixels.image.height, region, digest, dispatchers)
                            val fit = withContext(dispatchers.default) {
                                calculateRawReferenceFit(processor, pixels, region, input, target)
                            }
                            // The provider may replace a source at the same URI.
                            // Check the admitted byte identity again before applying.
                            withContext(dispatchers.io) {
                                val job = currentCoroutineContext()[Job]
                                if (SourceDigests.of(context, uri) { job?.isActive == false } != digest)
                                    throw ReferenceRefused(R.string.raw_reference_unavailable)
                            }
                            fit
                        }
                    } finally { watcher.cancel() }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!ownsRequest() || anchorNow() != anchor) return@launch
            when (result) {
                null -> message(R.string.raw_reference_timeout)
                RawReferenceBrightnessResult.AlreadyMatched -> message(R.string.raw_reference_already)
                RawReferenceBrightnessResult.InsufficientMidtones -> message(R.string.raw_reference_midtones)
                RawReferenceBrightnessResult.NoSafeMatch -> message(R.string.raw_reference_no_match)
                is RawReferenceBrightnessResult.Suggestion -> {
                    // Only this user's film-EV changes, as one normal recipe
                    // edit/Undo step. Never change the selected meter, paper
                    // normalization, RAW WB, or camera sensor exposure.
                    Snapshot.withMutableSnapshot {
                        session.params.exposureCompensationEv = originalEv + result.delta
                    }
                    onApplied(result.delta,result.highlightLimited)
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (refused: ReferenceRefused) {
            if (ownsRequest()) message(refused.messageId)
        } catch (failure: Exception) {
            Diag.w("RAW reference fit failed: ${failure.javaClass.simpleName}")
            if (ownsRequest()) message(R.string.raw_reference_unavailable)
        } catch (oom: OutOfMemoryError) {
            if (ownsRequest()) message(R.string.raw_reference_unavailable)
        } finally {
            if (screen.referenceBrightnessSerial == serial) {
                screen.referenceBrightnessBusyState.value = false
                screen.referenceBrightnessJob = null
            }
        }
    }
}

private suspend fun readEmbeddedBrightnessReference(
    context: Context, uri: Uri, rotation: SourceRotation, sourceW: Int, sourceH: Int,
    region: CropBox, digest: Pair<String,Long>, dispatchers: AppDispatchers,
): ReferenceBrightnessSample = coroutineScope {
    val signal = CancellationSignal()
    val watchdog = launch {
        try { awaitCancellation() } finally { signal.cancel() }
    }
    try {
        withContext(dispatchers.io) {
            val job = currentCoroutineContext()[Job]
            val cancelled = { job?.isActive == false }
            if (SourceDigests.of(context, uri, cancelled) != digest)
                throw ReferenceRefused(R.string.raw_reference_unavailable)
            val loaded = RawCameraPreview.load(context, uri, 512, signal)
                ?: throw ReferenceRefused(R.string.raw_reference_missing)
            var bitmap = loaded.bitmap
            try {
                currentCoroutineContext().ensureActive()
                bitmap = OpenPlaceholder.applyTransform(bitmap,
                    placeholderTransform(loaded.orientation,rotation),512)
                val crop = mappedReferenceCrop(sourceW, sourceH,
                    ReferenceCrop(region.x0,region.y0,region.width,region.height),
                    bitmap.width, bitmap.height)
                    ?: throw ReferenceRefused(R.string.raw_reference_geometry)
                val target = bitmapBrightness(bitmap,crop)
                    ?: throw ReferenceRefused(R.string.raw_reference_midtones)
                if (SourceDigests.of(context, uri, cancelled) != digest)
                    throw ReferenceRefused(R.string.raw_reference_unavailable)
                target
            } finally { if (!bitmap.isRecycled) bitmap.recycle() }
        }
    } finally { watchdog.cancel() }
}

private fun bitmapBrightness(bitmap: Bitmap, crop: ReferenceCrop): ReferenceBrightnessSample? {
    val pixels = IntArray(crop.width*crop.height)
    bitmap.getPixels(pixels,0,crop.width,crop.x,crop.y,crop.width,crop.height)
    return sampleReferenceBrightness(crop.width,crop.height) { index,channel ->
        // Bitmap.getPixels returns sRGB ARGB colors, not its storage's
        // potentially wide-gamut ICC-coded bytes.
        ((pixels[index] shr (16-8*channel)) and 255)/255.0
    }
}

/** Bounded, exact-ROI linear area average. No sample from outside the chosen
 * frame; the film format in the trial shrinks by the identical crop factor
 * to preserve spatial effects' physical pixel scale. */
internal fun copyRawReferenceRegion(src: LinearImage, box: CropBox,
    checkpoint: () -> Unit = {},
): LinearImage {
    require(box.x0>=0&&box.y0>=0&&box.width>0&&box.height>0&&
        box.width<=src.width-box.x0&&box.height<=src.height-box.y0)
    val (w,h) = cameraProofDimensions(box.width,box.height,RAW_REFERENCE_EDGE)
    val bytes=checkedRgbFloatByteCount(w,h,"RAW brightness trial")
    return NativeBufferOwner.allocate(bytes.toLong()).use { owner ->
        val result=owner.transferToLinearImage(w,h,src.colorSpace)
        try {
            src.acquireDataLease().use { source ->
                result.acquireDataLease().use { target ->
                    val inFloats=checkedRgbFloatWindow(source.data,src.width,src.height,"RAW brightness source")
                    val out=checkedRgbFloatWindow(target.data,w,h,"RAW brightness trial")
                    for(y in 0 until h) {
                        checkpoint()
                        val y0=box.y0+(y.toLong()*box.height/h).toInt()
                        val y1=box.y0+((y+1L)*box.height/h).toInt()
                        for(x in 0 until w) {
                            val x0=box.x0+(x.toLong()*box.width/w).toInt()
                            val x1=box.x0+((x+1L)*box.width/w).toInt()
                            var r=0.0;var g=0.0;var b=0.0
                            for(sy in y0 until y1)for(sx in x0 until x1){
                                val i=(sy*src.width+sx)*3
                                r+=inFloats.get(i);g+=inFloats.get(i+1);b+=inFloats.get(i+2)
                            }
                            val n=((y1-y0).toLong()*(x1-x0))
                            out.put((r/n).toFloat());out.put((g/n).toFloat());out.put((b/n).toFloat())
                        }
                    }
                }
            }
            checkpoint()
            result
        } catch (failure: Throwable) { result.close();throw failure }
    }
}

private suspend fun calculateRawReferenceFit(
    processor: SpektraEngine, source: DecodedSourceCache.Lease, region: CropBox,
    base: SpektraParams, target: ReferenceBrightnessSample,
): RawReferenceBrightnessResult {
    val coroutine = currentCoroutineContext()
    val checkpoint = { coroutine.ensureActive() }
    // The neutral, decoded RAW is used for geometry verification only; the
    // fit target remains the independently embedded camera JPEG.
    val sourceProof=sampledDisplayRegionBitmap(source.originalImage,region,192,checkpoint)
    val sourceStats=try {
        bitmapBrightness(sourceProof,ReferenceCrop(0,0,sourceProof.width,sourceProof.height))
    } finally { sourceProof.recycle() } ?: throw ReferenceRefused(R.string.raw_reference_geometry)
    if (!sameReferenceFraming(sourceStats,target)) throw ReferenceRefused(R.string.raw_reference_geometry)

    val meterEv=if(base.camera.autoExposure)runCancellableNative { cancel ->
        processor.meterExposureEv(source.image,base,cancel)
    } else 0.0
    if (!meterEv.isFinite() || abs(meterEv) > 6.0) throw ReferenceRefused(R.string.raw_reference_no_match)
    val format=base.camera.filmFormatMm*maxOf(region.width,region.height)/
        maxOf(source.image.width,source.image.height)
    // Native locks are valid only with these two method IDs. This internal
    // trial fixes the already measured gain; the live method never changes.
    val trialBase = base.copy(
        camera=base.camera.copy(filmFormatMm=format,
            autoExposureMethod=if(base.camera.autoExposure) "adaptive_matrix" else base.camera.autoExposureMethod,
            autoExposureLocked=base.camera.autoExposure,autoExposureLockEv=meterEv.toFloat(),
            filmEdge=base.camera.filmEdge.copy(active=false),dateStamp=base.camera.dateStamp.copy(active=false)),
        filmRender=base.filmRender.copy(grain=base.filmRender.grain.copy(active=false)),
        io=base.io.copy(crop=false,upscaleFactor=1f,outputColorSpace=ColorSpace.SRGB,
            outputCctfEncoding=true,digitalIntermediateMaster=false),
        settings=base.settings.copy(fastRender=false,gpuExport=false,gpuPreview=false,
            useEnlargerLut=false,useScannerLut=false),
    )
    return copyRawReferenceRegion(source.image,region,checkpoint).use { small ->
        fitRawReferenceBrightness(target,
            maxOf(-3f,-4f-base.camera.exposureCompensationEv),
            minOf(3f,4f-base.camera.exposureCompensationEv)) { delta ->
            val params=trialBase.copy(camera=trialBase.camera.copy(
                exposureCompensationEv=base.camera.exposureCompensationEv+delta))
            runCancellableNative(onLateResult=SimResult::close) { cancel ->
                processor.simulate(small,params,RenderKind.EXACT_RENDER,cancel)
            }.use { result ->
                if(result.colorSpace!=ColorSpace.SRGB || result.width<=0 || result.height<=0 ||
                    result.width.toLong()*result.height>512L*512)
                    throw ReferenceRefused(R.string.raw_reference_unavailable)
                result.acquireDataLease().use { lease ->
                    val f=checkedRgbFloatWindow(lease.data,result.width,result.height,"RAW brightness output")
                    sampleReferenceBrightness(result.width,result.height) { p,c -> f.get(p*3+c).toDouble() }
                        ?: throw ReferenceRefused(R.string.raw_reference_midtones)
                }
            }
        }
    }
}

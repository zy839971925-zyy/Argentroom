/*
 * Argentroom for Android — private export grading, common to bitmap and native writers. GPLv3.
 */
package com.argentroom.app.export

import android.graphics.Bitmap
import com.argentroom.app.look.ColorGrade
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.MaskCancellationSignal
import com.argentroom.app.masks.MaskCompositor
import com.argentroom.app.masks.MaskCompositorRuntime
import com.argentroom.app.render.simResultToBitmap
import com.argentroom.engine.SimResult
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

/**
 * Only a fresh render or a private payload copy may enter here, never the cache's master.
 * Hold one lease until every band has joined and the optional pack is complete. A cancellation
 * or failure may leave partial edits; the caller must discard the result and never publish it.
 * The consumer must not retain the view, nor suspend with an unregistered bitmap.
 */
internal suspend fun <T> SimResult.withExportGrade(
    cctfEncoded: Boolean,
    saturation: Float,
    vibrance: Float,
    gamutCompress: Float,
    adjustments: List<LocalAdjustment>,
    dispatcher: CoroutineDispatcher,
    lanes: Int? = null,
    filmicLc: Boolean = false,
    evidenceId: Long? = null,
    consume: (ByteBuffer) -> T,
): T = acquireDataLease().use { lease ->
    val job = currentCoroutineContext().job
    job.ensureActive()
    val data = lease.data
    if (evidenceId != null) ExportEdgeEvidence.logFloat(
        evidenceId, renderId, ExportEdgeEvidence.Stage.RENDERED, data, width, height, colorSpace, cctfEncoded,
    )
    ColorGrade.applyForExport(
        data, width, height, colorSpace, cctfEncoded, saturation, vibrance, gamutCompress,
        dispatcher, lanes, filmicLc,
    )
    job.ensureActive()
    // Order matters: spatial operators read neighbouring, globally graded pixels. Even an
    // empty adjustment list keeps the compositor's writable-buffer/window validation.
    MaskCompositor.applyInPlace(
        data, width, height, colorSpace, cctfEncoded, adjustments,
        MaskCompositorRuntime(cancellation = MaskCancellationSignal { !job.isActive }),
    )
    job.ensureActive()
    if (evidenceId != null) ExportEdgeEvidence.logFloat(
        evidenceId, renderId, ExportEdgeEvidence.Stage.GRADED, data, width, height, colorSpace, cctfEncoded,
    )
    consume(data)
}

internal suspend fun simResultToBitmapGradedForExport(
    res: SimResult,
    cctfEncoded: Boolean,
    saturation: Float,
    vibrance: Float,
    gamutCompress: Float,
    adjustments: List<LocalAdjustment>,
    dispatcher: CoroutineDispatcher,
    filmicLc: Boolean = false,
    evidenceId: Long? = null,
): Bitmap = res.withExportGrade(
    cctfEncoded, saturation, vibrance, gamutCompress, adjustments, dispatcher, filmicLc = filmicLc, evidenceId = evidenceId,
) { pixels ->
    simResultToBitmap(pixels, res.width, res.height, res.colorSpace).also {
        if (evidenceId != null) ExportEdgeEvidence.logBitmap(evidenceId,res.renderId, ExportEdgeEvidence.Stage.PACKED, it)
    }
}

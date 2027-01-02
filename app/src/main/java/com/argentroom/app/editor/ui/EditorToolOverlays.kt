/*
 * Argentroom for Android — the editor's full-screen tool overlays. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.editor

import com.argentroom.app.masks.hasSemantic

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The full-screen editing tools drawn over the photo: the on-photo mask geometry editor and the
 * eyedropper (white-balance gray point or a mask's color/tone target). Crop is a tab, not an
 * overlay (CropTool.kt).
 * Moved verbatim out of EditorScreen (#273); the caller keeps the predictive-back wrapper.
 */
@Composable
internal fun EditorToolOverlays(
    screen: EditorScreenState,
    session: EditorSession,
    dispatchers: AppDispatchers,
    toolVm: EditorToolViewModel,
    ctx: Context,
    scope: CoroutineScope,
    toolUi: EditorToolUiState,
    cropBmp: Bitmap?,
    maskGeometryShown: Boolean,
    sampleReady: Boolean,
    grayAnchor:GraySamplingAnchor?,
    grayWaiting:Boolean,
    grayBitmap:Bitmap?,
    grayDisplayAdjusted:Boolean,
    statusState: MutableState<String>,
) {
    val previewTickState = screen.previewTickState
    val snackbarHost = screen.snackbarHost
    val state = session.params
    var previewTick by previewTickState
    var status by statusState
    // --- draw-on-the-preview mask geometry editor ---
    if (maskGeometryShown && cropBmp != null) {
        MaskGeometryOverlay(
            bitmap = cropBmp,
            mask = state.localAdjustments[toolUi.maskIndex].mask,
            onConfirm = { updated ->
                val maskIndex = toolVm.current.maskIndex
                val list = state.localAdjustments.toMutableList()
                if (list.getOrNull(maskIndex)?.mask?.hasSemantic == false) {
                    list[maskIndex] = list[maskIndex].copy(mask = updated)
                    state.localAdjustments = list
                }
                toolVm.onAction(EditorToolAction.CloseMaskGeometry)
                previewTick++
            },
            onCancel = { toolVm.onAction(EditorToolAction.CloseMaskGeometry) },
        )
    }

    // A missing/retired reference must not open a ghost tool or sample
    // stale pixels. Give a cancellable modal until the matching settle arrives.
    if(grayWaiting){
        var retry by remember(session.source.value, toolUi.sampleExposure) { mutableIntStateOf(0) }
        var timedOut by remember(retry, session.source.value, toolUi.sampleExposure) { mutableStateOf(false) }
        LaunchedEffect(retry, session.source.value, toolUi.sampleExposure) {
            delay(METER_REFERENCE_WAIT_MS)
            timedOut = true
        }
        val failed = timedOut || screen.renderErrState.value != null
        val close={
            screen.grayPointGate.invalidate()
            toolVm.onAction(EditorToolAction.CloseSample)
        }
        AlertDialog(
            onDismissRequest=close,
            title={Text(stringResource(if(toolUi.sampleExposure)R.string.editor_sample_title_exposure else R.string.editor_sample_title_wb))},
            text={Text(stringResource(if(failed) R.string.meter_reference_failed
                else if(toolUi.sampleExposure) R.string.meter_reference_loading else R.string.editor_sample_wait_reference))},
            confirmButton={
                if(failed) TextButton(onClick={
                    screen.renderErrState.value=null
                    previewTick++
                    retry++
                }){Text(stringResource(R.string.meter_reference_retry))}
            },
            dismissButton={TextButton(onClick=close){Text(stringResource(R.string.tool_cancel))}},
        )
    }

    // --- eyedropper: WB gray-point, or a color-/luminance-range mask target ---
    if (sampleReady) {
        PixelSampleOverlay(
            // The WB tap must be registered to the true before ROI, not
            // a cropped/letterboxed developed film or its physical edge.
            bitmap = if(toolUi.sampleWb||toolUi.sampleExposure)requireNotNull(grayBitmap)else requireNotNull(cropBmp),
            title = when {
                toolUi.sampleExposure -> stringResource(R.string.editor_sample_title_exposure)
                toolUi.sampleWb -> stringResource(R.string.editor_sample_title_wb)
                toolUi.sampleLuminance -> stringResource(R.string.editor_sample_title_tone)
                else -> stringResource(R.string.editor_sample_title_color)
            },
            hint = when {
                toolUi.sampleExposure -> stringResource(R.string.editor_sample_hint_exposure)
                toolUi.sampleWb -> stringResource(if(grayDisplayAdjusted)R.string.editor_sample_hint_wb_adjusted else R.string.editor_sample_hint_wb_registered)
                toolUi.sampleLuminance -> stringResource(R.string.editor_sample_hint_tone)
                else -> stringResource(R.string.editor_sample_hint_color)
            },
            onPick = { r, g, b, nx, ny ->
                val tool = toolVm.current
                if(tool.sampleExposure){
                    val anchor=grayAnchor
                    val frozen=runCatching{session.snapshot()}.getOrNull()
                    val source=session.source.value
                    if(anchor==null||frozen==null||!anchor.matchesCurrent(session,ctx,tool.cropOpen)){
                        toolVm.onAction(EditorToolAction.CloseSample)
                        scope.launch{scope.showEditorMessage(snackbarHost,ctx.getString(R.string.camera_spot_unreliable))}
                        return@PixelSampleOverlay
                    }
                    val ticket=screen.grayPointGate.begin(screen.metadataEpoch.longValue,source,frozen)
                    toolVm.onAction(EditorToolAction.CloseSample)
                    scope.launch{
                        fun current()=runCatching{
                            !anchor.frame.retired&&screen.grayPointGate.accepts(ticket,screen.metadataEpoch.longValue,
                                session.source.value,session.snapshot())&&anchor.matchesCurrent(session,ctx,toolVm.current.cropOpen)
                        }.getOrDefault(false)
                        try{
                            if(!current())return@launch
                            val lease=screen.sourceCache.acquire(anchor.frame)?:return@launch
                            val result=lease.use{withContext(dispatchers.default){
                                val cc=currentCoroutineContext()
                                solveRegisteredExposurePoint(it,anchor,nx,ny){cc.ensureActive()}
                            }}
                            currentCoroutineContext().ensureActive()
                            if(!current())return@launch
                            if(result==null){
                                scope.showEditorMessage(snackbarHost,ctx.getString(R.string.camera_spot_unreliable))
                            }else{
                                Snapshot.withMutableSnapshot{
                                    state.meteringAnchor=result
                                    state.autoExposureMethod="spot_point"
                                    state.autoExposure=true
                                }
                                status=ctx.getString(R.string.meter_locked_ev,result.ev)
                                previewTick++
                            }
                        }catch(cancelled:CancellationException){throw cancelled}
                        catch(failure:Throwable){
                            Diag.w("point exposure measurement failed: ${failure.javaClass.simpleName}")
                            if(current())scope.showEditorMessage(snackbarHost,ctx.getString(R.string.camera_spot_unreliable))
                        }
                    }
                }else if (tool.sampleWb) {
                    val anchor=grayAnchor
                    // Freeze the full edit *at confirmation*, not after a
                    // potentially slow worker. No result may overwrite a
                    // later slider edit, recipe, authorization or photo.
                    val frozen=runCatching{session.snapshot()}.getOrNull()
                    val source=session.source.value
                    if(anchor==null||frozen==null||!anchor.matchesCurrent(session,ctx,tool.cropOpen)){
                        toolVm.onAction(EditorToolAction.CloseSample)
                        scope.launch{scope.showEditorMessage(snackbarHost,ctx.getString(R.string.editor_msg_wb_sample_failed))}
                        return@PixelSampleOverlay
                    }
                    val ticket=screen.grayPointGate.begin(screen.metadataEpoch.longValue,source,frozen)
                    toolVm.onAction(EditorToolAction.CloseSample)
                    scope.launch{
                        fun current()=runCatching{
                            !anchor.frame.retired&&screen.grayPointGate.accepts(
                                ticket,screen.metadataEpoch.longValue,session.source.value,session.snapshot(),
                            )&&anchor.matchesCurrent(session,ctx,toolVm.current.cropOpen)
                        }.getOrDefault(false)
                        try{
                            if(!current())return@launch
                            val lease=screen.sourceCache.acquire(anchor.frame)?:return@launch
                            val result=lease.use{
                                withContext(dispatchers.default){
                                    val cc=currentCoroutineContext()
                                    solveRegisteredGrayPoint(it,anchor,nx,ny,{profile->FilmStockBalance.matrix(ctx,profile)}){cc.ensureActive()}
                                }
                            }
                            currentCoroutineContext().ensureActive()
                            if(!current())return@launch
                            if(result==null){
                                scope.showEditorMessage(snackbarHost,ctx.getString(R.string.editor_msg_wb_sample_unreliable))
                            }else{
                                Snapshot.withMutableSnapshot{
                                    state.creativeWbTemp=result.temperature
                                    state.creativeWbTint=result.tint
                                }
                                status=ctx.getString(R.string.editor_status_wb_set)
                            }
                        }catch(cancelled:CancellationException){throw cancelled}
                        catch(failure:Throwable){
                            if(current()){
                                Diag.w("white balance sample failed: ${failure.javaClass.simpleName}")
                                scope.showEditorMessage(snackbarHost,ctx.getString(R.string.editor_msg_wb_sample_failed))
                            }
                        }
                    }
                } else {
                    val list = state.localAdjustments.toMutableList()
                    val old = list.getOrNull(tool.maskIndex)
                    if (old == null || old.mask.hasSemantic) {
                        toolVm.onAction(EditorToolAction.CloseSample)
                        return@PixelSampleOverlay
                    }
                    val m = old.mask
                    val nm = if (tool.sampleLuminance) {
                        m.copy(luminanceRange = com.argentroom.app.masks.LuminanceRange.fromSample(r, g, b))
                    } else {
                        val cr = m.colorRange ?: com.argentroom.app.masks.ColorRange()
                        m.copy(colorRange = cr.copy(targetR = r, targetG = g, targetB = b))
                    }
                    list[tool.maskIndex] = list[tool.maskIndex].copy(mask = nm)
                    state.localAdjustments = list
                    toolVm.onAction(EditorToolAction.MaskSampleApplied)
                    previewTick++
                }
            },
            onCancel = {
                if(toolVm.current.sampleWb||toolVm.current.sampleExposure)screen.grayPointGate.invalidate()
                toolVm.onAction(EditorToolAction.CloseSample)
            },
        )
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle

private fun CameraProjectIoStage?.title()=when(this){
    null->R.string.camera_batch_prepare
    CameraProjectIoStage.PREPARE->R.string.camera_batch_prepare
    CameraProjectIoStage.HASH_ORIGINAL->R.string.camera_batch_hash
    CameraProjectIoStage.WRITE_CONTAINER->R.string.camera_batch_write
    CameraProjectIoStage.FINALIZE_NAME->R.string.camera_batch_finalize
    CameraProjectIoStage.VERIFY_CONTAINER->R.string.camera_batch_verify
}
private fun CameraBatchProjectState.title()=when(this){
    CameraBatchProjectState.VERIFIED_EDITED->R.string.camera_batch_verified_edit
    CameraBatchProjectState.VERIFIED_RESET->R.string.camera_batch_verified_reset
    CameraBatchProjectState.VERIFIED_ORIGINAL_ONLY->R.string.camera_batch_verified_original
    CameraBatchProjectState.SOURCE_FAILED->R.string.camera_batch_source_failed
    CameraBatchProjectState.DESTINATION_FAILED->R.string.camera_batch_destination_failed
    CameraBatchProjectState.CANCELLED->R.string.camera_batch_item_cancelled
    CameraBatchProjectState.NOT_STARTED->R.string.camera_batch_not_started
    CameraBatchProjectState.UNKNOWN->R.string.camera_batch_unknown
}
private fun CameraBatchStop.title()=when(this){
    CameraBatchStop.NONE->R.string.camera_batch_finished
    CameraBatchStop.CANCELLED->R.string.camera_batch_cancelled
    CameraBatchStop.DESTINATION_UNAVAILABLE->R.string.camera_batch_folder_failed
    CameraBatchStop.DESTINATION_ERROR->R.string.camera_batch_destination_stopped
}

@Composable
internal fun ColumnScope.CameraBatchProjectProgressPanel(work:CameraProjectBatchWork.Running){
    val p=work.progress
    val context=LocalContext.current
    Text(stringResource(R.string.camera_batch_title),style=SpDesign.panelTitle,color=SpStyle.primary)
    Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement=Arrangement.spacedBy(10.dp)){
        if(p.name!=null)Text(stringResource(R.string.camera_batch_item,p.itemNumber,p.total,p.name),
            style=SpDesign.label,color=SpStyle.primary)
        Text(stringResource(if(work.cancelling)R.string.camera_batch_cancelling
            else if(p.itemNumber==0)R.string.camera_batch_create_folder
            else if(p.io==null)R.string.camera_batch_item_finished else p.io.stage.title()),
            style=SpDesign.label,color=SpStyle.accent,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        Text(stringResource(R.string.camera_batch_verified_count,p.verified,p.total),style=SpDesign.label,color=SpStyle.primary)
        LinearProgressIndicator(progress={p.verified.toFloat()/p.total.coerceAtLeast(1)},
            modifier=Modifier.fillMaxWidth(),color=SpStyle.accent)
        p.io?.takeIf{it.total>0L}?.let{actual->
            Text(stringResource(R.string.camera_batch_bytes,
                Formatter.formatShortFileSize(context,actual.bytes),Formatter.formatShortFileSize(context,actual.total)),
                style=SpDesign.caption,color=SpStyle.secondaryText)
            LinearProgressIndicator(progress={ (actual.bytes.toDouble()/actual.total).coerceIn(0.0,1.0).toFloat() },
                modifier=Modifier.fillMaxWidth(),color=SpStyle.accent)
        }
        Text(stringResource(R.string.camera_batch_keep_completed),style=SpDesign.help,color=SpStyle.secondaryText)
    }
    ArchiveAction(R.string.camera_batch_cancel,!work.cancelling,Modifier.fillMaxWidth()){
        CameraProjectBatchRuntime.cancel(work.id)
    }
}

@Composable
internal fun ColumnScope.CameraBatchProjectResultPanel(work:CameraProjectBatchWork.Finished,
    chooseRetry:(List<Uri>)->Unit,awaiting:Boolean,back:()->Unit){
    val result=work.result
    Text(stringResource(R.string.camera_batch_result_title),style=SpDesign.panelTitle,color=SpStyle.primary)
    Text(stringResource(result.stop.title()),style=SpDesign.label,color=SpStyle.accent)
    Text(stringResource(R.string.camera_batch_counts,result.verifiedCount,result.failedCount,result.cancelledCount,result.notStartedCount),
        style=SpDesign.help,color=SpStyle.primary)
    if(result.unknownCount>0)Text(stringResource(R.string.camera_batch_unknown_results,result.unknownCount),
        style=SpDesign.help,color=SpStyle.accent)
    result.folderName?.let{Text(stringResource(R.string.camera_batch_folder_name,it),style=SpDesign.caption,color=SpStyle.secondaryText)}
    if(result.uncertainFolder)Text(stringResource(R.string.camera_batch_folder_uncertain),style=SpDesign.help,color=SpStyle.accent)
    LazyColumn(Modifier.weight(1f,fill=false).fillMaxWidth().testTag("camera.batch.results"),
        verticalArrangement=Arrangement.spacedBy(6.dp)){
        items(result.items,key={it.original.toString()}){row->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SpStyle.well).padding(9.dp),
                verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(row.name,style=SpDesign.caption,color=SpStyle.secondaryText)
                Text(stringResource(row.state.title()),style=SpDesign.label,
                    color=if(row.state.verified)SpStyle.accent else SpStyle.primary)
                row.finalName?.let{Text(it,style=SpDesign.caption,color=SpStyle.secondaryText)}
                if(row.possibleIncompleteFile)Text(stringResource(R.string.camera_batch_possible_partial),
                    style=SpDesign.help,color=SpStyle.accent)
            }
        }
    }
    if(result.retryOriginals.isNotEmpty())ArchiveTextAction(
        stringResource(R.string.camera_batch_retry,result.retryOriginals.size),!awaiting,Modifier.fillMaxWidth()){
        chooseRetry(result.retryOriginals)
    }
    ArchiveAction(R.string.camera_batch_back,!awaiting,Modifier.fillMaxWidth(),onClick=back)
}

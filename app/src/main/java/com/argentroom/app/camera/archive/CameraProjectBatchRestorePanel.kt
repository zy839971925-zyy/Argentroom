// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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

private fun CameraProjectRestoreStage?.title()=when(this){
    null->R.string.camera_restore_prepare
    CameraProjectRestoreStage.READ_CONTAINER->R.string.camera_restore_read
    CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL->R.string.camera_restore_verify
    CameraProjectRestoreStage.PUBLISH->R.string.camera_restore_publish
}
private fun CameraBatchRestoreState.title()=when(this){
    CameraBatchRestoreState.RESTORED_EDITED->R.string.camera_restore_edited
    CameraBatchRestoreState.RESTORED_RESET->R.string.camera_restore_reset
    CameraBatchRestoreState.RESTORED_ORIGINAL_ONLY->R.string.camera_restore_original
    CameraBatchRestoreState.RESTORED_EDIT_RECOVERY_PENDING->R.string.camera_restore_pending_edit
    CameraBatchRestoreState.ALREADY_RESTORED->R.string.camera_restore_existing
    CameraBatchRestoreState.INVALID_PROJECT->R.string.camera_restore_invalid
    CameraBatchRestoreState.STORAGE_FAILED->R.string.camera_restore_storage_failed
    CameraBatchRestoreState.CANCELLED->R.string.camera_batch_item_cancelled
    CameraBatchRestoreState.NOT_STARTED->R.string.camera_batch_not_started
    CameraBatchRestoreState.UNKNOWN->R.string.camera_batch_unknown
}
private fun CameraBatchRestoreStop.title()=when(this){
    CameraBatchRestoreStop.NONE->R.string.camera_restore_finished
    CameraBatchRestoreStop.CANCELLED->R.string.camera_restore_cancelled
    CameraBatchRestoreStop.INDEX_FAILED->R.string.camera_restore_index_failed
    CameraBatchRestoreStop.STORAGE_FAILED->R.string.camera_restore_storage_stopped
}

@Composable
internal fun ColumnScope.CameraBatchRestoreProgressPanel(work:CameraProjectBatchWork.Restoring){
    val p=work.progress
    val context=LocalContext.current
    Text(stringResource(R.string.camera_restore_title),style=SpDesign.panelTitle,color=SpStyle.primary)
    Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement=Arrangement.spacedBy(10.dp)){
        p.name?.let{Text(stringResource(R.string.camera_batch_item,p.itemNumber,p.total,it),
            style=SpDesign.label,color=SpStyle.primary)}
        Text(stringResource(if(work.cancelling)R.string.camera_batch_cancelling
            else if(p.itemNumber==0)R.string.camera_restore_index else if(p.io==null)
                R.string.camera_restore_prepare else p.io.stage.title()),
            style=SpDesign.label,color=SpStyle.accent,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        Text(stringResource(R.string.camera_restore_processed,p.processed,p.total),style=SpDesign.label,color=SpStyle.primary)
        LinearProgressIndicator(progress={p.processed.toFloat()/p.total.coerceAtLeast(1)},
            modifier=Modifier.fillMaxWidth(),color=SpStyle.accent)
        p.io?.takeIf{it.total>0L}?.let{
            Text(stringResource(R.string.camera_batch_bytes,Formatter.formatShortFileSize(context,it.bytes),
                Formatter.formatShortFileSize(context,it.total)),style=SpDesign.caption,color=SpStyle.secondaryText)
            LinearProgressIndicator(progress={(it.bytes.toDouble()/it.total).coerceIn(0.0,1.0).toFloat()},
                modifier=Modifier.fillMaxWidth(),color=SpStyle.accent)
        }
        Text(stringResource(R.string.camera_restore_scope),style=SpDesign.help,color=SpStyle.secondaryText)
    }
    ArchiveAction(R.string.camera_restore_cancel,!work.cancelling,Modifier.fillMaxWidth()){
        CameraProjectBatchRuntime.cancel(work.id)
    }
}

@Composable
internal fun ColumnScope.CameraBatchRestoreResultPanel(work:CameraProjectBatchWork.RestoreFinished,
    awaiting:Boolean,chooseAgain:()->Unit,onOpen:(Uri)->Unit,back:()->Unit){
    val result=work.result
    Text(stringResource(R.string.camera_restore_result),style=SpDesign.panelTitle,color=SpStyle.primary)
    Text(stringResource(result.stop.title()),style=SpDesign.label,color=SpStyle.accent)
    Text(stringResource(R.string.camera_restore_counts,result.restoredCount,result.existingCount,result.failedCount,
        result.cancelledCount,result.notStartedCount),style=SpDesign.help,color=SpStyle.primary)
    if(result.unknownCount>0)Text(stringResource(R.string.camera_restore_unknown_count,result.unknownCount),
        style=SpDesign.help,color=SpStyle.accent)
    LazyColumn(Modifier.weight(1f,fill=false).fillMaxWidth().testTag("camera.restore.results"),
        verticalArrangement=Arrangement.spacedBy(6.dp)){
        itemsIndexed(result.items,key={_,row->row.project.toString()}){index,row->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SpStyle.well).padding(9.dp),
                verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(row.name,style=SpDesign.caption,color=SpStyle.secondaryText)
                Text(stringResource(row.state.title()),style=SpDesign.label,
                    color=if(row.state.restored||row.state==CameraBatchRestoreState.ALREADY_RESTORED)SpStyle.accent else SpStyle.primary)
                row.original?.let{source->
                    ArchiveAction(R.string.camera_proof_edit,!awaiting,Modifier.fillMaxWidth().testTag("camera.restore.open.$index")){onOpen(source)}
                }
            }
        }
    }
    if(result.failedCount+result.notStartedCount+result.cancelledCount>0){
        ArchiveAction(R.string.camera_restore_choose_again,!awaiting,Modifier.fillMaxWidth(),onClick=chooseAgain)
    }
    ArchiveAction(R.string.camera_batch_back,!awaiting,Modifier.fillMaxWidth(),onClick=back)
}

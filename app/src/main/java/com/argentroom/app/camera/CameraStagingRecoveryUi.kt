// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CameraStagingRecoveryDialog(onClose:()->Unit,
    catalog:CameraStagedRecoveryCatalog=CameraStagedRecoveryRuntime.catalog){
    val context=LocalContext.current.applicationContext
    val entries by catalog.entries.collectAsStateWithLifecycle()
    val worker=rememberCoroutineScope()
    var selected by rememberSaveable{mutableStateOf<String?>(null)}
    var copying by remember{mutableStateOf(false)}
    var copyJob by remember{mutableStateOf<kotlinx.coroutines.Job?>(null)}
    var status by remember{mutableStateOf<Int?>(null)}
    val available=!copying&&selected==null
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){target->
        val name=selected;selected=null
        if(name!=null&&target!=null){
            copying=true;status=null
            copyJob=worker.launch{
                try{
                    withContext(ProcessDispatchers.io){catalog.copyToNewDocument(context,name,target){isActive}}
                    status=R.string.camera_recovery_copy_verified
                }catch(cancelled:CancellationException){status=R.string.camera_recovery_cancelled;throw cancelled}
                catch(failure:Exception){
                    Diag.w("camera recovery copy unavailable: ${failure.javaClass.simpleName}")
                    status=R.string.camera_archive_copy_failed
                }finally{copying=false;copyJob=null}
            }
        }
    }
    Dialog(onDismissRequest={if(available)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.padding(14.dp).widthIn(max=520.dp).fillMaxWidth().heightIn(max=620.dp)
            .clip(RoundedCornerShape(24.dp)).background(SpStyle.canvas).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(stringResource(R.string.camera_recovery_title),style=SpDesign.panelTitle,color=SpStyle.primary,
                modifier=Modifier.semantics{heading()})
            LazyColumn(Modifier.weight(1f,fill=false).fillMaxWidth().testTag("camera.recovery.list"),
                verticalArrangement=Arrangement.spacedBy(8.dp)){
                item{
                    Text(stringResource(R.string.camera_recovery_warning),style=SpDesign.help,color=SpStyle.secondaryText)
                }
                if(entries.isEmpty())item{
                    Text(stringResource(R.string.camera_recovery_empty),style=SpDesign.label,color=SpStyle.secondaryText)
                }
                items(entries,key={it.name}){entry->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SpStyle.well).padding(10.dp),
                        verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text(entry.suggestedName,style=SpDesign.label,color=SpStyle.primary)
                        Text(Formatter.formatFileSize(context,entry.bytes),style=SpDesign.caption,color=SpStyle.secondaryText)
                        Text(stringResource(when(entry.reason){
                            StagedRecoveryReason.RETENTION_FAILED->R.string.camera_recovery_storage
                            StagedRecoveryReason.MAXIMUM_UNVERIFIED->R.string.camera_recovery_max
                            StagedRecoveryReason.FRESH_PAIR_UNVERIFIED->R.string.camera_recovery_pair
                        }),style=SpDesign.help,color=SpStyle.secondaryText)
                        ArchiveAction(R.string.camera_recovery_copy,available,
                            Modifier.fillMaxWidth().testTag("camera.recovery.copy."+entry.name)){
                            selected=entry.name
                            runCatching{save.launch(entry.suggestedName)}.onFailure{
                                selected=null;status=R.string.camera_archive_copy_failed
                            }
                        }
                    }
                }
            }
            if(copying){
                Text(stringResource(R.string.camera_recovery_copying),style=SpDesign.label,color=SpStyle.primary)
                ArchiveAction(R.string.sp_cancel,true,Modifier.fillMaxWidth()){copyJob?.cancel()}
            }
            status?.let{Text(stringResource(it),style=SpDesign.label,color=SpStyle.primary)}
            ArchiveAction(R.string.spcam_back,available,Modifier.fillMaxWidth(),onClick=onClose)
        }
    }
}

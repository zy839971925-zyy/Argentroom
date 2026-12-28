// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.camera.ArchiveAction
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Separate, explicit access to the immutable source set. Scrolling the
 * ordinary camera archive never decodes or hashes every night exposure. */
@Composable
internal fun NightBurstArchiveDialog(onClose:()->Unit,onOpenEditor:(Uri)->Unit,vault:NightBurstVault=NightBurstVault.production){
    val app=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var selected by rememberSaveable{mutableStateOf<String?>(null)}
    var pendingGroup by rememberSaveable{mutableStateOf<String?>(null)}
    var pendingIndex by rememberSaveable{mutableIntStateOf(-2)}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf<Int?>(null)}
    var revision by remember{mutableIntStateOf(0)}
    var showProof by rememberSaveable{mutableStateOf(false)}
    val groups by produceState<List<NightBurstVault.Group>?>(null,app,revision){
        value=withContext(ProcessDispatchers.io){
            val cc=currentCoroutineContext()
            vault.list(app){cc.ensureActive()}
        }
    }
    val details by produceState<NightBurstVault.GroupDetails?>(null,selected,revision){
        value=null
        val id=selected?.let{runCatching{UUID.fromString(it)}.getOrNull()}?:return@produceState
        try{value=withContext(ProcessDispatchers.io){
            val cc=currentCoroutineContext();vault.inspect(app,id){cc.ensureActive()}
        }}catch(cancelled:CancellationException){throw cancelled}
        catch(failure:Exception){status=R.string.camera_night_archive_failed}
    }
    fun edit(id:UUID,index:Int?){
        if(busy)return
        busy=true;status=null
        scope.launch{
            try{
                val uri=withContext(ProcessDispatchers.io){
                    val cc=currentCoroutineContext();vault.openForEditor(app,id,index){!cc.isActive}
                }
                onOpenEditor(uri)
            }catch(cancelled:CancellationException){throw cancelled}
            catch(failure:Exception){status=R.string.camera_night_archive_failed}
            finally{busy=false}
        }
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){target->
        val id=pendingGroup?.let{runCatching{UUID.fromString(it)}.getOrNull()}
        val valid=pendingIndex in -1..4
        val index=pendingIndex.takeIf{it>=0}
        pendingGroup=null;pendingIndex=-2
        if(id!=null&&target!=null&&valid){
            busy=true;status=null
            scope.launch{
                try{withContext(ProcessDispatchers.io){
                    val cc=currentCoroutineContext();vault.copyToNewDocument(app,id,index,target){!cc.isActive}
                };status=R.string.camera_archive_copy_done}
                catch(cancelled:CancellationException){throw cancelled}
                catch(failure:Exception){status=R.string.camera_night_archive_failed}
                finally{busy=false}
            }
        }
    }
    fun copy(id:UUID,index:Int?){
        pendingGroup=id.toString();pendingIndex=index?:-1
        val name="Argentroom-night-${id}-"+(index?.let{"frame-${it+1}"}?:"merged")+".dng"
        runCatching{save.launch(name)}.onFailure{pendingGroup=null;pendingIndex=-2;status=R.string.camera_night_archive_failed}
    }
    val locked=busy||pendingGroup!=null
    val current=groups?.firstOrNull{it.id.toString()==selected}
    if(showProof && current!=null){
        NightSourceProofDialog(current.id,onClose={showProof=false},vault=vault,
            onEdit={index->showProof=false;edit(current.id,index)})
        return
    }
    AlertDialog(onDismissRequest={if(!locked)onClose()},
        title={Text(stringResource(R.string.camera_night_archive_title),style=SpDesign.panelTitle)},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(stringResource(R.string.camera_night_archive_note),style=SpDesign.help,color=SpStyle.secondaryText)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max=420.dp).testTag("camera.night.archive"),
                    verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(selected==null){
                        val known=groups
                        if(known==null)item{Text(stringResource(R.string.editor_loading))}
                        else if(known.isEmpty())item{Text(stringResource(R.string.camera_night_archive_empty))}
                        else items(known,key={it.id.toString()}){group->
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SpStyle.well).padding(10.dp)){
                                Text(group.capturedName,style=SpDesign.caption,color=SpStyle.secondaryText)
                                Text(stringResource(R.string.camera_night_archive_plan,group.journal.plan.frameCount),
                                    style=SpDesign.label,color=SpStyle.primary)
                                ArchiveAction(R.string.camera_night_archive_inspect,!locked,Modifier.fillMaxWidth()){
                                    status=null;selected=group.id.toString()
                                }
                            }
                        }
                    }else{
                        val known=details?.takeIf{it.id.toString()==selected}
                        item{
                            current?.let{Text(it.capturedName,style=SpDesign.caption,color=SpStyle.secondaryText)}
                            if(known==null)Text(stringResource(R.string.editor_loading))
                            else Text(stringResource(R.string.camera_night_archive_verified,known.retained.size,known.planned),style=SpDesign.label)
                        }
                        if(known!=null){
                            val files=listOfNotNull(known.merged)+known.retained
                            if(known.merged==null)item{Text(stringResource(R.string.camera_night_archive_no_merge),style=SpDesign.help,color=SpStyle.secondaryText)}
                            if(!known.canEdit)item{Text(stringResource(R.string.camera_night_archive_recipe_unknown),style=SpDesign.help,color=SpStyle.secondaryText)}
                            if(known.merged!=null&&known.canEdit)item{
                                ArchiveAction(R.string.camera_night_compare,!locked,Modifier.fillMaxWidth().testTag("night.compare")){showProof=true}
                            }
                            items(files,key={it.index?:-1}){file->
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SpStyle.well).padding(8.dp),
                                    verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    Text(if(file.index==null)stringResource(R.string.camera_night_archive_merged)
                                        else stringResource(R.string.camera_night_archive_frame,file.index+1),
                                        style=SpDesign.label,color=SpStyle.primary)
                                    Text(Formatter.formatFileSize(app,file.bytes),style=SpDesign.caption,color=SpStyle.secondaryText)
                                    ArchiveAction(R.string.camera_proof_edit,!locked&&known.canEdit,Modifier.fillMaxWidth()){edit(known.id,file.index)}
                                    ArchiveAction(R.string.camera_archive_copy,!locked,Modifier.fillMaxWidth()){copy(known.id,file.index)}
                                }
                            }
                        }
                    }
                }
                if(busy)Text(stringResource(R.string.camera_archive_copying),style=SpDesign.caption)
                status?.let{Text(stringResource(it),style=SpDesign.caption,color=SpStyle.primary)}
            }
        },
        confirmButton={TextButton(enabled=!locked,onClick={if(selected!=null){selected=null;status=null;revision++}else onClose()}){
            Text(stringResource(R.string.spcam_back))
        }})
}

/** Explicit comparison on demand, never blocks or changes the normal
 * camera shutter or its destination. The full scene and the same 1:1 centre
 * region switch in-place. Loading/cancellation owns exactly one result pair. */
@Composable
internal fun NightSourceProofDialog(id:UUID,onClose:()->Unit,vault:NightBurstVault,onEdit:(Int?)->Unit,
    testLoad:(suspend ()->NightBurstSourceProof.Pair)?=null){
    val app=LocalContext.current.applicationContext
    var chooseMerged by rememberSaveable(id){mutableStateOf(true)}
    var detail by rememberSaveable(id){mutableStateOf(true)}
    var failed by remember(id){mutableStateOf(false)}
    val proof by produceState<NightBurstSourceProof.Pair?>(null,id,app,vault){
        val owned=AtomicReference<NightBurstSourceProof.Pair?>(null)
        try{
            value=withContext(ProcessDispatchers.io){
                (testLoad?.invoke()?:NightBurstSourceProof.load(app,vault,id)).also{owned.set(it)}
            }
            awaitCancellation()
        }catch(cancelled:CancellationException){throw cancelled}
        catch(failure:Throwable){failed=true}
        finally{owned.getAndSet(null)?.close()}
    }
    val pair=proof
    AlertDialog(onDismissRequest=onClose,title={Text(stringResource(R.string.camera_night_compare),style=SpDesign.panelTitle)},
        text={
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=440.dp).testTag("night.proof.list"),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(pair==null){
                    item{Text(stringResource(R.string.camera_night_compare_note),style=SpDesign.help,color=SpStyle.secondaryText)}
                    item{Text(stringResource(if(failed)R.string.camera_night_compare_failed else R.string.editor_loading))}
                }else{
                    // Do not bury the two essential comparison switches
                    // beneath a tall image and multi-line explanation at 2x
                    // font scale. The chosen source/region is spoken by AX.
                    item{
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            ArchiveAction(R.string.camera_night_compare_reference,true,Modifier.weight(1f).testTag("night.proof.reference"),selected=!chooseMerged){chooseMerged=false}
                            ArchiveAction(R.string.camera_night_archive_merged,true,Modifier.weight(1f).testTag("night.proof.merged"),selected=chooseMerged){chooseMerged=true}
                        }
                    }
                    item{
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            ArchiveAction(R.string.camera_night_compare_overview,true,Modifier.weight(1f).testTag("night.proof.overview"),selected=!detail){detail=false}
                            ArchiveAction(R.string.camera_night_compare_detail,true,Modifier.weight(1f).testTag("night.proof.detail"),selected=detail){detail=true}
                        }
                    }
                    val frame=if(chooseMerged)pair.merged else pair.reference
                    val bitmap=if(detail)frame.detail else frame.overview
                    item{
                        Image(bitmap.asImageBitmap(),
                            contentDescription=stringResource(if(chooseMerged)R.string.camera_night_archive_merged else R.string.camera_night_compare_reference),
                            modifier=Modifier.fillMaxWidth().heightIn(max=230.dp).testTag("night.proof.image"),
                            contentScale=ContentScale.Fit)
                        val w=if(detail)frame.detailBox.width else frame.crop.width
                        val h=if(detail)frame.detailBox.height else frame.crop.height
                        Text("$w × $h",style=SpDesign.caption,color=SpStyle.secondaryText)
                    }
                    item{ArchiveAction(R.string.camera_proof_edit,true,Modifier.fillMaxWidth().testTag("night.proof.edit")){
                        onEdit(if(chooseMerged)null else pair.referenceIndex)
                    }}
                    item{Text(stringResource(R.string.camera_night_compare_note),style=SpDesign.help,color=SpStyle.secondaryText)}
                }
            }
        },confirmButton={TextButton(onClick=onClose){Text(stringResource(R.string.spcam_back))}})
}

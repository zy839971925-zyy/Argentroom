// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.library.thumbnailLane
import com.argentroom.app.look.StockCatalog
import com.argentroom.app.render.PreviewBitmapOwner
import com.argentroom.app.render.rememberLeasedImage
import com.argentroom.app.render.retirePreviewBitmap
import com.argentroom.app.render.withOwnedContext
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DeskSnapshot(val source:Pair<String,Long>?,val candidates:List<DeskPrintCandidate>)
private data class DeskLoaded(val proof:DeskPrintProof,val bitmap:Bitmap?,val film:String?,val paper:String?)
private data class DeskView(val proof:DeskPrintProof?,val bitmap:Bitmap?,val film:String?=null,val paper:String?=null)

/** Two selected identities own at most two bounded private bitmaps. Nothing
 * runs on an editor render lane; stale selections/cancelled results are retired. */
@Composable
private fun rememberPrintDeskView(
    original:Uri,candidate:DeskPrintCandidate?,revision:Int,
):DeskView{
    val app=LocalContext.current.applicationContext
    val owner=remember(original,candidate,revision){PreviewBitmapOwner()}
    var loaded by remember(owner){mutableStateOf<DeskLoaded?>(null)}
    DisposableEffect(owner){onDispose{owner.close()}}
    LaunchedEffect(owner){
        val selected=candidate?:return@LaunchedEffect
        val result=withOwnedContext(thumbnailLane,dispose={item:DeskLoaded->item.bitmap?.let(::retirePreviewBitmap)}){
            val cc=currentCoroutineContext()
            val ledger=CameraPrintLedger(app)
            var proof=ledger.verifyDeskPrint(original,selected){cc.isActive}
            var bitmap=if(proof.status==DeskPrintStatus.VERIFIED)selected.identity.fitDeskPreview(app,selected.row,1024){cc.isActive}
                else null
            try{
                cc.ensureActive()
                // The descriptor may outlive an unlinked/replaced public row.
                // Reconfirm the actual current row before delivering the pixels.
                if(bitmap!=null&&!ledger.verifyPublicPrint(selected.row,selected.identity){cc.isActive}){
                    bitmap?.let(::retirePreviewBitmap)
                    bitmap=null
                }
                cc.ensureActive()
                if(proof.status==DeskPrintStatus.VERIFIED&&bitmap==null)
                    proof=proof.copy(status=ledger.deskPreviewFailure(selected){cc.isActive})
                // A verified file may go pending or be withdrawn between
                // verification and decode. No stale pixels survive refresh.
                val film=proof.recipe?.filmId?.let{id->runCatching{StockCatalog.displayName(app,id)}.getOrDefault(id)}
                val paper=proof.recipe?.printId?.let{id->runCatching{StockCatalog.displayName(app,id)}.getOrDefault(id)}
                DeskLoaded(proof,bitmap,film,paper)
            }catch(failure:Throwable){
                bitmap?.let(::retirePreviewBitmap)
                throw failure
            }
        }
        if(isActive){owner.replace(result.bitmap);loaded=result.copy(bitmap=null)}
        else result.bitmap?.let(::retirePreviewBitmap)
    }
    return DeskView(loaded?.proof,owner.image,loaded?.film,loaded?.paper)
}

private fun statusRes(status:DeskPrintStatus?):Int=when(status){
    null->R.string.camera_print_desk_checking
    DeskPrintStatus.VERIFIED->R.string.camera_print_desk_verified
    DeskPrintStatus.UNAVAILABLE->R.string.camera_print_desk_unavailable
    DeskPrintStatus.CHANGED->R.string.camera_print_desk_changed
    DeskPrintStatus.UNVERIFIED->R.string.camera_print_desk_unverified
    DeskPrintStatus.SOURCE_MISSING->R.string.camera_print_desk_source_missing
    DeskPrintStatus.PREVIEW_UNAVAILABLE->R.string.camera_print_desk_preview_unavailable
}

/** This desk is a read-only comparison of delivered photos. Unlike a named
 * edit version there is no Apply, no re-development, and no storage mutation. */
@Composable
internal fun CameraPrintVersionDeskDialog(original:CameraOriginalEntry,onClose:()->Unit,onContinue:()->Unit){
    val app=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var revision by remember(original){mutableIntStateOf(0)}
    var snapshot by remember(original,revision){mutableStateOf<DeskSnapshot?>(null)}
    var selection by remember(original){mutableStateOf(DeskPrintSelection(null,null))}
    var continuing by remember(original){mutableStateOf(false)}
    var continuationFailed by remember(original,revision){mutableStateOf(false)}
    LaunchedEffect(original,revision){
        snapshot=withContext(ProcessDispatchers.io){
            val cc=currentCoroutineContext()
            val digest=try{archiveDevelopDigest(app,original){cc.isActive}}
                catch(c:CancellationException){throw c}catch(_:Exception){null}
            DeskSnapshot(digest,CameraPrintLedger(app).printDeskCandidates(original.uri){cc.isActive})
        }
        val rows=snapshot?.candidates.orEmpty()
        val initial=DeskPrintSelection.initial(rows)
        val previous=selection
        val a=previous.a?.takeIf{uri->rows.any{it.row==uri}}?:initial.a
        val b=previous.b?.takeIf{uri->uri!=a&&rows.any{it.row==uri}}?:rows.firstOrNull{it.observedPublic&&it.row!=a}?.row
        selection=DeskPrintSelection(a,b)
    }
    val entries=snapshot?.candidates.orEmpty()
    val a=entries.firstOrNull{it.row==selection.a}
    val b=entries.firstOrNull{it.row==selection.b}
    val aView=rememberPrintDeskView(original.uri,a,revision)
    val bView=rememberPrintDeskView(original.uri,b,revision)
    val title=stringResource(R.string.camera_print_desk_title)
    fun continueOriginal(){
        val expected=snapshot?.source?:return
        if(continuing)return
        continuing=true;continuationFailed=false
        scope.launch {
            try{
                val verified=withContext(ProcessDispatchers.io){
                    val cc=currentCoroutineContext()
                    try{archiveDevelopDigest(app,original){cc.isActive}==expected}
                    catch(c:CancellationException){throw c}catch(_:Exception){false}
                }
                if(verified&&isActive)onContinue()
                else continuationFailed=true
            }finally{continuing=false}
        }
    }
    Dialog(onDismissRequest={if(!continuing)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        BoxWithConstraints(Modifier.padding(12.dp).widthIn(max=760.dp).fillMaxWidth()){
            val short=maxHeight<410.dp
            val photoHeight=if(short)108.dp else if(maxWidth>480.dp)218.dp else 154.dp
            Column(Modifier.fillMaxWidth().heightIn(max=700.dp).clip(RoundedCornerShape(24.dp))
                .background(SpStyle.canvas).padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(title,style=SpDesign.panelTitle,color=SpStyle.primary,modifier=Modifier.semantics{heading()})
                LazyColumn(Modifier.weight(1f,fill=false).fillMaxWidth().testTag("camera.print.desk.scroll"),
                    verticalArrangement=Arrangement.spacedBy(10.dp)){
                    item("source"){
                        Text(original.name,style=SpDesign.caption,color=SpStyle.secondaryText,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    if(snapshot==null)item("loading"){
                        Text(stringResource(R.string.camera_print_desk_checking),style=SpDesign.label,color=SpStyle.accent)
                    }else{
                        if(snapshot?.source==null)item("missing"){
                            Text(stringResource(R.string.camera_print_desk_source_missing),style=SpDesign.label,color=SpStyle.accent)
                        }
                        if(entries.isEmpty())item("empty"){
                            Text(stringResource(R.string.camera_print_desk_empty),style=SpDesign.label,color=SpStyle.primary)
                        }else{
                            item("pair"){
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    PrintDeskPane("A",entries.indexOfFirst{it.row==a?.row}+1,a,aView,photoHeight,Modifier.weight(1f))
                                    PrintDeskPane("B",entries.indexOfFirst{it.row==b?.row}+1,b,bView,photoHeight,Modifier.weight(1f))
                                }
                                Text(stringResource(R.string.camera_print_desk_fit),style=SpDesign.caption,color=SpStyle.secondaryText)
                            }
                            item("header"){
                                Text(stringResource(R.string.camera_print_desk_candidates,entries.size),style=SpDesign.label,color=SpStyle.primary)
                            }
                            itemsIndexed(entries,key={_,entry->entry.row.toString()}){index,entry->
                                val observed=when(entry.row){a?.row->aView.proof?.status;b?.row->bView.proof?.status;else->null}
                                val stamp=remember(entry.recordedAtMillis){entry.recordedAtMillis?.let{
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(it))
                                }}
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SpStyle.well)
                                    .padding(10.dp).testTag("camera.print.desk.row.$index"),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                    Text(stringResource(R.string.camera_print_desk_version,index+1),style=SpDesign.label,color=SpStyle.primary)
                                    Text(listOfNotNull(stamp,android.text.format.Formatter.formatFileSize(app,entry.identity.bytes)).joinToString(" · "),
                                        style=SpDesign.caption,color=SpStyle.secondaryText)
                                    val label=if(observed!=null)statusRes(observed)else if(entry.observedPublic)
                                        R.string.camera_print_desk_not_checked else R.string.camera_print_desk_unavailable
                                    Text(stringResource(label),style=SpDesign.caption,color=if(observed==DeskPrintStatus.VERIFIED)SpStyle.accent else SpStyle.secondaryText)
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        ArchiveTextAction(stringResource(R.string.camera_print_desk_choose_a),!continuing&&entry.observedPublic,
                                            Modifier.weight(1f).testTag("camera.print.desk.pick.a.$index"),selected=entry.row==selection.a){
                                            selection=selection.select(true,entry.row)
                                        }
                                        ArchiveTextAction(stringResource(R.string.camera_print_desk_choose_b),!continuing&&entry.observedPublic,
                                            Modifier.weight(1f).testTag("camera.print.desk.pick.b.$index"),selected=entry.row==selection.b){
                                            selection=selection.select(false,entry.row)
                                        }
                                    }
                                }
                            }
                        }
                        item("help"){
                            Text(stringResource(R.string.camera_print_desk_help),style=SpDesign.help,color=SpStyle.secondaryText)
                        }
                        item("refresh"){
                            TextButton(onClick={revision++},enabled=!continuing,modifier=Modifier.fillMaxWidth().testTag("camera.print.desk.refresh")){
                                Text(stringResource(R.string.camera_print_desk_refresh),color=SpStyle.accent)
                            }
                        }
                    }
                }
                if(continuationFailed)Text(stringResource(R.string.camera_print_desk_source_missing),style=SpDesign.help,color=SpStyle.accent)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    ArchiveAction(R.string.spcam_back,!continuing,Modifier.weight(.76f).testTag("camera.print.desk.back"),onClick=onClose)
                    ArchiveTextAction(stringResource(if(continuing)R.string.camera_print_desk_checking else R.string.camera_print_desk_continue),
                        snapshot?.source!=null&&!continuing&&!continuationFailed,
                        Modifier.weight(1.24f).testTag("camera.print.desk.continue"),prominent=true,onClick=::continueOriginal)
                }
            }
        }
    }
}

@Composable
private fun PrintDeskPane(slot:String,version:Int,candidate:DeskPrintCandidate?,view:DeskView,height:androidx.compose.ui.unit.Dp,modifier:Modifier){
    val rounded=RoundedCornerShape(12.dp)
    Column(modifier.clip(rounded).background(SpStyle.well).border(1.dp,SpStyle.primary.copy(alpha=.12f),rounded)
        .padding(7.dp).testTag("camera.print.desk.pane."+slot),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text(if(candidate!=null)stringResource(R.string.camera_print_desk_slot,slot,version)else slot,
            style=SpDesign.label,color=SpStyle.accent)
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(7.dp)).background(SpStyle.ink),
            contentAlignment=Alignment.Center){
            val image=view.bitmap?.let{rememberLeasedImage(it)}
            if(image!=null)Image(image,stringResource(R.string.camera_print_desk_verified),
                Modifier.fillMaxSize().testTag("camera.print.desk.bitmap."+slot),
                contentScale=ContentScale.Fit)
            else Text(stringResource(if(candidate==null)R.string.camera_print_desk_choose else statusRes(view.proof?.status)),
                Modifier.padding(6.dp),style=SpDesign.caption,color=SpStyle.secondaryText)
        }
        if(candidate!=null){
            Text(stringResource(statusRes(view.proof?.status)),style=SpDesign.caption,
                color=if(view.proof?.status==DeskPrintStatus.VERIFIED)SpStyle.accent else SpStyle.secondaryText,
                modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite}.testTag("camera.print.desk.status."+slot))
            view.film?.let{Text(it,style=SpDesign.label,color=SpStyle.primary)}
            view.paper?.let{Text(it,style=SpDesign.caption,color=SpStyle.secondaryText)}
            val ev=view.proof?.recipe?.filmExposureEv
            if(ev!=null)Text(stringResource(R.string.camera_print_desk_ev,ev),style=SpDesign.caption,color=SpStyle.secondaryText)
        }
    }
}

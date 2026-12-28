// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.EXPORT_BRAND
import com.argentroom.app.export.ExportCache
import com.argentroom.app.library.BrowseFrame
import com.argentroom.app.library.LibraryRevision
import com.argentroom.app.library.LibraryThumbnails
import com.argentroom.app.library.thumbnailLane
import com.argentroom.app.silverphase.rememberSpLoadedValue
import android.graphics.Bitmap
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class CameraOriginalEntry(
    val uri: Uri, val name: String, val raw: Boolean, val bytes: Long, val shutter: String, val modifiedMs: Long,
) {
    // Date spellings with separators and the exact original name all search
    // the same immutable metadata. Never index image contents or EXIF GPS.
    val searchKeys=listOf(normalizeArchiveTerm(name),normalizeArchiveTerm(shutter),if(raw)"rawdng" else "jpegjpg")
    fun browseFrame()=BrowseFrame(uri.toString(),raw,bytes,LibraryRevision(modifiedMs))
}

private fun normalizeArchiveTerm(value:String)=value.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

internal fun filterCameraOriginals(originals:List<CameraOriginalEntry>,format:String,query:String):List<CameraOriginalEntry>{
    val words=query.take(120).trim().split(Regex("""\s+""")).map(::normalizeArchiveTerm).filter(String::isNotEmpty)
    if(format=="ALL"&&words.isEmpty())return originals
    return originals.filter{entry->
        val correctFormat=when(format){"RAW"->entry.raw;"JPEG"->!entry.raw;else->true}
        correctFormat&&words.all{word->entry.searchKeys.any{key->word in key}}
    }
}

/** An explicitly selected archive subset remains the editor's browse order.
 * If the selected URI did not belong to it, never swipe into unrelated files. */
internal fun cameraArchiveBrowseFrames(selected:Uri,entries:List<CameraOriginalEntry>):List<BrowseFrame>?=
    entries.takeIf{it.any{entry->entry.uri==selected}}?.map(CameraOriginalEntry::browseFrame)

internal data class CameraArchive(val originals: List<CameraOriginalEntry>, val bytes: Long, val freeBytes: Long)

internal object CameraOriginalArchive {
    /** Private folder only, no MediaStore enumeration or image decoding. Both
     * same-shutter DNG and JPEG fallback are visible as separate real sources. */
    fun list(context: Context,checkpoint:()->Unit={}): CameraArchive {
        val app = context.applicationContext
        val originals = SpCameraCaptureFiles.retainedOriginals(SpCameraStorage.directory(app),EXPORT_BRAND,checkpoint)
            .mapNotNull { file ->
                checkpoint()
                runCatching {
                    val uri = SpCameraStorage.uriFor(app, file)
                    if (!SpCameraStorage.isRetainedOriginal(app, uri)) return@runCatching null
                    CameraOriginalEntry(uri, file.name, SpCameraStorage.isDng(app, uri), file.length(),
                        SpCameraStorage.shutterDate(app, uri).orEmpty(),file.lastModified())
                }.getOrNull()
            }
            .sortedWith(compareByDescending<CameraOriginalEntry> { it.name.substringBeforeLast('.') }.thenByDescending { it.raw })
        checkpoint()
        return CameraArchive(originals, originals.sumOf { it.bytes }, app.filesDir.usableSpace)
    }

    /**
     * ACTION_CREATE_DOCUMENT creates a user-authorized new destination. Stream
     * the untouched sensor file (including its original metadata), never into
     * a managed full-file ByteArray. Close and verify the exact copied bytes.
     * No local negative or recipe can be deleted by this operation.
     */
    fun copyToNewDocument(context: Context, original: Uri, destination: Uri) {
        val app = context.applicationContext
        require(destination.scheme == "content" && !SpCameraStorage.isCapture(app, destination))
        require(SpCameraStorage.isRetainedOriginal(app, original) && destination != original)
        val file = File(SpCameraStorage.directory(app), checkNotNull(original.lastPathSegment))
        val size = file.length()
        check(size > 0)
        val resolver = app.contentResolver
        // Documents providers may be unusual: never automatically remove a
        // user-selected destination on error. A failed verification is shown
        // explicitly and the private original remains available to retry.
        run {
            val digest = MessageDigest.getInstance("SHA-256")
            var remaining = size
            file.inputStream().use { src ->
                val output = resolver.openOutputStream(destination, "rwt")
                    ?: throw IOException("cannot open new original-copy document")
                output.use { dst ->
                    val buffer = ByteArray(64 * 1024)
                    while (remaining > 0L) {
                        val n = src.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (n <= 0) throw IOException("original copy ended early")
                        dst.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        remaining -= n
                    }
                    check(src.read() == -1)
                    dst.flush()
                    if (dst is FileOutputStream && runCatching {
                        android.system.OsConstants.S_ISREG(android.system.Os.fstat(dst.fd).st_mode)
                    }.getOrDefault(false)) dst.fd.sync()
                }
            }
            val hash = ExportCache.hex(digest.digest())
            val verified = resolver.openInputStream(destination)?.use { cameraPayloadSha256(it, size) { true } }
            if (verified != hash || file.length() != size) throw IOException("original copy failed verification")
        }
    }
}

@Composable
internal fun CameraOriginalArchiveDialog(onClose: () -> Unit, onOpenInEditor: (Uri) -> Unit,
    onOpenRoll: ((Uri,List<CameraOriginalEntry>) -> Unit)? = null,
    initialBrowse:CameraArchiveBrowsePosition?=null,
    onOpenRollWithPosition:((Uri,List<CameraOriginalEntry>,CameraArchiveBrowsePosition)->Unit)?=null,
) {
    var nightVault by rememberSaveable{mutableStateOf(false)}
    var recoveryOpen by rememberSaveable{mutableStateOf(false)}
    val recoveryFiles by CameraStagedRecoveryRuntime.catalog.entries.collectAsStateWithLifecycle()
    val app = LocalContext.current.applicationContext
    val worker = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    val archive by produceState<CameraArchive?>(null, app,revision) {
        value = withContext(ProcessDispatchers.io) {
            val cc=currentCoroutineContext()
            CameraOriginalArchive.list(app){cc.ensureActive()}
        }
    }
    var pendingCopy by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingProject by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingBatch by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var pendingRestoreSelection by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val selectedSet=remember(selected){selected.toSet()}
    val batchWork by CameraProjectBatchRuntime.state.collectAsStateWithLifecycle()
    val batchRunning=batchWork as? CameraProjectBatchWork.Running
    val batchFinished=batchWork as? CameraProjectBatchWork.Finished
    val batchRestoring=batchWork as? CameraProjectBatchWork.Restoring
    val restoreFinished=batchWork as? CameraProjectBatchWork.RestoreFinished
    var format by rememberSaveable { mutableStateOf(initialBrowse?.format?.takeIf{it in setOf("ALL","RAW","JPEG")} ?: "ALL") }
    // Search terms are session-only, including after restoration.
    var query by remember { mutableStateOf(initialBrowse?.query?.take(120).orEmpty()) }
    var showDetails by rememberSaveable { mutableStateOf(initialBrowse?.showDetails==true) }
    var copying by remember { mutableStateOf(false) }
    var projectBusy by remember { mutableStateOf(false) }
    val busy=copying||projectBusy||batchRunning!=null||batchRestoring!=null
    val awaiting=pendingCopy!=null||pendingProject!=null||pendingBatch!=null||pendingRestoreSelection
    var status by remember { mutableStateOf<Int?>(null) }
    var lastRestored by rememberSaveable { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val source = pendingCopy?.let(Uri::parse)
        pendingCopy = null
        if (target != null && source != null) {
            copying = true; status = null
            worker.launch {
                try {
                    withContext(ProcessDispatchers.io) {
                        CameraOriginalArchive.copyToNewDocument(app, source, target)
                    }
                    status = R.string.camera_archive_copy_done
                } catch (cancelled:CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    Diag.w("camera original copy failed: ${failure.javaClass.simpleName}")
                    status = R.string.camera_archive_copy_failed
                } finally { copying = false }
            }
        }
    }
    val exportProject=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val source=pendingProject?.let(Uri::parse)
        pendingProject=null
        if(target!=null&&source!=null) {
            projectBusy=true;status=null
            worker.launch {
                try {
                    val state=withContext(ProcessDispatchers.io) {
                        CameraPortableProject.export(app,source,target) { isActive }
                    }
                    status=if(state==CameraProjectCodec.RecipeState.ORIGINAL_ONLY)
                        R.string.camera_project_export_original_only else R.string.camera_project_export_done
                } catch(cancelled:CancellationException) { throw cancelled }
                catch(failure:Exception) {
                    Diag.w("camera project export failed: ${failure.javaClass.simpleName}")
                    status=R.string.camera_project_export_failed
                } finally { projectBusy=false }
            }
        }
    }
    val batchFolder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){tree->
        val snapshot=pendingBatch?.map(Uri::parse).orEmpty()
        pendingBatch=null
        if(tree!=null&&snapshot.isNotEmpty()){
            if(CameraProjectBatchRuntime.start(app,snapshot,tree)){
                selected=arrayListOf();selecting=false
            }else status=R.string.camera_batch_start_failed
        }
    }
    fun chooseBatch(uris:List<Uri>){
        if(busy||awaiting||uris.isEmpty()||uris.size>CameraProjectBatchBackup.MAX_ITEMS)return
        pendingBatch=ArrayList(uris.map(Uri::toString))
        runCatching{batchFolder.launch(null)}.onFailure{
            pendingBatch=null;status=R.string.camera_batch_start_failed
        }
    }
    val importProject=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { document ->
        if(document!=null) {
            projectBusy=true;status=null
            worker.launch {
                try {
                    val restored=withContext(ProcessDispatchers.io) {
                        CameraPortableProject.restore(app,document,isCurrent={isActive})
                    }
                    lastRestored=restored.toString()
                    revision++;format="ALL";query="";selected=arrayListOf();selecting=false
                    status=R.string.camera_project_import_done
                } catch(cancelled:CancellationException) { throw cancelled }
                catch(failure:Exception) {
                    Diag.w("camera project import failed: ${failure.javaClass.simpleName}")
                    status=R.string.camera_project_import_failed
                } finally { projectBusy=false }
            }
        }
    }
    val importMultiple=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){documents->
        pendingRestoreSelection=false
        val frozen=documents.distinct()
        if(frozen.isNotEmpty()){
            if(frozen.size>CameraProjectBatchRestore.MAX_ITEMS)status=R.string.camera_restore_limit
            else if(CameraProjectBatchRuntime.startRestore(app,frozen)){
                selecting=false;selected=arrayListOf();lastRestored=null;status=null
            }else status=R.string.camera_restore_start_failed
        }
    }
    fun chooseRestore(){
        if(busy||awaiting)return
        pendingRestoreSelection=true
        runCatching{importMultiple.launch(arrayOf("*/*"))}.onFailure{
            pendingRestoreSelection=false;status=R.string.camera_restore_start_failed
        }
    }
    fun closeRestore(work:CameraProjectBatchWork.RestoreFinished){
        CameraProjectBatchRuntime.acknowledge(work.id)
        revision++;format="ALL";query="";selected=arrayListOf();selecting=false
    }
    val archiveListState=androidx.compose.foundation.lazy.rememberLazyListState()
    var restorePosition by remember{mutableStateOf(initialBrowse)}
    if(recoveryOpen){
        CameraStagingRecoveryDialog(onClose={recoveryOpen=false;revision++})
        return
    }
    if(nightVault){
        com.argentroom.app.camera.night.NightBurstArchiveDialog(onClose={nightVault=false;revision++},
            onOpenEditor={source->nightVault=false;onOpenInEditor(source)})
        return
    }
    Dialog(onDismissRequest = {
        if(!busy&&!awaiting){
            if(batchFinished!=null)CameraProjectBatchRuntime.acknowledge(batchFinished.id)
            else if(restoreFinished!=null)closeRestore(restoreFinished)
            else onClose()
        }
    }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(14.dp).widthIn(max = 520.dp).fillMaxWidth()
                .heightIn(max = 620.dp).clip(RoundedCornerShape(24.dp)).background(SpStyle.canvas).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if(batchRunning!=null){
                CameraBatchProjectProgressPanel(batchRunning)
                return@Column
            }
            if(batchFinished!=null){
                CameraBatchProjectResultPanel(batchFinished,::chooseBatch,awaiting){
                    CameraProjectBatchRuntime.acknowledge(batchFinished.id)
                    revision++
                }
                status?.let { Text(stringResource(it),style=SpDesign.label,color=SpStyle.primary) }
                return@Column
            }
            if(batchRestoring!=null){
                CameraBatchRestoreProgressPanel(batchRestoring)
                return@Column
            }
            if(restoreFinished!=null){
                CameraBatchRestoreResultPanel(restoreFinished,awaiting,::chooseRestore,
                    onOpen={source->closeRestore(restoreFinished);onOpenInEditor(source)},
                    back={closeRestore(restoreFinished)})
                status?.let{Text(stringResource(it),style=SpDesign.label,color=SpStyle.primary)}
                return@Column
            }
            Text(stringResource(R.string.camera_archive_title), style = SpDesign.panelTitle, color = SpStyle.primary)
            val known=archive
            val shown=remember(known,format,query){known?.let{filterCameraOriginals(it.originals,format,query)}.orEmpty()}
            // Restore AFTER the real asynchronous archive listing exists. A
            // LazyListState initialized to a large index before the loading
            // header would be clamped to the wrong row.
            LaunchedEffect(known,restorePosition){
                val saved=restorePosition?:return@LaunchedEffect
                if(known==null)return@LaunchedEffect
                val keys=buildList{
                    add("archive.header");add("archive.size")
                    if(known.originals.isNotEmpty()){add("archive.format");add("archive.search")}
                    if(shown.isEmpty())add("archive.empty")
                    else addAll(shown.map{it.uri.toString()})
                }
                val (index,offset)=saved.restoredItem(keys)
                androidx.compose.runtime.withFrameNanos{}
                archiveListState.scrollToItem(index,offset)
                restorePosition=null
            }
            LazyColumn(Modifier.weight(1f,fill=false).fillMaxWidth().testTag("camera.archive.list"),
                state=archiveListState,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                item(key="archive.header") {
                    ArchiveAction(R.string.camera_project_import,!busy&&!awaiting,Modifier.fillMaxWidth()) {
                        runCatching { importProject.launch(arrayOf("*/*")) }.onFailure {
                            status=R.string.camera_project_import_failed
                        }
                    }
                    ArchiveAction(R.string.camera_restore_many,!busy&&!awaiting,Modifier.fillMaxWidth(),onClick=::chooseRestore)
                    ArchiveAction(R.string.camera_night_archive_title,!busy&&!awaiting,Modifier.fillMaxWidth()){nightVault=true}
                    ArchiveTextAction(stringResource(R.string.camera_recovery_entry,recoveryFiles.size),!busy&&!awaiting,
                        Modifier.fillMaxWidth().testTag("camera.archive.recovery")){recoveryOpen=true}
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.camera_archive_reminder),style=SpDesign.help,color=SpStyle.secondaryText)
                    TextButton(onClick={showDetails=!showDetails},modifier=Modifier.fillMaxWidth().testTag("camera.archive.about")){
                        Text(stringResource(if(showDetails)R.string.camera_archive_hide_details else R.string.camera_archive_details),
                            style=SpDesign.label,color=SpStyle.accent)
                    }
                    if(showDetails){
                        Text(stringResource(R.string.camera_archive_privacy),style=SpDesign.help,color=SpStyle.secondaryText)
                        Text(stringResource(R.string.camera_project_scope),style=SpDesign.help,color=SpStyle.secondaryText)
                    }
                }
                if(known==null) item(key="archive.loading") { Text(stringResource(R.string.editor_loading),style=SpDesign.label,color=SpStyle.secondaryText) }
                else {
                    item(key="archive.size") {
                        Text(stringResource(R.string.camera_archive_size,known.originals.size,
                            android.text.format.Formatter.formatFileSize(app,known.bytes),
                            android.text.format.Formatter.formatFileSize(app,known.freeBytes)),
                            style=SpDesign.label,color=SpStyle.accent)
                    }
                    if(known.originals.isNotEmpty()) item(key="archive.format") {
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            for((kind,label) in listOf("ALL" to R.string.camera_archive_all,"RAW" to R.string.camera_archive_raw,"JPEG" to R.string.camera_archive_jpeg)) {
                                ArchiveAction(label,!busy&&!awaiting,Modifier.weight(1f).testTag("camera.archive.format."+kind),selected=kind==format) {
                                    if(format!=kind){restorePosition=null;format=kind;selected=arrayListOf()}
                                }
                            }
                        }
                    }
                    if(known.originals.isNotEmpty())item(key="archive.search"){
                        OutlinedTextField(query,{restorePosition=null;query=it.take(120);selected=arrayListOf()},singleLine=true,enabled=!busy&&!awaiting,
                            label={Text(stringResource(R.string.camera_archive_search),maxLines=1,overflow=TextOverflow.Ellipsis)},
                            placeholder={Text(stringResource(R.string.camera_archive_search_example),maxLines=1,overflow=TextOverflow.Ellipsis)},
                            modifier=Modifier.fillMaxWidth().testTag("camera.archive.query"),
                            trailingIcon={if(query.isNotEmpty())SpChromeButton(stringResource(R.string.sp_clear_search),SpGlyph.CLOSE){restorePosition=null;query="";selected=arrayListOf()}})
                        Text(stringResource(R.string.camera_archive_results,shown.size,known.originals.size),
                            style=SpDesign.caption,color=SpStyle.secondaryText)
                        if(!selecting)ArchiveAction(R.string.camera_batch_enter_selection,!busy&&!awaiting&&shown.isNotEmpty(),
                            Modifier.fillMaxWidth()){
                            selecting=true;selected=arrayListOf()
                        }else{
                            Text(stringResource(R.string.camera_batch_selection_count,selected.size,CameraProjectBatchBackup.MAX_ITEMS),
                                style=SpDesign.label,color=SpStyle.accent)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                ArchiveTextAction(stringResource(if(shown.size>CameraProjectBatchBackup.MAX_ITEMS)
                                    R.string.camera_batch_select_first else R.string.camera_batch_select_all,
                                    minOf(shown.size,CameraProjectBatchBackup.MAX_ITEMS)),
                                    !busy&&!awaiting&&shown.isNotEmpty(),Modifier.weight(1f)){
                                    selected=ArrayList(shown.take(CameraProjectBatchBackup.MAX_ITEMS).map{it.uri.toString()})
                                }
                                ArchiveAction(R.string.camera_batch_exit_selection,!busy&&!awaiting,Modifier.weight(1f)){
                                    selecting=false;selected=arrayListOf()
                                }
                            }
                        }
                    }
                    if(shown.isEmpty()) item(key="archive.empty") { Text(stringResource(if(known.originals.isEmpty())R.string.camera_archive_empty
                        else R.string.camera_archive_no_match),style=SpDesign.label,color=SpStyle.secondaryText) }
                    items(shown,key={it.uri.toString()}) { original ->
                        val chosen=original.uri.toString() in selectedSet
                        val enabled=!busy&&!awaiting&&(chosen||selected.size<CameraProjectBatchBackup.MAX_ITEMS)
                        val currentEdit=!selecting&&initialBrowse?.openedUri==original.uri.toString()
                        val editLabel=if(currentEdit)stringResource(R.string.camera_archive_current_edit)else ""
                        Column(Modifier.fillMaxWidth().testTag("camera.archive.original."+original.name)
                            .clip(RoundedCornerShape(14.dp)).background(SpStyle.well)
                            .then(if(currentEdit)Modifier.border(1.dp,SpStyle.accent,RoundedCornerShape(14.dp))
                                .semantics{stateDescription=editLabel}else Modifier).then(if(selecting)Modifier.toggleable(value=chosen,
                                enabled=enabled,role=Role.Checkbox,onValueChange={checked->
                                    val next=selected.toMutableList()
                                    if(checked&&next.size<CameraProjectBatchBackup.MAX_ITEMS)next.add(original.uri.toString())
                                    else if(!checked)next.remove(original.uri.toString())
                                    selected=ArrayList(next.distinct())
                                }) else Modifier).padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            if(selecting)Row(verticalAlignment=Alignment.CenterVertically){
                                Checkbox(checked=chosen,onCheckedChange=null,enabled=enabled)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.camera_batch_pick_original),style=SpDesign.caption,color=SpStyle.secondaryText)
                            }
                            CameraArchiveContact(original)
                            Text(original.name,style=SpDesign.caption,color=SpStyle.secondaryText,maxLines=2,overflow=TextOverflow.Ellipsis)
                            if(!selecting)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                ArchiveAction(R.string.camera_proof_edit,!busy,Modifier.weight(1f)) {
                                    if(onOpenRollWithPosition!=null){
                                        val first=archiveListState.layoutInfo.visibleItemsInfo.firstOrNull{
                                            it.index==archiveListState.firstVisibleItemIndex
                                        }?.key as? String
                                        onOpenRollWithPosition(original.uri,shown,CameraArchiveBrowsePosition(
                                            format,query,first,archiveListState.firstVisibleItemScrollOffset,original.uri.toString(),showDetails))
                                    }else if(onOpenRoll!=null) onOpenRoll(original.uri,shown) else onOpenInEditor(original.uri)
                                }
                                ArchiveAction(R.string.camera_archive_copy,!busy&&!awaiting,Modifier.weight(1f)) {
                                    pendingCopy=original.uri.toString()
                                    runCatching { save.launch(original.name) }.onFailure {
                                        pendingCopy=null;status=R.string.camera_archive_copy_failed
                                    }
                                }
                            }
                            if(!selecting)ArchiveAction(R.string.camera_project_export,!busy&&!awaiting,Modifier.fillMaxWidth()) {
                                pendingProject=original.uri.toString()
                                runCatching { exportProject.launch(original.name.substringBeforeLast('.')+".argentroom") }.onFailure {
                                    pendingProject=null;status=R.string.camera_project_export_failed
                                }
                            }
                        }
                    }
                }
            }
            if(copying) Text(stringResource(R.string.camera_archive_copying),style=SpDesign.label,color=SpStyle.accent)
            if(projectBusy) Text(stringResource(R.string.camera_project_busy),style=SpDesign.label,color=SpStyle.accent)
            status?.let { Text(stringResource(it),style=SpDesign.label,color=SpStyle.primary) }
            lastRestored?.let { restored ->
                ArchiveAction(R.string.camera_project_open_restored,!busy,Modifier.fillMaxWidth()) {
                    onOpenInEditor(Uri.parse(restored))
                }
            }
            if(selecting){
                ArchiveTextAction(stringResource(R.string.camera_batch_backup_selected,selected.size),
                    !busy&&!awaiting&&selected.isNotEmpty(),Modifier.fillMaxWidth()){
                    // Preserve the visible archive order, not the tap order.
                    chooseBatch(shown.filter{it.uri.toString() in selectedSet}.map{it.uri})
                }
                Text(stringResource(R.string.camera_batch_fresh_folder),style=SpDesign.caption,color=SpStyle.secondaryText)
            }
            ArchiveAction(R.string.spcam_back, !busy&&!awaiting, Modifier.fillMaxWidth(), onClick=onClose)
        }
    }
}

@Composable
internal fun ArchiveAction(label:Int,enabled:Boolean,modifier:Modifier,selected:Boolean=false,onClick:()->Unit)=
    ArchiveTextAction(stringResource(label),enabled,modifier,selected,onClick)

@Composable
internal fun ArchiveTextAction(text:String,enabled:Boolean,modifier:Modifier,selected:Boolean=false,onClick:()->Unit){
    Box(modifier.heightIn(min = SpDesign.hitSize).clip(RoundedCornerShape(12.dp))
        .background(if(selected) SpStyle.accent else SpStyle.ink.copy(alpha = .5f)).spPressable(enabled = enabled, onClick = onClick)
        .then(if(selected) Modifier.semantics { this.selected=true } else Modifier)
        .padding(7.dp), contentAlignment = Alignment.Center) {
        val tint=if(selected) SpStyle.ink else SpStyle.primary
        Text(text,style=SpDesign.label,color=tint.copy(alpha=if(enabled)1f else .45f))
    }
}

private data class ArchiveVisibleContact(val bitmap:Bitmap,val label:Int)

/** The list's visible contact image is bounded by the existing shared thumbnail
 * cache and its three-worker permit budget. If the RAW has no camera JPEG,
 * only an already captured, receipt-bound historical contact proof is allowed.
 * Otherwise a placeholder; never run a full RAW development or use the print. */
@Composable
private fun CameraArchiveContact(original:CameraOriginalEntry){
    val app=LocalContext.current.applicationContext
    val frame=remember(original){original.browseFrame()}
    val directLabel=if(original.raw)R.string.camera_archive_raw_preview else R.string.camera_archive_jpeg_preview
    val thumb=rememberSpLoadedValue(frame,
        cached={key->LibraryThumbnails.cached(key)?.let{ArchiveVisibleContact(it,directLabel)}},
        load={key->
            LibraryThumbnails.load(app,key,thumbnailLane)?.let{ArchiveVisibleContact(it,directLabel)}
                ?:if(original.raw)withContext(thumbnailLane){
                    val cc=currentCoroutineContext()
                    CameraArchiveContactStore.read(app,Uri.parse(key.uri)){cc.ensureActive()}?.let{
                        ArchiveVisibleContact(it.bitmap,if(it.kind==ArchiveContactKind.RAW_PROOF)
                            R.string.camera_archive_linear_proof else R.string.camera_archive_companion_proof)
                    }
                }else null
        })
    val image=remember(thumb?.bitmap){thumb?.bitmap?.asImageBitmap()}
    val sourceLabel=stringResource(thumb?.label?:directLabel)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Box(Modifier.size(width=84.dp,height=96.dp).clip(RoundedCornerShape(10.dp))
            .background(SpStyle.ink),contentAlignment=Alignment.Center){
            if(image!=null)Image(image,null,Modifier.fillMaxSize().padding(3.dp),contentScale=ContentScale.Fit)
            else SpGlyphIcon(SpGlyph.PHOTO,SpStyle.secondaryText,Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(stringResource(if(original.raw)R.string.camera_archive_raw else R.string.camera_archive_jpeg),
                style=SpDesign.label,color=if(original.raw)SpStyle.accent else SpStyle.primary)
            Text(original.shutter,style=SpDesign.label,color=SpStyle.primary)
            Text(android.text.format.Formatter.formatFileSize(LocalContext.current,original.bytes),
                style=SpDesign.caption,color=SpStyle.secondaryText)
            Text(if(image!=null)sourceLabel else stringResource(R.string.camera_archive_thumb_placeholder),
                style=SpDesign.caption,color=SpStyle.secondaryText)
        }
    }
}

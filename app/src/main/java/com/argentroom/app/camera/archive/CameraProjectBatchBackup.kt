// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.EXPORT_BRAND
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException

internal enum class CameraBatchProjectState{
    VERIFIED_EDITED,VERIFIED_RESET,VERIFIED_ORIGINAL_ONLY,
    SOURCE_FAILED,DESTINATION_FAILED,CANCELLED,NOT_STARTED,UNKNOWN;
    val verified get()=this==VERIFIED_EDITED||this==VERIFIED_RESET||this==VERIFIED_ORIGINAL_ONLY
}
internal enum class CameraBatchStop{NONE,CANCELLED,DESTINATION_UNAVAILABLE,DESTINATION_ERROR}
internal data class CameraBatchProjectItem(
    val original:Uri,val name:String,val state:CameraBatchProjectState,
    val finalName:String?=null,val destination:Uri?=null,val possibleIncompleteFile:Boolean=false,
)
internal data class CameraBatchProjectResult(
    val folderName:String?,val folderUri:Uri?,val items:List<CameraBatchProjectItem>,val stop:CameraBatchStop,
    val uncertainFolder:Boolean=false,
){
    val verifiedCount get()=items.count{it.state.verified}
    val failedCount get()=items.count{it.state==CameraBatchProjectState.SOURCE_FAILED||it.state==CameraBatchProjectState.DESTINATION_FAILED}
    val cancelledCount get()=items.count{it.state==CameraBatchProjectState.CANCELLED}
    val notStartedCount get()=items.count{it.state==CameraBatchProjectState.NOT_STARTED}
    val unknownCount get()=items.count{it.state==CameraBatchProjectState.UNKNOWN}
    val retryOriginals get()=items.filter{!it.state.verified&&it.state!=CameraBatchProjectState.UNKNOWN}.map{it.original}
}
internal data class CameraBatchProjectProgress(
    val itemNumber:Int,val total:Int,val verified:Int,val name:String?=null,
    val io:CameraProjectIoProgress?=null,
)

private fun ensureCurrent(current:()->Boolean){if(!current())throw CancellationException("project batch cancelled")}
private class UnverifiedDestination(message:String,val possibleResidue:Boolean=false):IOException(message)

/**
 * A serial, user-initiated backup into a NEW directory in a SAF tree. Each
 * project contains the original plus that source's existing saved edit (or
 * explicitly records reset/original-only). Only complete final files whose
 * exact container SHA is read back count as verified. No multi-RAW array or
 * local intermediary is created. Failure/cancellation never removes a
 * retained negative or any previously existing destination document.
 */
internal object CameraProjectBatchBackup{
    const val MAX_ITEMS=256

    fun run(context:Context,selected:List<Uri>,tree:Uri,current:()->Boolean={true},
        progress:(CameraBatchProjectProgress)->Unit={}):CameraBatchProjectResult{
        val app=context.applicationContext
        require(selected.isNotEmpty()&&selected.size<=MAX_ITEMS&&selected.distinct().size==selected.size)
        fun name(uri:Uri)=uri.lastPathSegment.orEmpty().take(128)
        fun notStarted(from:Int)=selected.drop(from).map{
            CameraBatchProjectItem(it,name(it),CameraBatchProjectState.NOT_STARTED)
        }
        fun emit(value:CameraBatchProjectProgress){runCatching{progress(value)}}
        if(!current())return CameraBatchProjectResult(null,null,notStarted(0),CameraBatchStop.CANCELLED)
        emit(CameraBatchProjectProgress(0,selected.size,0))
        val folder=try{
            SafProjectBackupFolder.create(app,tree,current)
        }catch(cancelled:CancellationException){
            return CameraBatchProjectResult(null,null,notStarted(0),CameraBatchStop.CANCELLED,true)
        }catch(failure:Exception){
            Diag.w("camera project batch folder unavailable: ${failure.javaClass.simpleName}")
            return CameraBatchProjectResult(null,null,notStarted(0),
                if(current())CameraBatchStop.DESTINATION_UNAVAILABLE else CameraBatchStop.CANCELLED,
                (failure as? UnverifiedDestination)?.possibleResidue==true)
        }
        val results=mutableListOf<CameraBatchProjectItem>()
        var verifiedCount=0
        var stop=CameraBatchStop.NONE
        for((index,original) in selected.withIndex()){
            if(!current()){stop=CameraBatchStop.CANCELLED;break}
            val originalName=name(original)
            if(!SpCameraStorage.isRetainedOriginal(app,original)){
                results+=CameraBatchProjectItem(original,originalName,CameraBatchProjectState.SOURCE_FAILED)
                emit(CameraBatchProjectProgress(index+1,selected.size,verifiedCount,originalName))
                continue
            }
            val finalName=originalName+".argentroom" // preserve .dng/.jpg identity on same-shutter pairs
            var owned:OwnedProjectDocument?=null
            var stage=CameraProjectIoStage.PREPARE
            var lastEmit=0L
            var lastStage:CameraProjectIoStage?=null
            var destinationStarted=false
            fun report(p:CameraProjectIoProgress){
                stage=p.stage
                val now=System.nanoTime()
                if(lastStage!=p.stage||p.total>0L&&p.bytes==p.total||now-lastEmit>=100_000_000L){
                    lastEmit=now;lastStage=p.stage
                    emit(CameraBatchProjectProgress(index+1,selected.size,verifiedCount,originalName,p))
                }
            }
            try{
                ensureCurrent(current)
                report(CameraProjectIoProgress(CameraProjectIoStage.PREPARE))
                val length=File(SpCameraStorage.directory(app),originalName).length()
                if(length !in 1..CameraProjectCodec.SOURCE_LIMIT)throw IOException("original outside project limit")
                destinationStarted=true
                owned=folder.createPartial(finalName,current)
                destinationStarted=false // subsequent PREPARE/HASH failures belong to source
                val doc=checkNotNull(owned)
                val output=CameraPortableProject.exportVerified(app,original,doc.uri,current,
                    finalizeDestination={
                        check(it==doc.uri)
                        folder.finish(doc,finalName,current)
                    },progress=::report)
                val state=when(output.verified.manifest.edit.state){
                    CameraProjectCodec.RecipeState.EDITED->CameraBatchProjectState.VERIFIED_EDITED
                    CameraProjectCodec.RecipeState.RESET->CameraBatchProjectState.VERIFIED_RESET
                    CameraProjectCodec.RecipeState.ORIGINAL_ONLY->CameraBatchProjectState.VERIFIED_ORIGINAL_ONLY
                }
                results+=CameraBatchProjectItem(original,originalName,state,doc.name,output.destination)
                verifiedCount++
                emit(CameraBatchProjectProgress(index+1,selected.size,verifiedCount,originalName))
            }catch(failure:Exception){
                // Cleanup is blocking and intentionally does not consult our
                // cancellation flag. Never delete any ID we have not proven
                // newly created inside this run's fresh directory.
                val residue=(owned?.let{!folder.discard(it)}?:false)||
                    (failure as? UnverifiedDestination)?.possibleResidue==true
                val cancelled=failure is CancellationException||!current()
                val destinationFailure=destinationStarted||stage==CameraProjectIoStage.WRITE_CONTAINER||
                    stage==CameraProjectIoStage.FINALIZE_NAME||stage==CameraProjectIoStage.VERIFY_CONTAINER||residue
                val state=when{
                    cancelled->CameraBatchProjectState.CANCELLED
                    destinationFailure->CameraBatchProjectState.DESTINATION_FAILED
                    else->CameraBatchProjectState.SOURCE_FAILED
                }
                results+=CameraBatchProjectItem(original,originalName,state,
                    owned?.name?.takeIf{residue},possibleIncompleteFile=residue)
                Diag.w("camera project batch item stopped: ${failure.javaClass.simpleName}")
                emit(CameraBatchProjectProgress(index+1,selected.size,verifiedCount,originalName))
                if(cancelled){stop=CameraBatchStop.CANCELLED;break}
                // A broken destination (including actual no-space/write
                // failure) must not create more partial documents.
                if(destinationFailure){stop=CameraBatchStop.DESTINATION_ERROR;break}
            }catch(memory:OutOfMemoryError){
                val residue=owned?.let{!folder.discard(it)}?:false
                results+=CameraBatchProjectItem(original,originalName,CameraBatchProjectState.DESTINATION_FAILED,
                    owned?.name?.takeIf{residue},possibleIncompleteFile=residue)
                stop=CameraBatchStop.DESTINATION_ERROR;break
            }
        }
        results+=notStarted(results.size)
        return CameraBatchProjectResult(folder.name,folder.uri,results.toList(),stop)
    }
}

private data class SafProjectInfo(val id:String,val name:String,val mime:String,val flags:Long,val size:Long?)
private data class OwnedProjectDocument(var uri:Uri,var id:String,var name:String,var uncertain:Boolean=false)

/** SAF tree scoping is checked on every newly returned document URI. Document
 * IDs are opaque; never interpret them as file paths or trust a name alone. */
private class ProjectBackupTree(private val app:Context,val tree:Uri){
    val resolver:ContentResolver=app.contentResolver
    val rootId:String
    val root:Uri
    init{
        require(tree.scheme=="content"&&tree.authority!=null&&
            tree.authority!=SpCameraStorage.authority(app)&&DocumentsContract.isTreeUri(tree))
        rootId=DocumentsContract.getTreeDocumentId(tree)
        require(rootId.isNotEmpty()&&rootId.length<=4096)
        root=DocumentsContract.buildDocumentUriUsingTree(tree,rootId)
    }
    fun scopedId(uri:Uri):String{
        require(uri.scheme=="content"&&uri.authority==tree.authority&&DocumentsContract.isTreeUri(uri)&&
            DocumentsContract.getTreeDocumentId(uri)==rootId)
        return DocumentsContract.getDocumentId(uri).also{require(it.isNotEmpty()&&it.length<=4096)}
    }
    fun info(uri:Uri):SafProjectInfo?{
        val expected=scopedId(uri)
        val columns=arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS,Document.COLUMN_SIZE)
        return resolver.query(uri,columns,null,null,null)?.use{c->
            if(!c.moveToFirst())return@use null
            val id=c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID))
            val name=c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))
            val mime=c.getString(c.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE))
            val flags=c.getLong(c.getColumnIndexOrThrow(Document.COLUMN_FLAGS))
            val sizeIndex=c.getColumnIndex(Document.COLUMN_SIZE)
            val size=if(sizeIndex<0||c.isNull(sizeIndex))null else c.getLong(sizeIndex)
            require(id==expected&&name!=null&&name.length<=512&&mime!=null&&!c.moveToNext())
            SafProjectInfo(id,name,mime,flags,size)
        }
    }
    fun children(parent:Uri,current:()->Boolean={true}):Map<String,String>{
        val id=scopedId(parent)
        val u=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id)
        val columns=arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME)
        val cursor=checkNotNull(resolver.query(u,columns,null,null,null)){"cannot list batch folder"}
        return cursor.use{c->
            val ids=linkedMapOf<String,String>()
            val idColumn=c.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val nameColumn=c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            while(c.moveToNext()){
                ensureCurrent(current)
                val child=c.getString(idColumn);val name=c.getString(nameColumn)
                require(child!=null&&child.isNotEmpty()&&child.length<=4096&&child!=id&&
                    name!=null&&name.length<=512&&ids.put(child,name)==null&&
                    ids.size<=CameraProjectBatchBackup.MAX_ITEMS+8)
            }
            ids.toMap()
        }
    }
}

private class SafProjectBackupFolder private constructor(private val tree:ProjectBackupTree,val uri:Uri,val name:String){
    private val id=tree.scopedId(uri)
    private val resolver=tree.resolver
    private val createdIds=mutableSetOf<String>()

    fun createPartial(finalName:String,current:()->Boolean):OwnedProjectDocument{
        ensureCurrent(current)
        require(finalName.length<=160&&finalName.endsWith(".argentroom"))
        val part=finalName+".part"
        val before=tree.children(uri,current)
        if(part in before.values||finalName in before.values)throw UnverifiedDestination("a destination name already exists")
        var requestIssued=false
        val returned=try{
            requestIssued=true
            checkNotNull(DocumentsContract.createDocument(resolver,uri,"application/octet-stream",part))
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){throw UnverifiedDestination("cannot create partial document",requestIssued)}
        val newId=try{tree.scopedId(returned)}catch(_:Exception){
            throw UnverifiedDestination("provider returned a document outside the selected tree",true)
        }
        if(newId==id||newId==tree.rootId||newId in before||newId in createdIds)
            throw UnverifiedDestination("provider returned an existing document")
        val doc=OwnedProjectDocument(returned,newId,part)
        createdIds+=newId
        try{
            val info=checkNotNull(tree.info(doc.uri))
            require(info.id==newId&&info.name==part&&info.mime!=Document.MIME_TYPE_DIR)
            val after=tree.children(uri,current)
            require(after[newId]==part&&after.values.count{it==part}==1)
            require(info.flags and Document.FLAG_SUPPORTS_WRITE.toLong()!=0L&&
                info.flags and Document.FLAG_SUPPORTS_RENAME.toLong()!=0L)
            // If a cloud provider cannot state a size, prove the fresh file
            // really is empty before opening a truncating output stream.
            require(if(info.size!=null)info.size==0L else
                resolver.openInputStream(doc.uri)?.use{it.read()==-1}==true)
            ensureCurrent(current)
            return doc
        }catch(failure:Exception){
            val leftover=!discard(doc)
            if(failure is CancellationException)throw UnverifiedDestination("cancelled after document creation",leftover)
            throw UnverifiedDestination("created document could not be safely finalized",leftover)
        }
    }

    fun finish(doc:OwnedProjectDocument,finalName:String,current:()->Boolean):Uri{
        ensureCurrent(current)
        val before=tree.children(uri,current)
        if(before[doc.id]!=doc.name||doc.id !in createdIds||finalName in before.values)
            throw UnverifiedDestination("final name is not free")
        // Once rename is attempted, a provider failure with an unknown new
        // ID may leave an output. Never delete a suspicious returned URI.
        doc.uncertain=true
        val returned=DocumentsContract.renameDocument(resolver,doc.uri,finalName)
            ?:throw UnverifiedDestination("destination refused final rename",true)
        val newId=tree.scopedId(returned)
        if(newId==id||newId==tree.rootId||(newId!=doc.id&&(newId in before||newId in createdIds)))
            throw UnverifiedDestination("rename returned an existing document",true)
        val info=checkNotNull(tree.info(returned))
        val after=tree.children(uri,current)
        require(info.name==finalName&&info.mime!=Document.MIME_TYPE_DIR&&after[newId]==finalName&&after.values.count{it==finalName}==1&&
            (newId==doc.id||doc.id !in after))
        createdIds+=newId
        doc.uri=returned;doc.id=newId;doc.name=finalName;doc.uncertain=false
        return returned
    }

    /** Delete only the exact new document still in our created folder and
     * with its known name. Missing/unknown rename results cannot authorize
     * deletion of an existing external file. */
    fun discard(doc:OwnedProjectDocument):Boolean=runCatching{
        if(doc.id !in createdIds||tree.scopedId(doc.uri)!=doc.id)return@runCatching false
        val children=tree.children(uri)
        if(doc.id !in children)return@runCatching !doc.uncertain&&tree.info(doc.uri)==null
        if(children[doc.id]!=doc.name)return@runCatching false
        val info=tree.info(doc.uri)?:return@runCatching false
        if(info.name!=doc.name||info.mime==Document.MIME_TYPE_DIR||
            info.flags and Document.FLAG_SUPPORTS_DELETE.toLong()==0L)return@runCatching false
        DocumentsContract.deleteDocument(resolver,doc.uri)&&doc.id !in tree.children(uri)&&!doc.uncertain
    }.getOrDefault(false)

    companion object{
        fun create(app:Context,treeUri:Uri,current:()->Boolean):SafProjectBackupFolder{
            ensureCurrent(current)
            val tree=ProjectBackupTree(app,treeUri)
            val info=checkNotNull(tree.info(tree.root)){"selected folder unavailable"}
            require(info.mime==Document.MIME_TYPE_DIR&&info.flags and Document.FLAG_DIR_SUPPORTS_CREATE.toLong()!=0L)
            val stamp=SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).format(Date())
            val requested="Argentroom-Projects-$stamp-${UUID.randomUUID().toString().take(8)}"
            ensureCurrent(current)
            val returned=try{checkNotNull(DocumentsContract.createDocument(tree.resolver,tree.root,Document.MIME_TYPE_DIR,requested))}
                catch(_:Exception){throw UnverifiedDestination("could not create a unique batch folder",true)}
            try{
                val id=tree.scopedId(returned)
                val directory=checkNotNull(tree.info(returned))
                require(id!=tree.rootId&&directory.name==requested&&directory.mime==Document.MIME_TYPE_DIR&&
                    directory.flags and Document.FLAG_DIR_SUPPORTS_CREATE.toLong()!=0L&&tree.children(returned,current).isEmpty())
                ensureCurrent(current)
                return SafProjectBackupFolder(tree,returned,directory.name)
            }catch(_:Exception){throw UnverifiedDestination("created folder could not be safely verified",true)}
        }
    }
}

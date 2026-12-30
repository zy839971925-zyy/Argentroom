// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/** Local filesystem-backed SAF protocol fixture. The application uses real
 * DocumentsContract/ContentResolver calls and ParcelFileDescriptors. No
 * pretend output stream or replacement project codec is used. The host
 * provider deliberately supports normal ID-changing rename and failures;
 * physical Android DocumentsUI / OEM cloud providers remain device tests. */
internal class BatchProjectDocuments(private val app:Context):ContentProvider(){
    data class Node(val id:String,val parent:String?,var name:String,val mime:String,val file:File?)
    val authority="com.argentroom.test.batch.documents"
    val tree:Uri=DocumentsContract.buildTreeDocumentUri(authority,"root")
    private val storage=File(app.filesDir,"batch-saf-fixture").apply{mkdirs()}
    private val nodes=linkedMapOf("root" to Node("root",null,"Chosen folder",Document.MIME_TYPE_DIR,null))
    private var sequence=0
    var createFiles=0;var writeFiles=0;var renameFiles=0
    var failWriteOrdinal:Int?=null
    var corruptFinalOrdinal:Int?=null
    var existingCreateOrdinal:Int?=null
    var existingRenameOrdinal:Int?=null
    var denyRename=false
    var denyDelete=false
    var denyRoot=false
    var holdFirstWrite:CountDownLatch?=null
    val enteredFirstWrite=CountDownLatch(1)
    var holdRead:CountDownLatch?=null
    var holdReadId:String?=null
    val enteredRead=CountDownLatch(1)
    val reads=mutableMapOf<String,Int>()
    var onRead:((Node,Int)->Unit)?=null
    val prior=add("root","preexisting.argentroom","application/octet-stream").also{
        it.file!!.writeText("Existing user document")
    }
    private fun add(parent:String,name:String,mime:String):Node{
        val id="id-${++sequence}"
        val file=if(mime==Document.MIME_TYPE_DIR)null else File(storage,id).apply{createNewFile()}
        return Node(id,parent,name,mime,file).also{nodes[id]=it}
    }
    private fun rootId(uri:Uri)=DocumentsContract.getDocumentId(uri)
    fun uri(id:String)=DocumentsContract.buildDocumentUriUsingTree(tree,id)
    fun node(uri:Uri)=nodes[DocumentsContract.getDocumentId(uri)]
    fun children(parent:Uri)=nodes.values.filter{it.parent==rootId(parent)}
    fun install(){
        attachInfo(app,ProviderInfo().apply{authority=this@BatchProjectDocuments.authority;grantUriPermissions=true})
        ShadowContentResolver.registerProviderInternal(authority,this)
    }
    override fun onCreate()=true
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
        val id=rootId(uri)
        if(denyRoot&&id=="root")throw SecurityException("no selected folder grant")
        val columns=projection?.map{it}?.toTypedArray()?:arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS,Document.COLUMN_SIZE)
        val result=MatrixCursor(columns)
        val rows=if(uri.lastPathSegment=="children")nodes.values.filter{it.parent==id}else listOfNotNull(nodes[id])
        for(row in rows){
            val flags=if(row.mime==Document.MIME_TYPE_DIR)Document.FLAG_DIR_SUPPORTS_CREATE else
                Document.FLAG_SUPPORTS_WRITE or (if(denyRename)0 else Document.FLAG_SUPPORTS_RENAME) or
                    (if(denyDelete)0 else Document.FLAG_SUPPORTS_DELETE)
            result.addRow(columns.map{column->when(column){
                Document.COLUMN_DOCUMENT_ID->row.id
                Document.COLUMN_DISPLAY_NAME->row.name
                Document.COLUMN_MIME_TYPE->row.mime
                Document.COLUMN_FLAGS->flags
                Document.COLUMN_SIZE->row.file?.length()
                else->null
            }})
        }
        return result
    }
    override fun getType(uri:Uri):String?=node(uri)?.mime
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
        val entry=node(uri)?:throw FileNotFoundException("unknown document")
        val file=entry.file?:throw FileNotFoundException("directory")
        if("w" in mode){
            writeFiles++
            if(writeFiles==1){enteredFirstWrite.countDown();holdFirstWrite?.let{check(it.await(12,TimeUnit.SECONDS))}}
            if(writeFiles==failWriteOrdinal)throw FileNotFoundException("No space left on destination")
        }else{
            reads[entry.id]=(reads[entry.id]?:0)+1
            onRead?.invoke(entry,checkNotNull(reads[entry.id]))
            if(entry.id==holdReadId){
                enteredRead.countDown();holdRead?.let{check(it.await(12,TimeUnit.SECONDS))}
            }
        }
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.parseMode(mode))
    }
    @Suppress("DEPRECATION")
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle?{
        val bundle=checkNotNull(extras)
        val request=checkNotNull(bundle.getParcelable<Uri>("uri"))
        val id=rootId(request)
        return when(method){
            "android:createDocument"->{
                val mime=checkNotNull(bundle.getString(Document.COLUMN_MIME_TYPE))
                val name=checkNotNull(bundle.getString(Document.COLUMN_DISPLAY_NAME))
                require(nodes[id]?.mime==Document.MIME_TYPE_DIR)
                val row=if(mime==Document.MIME_TYPE_DIR)add(id,name,mime)else{
                    createFiles++
                    if(createFiles==existingCreateOrdinal)
                        checkNotNull(nodes.values.firstOrNull{it.parent==id&&it.mime!=Document.MIME_TYPE_DIR})
                    else add(id,name,mime)
                }
                Bundle().apply{putParcelable("uri",uri(row.id))}
            }
            "android:renameDocument"->{
                require(!denyRename)
                val old=checkNotNull(nodes[id])
                val name=checkNotNull(bundle.getString(Document.COLUMN_DISPLAY_NAME))
                renameFiles++
                val replacement=if(renameFiles==existingRenameOrdinal)
                    checkNotNull(nodes.values.firstOrNull{it.parent==old.parent&&it.id!=old.id&&it.name.endsWith(".argentroom")})
                else {
                    val next=old.copy(id="id-${++sequence}",name=name)
                    nodes.remove(old.id);nodes[next.id]=next
                    if(renameFiles==corruptFinalOrdinal)next.file!!.writeText("truncated after rename")
                    next
                }
                Bundle().apply{putParcelable("uri",uri(replacement.id))}
            }
            "android:deleteDocument"->{
                require(!denyDelete)
                val row=checkNotNull(nodes[id])
                require(row.file!=null&&nodes.values.none{it.parent==id})
                row.file.delete();nodes.remove(id)
                Bundle()
            }
            else->throw UnsupportedOperationException(method)
        }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri=error("not a document contract call")
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=error("not a document contract call")
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=error("not a document contract call")
}

internal fun batchProjectOriginals(app:Context,real:Boolean=false):List<CameraOriginalEntry>{
    val a=SpCameraStorage.newCapture(app,1_745_000_000_000L)
    val jpg=archiveJpegFixture(app,a,ExifInterface.ORIENTATION_ROTATE_90)
    val dng=System.getenv("ARGENTROOM_BATCH_REAL_DNG")?.let(::File)
    if(real&&dng?.isFile==true)dng.copyTo(a.dng)else a.dng.writeBytes(ByteArray(240_000){(it%251).toByte()})
    val raw=checkNotNull(a.retainCompleted(true))
    val b=SpCameraStorage.newCapture(app,1_745_000_100_000L)
    archiveJpegFixture(app,b,ExifInterface.ORIENTATION_NORMAL)
    val rawUri=SpCameraStorage.uriFor(app,raw);val jpegUri=SpCameraStorage.uriFor(app,jpg)
    val key=checkNotNull(Recipes.keyFor(rawUri))
    val recipe=Presets.toJsonString(ParamsState().apply{
        filmProfile="kodak_vision3_500t";exposureCompensationEv=.6f;creativeWbTemp=13f
    })
    check(Recipes.saveJson(app,key,recipe,raw.name,90))
    Recipes.delete(app,checkNotNull(Recipes.keyFor(jpegUri)))
    val entries=CameraOriginalArchive.list(app).originals
    return listOf(entries.single{it.uri==rawUri},entries.single{it.uri==jpegUri},entries.single{it.uri!=rawUri&&it.uri!=jpegUri})
}
private fun originalFile(app:Context,uri:Uri)=File(SpCameraStorage.directory(app),checkNotNull(uri.lastPathSegment))
private fun sha(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes())

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraProjectBatchBackupTest{
    private val app get()=RuntimeEnvironment.getApplication()
    private lateinit var provider:BatchProjectDocuments
    @Before fun bind(){
        bindCameraTestProviders(app)
        provider=BatchProjectDocuments(app).also{it.install()}
    }
    @Test fun realBatchDocumentsAreFinalisedVerifiedOnceAndRestoreOriginalsAndCurrentRecipe(){
        val originals=batchProjectOriginals(app,real=true)
        val before=originals.associate{it.uri to sha(originalFile(app,it.uri))}
        val rawKey=checkNotNull(Recipes.keyFor(originals.first().uri))
        val beforeRecipe=checkNotNull(Recipes.peek(app,rawKey)).params.toString()
        val progress=mutableListOf<CameraBatchProjectProgress>()
        val result=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree,progress=progress::add)
        assertEquals(CameraBatchStop.NONE,result.stop)
        assertEquals(3,result.verifiedCount)
        assertEquals(listOf(CameraBatchProjectState.VERIFIED_EDITED,CameraBatchProjectState.VERIFIED_RESET,
            CameraBatchProjectState.VERIFIED_ORIGINAL_ONLY),result.items.map{it.state})
        assertEquals(originals.map{it.name+".argentroom"},result.items.map{it.finalName})
        assertEquals("Existing user document",provider.prior.file!!.readText())
        val folder=checkNotNull(result.folderUri)
        assertEquals(result.items.map{it.finalName}.toSet(),provider.children(folder).map{it.name}.toSet())
        assertEquals(3,provider.writeFiles);assertEquals(3,provider.renameFiles)
        // Each returned final URI was actually read exactly once, including
        // ID-changing rename; no full .part re-verification.
        for(row in result.items){
            val destination=checkNotNull(row.destination)
            val node=checkNotNull(provider.node(destination))
            assertEquals(1,provider.reads[node.id])
            System.getenv("ARGENTROOM_BATCH_PROOF_DIR")?.let { output ->
                val dir=File(output)
                check(dir.isDirectory || dir.mkdirs())
                val target=File(dir,checkNotNull(row.finalName))
                check(!target.exists())
                checkNotNull(node.file).copyTo(target,overwrite=false)
            }
            val restored=CameraPortableProject.restore(app,destination)
            assertNotEquals(row.original,restored)
            assertArrayEquals(before.getValue(row.original),sha(originalFile(app,restored)))
            val key=checkNotNull(Recipes.keyFor(restored))
            when(row.state){
                CameraBatchProjectState.VERIFIED_EDITED->{
                    val state=ParamsState();assertTrue(Recipes.load(app,key,state))
                    assertEquals("kodak_vision3_500t",state.filmProfile)
                    assertEquals(.6f,state.exposureCompensationEv,.0001f)
                    assertEquals(13f,state.creativeWbTemp,.0001f)
                    assertEquals(90,Recipes.peek(app,key)?.manualRotationDeg)
                }
                CameraBatchProjectState.VERIFIED_RESET->assertTrue(Recipes.wasCleared(app,key))
                CameraBatchProjectState.VERIFIED_ORIGINAL_ONLY->{
                    assertFalse(Recipes.exists(app,key));assertFalse(Recipes.wasCleared(app,key))
                }
                else->fail("unexpected state")
            }
        }
        for((uri,digest) in before)assertArrayEquals(digest,sha(originalFile(app,uri)))
        assertEquals(beforeRecipe,checkNotNull(Recipes.peek(app,rawKey)).params.toString())
        val unchanged=ParamsState()
        assertTrue(Recipes.load(app,rawKey,unchanged))
        assertEquals(.6f,unchanged.exposureCompensationEv,.0001f)
        assertEquals(13f,unchanged.creativeWbTemp,.0001f)
        assertEquals(90,Recipes.peek(app,rawKey)?.manualRotationDeg)
        for(index in 1..3){
            val itemStages=progress.filter{it.itemNumber==index}.mapNotNull{it.io}
            for(stage in listOf(CameraProjectIoStage.HASH_ORIGINAL,CameraProjectIoStage.WRITE_CONTAINER,CameraProjectIoStage.VERIFY_CONTAINER)){
                val reports=itemStages.filter{it.stage==stage}
                assertTrue(reports.isNotEmpty());assertEquals(0L,reports.first().bytes)
                assertEquals(originals[index-1].bytes,reports.last().bytes)
                assertTrue(reports.zipWithNext().all{(a,b)->b.bytes>=a.bytes})
            }
        }
        // A retry/repeated user request creates another directory: no old
        // finished project or unrelated root file can ever be overwritten.
        val oldBytes=provider.children(folder).associate{it.name to sha(checkNotNull(it.file))}
        val repeat=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(3,repeat.verifiedCount);assertNotEquals(folder,repeat.folderUri)
        for(n in provider.children(folder))assertArrayEquals(oldBytes.getValue(n.name),sha(checkNotNull(n.file)))
        assertEquals("Existing user document",provider.prior.file!!.readText())
    }
    @Test fun cancellationDuringActualContainerWritingDeletesOnlyCurrentPartAndNeverStartsLater(){
        val originals=batchProjectOriginals(app)
        var alive=true
        val result=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree,{alive}){p->
            if(p.io?.stage==CameraProjectIoStage.WRITE_CONTAINER&&p.io.total>0&&p.io.bytes==p.io.total)alive=false
        }
        assertEquals(CameraBatchStop.CANCELLED,result.stop)
        assertEquals(0,result.verifiedCount);assertEquals(1,result.cancelledCount);assertEquals(2,result.notStartedCount)
        assertEquals(1,provider.writeFiles);assertEquals(0,provider.renameFiles)
        assertTrue(provider.children(checkNotNull(result.folderUri)).isEmpty())
        assertTrue(originals.all{SpCameraStorage.isRetainedOriginal(app,it.uri)})
        assertEquals("Existing user document",provider.prior.file!!.readText())
    }
    @Test fun lateCancelAndNoSpacePreserveCompletedFileAndRetryOnlyRemainingSources(){
        val originals=batchProjectOriginals(app)
        provider.failWriteOrdinal=2
        val result=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(CameraBatchStop.DESTINATION_ERROR,result.stop)
        assertEquals(1,result.verifiedCount);assertEquals(1,result.failedCount);assertEquals(1,result.notStartedCount)
        assertEquals(originals.drop(1).map{it.uri},result.retryOriginals)
        val folder=checkNotNull(result.folderUri)
        val verified=provider.children(folder).single()
        val hash=sha(checkNotNull(verified.file))
        provider.failWriteOrdinal=null
        var current=true
        val retry=CameraProjectBatchBackup.run(app,result.retryOriginals,provider.tree,{current}){p->
            if(p.verified==1&&p.io==null)current=false
        }
        assertEquals(1,retry.verifiedCount);assertEquals(1,retry.notStartedCount);assertEquals(CameraBatchStop.CANCELLED,retry.stop)
        assertArrayEquals(hash,sha(checkNotNull(provider.children(folder).single().file)))
        assertEquals("Existing user document",provider.prior.file!!.readText())
    }
    @Test fun providerReturningExistingDocumentNeverOpensThatFileForWriteOrDeletesIt(){
        val originals=batchProjectOriginals(app)
        provider.existingCreateOrdinal=2
        val result=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(CameraBatchStop.DESTINATION_ERROR,result.stop)
        assertEquals(1,result.verifiedCount);assertEquals(1,provider.writeFiles)
        val first=result.items.first()
        assertNotNull(provider.node(checkNotNull(first.destination)))
        assertEquals(1,provider.children(checkNotNull(result.folderUri)).size)
        assertEquals(originals.drop(1).map{it.uri},result.retryOriginals)
    }
    @Test fun badFinalRenameCannotBorrowAnotherCompletedDocumentAndDoesNotRemoveIt(){
        val originals=batchProjectOriginals(app)
        provider.existingRenameOrdinal=2
        val result=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(1,result.verifiedCount);assertEquals(2,provider.writeFiles)
        assertTrue(result.items[1].possibleIncompleteFile)
        assertEquals(CameraBatchStop.DESTINATION_ERROR,result.stop)
        val first=checkNotNull(provider.node(checkNotNull(result.items[0].destination)))
        assertTrue(first.file!!.length()>originals.first().bytes)
        assertEquals("Existing user document",provider.prior.file!!.readText())
    }
    @Test fun corruptFinalIsNeverReportedVerifiedAndFailedDeleteIsReportedAsPossiblyIncomplete(){
        val originals=batchProjectOriginals(app)
        provider.corruptFinalOrdinal=1;provider.denyDelete=true
        val result=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(0,result.verifiedCount);assertEquals(CameraBatchStop.DESTINATION_ERROR,result.stop)
        assertTrue(result.items.first().possibleIncompleteFile)
        val file=provider.children(checkNotNull(result.folderUri)).single()
        assertTrue(file.name.endsWith(".argentroom"))
        assertTrue(runCatching{CameraPortableProject.restore(app,provider.uri(file.id))}.isFailure)
        assertTrue(originals.all{SpCameraStorage.isRetainedOriginal(app,it.uri)})
    }
    @Test fun unsupportedRenameOrReadOnlyTreeDoesNotWriteAnySourceAndMissingSourceCanBeSkipped(){
        val originals=batchProjectOriginals(app)
        provider.denyRename=true
        val noRename=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(0,noRename.verifiedCount);assertEquals(0,provider.writeFiles)
        assertEquals(CameraBatchStop.DESTINATION_ERROR,noRename.stop)
        provider.denyRename=false;provider.denyRoot=true
        val denied=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(CameraBatchStop.DESTINATION_UNAVAILABLE,denied.stop);assertEquals(3,denied.notStartedCount)
        provider.denyRoot=false
        assertTrue(originalFile(app,originals.first().uri).delete())
        val missing=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
        assertEquals(CameraBatchStop.NONE,missing.stop)
        assertEquals(2,missing.verifiedCount);assertEquals(CameraBatchProjectState.SOURCE_FAILED,missing.items.first().state)
    }
}

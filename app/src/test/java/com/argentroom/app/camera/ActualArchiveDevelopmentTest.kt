// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.argentroom.app.export.*
import com.argentroom.app.diagnostics.DiagLog
import com.argentroom.app.look.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SpektraEngine
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/** Licensed physical camera JPEG fixtures + production decoder, original
 * archive path, CPU optical engine, encoder, gallery writer, version ledger.
 * Only MediaStore is a file-backed host emulator; no phone HAL claims. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActualArchiveDevelopmentTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    @Test fun twoIndependentActualPhotosAndMissingNegativeAreNotDoubleDevelopedOrOverwritten()=runBlocking {
        val folder=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        val assets=System.getenv("ARGENTROOM_JPEG_HOST_ENGINE_ASSETS")
        assumeTrue("requires actual pinned scene JPEGs and native JNI",folder!=null&&assets!=null)
        bindCameraTestProviders(app)
        val fixtureNames=listOf("indoor-0006.jpg","scene-0043.jpg")
        val expected=listOf("b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137",
            "2b5a500bcd7d37ec9d20e748eb9f824116d77d6e9ae79c2c17eae3dacf689c0a")
        val files=fixtureNames.mapIndexed{i,name->
            val c=SpCameraStorage.newCapture(app,1725123456000L+i*1000)
            val f=File(checkNotNull(folder),name)
            assertEquals(expected[i],hash(f))
            f.copyTo(c.jpeg)
            checkNotNull(c.retainCompleted(false))
        }
        val absentCapture=SpCameraStorage.newCapture(app,1725123459000L)
        absentCapture.dng.writeBytes(byteArrayOf(1,2,3,4))
        val absent=checkNotNull(absentCapture.retainCompleted(true))
        val noRecipeCapture=SpCameraStorage.newCapture(app,1725123460000L)
        files[0].copyTo(noRecipeCapture.jpeg)
        val noRecipe=checkNotNull(noRecipeCapture.retainCompleted(false))
        val selected=CameraOriginalArchive.list(app).originals
        val entries=(files+listOf(absent,noRecipe)).map{f->selected.single{it.name==f.name}}
        // A stale selection should be classified before a DNG decoder is called.
        assertTrue(absent.delete())
        val states=listOf(
            ParamsState().apply{filmProfile="fujifilm_velvia_100";scanFilm=false;grainActive=false
                exposureCompensationEv=.4f;crop=true;cropSize=.8f to .65f
                cameraOutputFrame=FrameSpec(FilmBorder.PRINT_WHITE);outputColorSpace=ColorSpace.SRGB},
            ParamsState().apply{filmProfile="kodak_portra_400";scanFilm=false;grainActive=false
                exposureCompensationEv=-.4f;cameraOutputFrame=FrameSpec(FilmBorder.STRIP_135)
                outputColorSpace=ColorSpace.SRGB},
        )
        val keys=entries.take(2).map{checkNotNull(Recipes.keyFor(it.uri))}
        val recipes=states.map{Presets.toJsonString(it)}
        keys.forEachIndexed{i,key->assertTrue(Recipes.saveJson(app,key,recipes[i],entries[i].name,if(i==0)90 else 0))}
        val gallery=Gallery().also{p->
            p.attachInfo(app,ProviderInfo().apply{authority=MediaStore.AUTHORITY})
            ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY,p)
        }
        val prog=BatchExportStart(entries.size,entries.first().name,archiveRows=entries.map{ArchiveDevelopRow(it.name)}).bind(993L)
        var requested=0
        val actualRecipeInputs=mutableListOf<String>()
        SpektraEngine(checkNotNull(assets)).use{engine->
            val own=BatchEditSource.OwnEdits{source->
                requested++
                archiveDevelopEdit(Recipes.peek(app,Recipes.keyFor(source.uri)),engine.listProfiles())
            }
            val options=ExportOptions(ExportFormat.JPEG,92,ExportSize.SMALL,2048,"",
                border=FilmBorder.ROLL_120,useGlobalFrame=true)
            val result=runBatchExport(app,engine,archiveDevelopSources(entries),own,options,false,
                System.currentTimeMillis(),prog,onImageDecoded={state,_->actualRecipeInputs+=Presets.toJsonString(state)},fastNoiseOverride=false)
            val diagnostic=org.robolectric.shadows.ShadowLog.getLogsForTag("Spektra").takeLast(40).joinToString("\n")
            assertTrue("$result\n$diagnostic",result is ExportTerminalOutcome.Success)
        }
        val progress=checkNotNull(BatchExportTracker.state.value)
        val output=gallery.rows.entries.toList()
        assertEquals(3,requested)
        assertEquals(recipes,actualRecipeInputs)
        assertEquals(2,progress.done);assertEquals(2,progress.failed);assertTrue(progress.finished)
        assertEquals(listOf(ArchiveDevelopOutcome.PUBLISHED,ArchiveDevelopOutcome.PUBLISHED,
            ArchiveDevelopOutcome.MISSING_ORIGINAL,ArchiveDevelopOutcome.NO_RECIPE),progress.archiveRows!!.map{it.outcome})
        assertEquals(2,output.size);assertEquals(2,gallery.publishes);assertEquals(0,gallery.deletes)
        assertNotEquals(hash(output[0].value.file),hash(output[1].value.file))
        for(i in 0..1){
            val (row,image)=output[i]
            assertEquals(0,image.pending);assertTrue(image.file.length()>0)
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeFile(image.file.absolutePath,options)
            assertTrue(options.outWidth>0&&options.outHeight>0)
            assertEquals(expected[i],hash(files[i]))
            assertEquals(recipes[i],Presets.toJsonString(ParamsState().also{assertTrue(Recipes.load(app,keys[i],it))}))
            val match=checkNotNull(CameraPrintLedger(app).lookupSelection(row,row){true})
            assertEquals(entries[i].uri,match.original)
            assertNotNull(match.version)
            println("ARCHIVE_ACTUAL_RENDER fixture=${fixtureNames[i]} source=${expected[i]} output=${hash(image.file)} dimensions=${options.outWidth}x${options.outHeight} bytes=${image.file.length()} saved_recipe_unchanged=true version_receipt_verified=true")
        }
        assertTrue(noRecipe.isFile);assertFalse(Recipes.exists(app,Recipes.keyFor(entries[3].uri)))
        assertTrue(BatchExportTracker.acknowledgeArchive(progress))
    }


    @Test fun sameActualOriginalTwiceCreatesVerifiedDeskVersionsAndDeletionPreservesCurrentRecipe()=runBlocking {
        val folder=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        val assets=System.getenv("ARGENTROOM_JPEG_HOST_ENGINE_ASSETS")
        val integratedProof=System.getenv("ARGENTROOM_INTEGRATED_EXPORT_PROOF")=="1"
        if(integratedProof){assertNotNull(folder);assertNotNull(assets);DiagLog.init(app)}
        assumeTrue("requires pinned physical-camera JPEG and real optical JNI",folder!=null&&assets!=null)
        bindCameraTestProviders(app)
        val source=File(checkNotNull(folder),"indoor-0006.jpg")
        val sourceSha="b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137"
        assertEquals(sourceSha,hash(source))
        val capture=SpCameraStorage.newCapture(app,1725123470000L)
        source.copyTo(capture.jpeg)
        val file=checkNotNull(capture.retainCompleted(false))
        val original=CameraOriginalArchive.list(app).originals.single()
        val key=checkNotNull(Recipes.keyFor(original.uri))
        val gallery=Gallery().also{p->p.attachInfo(app,ProviderInfo().apply{authority=MediaStore.AUTHORITY})
            ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY,p)}
        val films=listOf("fujifilm_velvia_100","kodak_portra_400")
        val edits=films.mapIndexed{i,film->Presets.toJsonString(ParamsState().apply{
            filmProfile=film;printProfile="kodak_2383";scanFilm=false;grainActive=false
            exposureCompensationEv=if(i==0).4f else -.4f
            crop=i==0;cropSize=.8f to .65f
            cameraOutputFrame=FrameSpec(if(i==0)FilmBorder.PRINT_WHITE else FilmBorder.STRIP_135)
            outputColorSpace=ColorSpace.SRGB
        })}
        val outputs=mutableListOf<Uri>()
        val evidenceIds=mutableSetOf<String>()
        val evidenceRecords=mutableListOf<List<String>>()
        val routePattern=Regex("""export-route trace=(\d+) render=(\d+) kind=batch""")
        SpektraEngine(checkNotNull(assets)).use{engine->
            for(i in edits.indices){
                assertTrue(Recipes.saveJson(app,key,edits[i],original.name,if(i==0)90 else 0))
                val prog=BatchExportStart(1,original.name,archiveRows=listOf(ArchiveDevelopRow(original.name))).bind(1300L+i)
                val previousTrace=if(integratedProof)routePattern.findAll(DiagLog.read(app,128*1024))
                    .lastOrNull()?.groupValues?.get(1) else null
                val result=runBatchExport(app,engine,archiveDevelopSources(listOf(original)),BatchEditSource.OwnEdits{
                    archiveDevelopEdit(Recipes.peek(app,key),engine.listProfiles())
                },ExportOptions(if(i==0)ExportFormat.JPEG else ExportFormat.PNG,92,ExportSize.SMALL,2048,""),
                    false,System.currentTimeMillis(),prog,fastNoiseOverride=false)
                assertTrue("$result",result is ExportTerminalOutcome.Success)
                outputs+=Uri.parse(checkNotNull((result as ExportTerminalOutcome.Success).publishedUri))
                if(integratedProof){
                    // Same real source, same publication and actual production
                    // optics/encoder path. The receipt callbacks and anonymous
                    // edge observation must coexist, not replace one another.
                    val deadline=System.nanoTime()+5_000_000_000L
                    var proof:List<String>?=null
                    while(System.nanoTime()<deadline){
                        val log=DiagLog.read(app,128*1024)
                        val last=routePattern.findAll(log).lastOrNull()
                        if(last!=null && last.groupValues[1]!=previousTrace && last.groupValues[1] !in evidenceIds){
                            val id=last.groupValues[1];val render=last.groupValues[2]
                            val lines=log.lines().filter{it.contains("trace=$id ")}
                            if(lines.any{it.contains("export-batch-timeline trace=$id ")}){
                                assertTrue(id.toLong()>0L);assertTrue(render.toLong()>0L)
                                assertTrue(lines.any{it.contains("export-batch-engine trace=$id render=$render ms ")})
                                ExportEdgeEvidence.Stage.entries.forEach{stage->
                                    assertEquals("real print $i $stage",1,lines.count{
                                        it.contains("stage=$stage ") && !it.contains("unavailable")})
                                }
                                assertTrue(lines.none{it.contains(original.name)||it.contains("content://")||
                                    it.contains(sourceSha)||it.contains("export-camera-publication ")})
                                val actual=gallery.rows.getValue(outputs.last()).file
                                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                                BitmapFactory.decodeFile(actual.absolutePath,bounds)
                                val format=if(i==0)"JPEG" else "PNG"
                                assertTrue(lines.any{it.contains("export-encoded ") && it.contains("format=$format ")
                                    && it.contains("encoded=${bounds.outWidth}x${bounds.outHeight} ")
                                    && it.contains("bytes=${actual.length()} published=true")})
                                evidenceIds+=id
                                proof=lines
                                break
                            }
                        }
                        Thread.sleep(20)
                    }
                    evidenceRecords+=checkNotNull(proof){"export publication diagnostics missing for real print $i"}
                }
                val done=checkNotNull(BatchExportTracker.state.value)
                assertEquals(ArchiveDevelopOutcome.PUBLISHED,done.archiveRows!!.single().outcome)
                assertTrue(BatchExportTracker.acknowledgeArchive(done))
            }
        }
        assertEquals(2,outputs.distinct().size)
        val ledger=CameraPrintLedger(app)
        val candidates=ledger.printDeskCandidates(original.uri)
        assertEquals(outputs.reversed(),candidates.map{it.row})
        assertEquals(2,gallery.publishes);assertEquals(0,gallery.deletes)
        assertNotEquals(hash(gallery.rows[outputs[0]]!!.file),hash(gallery.rows[outputs[1]]!!.file))
        for((i,candidate)in candidates.withIndex()){
            val proven=ledger.verifyDeskPrint(original.uri,candidate){true}
            assertEquals(DeskPrintStatus.VERIFIED,proven.status)
            assertEquals(films[1-i],proven.recipe?.filmId)
            val bitmap=checkNotNull(candidate.identity.fitDeskPreview(app,candidate.row,1024){true})
            try{
                val row=gallery.rows[candidate.row]!!
                println("ACTUAL_PRINT_DESK source=$sourceSha output=${candidate.identity.digest} film=${proven.recipe?.filmId} bytes=${row.file.length()} preview=${bitmap.width}x${bitmap.height}")
            }finally{bitmap.recycle()}
        }
        // Exactly one published row disappears. No replacement row/image,
        // no stale recipe application, and the other remains fully verified.
        gallery.rows.remove(outputs.last())
        val refreshed=ledger.printDeskCandidates(original.uri)
        assertFalse(refreshed[0].observedPublic)
        assertEquals(DeskPrintStatus.UNAVAILABLE,ledger.verifyDeskPrint(original.uri,refreshed[0]){true}.status)
        assertNull(refreshed[0].identity.fitDeskPreview(app,refreshed[0].row,1024){true})
        assertEquals(DeskPrintStatus.VERIFIED,ledger.verifyDeskPrint(original.uri,refreshed[1]){true}.status)
        assertEquals(outputs.first(),DeskPrintSelection.initial(refreshed).a)
        assertNull(DeskPrintSelection.initial(refreshed).b)
        assertEquals(sourceSha,hash(file))
        assertEquals(edits.last(),Recipes.peek(app,key)!!.params.toString(2))
        assertEquals(sourceSha to file.length(),archiveDevelopDigest(app,original){true})
        println("ACTUAL_PRINT_DESK deletion_rejected=true surviving_verified=true current_recipe_unchanged=true source_unchanged=true")
        if(integratedProof){
            assertEquals(2,evidenceIds.size);assertEquals(2,evidenceRecords.size)
            evidenceRecords.flatten().forEach{println("INTEGRATED_ARCHIVE_EDGE $it")}
        }
    }
    private data class Row(val file:File,var pending:Int)
    private inner class Gallery:ContentProvider(){
        val rows=linkedMapOf<Uri,Row>()
        var publishes=0;var deletes=0
        override fun onCreate()=true
        override fun getType(uri:Uri)=if(rows[uri]?.file?.extension=="png")"image/png" else "image/jpeg"
        override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
            val file=rows[uri]?.file?:throw FileNotFoundException("row removed")
            if(mode!="r"||!file.isFile)throw FileNotFoundException("not readable")
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(uri:Uri,values:ContentValues?):Uri {
            require(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING)==1)
            val row=Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,(990L+rows.size).toString())
            val ext=if(values?.getAsString(MediaStore.MediaColumns.MIME_TYPE)=="image/png")"png" else "jpg"
            val file=File(app.cacheDir,"archive-render-${rows.size}.$ext")
            rows[row]=Row(file,1)
            shadowOf(app.contentResolver).registerOutputStreamSupplier(row){file.outputStream()}
            shadowOf(app.contentResolver).registerInputStreamSupplier(row){rows[row]?.file?.inputStream()?:throw FileNotFoundException("row removed")}
            return row
        }
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor {
            val cols=projection?:arrayOf(MediaStore.Images.Media._ID,MediaStore.Images.Media.IS_PENDING)
            val collection=uri.path==MediaStore.Images.Media.EXTERNAL_CONTENT_URI.path
            return MatrixCursor(cols).apply {
                for((id,data) in rows) if(id.path==uri.path||collection&&data.pending==1){
                    addRow(Array<Any?>(cols.size){i->when(cols[i]){
                        MediaStore.MediaColumns._ID->id.lastPathSegment!!.toLong()
                        MediaStore.MediaColumns.IS_PENDING->data.pending
                        OpenableColumns.SIZE->data.file.length()
                        else->null
                    }})
                }
            }
        }
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int {
            val row=checkNotNull(rows[uri]);check(row.pending==1&&values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING)==0)
            row.pending=0;publishes++;return 1
        }
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int {
            val row=checkNotNull(rows[uri]);check(row.pending==1);row.file.delete();rows.remove(uri);deletes++;return 1
        }
    }
}

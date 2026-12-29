// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.argentroom.app.export.*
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

    private data class Row(val file:File,var pending:Int)
    private inner class Gallery:ContentProvider(){
        val rows=linkedMapOf<Uri,Row>()
        var publishes=0;var deletes=0
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/jpeg"
        override fun insert(uri:Uri,values:ContentValues?):Uri {
            require(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING)==1)
            val row=Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,(990L+rows.size).toString())
            val file=File(app.cacheDir,"archive-render-${rows.size}.jpg")
            rows[row]=Row(file,1)
            shadowOf(app.contentResolver).registerOutputStreamSupplier(row){file.outputStream()}
            shadowOf(app.contentResolver).registerInputStreamSupplier(row){file.inputStream()}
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

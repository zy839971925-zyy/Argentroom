// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/** Real encoded fixture images and readonly descriptors. The only emulation
 * is Android's MediaStore provider; no fixture is described as a film render. */
internal class DeskFixtureGallery(private val app:Context):ContentProvider(){
    internal data class Row(val file:File,var pending:Boolean)
    val rows=linkedMapOf<Uri,Row>()
    private var next=9100L
    fun install(){
        attachInfo(app,ProviderInfo().apply{authority=MediaStore.AUTHORITY})
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY,this)
    }
    fun add(file:File,pending:Boolean):Uri{
        val row=Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,(next++).toString())
        rows[row]=Row(file,pending)
        shadowOf(app.contentResolver).registerInputStreamSupplier(row){
            val f=rows[row]?.file?:throw FileNotFoundException("row removed")
            f.inputStream()
        }
        return row
    }
    override fun onCreate()=true
    override fun getType(uri:Uri)=if(rows[uri]?.file?.extension=="png")"image/png" else "image/jpeg"
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?{
        val row=rows[uri]?:return null
        if(!row.file.isFile)return null
        val cols=projection?:arrayOf(OpenableColumns.SIZE,MediaStore.MediaColumns.IS_PENDING)
        return MatrixCursor(cols).apply{addRow(Array<Any?>(cols.size){i->when(cols[i]){
            OpenableColumns.SIZE->row.file.length()
            OpenableColumns.DISPLAY_NAME->row.file.name
            MediaStore.MediaColumns.IS_PENDING->if(row.pending)1 else 0
            MediaStore.MediaColumns._ID->uri.lastPathSegment!!.toLong()
            else->null
        }})}
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
        val row=rows[uri]?:throw FileNotFoundException("row removed")
        if(mode!="r"||!row.file.isFile)throw FileNotFoundException("not readable")
        return ParcelFileDescriptor.open(row.file,ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=error("no gallery writes in the desk")
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=error("no gallery writes in the desk")
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=error("no gallery deletes in the desk")
}

internal fun deskOriginal(app:Context,at:Long=1745000100000L):CameraOriginalEntry{
    val capture=SpCameraStorage.newCapture(app,at)
    val file=archiveJpegFixture(app,capture,ExifInterface.ORIENTATION_NORMAL)
    val source=SpCameraStorage.uriFor(app,file)
    return CameraOriginalArchive.list(app).originals.single{it.uri==source}
}
internal fun deskFixtureImage(app:Context,name:String,png:Boolean,portrait:Boolean,warm:Boolean):File{
    val width=if(portrait)320 else 480
    val height=if(portrait)480 else 320
    // Original generated landscape/color-chart fixture, not a mock of film
    // simulation. Distinct geometry and actual native codec bytes.
    val pixels=IntArray(width*height){i->
        val x=i%width;val y=i/width;val horizon=height*52/100+x%7
        if(y<horizon){
            val t=(255f*y/horizon).toInt()
            if(warm)Color.rgb(224-t/4,148+t/3,86+t/3) else Color.rgb(53+t/3,100+t/3,163+t/3)
        }else if(x>width/6&&x<width*5/6&&y<horizon+height/8){
            Color.rgb(if(warm)121 else 80,if(warm)73 else 96,if(warm)40 else 105)
        }else{
            val stripe=if((x/15+y/11)%3==0)14 else 0
            Color.rgb(if(warm)93+stripe else 39+stripe,if(warm)86+stripe else 76+stripe,if(warm)50+stripe else 87+stripe)
        }
    }
    val image=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
    val file=File(app.cacheDir,"desk-$name."+if(png)"png" else "jpg")
    try{file.outputStream().use{assertTrue(image.compress(if(png)Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,95,it))}}
    finally{image.recycle()}
    return file
}
internal fun deskHash(file:File)=ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
internal fun deskRegister(app:Context,gallery:DeskFixtureGallery,original:CameraOriginalEntry,file:File,
    film:String,ev:Float,cameraCapture:Boolean=false,pending:Boolean=false):Uri{
    val ledger=CameraPrintLedger(app)
    val recipe=Presets.toJsonString(ParamsState().apply{
        filmProfile=film;exposureCompensationEv=ev;printProfile="kodak_2383";crop=true
    })
    val receipt=checkNotNull(ledger.prepare(original.uri,recipe,file.length(),deskHash(file),cameraCapture=cameraCapture))
    val row=gallery.add(file,true)
    ledger.reserve(receipt,row)
    if(!pending){
        gallery.rows[row]!!.pending=false
        assertTrue(ledger.seal(receipt,original.uri))
        ledger.notePublication(receipt,row)
    }
    return row
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraPrintDeskTest{
    private val app get()=RuntimeEnvironment.getApplication()
    private lateinit var gallery:DeskFixtureGallery
    @Before fun setup(){bindCameraTestProviders(app);gallery=DeskFixtureGallery(app).also{it.install()}}
    private fun ledger()=CameraPrintLedger(app)

    @Test fun actualJpegAndPngVersionsVerifyIndependentRecipesAndKeepCameraLatestUntouched(){
        val original=deskOriginal(app)
        val other=deskOriginal(app,1745000100500L)
        val src=File(SpCameraStorage.directory(app),original.name)
        val before=deskHash(src)
        val old=deskFixtureImage(app,"old",false,false,true)
        val new=deskFixtureImage(app,"new",true,true,false)
        val a=deskRegister(app,gallery,original,old,"fujifilm_velvia_100",.5f,cameraCapture=true)
        val b=deskRegister(app,gallery,original,new,"kodak_portra_400",-.5f)
        val unrelated=deskRegister(app,gallery,other,old,"fujifilm_velvia_100",.5f)
        val key=checkNotNull(Recipes.keyFor(original.uri))
        val working=Presets.toJsonString(ParamsState().apply{exposureCompensationEv=1.25f})
        assertTrue(Recipes.saveJson(app,key,working,original.name))
        val candidates=ledger().printDeskCandidates(original.uri)
        assertEquals(listOf(b,a),candidates.map{it.row})
        assertTrue(candidates.none{it.row==unrelated})
        assertEquals(a,ledger().latestCameraPrint()?.row)
        assertEquals(a,ledger().latestPublishedForOriginal(original.uri))
        val first=ledger().verifyDeskPrint(original.uri,candidates[0]){true}
        val second=ledger().verifyDeskPrint(original.uri,candidates[1]){true}
        assertEquals(DeskPrintStatus.VERIFIED,first.status);assertEquals(DeskPrintStatus.VERIFIED,second.status)
        assertEquals("kodak_portra_400",first.recipe?.filmId);assertEquals(-.5,checkNotNull(first.recipe?.filmExposureEv),1e-6)
        assertEquals("fujifilm_velvia_100",second.recipe?.filmId);assertEquals(.5,checkNotNull(second.recipe?.filmExposureEv),1e-6)
        assertNull(candidates[0].identity.fitPreview(app,b,512){true}) // camera JPEG proof unchanged
        for((i,c)in candidates.withIndex()){
            val image=checkNotNull(c.identity.fitDeskPreview(app,c.row,512){true})
            try{
                assertEquals(if(i==0)320 else 480,image.width)
                assertEquals(if(i==0)480 else 320,image.height)
                assertTrue(if(i==0)Color.blue(image.getPixel(10,10))>Color.red(image.getPixel(10,10))
                    else Color.red(image.getPixel(10,10))>Color.blue(image.getPixel(10,10)))
            }finally{image.recycle()}
        }
        assertEquals(before,deskHash(src));assertEquals(working,Recipes.peek(app,key)!!.params.toString(2))
        assertEquals(deskHash(old),candidates[1].identity.digest);assertEquals(deskHash(new),candidates[0].identity.digest)
    }

    @Test fun pendingDeletedSameLengthChangedAndOtherOriginalCannotBeShownAsVersion(){
        val original=deskOriginal(app);val unrelated=deskOriginal(app,1745000100500L)
        val file=deskFixtureImage(app,"pending",false,false,true)
        val row=deskRegister(app,gallery,original,file,"fujifilm_velvia_100",.5f,pending=true)
        val candidate=ledger().printDeskCandidates(original.uri).single()
        assertFalse(candidate.observedPublic)
        assertEquals(DeskPrintStatus.UNAVAILABLE,ledger().verifyDeskPrint(original.uri,candidate){true}.status)
        gallery.rows[row]!!.pending=false
        // Crash after provider commit but before notePublication/seal.
        assertEquals(DeskPrintStatus.VERIFIED,ledger().verifyDeskPrint(original.uri,candidate){true}.status)
        assertEquals(DeskPrintStatus.UNVERIFIED,ledger().verifyDeskPrint(unrelated.uri,candidate){true}.status)
        val bytes=file.readBytes()
        val changed=bytes.copyOf().apply{this[lastIndex/2]=(this[lastIndex/2].toInt() xor 1).toByte()}
        file.writeBytes(changed)
        assertEquals(DeskPrintStatus.CHANGED,ledger().verifyDeskPrint(original.uri,candidate){true}.status)
        assertNull(candidate.identity.fitDeskPreview(app,row,512){true})
        file.writeBytes(bytes)
        gallery.rows.remove(row)
        assertEquals(DeskPrintStatus.UNAVAILABLE,ledger().verifyDeskPrint(original.uri,candidate){true}.status)
        assertFalse(ledger().printDeskCandidates(original.uri).single().observedPublic)
        File(SpCameraStorage.directory(app),original.name).delete()
        assertEquals(DeskPrintStatus.SOURCE_MISSING,ledger().verifyDeskPrint(original.uri,candidate){true}.status)
    }

    @Test fun oldCameraIndexRemainsAvailableAndDeskIsBoundedWithExactDistinctSelection(){
        val original=deskOriginal(app)
        val old=deskFixtureImage(app,"legacy",false,false,false)
        val legacy=deskRegister(app,gallery,original,old,"fujifilm_velvia_100",0f,cameraCapture=true)
        // Emulate upgrading from a build that had only the camera index.
        val deskFile=File(File(app.noBackupFilesDir,"camera-prints-v1"),"print-desk-"+Recipes.keyFor(original.uri)+".json")
        assertTrue(deskFile.delete())
        val historical=ledger().printDeskCandidates(original.uri).single()
        assertEquals(legacy,historical.row);assertNull(historical.recordedAtMillis)
        assertEquals(DeskPrintStatus.VERIFIED,ledger().verifyDeskPrint(original.uri,historical){true}.status)
        val next=(0..13).map{deskRegister(app,gallery,original,old,"kodak_portra_400",it/10f)}
        val candidates=ledger().printDeskCandidates(original.uri)
        assertEquals(next.takeLast(12).reversed(),candidates.map{it.row})
        assertEquals(legacy,ledger().latestCameraPrint()?.row)
        val selection=DeskPrintSelection.initial(candidates)
        assertEquals(next.last(),selection.a);assertEquals(next[next.lastIndex-1],selection.b)
        assertEquals(DeskPrintSelection(selection.b,selection.a),selection.select(true,checkNotNull(selection.b)))
        assertNotEquals(selection.a,selection.b)
    }
}

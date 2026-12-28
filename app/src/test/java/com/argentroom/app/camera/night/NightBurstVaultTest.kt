// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.argentroom.app.camera.*
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Actual FileProvider, private retention, real PFD destination and recipe
 * transactions. Sensor-code/LibRaw image evidence is a separate public
 * DNG/native proof; the small opaque bytes here intentionally isolate I/O. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class NightBurstVaultTest {
    private val vault=NightBurstVault{directory->java.nio.channels.FileChannel.open(directory.toPath(),java.nio.file.StandardOpenOption.READ).use{it.force(true)}}
    private val app get()=RuntimeEnvironment.getApplication()
    private val plan=NightBurstPlan(3,256,256,"8",11f,6,"0")
    private val owned=mutableListOf<SpCameraCaptureFiles>()
    private val folders=mutableListOf<File>()
    private val output=File.createTempFile("night-copy",".dng")
    private val authority="com.argentroom.night.test."+UUID.randomUUID()
    private val targetUri=Uri.parse("content://$authority/target")
    private val request=SpCameraCaptureFiles.Request("fujifilm_velvia_100","BALANCED",0.75f,true,
        appOnly=true,square=false,shotSettings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",
            ColourIntent.CLASSIC,ColorSpace.SRGB,95,FrameSpec(FilmBorder.STRIP_135),false,true,false,
            rawFraming=CameraRawFraming(2f,listOf(plan.width to plan.height),plan.focalMm,true,plan.orientation),
            shutterEvidence=CameraShutterEvidence(CapturePlanRoute.NIGHT_BURST_RAW,true,false,2f,2f,23,23,11f,null)),
        dedicatedRawOnly=true)
    @Before fun providers(){
        bindCameraTestProviders(app)
        val provider=object:ContentProvider(){
            override fun onCreate()=true
            override fun getType(uri:Uri)="application/octet-stream"
            override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
            override fun insert(uri:Uri,values:ContentValues?):Uri?=null
            override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
            override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
            override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
                check(uri==targetUri);return ParcelFileDescriptor.open(output,ParcelFileDescriptor.parseMode(mode))
            }
        }
        provider.attachInfo(app,ProviderInfo().apply{this.authority=this@NightBurstVaultTest.authority;name=provider.javaClass.name;packageName=app.packageName;exported=false})
        ShadowContentResolver.registerProviderInternal(authority,provider)
    }
    @After fun cleanup(){
        for(c in owned){c.original(true).delete();c.original(false).delete();c.discard();c.discardUncapturedShutter()}
        for(d in folders)d.deleteRecursively()
        output.delete()
    }
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun create():Pair<NightBurstJournal,ByteArray>{
        val target=SpCameraStorage.newCapture(app).also{owned+=it}
        target.recordShutter(request)
        val j=vault.create(app,plan,target);folders+=j.directory;j.begin()
        val actual=ByteArray((plan.pixels*2+200).toInt()){(it*37).toByte()}
        val f=j.frame(0);f.writeBytes(actual)
        j.retain(NightBurstRetained(0,f,sha(actual),actual.size.toLong()))
        // Simulate an application restart removing an unused ordinary camera
        // admission. The group's private statement and frame are independent.
        target.discardUncapturedShutter();assertNull(target.readShutter())
        return j to actual
    }
    @Test fun partialGroupCanBeOpenedExplicitlyWithExactOriginalRecipeButNotAsFusedPrint(){
        val (j,actual)=create();val id=UUID.fromString(j.directory.name)
        assertTrue(vault.list(app).any{it.id==id})
        val detail=vault.inspect(app,id)
        assertEquals(3,detail.planned);assertEquals(listOf(NightBurstVault.FileEntry(0,actual.size.toLong())),detail.retained)
        assertNull(detail.merged);assertTrue(detail.canEdit)
        assertTrue(runCatching{vault.openForEditor(app,id,null){false}}.isFailure)
        val selected=vault.openForEditor(app,id,0){false}
        val name=selected.lastPathSegment!!
        val new=SpCameraCaptureFiles(SpCameraStorage.directory(app),name.substringBeforeLast('.')).also{owned+=it}
        assertTrue(SpCameraStorage.isRetainedOriginal(app,selected))
        val bytes=app.contentResolver.openInputStream(selected)!!.use{it.readBytes()}
        assertArrayEquals(actual,bytes)
        val restored=SpCameraStorage.retainedShutter(app,selected)!!
        assertEquals(request.copy(shotSettings=request.shotSettings!!.copy(shutterEvidence=request.shotSettings!!.shutterEvidence!!.copy(
            plan=CapturePlanRoute.NIGHT_RAW_FRAME))),restored)
        assertNull(new.readQueued());assertNull(new.readInterrupted())
        assertArrayEquals(actual,j.frame(0).readBytes())
        vault.copyToNewDocument(app,id,0,targetUri){false};assertArrayEquals(actual,output.readBytes())
    }
    @Test fun corruptRecipeBlocksRecipeReplayButNotVerifiedOriginalExport(){
        val (j,actual)=create();val id=UUID.fromString(j.directory.name)
        j.frozenShutter.appendText("changed")
        val detail=vault.inspect(app,id)
        assertFalse(detail.canEdit);assertEquals(1,detail.retained.size);assertNull(detail.merged)
        assertTrue(runCatching{vault.openForEditor(app,id,0){false}}.isFailure)
        vault.copyToNewDocument(app,id,0,targetUri){false}
        assertArrayEquals(actual,output.readBytes());assertArrayEquals(actual,j.frame(0).readBytes())
        j.frame(0).appendText("changed image")
        assertTrue(vault.inspect(app,id).retained.isEmpty())
        assertTrue(runCatching{vault.copyToNewDocument(app,id,0,targetUri){false}}.isFailure)
        assertArrayEquals(actual,output.readBytes())
    }
    @Test fun comparisonBindsReceiptReferenceAndNeverGuessesMiddleFrame(){
        val target=SpCameraStorage.newCapture(app).also{owned+=it}
        target.recordShutter(request)
        val j=vault.create(app,plan,target);folders+=j.directory;j.begin()
        fun facts(t:Long)=NightExposureFrame(t,10_000_000,800,33_333_333,0f.toBits(),plan.focalMm.toBits(),
            listOf(2f,1f,1f,2f).map(Float::toBits),List(18){if(it%2==0)0 else 1},true,true)
        val all=(0 until 3).map{i->
            val f=j.frame(i);val b=ByteArray((plan.pixels*2+36).toInt()){(it+i*13).toByte()}
            f.writeBytes(b);NightBurstOriginal(i,f,sha(b),b.size.toLong(),facts(101L+i)).also(j::seal)
        }
        j.finish(all,facts(100))
        val merged=File(j.directory,"merged-v2.dng");val m=ByteArray((plan.pixels*2+34).toInt()){(it*7).toByte()}
        merged.writeBytes(m)
        val hashes=all.map{it.sha256}
        val d=NightDngContract.Derived(merged,sha(m),hashes,0,plan.width,plan.height,2)
        val receipt=NightDngContract.NativeReceipt(hashes,0,plan.width,plan.height,plan.pixels/4,plan.pixels/4,
            listOf(0 to 0,1 to 0,0 to -1),"a".repeat(64))
        j.recordDerivative(d,receipt)
        val id=UUID.fromString(j.directory.name)
        val pair=vault.proofSources(app,id){}
        assertEquals(0,pair.referenceIndex);assertEquals(all[0].sha256,pair.reference.sha)
        assertEquals(sha(m),pair.merged.sha);assertEquals(request.shotSettings!!.rawFraming,pair.framing)
        assertArrayEquals(m,merged.readBytes())
        // A changed middle original invalidates the group's proved fusion
        // even though it is neither the display reference nor the derivative.
        j.frame(1).appendText("changed")
        assertTrue(runCatching{vault.proofSources(app,id){}}.isFailure)
        assertArrayEquals(m,merged.readBytes())
    }
    @Test fun cancelDuringIndependentEditCopyRemovesOnlyNewUnsealedPart(){
        val (j,actual)=create();val id=UUID.fromString(j.directory.name)
        val staging=SpCameraStorage.newCapture(app).dng.parentFile!!
        val before=staging.listFiles().orEmpty().map{it.name}.toSet()
        val result=runCatching{vault.openForEditor(app,id,0){
            staging.listFiles().orEmpty().any{it.name !in before&&it.name.endsWith(".maxraw-part")}
        }}
        assertTrue(result.isFailure)
        assertEquals(before,staging.listFiles().orEmpty().map{it.name}.toSet())
        assertArrayEquals(actual,j.frame(0).readBytes())
        assertEquals(1,vault.inspect(app,id).retained.size)
    }
    @Test fun comparisonGeometryUsesActualPortraitAndSquareCropsWithoutEnlarging(){
        for((w,h) in listOf(3020 to 4032,4032 to 3020,259 to 257,1093 to 1727)){
            for(zoom in listOf(1f,2f,3.4f,9f)){
                val framing=CameraRawFraming(zoom,listOf(w to h),4f,true)
                for(square in listOf(false,true)){
                    val (crop,detail)=NightBurstSourceProof.geometry(w,h,framing,square)
                    assertTrue(crop.x0>=0&&crop.y0>=0&&crop.x0+crop.width<=w&&crop.y0+crop.height<=h)
                    assertTrue(detail.width in 1..512&&detail.height in 1..512)
                    assertTrue(detail.x0>=crop.x0&&detail.y0>=crop.y0&&detail.x0+detail.width<=crop.x0+crop.width&&
                        detail.y0+detail.height<=crop.y0+crop.height)
                    if(square)assertEquals(crop.width,crop.height)
                }
            }
        }
    }

}

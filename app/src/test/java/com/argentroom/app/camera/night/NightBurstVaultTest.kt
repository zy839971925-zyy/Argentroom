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
}

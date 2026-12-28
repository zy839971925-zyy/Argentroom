// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.argentroom.app.R
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/** Exact private-file/queue/URI recovery, not a claim of sensor or renderer execution. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraRawQueueRecoveryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val film="fujifilm_velvia_100"
    private val media=NoPublicMedia()
    private val ownedCaptures=ArrayList<SpCameraCaptureFiles>()
    private fun capture(at:Long)=SpCameraStorage.newCapture(app,at).also{ownedCaptures.add(it)}
    // This fixture represents an actual prior process, not a source whose
    // writer was allocated in the current process and is still protected.
    private fun priorCapture(at:Long):SpCameraCaptureFiles{
        val stamp=java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS",java.util.Locale.US).format(java.util.Date(at))
        return SpCameraCaptureFiles(SpCameraStorage.directory(app),"Argentroom_$stamp").also{
            it.prepare();assertTrue(it.reserveStem());ownedCaptures.add(it)
        }
    }
    // Robolectric explicitly shares a production process singleton between
    // tests. Preserve and restore its process-local state only in this test
    // fixture; production has no reset, and the recovery assertions run
    // against the real singleton, queue and ContentResolver.
    @Suppress("UNCHECKED_CAST")
    private fun sessionRoll()=SpCameraDevelop::class.java.getDeclaredField("mutable").apply{isAccessible=true}
        .get(SpCameraDevelop) as kotlinx.coroutines.flow.MutableStateFlow<List<SpCameraShot>>
    private fun priorRecoveryFlag()=SpCameraDevelop::class.java.getDeclaredField("recoveryStarted").apply{isAccessible=true}
        .get(SpCameraDevelop) as java.util.concurrent.atomic.AtomicBoolean
    private lateinit var initialRoll:List<SpCameraShot>
    private var initialRecovered=false
    @After fun removeOnlyOwnedFixtures(){
        try {
            for(c in ownedCaptures){
                c.original(true).delete();c.original(false).delete()
                SpCaptureShotExif.portableFile(SpCameraStorage.directory(app),c.original(true)).delete()
                c.discard()
                c.discardUncapturedShutter()
                assertFalse(c.original(true).exists());assertFalse(c.original(false).exists())
                assertFalse(c.dng.exists());assertFalse(c.jpeg.exists())
                assertNull(c.readQueued());assertNull(c.readInterrupted())
            }
        }finally {
            sessionRoll().value=initialRoll
            priorRecoveryFlag().set(initialRecovered)
        }
    }
    private val fixture:File get() {
        // CI pins this redistributable CC0 camera original before execution.
        val path=System.getenv("ARGENTROOM_STRICT_RAW_FIXTURE")
        if (System.getenv("ARGENTROOM_STRICT_RAW_PROOF")!="1")
            org.junit.Assume.assumeTrue("optional public DNG fixture",path!=null)
        val file=File(requireNotNull(path){"actual DNG fixture required"})
        assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",hash(file))
        return file
    }
    @Before fun providers(){
        initialRoll=sessionRoll().value
        initialRecovered=priorRecoveryFlag().get()
        bindCameraTestProviders(app)
        media.attachInfo(app,ProviderInfo().also{
            it.authority="media";it.name=media.javaClass.name;it.packageName=app.packageName;it.exported=true
        })
        ShadowContentResolver.registerProviderInternal("media",media)
    }
    private fun snapshot(quick:Boolean=false,requestedRaw:Boolean=true,dedicated:Boolean=false):CameraShotSettings =
        CameraShotSettings(film,"kodak_2383",ColourIntent.CLASSIC,ColorSpace.SRGB,95,
            FrameSpec(FilmBorder.STRIP_135),false,true,false,
            rawFraming=CameraRawFraming(2f,listOf(4032 to 3024)),
            shutterEvidence=CameraShutterEvidence(
                if(dedicated)CapturePlanRoute.NATIVE_RAW else if(quick||!requestedRaw)CapturePlanRoute.JPEG else CapturePlanRoute.CROP,
                requestedRaw,quick,2f,2f,26,26,4.25f,null
            ))
    private fun recipe(settings:CameraShotSettings)=SpCameraRecipe(film,SpCameraMetering.BALANCED,.75f,
        shotSettings=settings)
    private fun hash(file:File)=file.inputStream().use{input->
        val digest=MessageDigest.getInstance("SHA-256");val b=ByteArray(64*1024)
        while(true){val n=input.read(b);if(n<0)break;if(n>0)digest.update(b,0,n)}
        digest.digest().joinToString(""){"%02x".format(it.toInt()and 255)}
    }
    private fun realJpeg(file:File,number:Int):String {
        val image=Bitmap.createBitmap(96,64,Bitmap.Config.ARGB_8888)
        try {
            image.setPixels(IntArray(96*64){i->Color.rgb((i+number)%256,(i/96)*3,(i%96)*2)},
                0,96,0,0,96,64)
            file.outputStream().use{assertTrue(image.compress(Bitmap.CompressFormat.JPEG,95,it))}
        }finally{image.recycle()}
        return hash(file)
    }
    private fun originalShot(file:File)=SpCameraDevelop.shots.value.single{it.name==file.name}
    private fun assertPrivate(file:File,raw:Boolean,jpegMissingRaw:Boolean){
        val uri=SpCameraStorage.uriFor(app,file)
        assertTrue(SpCameraStorage.isRetainedOriginal(app,uri))
        val shot=originalShot(file)
        assertEquals(uri,shot.original);assertEquals(SpShotPhase.FAILED,shot.phase)
        assertTrue(shot.failed);assertNull(shot.resultUri)
        assertEquals(raw,shot.retainOnlyRaw);assertEquals(jpegMissingRaw,shot.rawUnavailable)
        assertEquals(if(raw)R.string.camera_proof_raw_retained else R.string.camera_raw_companion_kept,shot.reviewStatus())
        assertEquals(uri,shot.reviewOriginalIfCurrent(shot))
        assertNull(CameraPrintLedger(app).latestCaptureReportForOriginal(uri))
    }
    @Test fun rawIntentSurvivesActualJournalEncodingWithLegacyAndQuickChoicesUnchanged(){
        val strict=snapshot()
        val restored=checkNotNull(CameraShotSettings.decode(strict.encode()))
        assertTrue(restored.requiresRawOriginal())
        for(useDng in listOf(false,true))for(staged in listOf(false,true)){
            assertEquals(useDng&&staged,cameraQueuedSourceAllowed(useDng,restored,false,staged))
            assertTrue(cameraQueuedSourceAllowed(useDng,null,false,staged))
            assertTrue(cameraQueuedSourceAllowed(useDng,snapshot(quick=true),false,staged))
            assertTrue(cameraQueuedSourceAllowed(useDng,snapshot(requestedRaw=false),false,staged))
            assertEquals(useDng&&staged,cameraQueuedSourceAllowed(useDng,null,true,staged))
            assertTrue(cameraQueuedSourceAllowed(useDng,strict.copy(shutterEvidence=null),false,staged))
        }
    }
    @Test fun frontJpegIntentRemainsNonRawAcrossActualShutterReceiptWhileBackRawStaysStrict() {
        val front=snapshot(requestedRaw=cameraRawRequested(true,true,false)).let { base ->
            base.copy(shutterEvidence=base.shutterEvidence!!.copy(plan=CapturePlanRoute.FRONT))
        }
        val restored=checkNotNull(CameraShotSettings.decode(front.encode()))
        assertEquals(CapturePlanRoute.FRONT,restored.shutterEvidence!!.plan)
        assertFalse(restored.shutterEvidence!!.requestedRaw)
        assertFalse(restored.requiresRawOriginal())
        assertTrue(cameraQueuedSourceAllowed(false,restored,false,false))
        val back=snapshot(requestedRaw=cameraRawRequested(false,true,false))
        val backRestored=checkNotNull(CameraShotSettings.decode(back.encode()))
        assertTrue(backRestored.requiresRawOriginal())
        assertFalse(cameraQueuedSourceAllowed(false,backRestored,false,false))
    }
    @Test fun newShutterIntentCannotDisappearThroughMalformedOrAbsentOptionalJson(){
        fun mutate(file:File,change:(java.util.Properties)->Unit){
            val properties=java.util.Properties().apply{file.inputStream().use{load(it)}}
            change(properties);file.outputStream().use{properties.store(it,null)}
        }
        val c=capture(1725123476789L)
        val request=SpCameraDevelop.shutterRequest(recipe(snapshot()),true,false)
        c.recordShutter(request)
        val file=File(File(SpCameraStorage.directory(app),"shutter-recipes"),c.dng.nameWithoutExtension+".properties")
        assertEquals(request,c.readShutter())
        mutate(file){p->
            val encoded=org.json.JSONObject(p.getProperty("shotSettings"))
            encoded.getJSONObject("shutterEvidence").put("plan","unknown_future")
            p.setProperty("shotSettings",encoded.toString())
        }
        assertNull(c.readShutter()) // viewing codec tolerates unknown diagnostic; publication never does
        mutate(file){p->
            val encoded=org.json.JSONObject(request.shotSettings!!.encode()).apply{remove("shutterEvidence")}
            p.setProperty("shotSettings",encoded.toString())
        }
        assertNull(c.readShutter()) // v5 independent policy disagrees
        mutate(file){p->p.setProperty("shotSettings",request.shotSettings!!.encode());p.remove("rawIntent")}
        assertNull(c.readShutter()) // v5 requires the marker
        mutate(file){p->p.setProperty("version","4")} // real older snapshot remains readable
        assertEquals(request,c.readShutter())
    }
    @Test fun submissionMissingRawNeverQueuesAndLateActualDngBecomesPrivateEditorOriginal(){
        val raw=fixture;val rawHash=hash(raw)
        val capture=capture(1725123456789L)
        val settings=snapshot();val recipe=recipe(settings)
        val originalRequest=SpCameraDevelop.shutterRequest(recipe,true,false)
        capture.recordShutter(originalRequest)
        val jpegHash=realJpeg(capture.jpeg,1)
        // The actual enqueue function used by live capture must fail closed.
        assertNull(SpCameraDevelop.submit(app,capture,recipe,useDng=true))
        assertNull(capture.readQueued());assertNull(capture.readInterrupted())
        val jpeg=capture.original(false)
        assertPrivate(jpeg,false,true);assertEquals(jpegHash,hash(jpeg))
        val id=originalShot(jpeg).id
        assertEquals(originalRequest,SpCameraStorage.retainedShutter(app,SpCameraStorage.uriFor(app,jpeg)))
        raw.copyTo(capture.dng)
        SpCameraDevelop.retainLateOriginal(app,capture,recipe,true)
        assertPrivate(capture.original(true),true,false);assertEquals(id,originalShot(capture.original(true)).id)
        assertEquals(rawHash,hash(capture.original(true)));assertEquals(jpegHash,hash(jpeg))
        assertEquals(rawHash,hash(raw))
        assertEquals(0,media.writes)
        assertNull(capture.readQueued());assertNull(capture.readInterrupted())
    }
    @Test fun actualPriorProcessRecoveryPreservesBothFilesNeverPublishesMissingExplicitRaw(){
        val raw=fixture;val rawHash=hash(raw)
        data class Case(val capture:SpCameraCaptureFiles,val request:SpCameraCaptureFiles.Request,
                        val jpegHash:String,val keptRaw:Boolean)
        val cases=(0..5).map{index->
            val capture=priorCapture(1725123466789L+index*1000)
            val dedicated=index==5
            val settings=snapshot(dedicated=dedicated)
            val request=SpCameraDevelop.shutterRequest(recipe(settings),useDng=index!=2,appOnly=false,
                dedicatedRawOnly=dedicated)
            capture.recordShutter(request)
            val jpegHash=realJpeg(capture.jpeg,index)
            raw.copyTo(capture.dng)
            capture.enqueue(request)
            when(index){
                0,5->assertTrue(capture.dng.delete()) // previously complete RAW is missing
                1->capture.dng.writeBytes(byteArrayOf()) // truncated to zero, not an original
                2->Unit // contradicts explicit RAW choice; preserve both, no JPEG print
                3->assertEquals(capture.original(true),capture.retainCompleted(true)) // already filed, not republish
                4->{capture.start();assertTrue(capture.dng.delete())} // previous process may have started a print
            }
            Case(capture,request,jpegHash,index in setOf(2,3))
        }
        assertEquals(6,SpCameraStorage.previousCaptures(app,System.currentTimeMillis()+60_000).size)
        // Robolectric reuses the process-scoped roll across these test methods.
        // Its earlier shot is not one of this restart's six admissions.
        val oldIds=SpCameraDevelop.shots.value.map{it.id}.toSet()
        SpCameraDevelop.recover(app,System.currentTimeMillis()+60_000)
        val recovered=SpCameraDevelop.shots.value
        assertEquals(6,recovered.count{it.id !in oldIds})
        assertEquals(oldIds,recovered.map{it.id}.filter{it in oldIds}.toSet())
        for(case in cases){
            val c=case.capture
            val jpeg=c.original(false)
            assertEquals(case.jpegHash,hash(jpeg))
            assertNull(c.readQueued());assertNull(c.readInterrupted())
            val selected=c.original(case.keptRaw)
            assertPrivate(selected,case.keptRaw,!case.keptRaw)
            assertEquals(case.request,SpCameraStorage.retainedShutter(app,SpCameraStorage.uriFor(app,selected)))
            if(case.keptRaw)assertEquals(rawHash,hash(c.original(true)))
            else assertFalse(c.original(true).isFile)
        }
        // Recovery is idempotent; no second develop or public row even if
        // the same startup callback is delivered again.
        val ids=SpCameraDevelop.shots.value.map{it.id}
        SpCameraDevelop.recover(app,System.currentTimeMillis()+60_000)
        assertEquals(ids,SpCameraDevelop.shots.value.map{it.id})
        assertEquals(rawHash,hash(raw));assertEquals(0,media.writes)
    }

    private class NoPublicMedia:ContentProvider(){
        @Volatile var writes=0
        override fun onCreate()=true
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
        override fun getType(uri:Uri)="image/jpeg"
        override fun insert(uri:Uri,values:ContentValues?):Uri?{writes++;throw AssertionError("unexpected public insert")}
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int{writes++;throw AssertionError("unexpected public update")}
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int{writes++;throw AssertionError("unexpected public delete")}
        override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{writes++;throw AssertionError("unexpected public file open")}
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraShutterIdentityTest{
    private val app get()=RuntimeEnvironment.getApplication()
    private val directory get()=SpCameraStorage.directory(app)
    private val time=1726789876000L
    private fun request(ev:Float):SpCameraCaptureFiles.Request{
        val frozen=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.CLASSIC,ColorSpace.SRGB,95,
            FrameSpec(FilmBorder.STRIP_135),false,true,false)
        return SpCameraCaptureFiles.Request("fujifilm_velvia_100","BALANCED",ev,true,appOnly=true,shotSettings=frozen)
    }
    private fun claim(c:SpCameraCaptureFiles)=c.jpeg.resolveSibling(c.jpeg.nameWithoutExtension+".claim")
    private fun marker(c:SpCameraCaptureFiles)=File(File(directory,"shutter-recipes"),c.jpeg.nameWithoutExtension+".properties")
    private fun dispose(c:SpCameraCaptureFiles){c.original(true).delete();c.original(false).delete();c.discard();c.discardUncapturedShutter()}
    private fun sha(file:File)=file.inputStream().use{input->
        val digest=MessageDigest.getInstance("SHA-256");val b=ByteArray(65536)
        while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)}
        digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun rawFixture():File{
        val path=System.getenv("ARGENTROOM_STRICT_RAW_FIXTURE")
        if(System.getenv("ARGENTROOM_STRICT_RAW_PROOF")!="1")org.junit.Assume.assumeTrue("CC0 DNG fixture",path!=null)
        val file=File(requireNotNull(path))
        assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",sha(file))
        return file
    }

    @Test fun consecutiveEmptyOrdinaryHighRawAndDerivedStemsAtSameMillisAreDistinct(){
        val captures=(0 until 3).map{SpCameraStorage.newCapture(app,time)}
        try{
            assertEquals(3,captures.map{it.dng.name}.toSet().size)
            assertTrue(captures.all{claim(it).isFile})
            captures.forEachIndexed{i,c->c.recordShutter(request(i*.25f))}
            captures.forEachIndexed{i,c->assertEquals(request(i*.25f),c.readShutter())}
            assertEquals(3,captures.map{sha(marker(it))}.toSet().size)
        }finally{captures.forEach(::dispose)}
    }

    @Test fun exactSameTimestampConcurrentAllocationClaimsBeforeReturning(){
        val pool=Executors.newFixedThreadPool(6);val gate=CountDownLatch(1)
        val jobs=(0 until 24).map{pool.submit<SpCameraCaptureFiles>{
            assertTrue(gate.await(10,TimeUnit.SECONDS));SpCameraStorage.newCapture(app,time+50)
        }}
        val captures=mutableListOf<SpCameraCaptureFiles>()
        try{
            gate.countDown();jobs.forEach{captures+=it.get(20,TimeUnit.SECONDS)}
            assertEquals(24,captures.map{it.jpeg.name}.toSet().size)
            assertTrue(captures.all{claim(it).isFile&&!it.jpeg.exists()&&!it.dng.exists()})
        }finally{pool.shutdownNow();captures.forEach(::dispose)}
    }

    @Test fun repeatedOrConcurrentShutterRecordCannotReplaceWinner(){
        val c=SpCameraStorage.newCapture(app,time+100)
        val pool=Executors.newFixedThreadPool(2);val go=CountDownLatch(1)
        try{
            val candidates=listOf(request(.75f),request(-1.25f))
            val jobs=candidates.map{recipe->pool.submit<Pair<SpCameraCaptureFiles.Request,Boolean>>{
                assertTrue(go.await(10,TimeUnit.SECONDS))
                val reopened=SpCameraCaptureFiles(directory,c.jpeg.nameWithoutExtension)
                recipe to runCatching{reopened.recordShutter(recipe)}.isSuccess
            }}
            go.countDown()
            val results=jobs.map{it.get(20,TimeUnit.SECONDS)}
            val winner=results.single{it.second}.first
            val before=sha(marker(c))
            assertEquals(winner,c.readShutter())
            assertThrows(IOException::class.java){c.recordShutter(request(2f))}
            assertEquals(before,sha(marker(c)));assertEquals(winner,c.readShutter())
        }finally{pool.shutdownNow();dispose(c)}
    }

    @Test fun directorySyncFailureAfterRecordDoesNotAuthorizeLiveShutterAndRestartReleasesEmptyClaim(){
        val c=SpCameraStorage.newCapture(app,time+150)
        var attemptedSync=false
        val io=object:CameraOriginalIo by JvmCameraOriginalIo{
            override fun syncDirectory(path:File){
                if(path.name=="shutter-recipes"){attemptedSync=true;throw IOException("injected shutter directory fsync")}
                JvmCameraOriginalIo.syncDirectory(path)
            }
        }
        val writer=SpCameraCaptureFiles(directory,c.jpeg.nameWithoutExtension,CameraOriginalPromotion(io))
        try{
            assertThrows(IOException::class.java){writer.recordShutter(request(1f))}
            assertTrue(attemptedSync)
            // A complete file may happen to exist after the failed syscall,
            // but neither image callback nor queue submission was admitted.
            assertTrue(claim(c).isFile);assertNull(c.readQueued());assertNull(c.readInterrupted())
            assertFalse(c.jpeg.exists());assertFalse(c.dng.exists())
            val reopened=SpCameraStorage.previousCaptures(app,Long.MAX_VALUE).single{it.jpeg.name==c.jpeg.name}
            reopened.discard()
            assertFalse(claim(c).exists());assertNull(reopened.readShutter())
            assertFalse(marker(c).exists())
            assertEquals(emptyList<File>(),listOf(c.original(true),c.original(false)).filter{it.exists()})
        }finally{dispose(c)}
    }

    @Test fun restartClearsOnlyStaleClaimAndNotOriginalOrSameShutterRecipe(){
        val c=SpCameraStorage.newCapture(app,time+200)
        val file=rawFixture();val expected=sha(file)
        val admitted=request(.75f)
        try{
            c.recordShutter(admitted)
            file.copyTo(c.dng);c.retainDngOnly()
            assertTrue(claim(c).isFile)
            assertEquals(expected,sha(c.original(true)))
            val reopened=SpCameraStorage.previousCaptures(app,Long.MAX_VALUE).single{it.jpeg.name==c.jpeg.name}
            reopened.discard()
            assertFalse(claim(c).exists());assertEquals(admitted,reopened.readShutter())
            assertEquals(expected,sha(c.original(true)));assertEquals(expected,sha(file))
            // The still-retained original/shutter identity prevents reused names.
            val another=SpCameraStorage.newCapture(app,time+200)
            try{assertNotEquals(c.dng.name,another.dng.name)}finally{dispose(another)}
        }finally{dispose(c)}
    }
}

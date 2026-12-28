// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import androidx.core.content.FileProvider
import com.argentroom.app.look.Recipes
import com.argentroom.app.source.SharedSourceCopies
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraStagingRecoveryTest{
    private val app get()=RuntimeEnvironment.getApplication()
    private val dir get()=SpCameraStorage.directory(app)
    @Before fun providers()=bindCameraTestProviders(app)
    private fun prior(n:Int)=SpCameraCaptureFiles(dir,"Argentroom_20261201_120000_%03d".format(java.util.Locale.US,n))
        .also{it.prepare();assertTrue(it.reserveStem())}
    private fun clean(c:SpCameraCaptureFiles){
        c.original(true).delete();c.original(false).delete();c.discard()
        val stem=c.dng.nameWithoutExtension
        for(suffix in listOf(".maxraw-part",".maxraw-seal",".dng.fresh-part",".jpg.fresh-part"))
            File(c.dng.parentFile,stem+suffix).delete()
        c.discardUncapturedShutter()
    }
    private fun digest(file:File)=file.inputStream().use{input->
        val sha=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(65536)
        while(true){val n=input.read(buffer);if(n<0)break;sha.update(buffer,0,n)}
        sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun fixture():File{
        val p=System.getenv("ARGENTROOM_STRICT_RAW_FIXTURE")
        if(System.getenv("ARGENTROOM_STRICT_RAW_PROOF")!="1")org.junit.Assume.assumeTrue("Pinned actual CC0 DNG",p!=null)
        val source=File(requireNotNull(p))
        assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",digest(source))
        return source
    }
    private fun target():Pair<File,Uri>{
        val file=File(File(app.filesDir,SharedSourceCopies.DIR),"recovered-unverified.dng")
        file.parentFile!!.mkdirs();file.writeBytes(byteArrayOf())
        return file to FileProvider.getUriForFile(app,SharedSourceCopies.authority(app),file)
    }

    @Test fun copyActualDngFromFailedStageAndKeepItOutOfNormalArchive(){
        val c=prior(111);val catalog=CameraStagedRecoveryCatalog();val f=fixture()
        try{
            f.copyTo(c.dng)
            val sha=digest(c.dng);val cutoff=System.currentTimeMillis()+10_000
            assertTrue(catalog.entries.value.isEmpty())
            catalog.recordPriorFailure(app,c,cutoff,StagedRecoveryReason.RETENTION_FAILED)
            val entry=catalog.entries.value.single()
            assertEquals(c.dng.name,entry.name);assertEquals(f.length(),entry.bytes)
            assertFalse(CameraOriginalArchive.list(app).originals.any{it.name==c.dng.name})
            val (copy,uri)=target()
            assertEquals(sha,catalog.copyToNewDocument(app,entry.name,uri){true})
            assertEquals(sha,digest(copy));assertEquals(sha,digest(c.dng));assertEquals(sha,digest(f))
            assertFalse(c.original(true).exists())
            assertFalse(Recipes.exists(app,Recipes.keyFor(SpCameraStorage.uriFor(app,c.original(true)))))
            assertThrows(IllegalArgumentException::class.java){
                catalog.copyToNewDocument(app,entry.name,SpCameraStorage.uriFor(app,c.dng)){true}
            }
        }finally{clean(c)}
    }

    @Test fun replacedSameLengthSourceAndCancellationNeverClaimVerifiedCopy(){
        val c=prior(112);val catalog=CameraStagedRecoveryCatalog()
        try{
            fixture().copyTo(c.dng)
            val sha=digest(c.dng)
            catalog.recordPriorFailure(app,c,System.currentTimeMillis()+10_000,StagedRecoveryReason.MAXIMUM_UNVERIFIED)
            val entry=catalog.entries.value.single();val (out,uri)=target()
            var polls=0
            assertThrows(kotlinx.coroutines.CancellationException::class.java){
                catalog.copyToNewDocument(app,entry.name,uri){++polls<6}
            }
            assertEquals(sha,digest(c.dng));assertTrue(c.dng.isFile)
            val oldStamp=c.dng.lastModified();val replacement=File(c.dng.parentFile,"new-inode")
            fixture().copyTo(replacement)
            assertTrue(c.dng.delete());assertTrue(replacement.renameTo(c.dng));assertTrue(c.dng.setLastModified(oldStamp))
            assertEquals(sha,digest(c.dng)) // even equal bytes at a new inode are not the admitted source
            assertThrows(IOException::class.java){catalog.copyToNewDocument(app,entry.name,uri){true}}
            assertEquals(sha,digest(c.dng));assertTrue(out.exists())
        }finally{clean(c)}
    }

    @Test fun actualStartupListsOnlyFailedPriorSourcesNotSuccessfulOrCurrentWriter(){
        val conflict=prior(113);val success=prior(114);val max=prior(115);val fresh=prior(116)
        val current=SpCameraStorage.newCapture(app,1726789430000L)
        val cutoff=System.currentTimeMillis()+10_000
        val flag=SpCameraDevelop::class.java.getDeclaredField("recoveryStarted").apply{isAccessible=true}
            .get(SpCameraDevelop) as java.util.concurrent.atomic.AtomicBoolean
        val old=flag.getAndSet(false)
        try{
            fixture().copyTo(conflict.dng);val original=digest(conflict.dng)
            conflict.original(true).writeBytes(byteArrayOf(1,2,3))
            success.jpeg.writeBytes(byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),1,2))
            current.dng.writeBytes(byteArrayOf(2,3,4));assertTrue(current.dng.setLastModified(cutoff-50_000))
            val maxPart=File(max.dng.parentFile,max.dng.nameWithoutExtension+".maxraw-part").apply{writeBytes(byteArrayOf(73,73,42,0,4))}
            File(max.dng.parentFile,max.dng.nameWithoutExtension+".maxraw-seal").writeText("not a valid receipt")
            val freshPart=File(fresh.dng.parentFile,fresh.dng.name+".fresh-part").apply{writeBytes(byteArrayOf(73,73,42,0,7))}
            SpCameraDevelop.recover(app,cutoff)
            val observed=CameraStagedRecoveryRuntime.catalog.entries.value.associateBy{it.name}
            assertEquals(StagedRecoveryReason.RETENTION_FAILED,observed[conflict.dng.name]?.reason)
            assertEquals(StagedRecoveryReason.MAXIMUM_UNVERIFIED,observed[maxPart.name]?.reason)
            assertEquals(StagedRecoveryReason.FRESH_PAIR_UNVERIFIED,observed[freshPart.name]?.reason)
            assertFalse(observed.containsKey(success.jpeg.name));assertTrue(success.original(false).isFile)
            assertFalse(observed.containsKey(current.dng.name));assertTrue(current.dng.isFile)
            assertFalse(current.original(true).exists())
            assertFalse(observed.keys.any{it.endsWith(".seal")||it.endsWith("maxraw-seal")})
            assertEquals(original,digest(conflict.dng));assertArrayEquals(byteArrayOf(1,2,3),conflict.original(true).readBytes())
        }finally{flag.set(old);listOf(conflict,success,max,fresh,current).forEach(::clean)}
    }

    @Test fun catalogRejectsActiveClaimNewerThanCutoffAndSymbolicPaths(){
        val active=SpCameraStorage.newCapture(app,1726789430100L);val old=prior(117)
        val c=CameraStagedRecoveryCatalog()
        try{
            active.dng.writeBytes(byteArrayOf(1,2));old.jpeg.writeBytes(byteArrayOf(3,4))
            val cutoff=System.currentTimeMillis()
            assertTrue(active.dng.setLastModified(cutoff-10_000))
            assertTrue(old.jpeg.setLastModified(cutoff+1000))
            Files.createSymbolicLink(old.dng.toPath(),active.dng.toPath())
            c.recordPriorFailure(app,active,cutoff,StagedRecoveryReason.RETENTION_FAILED)
            c.recordPriorFailure(app,old,cutoff,StagedRecoveryReason.RETENTION_FAILED)
            assertTrue(c.entries.value.isEmpty())
        }finally{
            old.dng.delete()
            clean(old);clean(active)
        }
    }
}

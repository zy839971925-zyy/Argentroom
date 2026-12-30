// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.render.CropBox
import com.argentroom.app.render.sampledDisplayRegionBitmap
import com.argentroom.engine.LinearImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun testArchiveCaptureReport(input:CaptureActualInput=CaptureActualInput.DNG):CameraCaptureReport{
    val source=CaptureExtent(759,1012)
    return CameraCaptureReport(null,input,CaptureFallback.NONE,CameraPixelLimit.MAX,1f,
        CaptureSourceHeader(if(input==CaptureActualInput.JPEG)source else null,null,null),null,
        CaptureDecodedGeometry(source,source),CaptureRenderGeometry(source,source,source),source)
}

internal data class ArchiveProofFixture(val source:File,val uri:Uri,val receipt:CameraPrintLedger.Pending)

internal fun archiveProofFixture(app:Context,at:Long,cameraCapture:Boolean=true,
    useReal:Boolean=false):ArchiveProofFixture{
    val capture=SpCameraStorage.newCapture(app,at)
    val real=System.getenv("ARGENTROOM_CONTACT_DNG")?.let(::File)
    if(useReal&&real?.isFile==true)real.copyTo(capture.dng) else capture.dng.writeBytes(ByteArray(65536){(it%251).toByte()})
    val source=checkNotNull(capture.retainCompleted(true))
    val uri=SpCameraStorage.uriFor(app,source)
    val print=ByteArray(4096){(it%255).toByte()} // storage receipt contract, not a hardware capture
    val hash=ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(print))
    val recipe=Presets.toJsonString(ParamsState().apply{filmProfile="kodak_vision3_500t"})
    val receipt=checkNotNull(CameraPrintLedger(app).prepare(uri,recipe,print.size.toLong(),hash,
        cameraCapture=cameraCapture,captureReport=testArchiveCaptureReport()))
    return ArchiveProofFixture(source,uri,receipt)
}
private fun sourceHash(file:File)=ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraArchiveContactStoreTest{
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun providers()=bindCameraTestProviders(app)
    private fun solid(w:Int=800,h:Int=600,color:Int=Color.RED)=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{eraseColor(color)}
    private fun file(uri:Uri)=File(app.cacheDir,"camera-contacts-v1/${Recipes.keyFor(uri)}.contact")
    private fun shot(uri:Uri,latent:Bitmap,raw:Bitmap,print:Bitmap)=SpCameraShot(
        1L,uri,uri.lastPathSegment.orEmpty(),"Film",SpShotPhase.DONE,latent.asImageBitmap(),print.asImageBitmap(),null,
        captureProof=raw.asImageBitmap(),captureProofIsRaw=false,captureReport=testArchiveCaptureReport())
    @Test fun existingPhotoSelectionNeverUsesTheDevelopedPrintOrFailedJpegFallback(){
        val uri=Uri.parse("content://archive/source.dng")
        val latent=solid(color=Color.RED);val raw=solid(color=Color.GREEN);val print=solid(color=Color.BLUE)
        try{
            val x=shot(uri,latent,raw,print)
            assertEquals(ArchiveContactKind.SAME_SHUTTER_JPEG,existingArchiveContact(x)?.kind)
            assertSame(latent,existingArchiveContact(x)?.image?.asAndroidBitmap())
            assertEquals(ArchiveContactKind.RAW_PROOF,existingArchiveContact(x.copy(captureProofIsRaw=true))?.kind)
            assertSame(raw,existingArchiveContact(x.copy(captureProofIsRaw=true))?.image?.asAndroidBitmap())
            assertNull(existingArchiveContact(x.copy(captureProofIsRaw=true,captureProof=null)))
            assertNull(existingArchiveContact(x.copy(dedicatedRawOnly=true)))
            assertNull(existingArchiveContact(x.copy(phase=SpShotPhase.FAILED)))
            assertNull(existingArchiveContact(x.copy(failed=true)))
            assertNull(existingArchiveContact(x.copy(captureReport=testArchiveCaptureReport(CaptureActualInput.JPEG))))
            assertNull(existingArchiveContact(x.copy(captureReport=null)))
            assertNull(existingArchiveContact(x.copy(latent=null,captureProof=null)))
        }finally{latent.recycle();raw.recycle();print.recycle()}
    }
    @Test fun actualStoreRequiresSealedDngReceiptAndTheSameUriThenValidatesBoundedBytes(){
        val first=archiveProofFixture(app,1_741_000_000_000L,useReal=true)
        val second=archiveProofFixture(app,1_741_000_000_001L)
        val nonCamera=archiveProofFixture(app,1_741_000_000_002L,cameraCapture=false)
        val ledger=CameraPrintLedger(app)
        val originalSha=sourceHash(first.source)
        val bitmap=solid()
        try{
            val contact=ExistingArchiveContact(first.uri,bitmap.asImageBitmap(),ArchiveContactKind.SAME_SHUTTER_JPEG)
            assertFalse(CameraArchiveContactStore.write(app,first.receipt,contact))
            assertTrue(ledger.seal(first.receipt,first.uri))
            assertTrue(ledger.seal(second.receipt,second.uri))
            assertTrue(ledger.seal(nonCamera.receipt,nonCamera.uri))
            val stamp=checkNotNull(ledger.archiveContactStamp(first.receipt))
            assertEquals(originalSha,stamp.sourceDigest)
            assertEquals(first.source.length(),stamp.sourceBytes)
            assertFalse(CameraArchiveContactStore.write(app,second.receipt,contact))
            assertFalse(CameraArchiveContactStore.write(app,nonCamera.receipt,contact.copy(original=nonCamera.uri)))
            assertTrue(CameraArchiveContactStore.write(app,first.receipt,contact))
            val cached=checkNotNull(CameraArchiveContactStore.read(app,first.uri))
            try{
                assertEquals(ArchiveContactKind.SAME_SHUTTER_JPEG,cached.kind)
                assertEquals(320,cached.bitmap.width);assertEquals(240,cached.bitmap.height)
                assertTrue(Color.red(cached.bitmap.getPixel(20,20))>220)
            }finally{cached.bitmap.recycle()}
            assertTrue(file(first.uri).length() in 1..132*1024L)
            assertFalse(bitmap.isRecycled)
            assertNull(CameraArchiveContactStore.read(app,second.uri))
            assertEquals(originalSha,sourceHash(first.source))
            // Cache is historical: a changed retained source stat or missing
            // sealed receipt must hide it without a full file decode.
            val modified=first.source.lastModified()
            assertTrue(first.source.setLastModified(modified+12000L))
            assertNull(CameraArchiveContactStore.read(app,first.uri))
            assertEquals(originalSha,sourceHash(first.source))
            // The old original hash did not admit the newly observed stat;
            // a post-seal write must fail even though the bytes match.
            assertFalse(CameraArchiveContactStore.write(app,first.receipt,contact))
        }finally{bitmap.recycle()}
    }
    @Test fun replacingAnOriginalByIdenticalBytesAtTheSamePathCannotAuthorizeAHistoricalContact(){
        val fixture=archiveProofFixture(app,1_741_100_000_000L)
        assertTrue(CameraPrintLedger(app).seal(fixture.receipt,fixture.uri))
        val bitmap=solid()
        try{
            val contact=ExistingArchiveContact(fixture.uri,bitmap.asImageBitmap(),ArchiveContactKind.SAME_SHUTTER_JPEG)
            assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,contact))
            val hash=sourceHash(fixture.source)
            val oldStamp=checkNotNull(CameraPrintLedger(app).archiveContactStamp(fixture.receipt))
            val replacement=File(fixture.source.parentFile,"different-inode-test.tmp")
            fixture.source.copyTo(replacement)
            assertTrue(replacement.setLastModified(fixture.source.lastModified()))
            assertTrue(replacement.renameTo(fixture.source))
            assertEquals(hash,sourceHash(fixture.source))
            assertEquals(oldStamp.modifiedMs,fixture.source.lastModified())
            assertNull(CameraPrintLedger(app).archiveContactStamp(fixture.receipt))
            assertNull(CameraArchiveContactStore.read(app,fixture.uri))
            assertFalse(CameraArchiveContactStore.write(app,fixture.receipt,contact))
        }finally{bitmap.recycle()}
    }
    @Test fun identicalEditorRepublishKeepsExistingCaptureIdentityButHistoricalReceiptCannotMintContact(){
        val fixture=archiveProofFixture(app,1_741_200_000_000L)
        val ledger=CameraPrintLedger(app)
        assertTrue(ledger.seal(fixture.receipt,fixture.uri))
        val bitmap=solid()
        try{
            val contact=ExistingArchiveContact(fixture.uri,bitmap.asImageBitmap(),ArchiveContactKind.SAME_SHUTTER_JPEG)
            assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,contact))
            val recipe=Presets.toJsonString(ParamsState().apply{filmProfile="kodak_vision3_500t"})
            val editor=checkNotNull(ledger.prepare(fixture.uri,recipe,fixture.receipt.printBytes,fixture.receipt.printDigest))
            assertFalse(CameraArchiveContactStore.write(app,editor,contact)) // an editor save never creates a capture proof
            assertTrue(ledger.seal(editor,fixture.uri))
            val prior=checkNotNull(CameraArchiveContactStore.read(app,fixture.uri));prior.bitmap.recycle()
            val seal=File(fixture.receipt.directory,"receipt.json")
            val old=org.json.JSONObject(seal.readText()).apply{remove("contactFileIdentity")}
            seal.writeText(old.toString())
            assertNull(ledger.archiveContactStamp(fixture.receipt))
            assertNull(CameraArchiveContactStore.read(app,fixture.uri))
            assertFalse(CameraArchiveContactStore.write(app,fixture.receipt,contact))
            // Absence only hides the historical contact cache. The original
            // is still retained (legacy print recovery has its own tests).
            assertTrue(SpCameraStorage.isRetainedOriginal(app,fixture.uri))
        }finally{bitmap.recycle()}
    }
    @Test fun cancelledAtomicWriteKeepsTheOlderValidProofAndCorruptCacheDoesNotTouchOriginal(){
        val fixture=archiveProofFixture(app,1_742_000_000_000L)
        assertTrue(CameraPrintLedger(app).seal(fixture.receipt,fixture.uri))
        val source=sourceHash(fixture.source)
        val old=solid(color=Color.RED);val replacement=solid(color=Color.GREEN)
        try{
            val contact=ExistingArchiveContact(fixture.uri,old.asImageBitmap(),ArchiveContactKind.SAME_SHUTTER_JPEG)
            assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,contact))
            val existing=file(fixture.uri).readBytes()
            var calls=0
            val stopped=runCatching{
                CameraArchiveContactStore.write(app,fixture.receipt,contact.copy(image=replacement.asImageBitmap(),kind=ArchiveContactKind.RAW_PROOF)){
                    if(++calls==4)throw CancellationException("archive write cancelled")
                }
            }.exceptionOrNull()
            assertTrue(stopped is CancellationException)
            assertArrayEquals(existing,file(fixture.uri).readBytes())
            val read=checkNotNull(CameraArchiveContactStore.read(app,fixture.uri))
            assertEquals(ArchiveContactKind.SAME_SHUTTER_JPEG,read.kind);read.bitmap.recycle()
            file(fixture.uri).writeBytes(existing.copyOf(existing.size-7))
            assertNull(CameraArchiveContactStore.read(app,fixture.uri))
            assertEquals(source,sourceHash(fixture.source))
            assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,contact))
            val seal=fixture.receipt.directory.listFiles()!!.single{it.name=="receipt.json"}
            val sealedBytes=seal.readBytes();assertTrue(seal.delete())
            assertNull(CameraArchiveContactStore.read(app,fixture.uri))
            seal.writeBytes(sealedBytes)
            // Explicitly remove the entire disposable cache: no original
            // or recipe file should be affected (uninstall remains distinct).
            file(fixture.uri).delete()
            assertNull(CameraArchiveContactStore.read(app,fixture.uri))
            assertEquals(source,sourceHash(fixture.source))
        }finally{old.recycle();replacement.recycle()}
    }
    @Test fun boundedPruneLeavesNonCacheFilesAndKeepsNewestAdmittedItem(){
        val dir=File(app.cacheDir,"proof-prune").apply{mkdirs()}
        fun entry(c:Char,n:Int)=File(dir,c.toString().repeat(64)+".contact").apply{writeBytes(ByteArray(n))}
        val old=entry('a',90).apply{setLastModified(1000)}
        val middle=entry('b',90).apply{setLastModified(2000)}
        val fresh=entry('c',90).apply{setLastModified(3000)}
        val unrelated=File(dir,"not-a-contact").apply{writeBytes(ByteArray(500))}
        assertTrue(CameraArchiveContactStore.prune(dir,180,2,fresh))
        assertFalse(old.exists());assertTrue(middle.exists());assertTrue(fresh.exists());assertTrue(unrelated.exists())
        assertTrue(CameraArchiveContactStore.prune(dir,90,1,fresh))
        assertFalse(middle.exists());assertTrue(fresh.exists());assertTrue(unrelated.exists())
    }
    @Test fun actualDecodedIndoorRawContactIsResizedAndBoundToTheUntouchedRealDng(){
        val rawPath=System.getenv("ARGENTROOM_CONTACT_DNG")
        val linearPath=System.getenv("ARGENTROOM_CONTACT_F32")
        org.junit.Assume.assumeTrue("licensed native-decoded RAW not requested",rawPath!=null&&linearPath!=null)
        val fixture=archiveProofFixture(app,1_743_000_000_000L,useReal=true)
        val source=sourceHash(fixture.source)
        assertEquals(sourceHash(File(checkNotNull(rawPath))),source)
        assertTrue(CameraPrintLedger(app).seal(fixture.receipt,fixture.uri))
        val w=759;val h=1012
        val floats=File(checkNotNull(linearPath))
        assertEquals(w*h*12L,floats.length())
        val raw=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        floats.inputStream().channel.use{reader->while(raw.hasRemaining())check(reader.read(raw)>0)}
        raw.rewind()
        val image=LinearImage(raw,w,h)
        val proof=try{sampledDisplayRegionBitmap(image,CropBox(0,0,w,h),1440)}finally{image.close()}
        try{
            val contact=ExistingArchiveContact(fixture.uri,proof.asImageBitmap(),ArchiveContactKind.RAW_PROOF)
            val writes=mutableListOf<Double>();val reads=mutableListOf<Double>()
            repeat(12){
                val begin=System.nanoTime()
                assertTrue(CameraArchiveContactStore.write(app,fixture.receipt,contact))
                writes+=(System.nanoTime()-begin)/1e6
                val readStart=System.nanoTime()
                val cached=checkNotNull(CameraArchiveContactStore.read(app,fixture.uri))
                reads+=(System.nanoTime()-readStart)/1e6
                try{
                    assertEquals(240,cached.bitmap.width);assertEquals(320,cached.bitmap.height)
                    assertEquals(ArchiveContactKind.RAW_PROOF,cached.kind)
                }finally{cached.bitmap.recycle()}
            }
            println("RAW_ARCHIVE_CONTACT_HOST writes_ms=$writes reads_ms=$reads entry_bytes=${file(fixture.uri).length()} source_bytes=${fixture.source.length()}")
            assertEquals(source,sourceHash(fixture.source))
        }finally{proof.recycle()}
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.library.LibraryThumbnails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A real encoded JPEG with no embedded thumbnail and four distinct quadrants.
 * FileProvider exposes the actual retained bytes, with an exact EXIF orientation. */
internal fun archiveJpegFixture(app:Context,capture:SpCameraCaptureFiles,orientation:Int):File{
    val w=1200;val h=800
    val bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    try{
        val colors=IntArray(w*h){i->
            val x=i%w;val y=i/w
            if(y<h/2){if(x<w/2)Color.RED else Color.GREEN}
            else if(x<w/2)Color.BLUE else Color.YELLOW
        }
        bmp.setPixels(colors,0,w,0,0,w,h)
        capture.jpeg.outputStream().use{check(bmp.compress(Bitmap.CompressFormat.JPEG,100,it))}
    }finally{bmp.recycle()}
    ExifInterface(capture.jpeg).apply{
        setAttribute(ExifInterface.TAG_ORIENTATION,orientation.toString());saveAttributes()
    }
    return checkNotNull(capture.retainCompleted(false))
}
private fun digest(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes())

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35])
class CameraArchiveContactTest{
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun providers()=bindCameraTestProviders(app)
    @Test fun realPrivateJpegUsesTheSampledSourceRotatedOnceAndSharesItsRevisionCache()=runBlocking{
        val capture=SpCameraStorage.newCapture(app,1_730_000_000_000L)
        val jpeg=archiveJpegFixture(app,capture,ExifInterface.ORIENTATION_ROTATE_90)
        val hash=digest(jpeg)
        val entry=CameraOriginalArchive.list(app).originals.single()
        val frame=entry.browseFrame()
        val bitmap=checkNotNull(LibraryThumbnails.load(app,frame,Dispatchers.IO))
        assertEquals(320,maxOf(bitmap.width,bitmap.height))
        assertTrue(bitmap.height>bitmap.width)
        fun pixel(x:Float,y:Float)=bitmap.getPixel((bitmap.width*x).toInt(),(bitmap.height*y).toInt())
        fun near(a:Int,b:Int){
            for(component in listOf(Color::red,Color::green,Color::blue))
                assertTrue("expected $a got $b",kotlin.math.abs(component(a)-component(b))<20)
        }
        near(Color.BLUE,pixel(.25f,.25f));near(Color.RED,pixel(.75f,.25f))
        near(Color.YELLOW,pixel(.25f,.75f));near(Color.GREEN,pixel(.75f,.75f))
        assertSame(bitmap,LibraryThumbnails.load(app,frame,Dispatchers.IO))
        assertNull(LibraryThumbnails.load(app,frame.copy(raw=true),Dispatchers.IO))
        assertArrayEquals(hash,digest(jpeg))
    }
    @Test fun unsupportedRawPreviewDoesNotBorrowSameStemJpegOrUseADevelopedPrint()=runBlocking{
        val capture=SpCameraStorage.newCapture(app,1_731_000_000_000L)
        val jpg=archiveJpegFixture(app,capture,ExifInterface.ORIENTATION_NORMAL)
        capture.dng.writeBytes(ByteArray(128){(it%31).toByte()})
        val raw=checkNotNull(capture.retainCompleted(true))
        val hash=digest(raw)
        val originals=CameraOriginalArchive.list(app).originals
        val negative=originals.single{it.raw}
        val photo=originals.single{!it.raw}
        assertEquals(raw.nameWithoutExtension,jpg.nameWithoutExtension)
        assertNotNull(LibraryThumbnails.load(app,photo.browseFrame(),Dispatchers.IO))
        // No embedded JPEG. No substitution by same stem, generic provider
        // full RAW decode, or the published print is allowed.
        assertNull(LibraryThumbnails.load(app,negative.browseFrame(),Dispatchers.IO))
        assertArrayEquals(hash,digest(raw))
    }
    @Test fun archiveEnumerationCancelsWithoutPublishingPartialMetadataOrChangingSources(){
        val capture=SpCameraStorage.newCapture(app,1_735_000_000_000L)
        val jpeg=archiveJpegFixture(app,capture,ExifInterface.ORIENTATION_NORMAL)
        val hash=digest(jpeg)
        var checks=0
        val exception=runCatching{
            CameraOriginalArchive.list(app){if(++checks==2)throw kotlinx.coroutines.CancellationException("closed archive")}
        }.exceptionOrNull()
        assertTrue(exception is kotlinx.coroutines.CancellationException)
        assertEquals(2,checks)
        assertArrayEquals(hash,digest(jpeg))
        assertEquals(listOf(jpeg.name),CameraOriginalArchive.list(app).originals.map{it.name})
    }
    @Test fun searchDateFormatsAndExplicitRollOrderDoNotCrossSources(){
        val older=SpCameraStorage.newCapture(app,1_700_000_000_000L)
        val newer=SpCameraStorage.newCapture(app,1_740_000_000_000L)
        for(capture in listOf(older,newer)){
            archiveJpegFixture(app,capture,ExifInterface.ORIENTATION_NORMAL)
            capture.dng.writeBytes(byteArrayOf(1,2,3,4));checkNotNull(capture.retainCompleted(true))
        }
        val originals=CameraOriginalArchive.list(app).originals
        assertEquals(4,originals.size)
        assertSame(originals,filterCameraOriginals(originals,"ALL",""))
        val newerDate=originals.first().shutter.take(10)
        val shown=filterCameraOriginals(originals,"ALL",newerDate.replace(':','-')+" jpg")
        assertEquals(1,shown.size);assertFalse(shown.single().raw)
        val rawOnly=filterCameraOriginals(originals,"RAW","dNg")
        assertEquals(originals.filter{it.raw},rawOnly)
        val exact=filterCameraOriginals(originals,"ALL",originals.last().name.uppercase())
        assertEquals(listOf(originals.last()),exact)
        assertTrue(filterCameraOriginals(originals,"JPEG","raw").isEmpty())
        val frames=checkNotNull(cameraArchiveBrowseFrames(rawOnly.last().uri,rawOnly))
        assertEquals(rawOnly.map{it.uri.toString()},frames.map{it.uri})
        assertEquals(rawOnly.map{it.bytes},frames.map{it.sizeBytes})
        assertEquals(rawOnly.map{it.modifiedMs},frames.map{it.revision?.modifiedMs})
        assertNull(cameraArchiveBrowseFrames(shown.single().uri,rawOnly))
    }
}

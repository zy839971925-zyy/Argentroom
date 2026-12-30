// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import com.argentroom.app.diagnostics.Diagnostics
import com.argentroom.app.export.ExportEdgeEvidence
import com.argentroom.app.export.ExportEncodedProbe
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.look.BorderRect
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FilmBorderGeometry
import com.argentroom.app.look.FilmBorderRenderer
import com.argentroom.app.look.FrameLook
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.render.MemoryBudgetDeniedException
import com.argentroom.engine.MemoryBudgetStage
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportEncodedProbeTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val closeGuard = org.robolectric.junit.rules.CloseGuardRule()

    private fun digest(file: File): ByteArray =
        file.inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val block = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                md.update(block, 0, n)
            }
            md.digest()
        }

    // Whole decode is allowed ONLY for these small, artificial reference fixtures,
    // independent of the production observer's read-only region decoder.
    private fun checkRegion(e: ExportEdgeEvidence.Evidence?, full: Bitmap, rect: BorderRect) {
        val region = requireNotNull(e)
        val expected = requireNotNull(ExportEdgeEvidence.scanBitmap(full, rect.left, rect.top, rect.width, rect.height))
        assertEquals(rect.width, region.width)
        assertEquals(minOf(16, rect.height), region.height)
        assertEquals(expected.top, region.top)
        assertEquals(expected.next, region.next)
    }

    @Test fun jpegAndPngFramePhotoRailMatchWholeDecodeAndDoNotChangeBytes() {
        // Odd dimensions and a non-MCU-aligned photo inset. Deliberately
        // inject a neutral white run in the photo's top 8 rows, not the
        // output canvas's top 16 rows. This is a diagnostic positive control,
        // never a claim to have reproduced the user's Qualcomm defect.
        for (space in listOf(ColorSpace.Named.SRGB, ColorSpace.Named.DISPLAY_P3)) {
            val photo = Bitmap.createBitmap(513, 259, Bitmap.Config.ARGB_8888, true, ColorSpace.get(space))
            photo.eraseColor(Color.rgb(72,72,72))
            for(y in 0..5) for(x in 50..96) photo.setPixel(x,y,Color.WHITE)
            val layout = requireNotNull(FilmBorderGeometry.layout(
                FrameSpec(FilmBorder.PRINT_WHITE, FrameLook(width=0.09f)), photo.width,photo.height,1))
            assertTrue(layout.image.top >= 16)
            assertTrue(layout.image.left % 8 != 0)
            val framed = FilmBorderRenderer.render(photo,layout)
            try {
                val expected = requireNotNull(ExportEdgeEvidence.scanBitmap(photo))
                assertEquals(6*47, expected.top.nearWhite)
                assertEquals(0, expected.next.nearWhite)
                assertEquals(0, requireNotNull(ExportEdgeEvidence.scanBitmap(framed)).top.nearWhite)
                for (format in listOf(Bitmap.CompressFormat.JPEG,Bitmap.CompressFormat.PNG)) {
                    val stage = tmp.newFile("private-source-sentinel-$space-$format.part")
                    stage.outputStream().use { assertTrue(framed.compress(format,95,it)) }
                    val hash = digest(stage)
                    var reserved = 0L
                    var released = false
                    val result = ExportEncodedProbe.inspect(framed,stage,stage.length(),layout.image) { bytes ->
                        assertFalse(released); assertEquals(0L,reserved); reserved=bytes
                        AutoCloseable { released=true }
                    }
                    assertEquals("ok",result.status)
                    assertTrue(result.framed && released)
                    assertEquals(ExportEncodedProbe.estimateBytes(framed.width,framed.height,stage.length()),reserved)
                    assertEquals(expected,result.beforePhoto)
                    val whole = requireNotNull(BitmapFactory.decodeFile(stage.path,BitmapFactory.Options().apply {
                        inPreferredConfig=Bitmap.Config.ARGB_8888
                        inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
                        inScaled=false
                    }))
                    try {
                        checkRegion(result.afterCanvas,whole,BorderRect(0,0,whole.width,whole.height))
                        checkRegion(result.afterPhoto,whole,layout.image)
                        val canvasRail=requireNotNull(result.afterCanvas)
                        val photoRail=requireNotNull(result.afterPhoto)
                        assertEquals(0,canvasRail.top.nearWhite)
                        assertTrue(photoRail.top.nearWhite>0)
                        assertEquals(0,photoRail.next.nearWhite)
                        assertEquals(0,photoRail.top.nonOpaque)
                    } finally { whole.recycle() }
                    assertArrayEquals(hash,digest(stage))
                    assertFalse(result.compact().contains("private-source-sentinel"))
                    assertEquals(result.compact(),Diagnostics.sanitizeForExport(result.compact(),4096))
                    println("rail-proof size=${framed.width}x${framed.height} format=$format space=$space ${result.compact()}")
                }
            } finally { framed.recycle(); photo.recycle() }
        }
    }

    @Test fun portrait12MegapixelOddTailUsesOnlySixteenRows() {
        val image=Bitmap.createBitmap(3073,4097,Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.rgb(83,83,83))
            for(x in 112..175) for(y in 0..7) image.setPixel(x,y,Color.WHITE)
            for(format in listOf(Bitmap.CompressFormat.PNG,Bitmap.CompressFormat.JPEG)) {
                val file=tmp.newFile("large-$format.part")
                file.outputStream().use { assertTrue(image.compress(format,95,it)) }
                val hash=digest(file)
                val start=System.nanoTime()
                // Exercise actual native admission as well as native Skia codec.
                val report=ExportEncodedProbe.inspect(image,file,file.length(),null)
                assertEquals("ok",report.status)
                assertFalse(report.framed)
                assertNull(report.beforePhoto); assertNull(report.afterPhoto)
                val rail=requireNotNull(report.afterCanvas)
                assertEquals(3073,rail.width); assertEquals(16,rail.height)
                assertEquals(3073*8,rail.top.pixels); assertEquals(3073*8,rail.next.pixels)
                assertTrue(rail.top.nearWhite>=480); assertEquals(0,rail.next.nearWhite)
                assertEquals(0,rail.top.nonOpaque)
                assertArrayEquals(hash,digest(file))
                println("rail-proof size=3073x4097 format=$format elapsedMs=${(System.nanoTime()-start)/1_000_000} ${report.compact()}")
            }
        } finally {image.recycle()}
    }

    @Test fun boundsMemoryDenialShortImageAndInvalidCodecDoNotTouchStageOrLeakNames() {
        assertNull(ExportEncodedProbe.estimateBytes(32769,8,100))
        assertNull(ExportEncodedProbe.estimateBytes(10000,10000,100))
        assertNull(ExportEncodedProbe.estimateBytes(100,100,64L*1024*1024+1))
        assertNull(ExportEncodedProbe.estimateBytes(Int.MAX_VALUE,Int.MAX_VALUE,1))
        val tiny=Bitmap.createBitmap(19,9,Bitmap.Config.ARGB_8888)
        try {
            tiny.eraseColor(Color.BLACK)
            tiny.setPixel(18,8,Color.WHITE)
            val file=tmp.newFile("sentinel-private.jpg")
            file.outputStream().use { assertTrue(tiny.compress(Bitmap.CompressFormat.PNG,100,it)) }
            val hash=digest(file)
            fun admitted(bytes:Long)=AutoCloseable {}
            assertEquals("bounds",ExportEncodedProbe.inspect(tiny,file,file.length()+1,null) {error("bad length reserved")}.status)
            assertEquals("bounds",ExportEncodedProbe.inspect(tiny,file,file.length(),BorderRect(-1,0,5,1)) {error("bad rect reserved")}.status)
            assertEquals("memory",ExportEncodedProbe.inspect(tiny,file,file.length(),null) {
                throw MemoryBudgetDeniedException(it,MemoryBudgetStage.DECODE)
            }.status)
            val short=ExportEncodedProbe.inspect(tiny,file,file.length(),null,::admitted)
            assertEquals("ok",short.status)
            val shortRail=requireNotNull(short.afterCanvas)
            assertEquals(9,shortRail.height)
            assertEquals(19*8,shortRail.top.pixels)
            assertEquals(19,shortRail.next.pixels); assertEquals(1,shortRail.next.nearWhite)
            assertArrayEquals(hash,digest(file))
            val validOtherSize=Bitmap.createBitmap(20,9,Bitmap.Config.ARGB_8888)
            try {
                val mismatched=ExportEncodedProbe.inspect(validOtherSize,file,file.length(),null,::admitted)
                assertEquals("dimensions",mismatched.status)
            } finally {validOtherSize.recycle()}
            val corrupt=tmp.newFile("private-sentinel.txt").apply{writeText("not an image")}
            val corruptHash=digest(corrupt)
            val bad=ExportEncodedProbe.inspect(tiny,corrupt,corrupt.length(),null,::admitted)
            assertTrue(bad.status in listOf("decoder","unavailable"))
            assertFalse(bad.compact().contains("private-sentinel"))
            assertArrayEquals(corruptHash,digest(corrupt))
        } finally {tiny.recycle()}
    }

    @Test fun cancelledUntracedAndUnsupportedExportsNeverConsumeOneShot() {
        val empty=tmp.newFile()
        val bitmap=Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888)
        try {
            ExportEncodedProbe.disarm()
            assertNull(ExportEncodedProbe.requestFor(ExportFormat.JPEG))
            ExportEncodedProbe.arm()
            val first=requireNotNull(ExportEncodedProbe.requestFor(ExportFormat.PNG))
            assertNull(ExportEncodedProbe.requestFor(ExportFormat.ULTRA_HDR))
            for(format in listOf(ExportFormat.ULTRA_HDR,ExportFormat.PNG16,ExportFormat.TIFF)) {
                ExportEncodedProbe.afterPublication(format,bitmap,empty,1,null,1,1,first){false}
                assertEquals(first,ExportEncodedProbe.pendingRequest.value)
            }
            ExportEncodedProbe.afterPublication(ExportFormat.JPEG,bitmap,empty,1,null,1,1,first){true}
            assertEquals(first,ExportEncodedProbe.pendingRequest.value)
            ExportEncodedProbe.afterPublication(ExportFormat.JPEG,bitmap,empty,1,null,null,null,first){false}
            assertEquals(first,ExportEncodedProbe.pendingRequest.value)
            ExportEncodedProbe.disarm(); ExportEncodedProbe.arm()
            val second=requireNotNull(ExportEncodedProbe.requestFor(ExportFormat.JPEG))
            assertNotEquals(first,second)
            // A stale export and one started before arming cannot consume the new request.
            ExportEncodedProbe.afterPublication(ExportFormat.JPEG,bitmap,empty,1,null,1,1,first){false}
            ExportEncodedProbe.afterPublication(ExportFormat.JPEG,bitmap,empty,1,null,1,1,null){false}
            assertEquals(second,ExportEncodedProbe.pendingRequest.value)
            ExportEncodedProbe.afterPublication(ExportFormat.JPEG,bitmap,empty,1,null,1,1,second){false}
            assertNull(ExportEncodedProbe.pendingRequest.value)
            ExportEncodedProbe.arm(); ExportEncodedProbe.disarm()
            assertNull(ExportEncodedProbe.pendingRequest.value)
        } finally { ExportEncodedProbe.disarm(); bitmap.recycle() }
    }
}

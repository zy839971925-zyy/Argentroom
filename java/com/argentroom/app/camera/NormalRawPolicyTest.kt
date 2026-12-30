// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class NormalRawPolicyTest {
    private val size = RawSize(4064,3056)
    private val main = NormalRawLens("0","2",6f,size,size,90,8f,6f)
    private fun freeze(ratio: Float, physical: Float = ratio, degrees: Int = 0) =
        requireNotNull(freezeNormal(main,degrees,ratio,ratio,ratio,physical,6f,23))
    private fun framing(mode: NativeRawMode.Normal) = CameraRawFraming(mode.digitalCrop,
        listOf(mode.lens.size.width to mode.lens.size.height),mode.lens.focalMm,true)

    @Test fun onlyLargestDngCreatorCompatibleOrdinarySize() {
        val pixel = RawSize(4080,3072)
        val maximum = RawSize(8160,6144)
        assertEquals(pixel,ordinaryRawSize(listOf(maximum,pixel,size),size,pixel))
        assertEquals(size,ordinaryRawSize(listOf(size),size,pixel))
        assertNull(ordinaryRawSize(listOf(maximum),size,pixel))
        assertNull(ordinaryRawSize(emptyList(),size,pixel))
        assertNull(ordinaryRawSize(listOf(size),size,RawSize(100,100)))
    }

    @Test fun nativeFrameRemainsWholeAndOnlyLinearExtentChanges() {
        for ((ratio,expected) in listOf(1f to (4064 to 3056),2f to (2032 to 1528),3.4f to (1195 to 898))) {
            for ((rotation,tag) in listOf(0 to 6,90 to 1,180 to 8,270 to 3)) {
                val mode = freeze(ratio,degrees=rotation)
                assertEquals(tag,mode.exif)
                val portrait = tag == 6 || tag == 8
                val w = if (portrait) size.height else size.width
                val h = if (portrait) size.width else size.height
                val f = framing(mode)
                assertTrue(f.matchesFullFrame(w,h))
                assertFalse(f.matchesFullFrame(w/2,h/2))
                assertFalse(f.matchesFocalLength(null))
                assertFalse(f.matchesFocalLength(12f))
                val (x,y) = f.extent(w.toFloat()/h,false)
                assertEquals(w/ratio,x*4064,.001f)
                assertEquals(h/ratio,y*4064,.001f)
                assertEquals(expected.first.toLong()*expected.second,cameraCropPixels(w,h,ratio,false))
            }
        }
        assertEquals(1f,framing(freeze(2f,1f)).zoom)
        assertEquals(1.7f,framing(freeze(3.4f,1.7f)).zoom)
    }

    @Test fun rejectStaleOrUnrepresentablePreview() {
        assertEquals(2f,RawWindow(1016,764,2032,1528).centeredFactor(size))
        assertNull(RawWindow(0,0,2032,1528).centeredFactor(size))
        assertNull(RawWindow(0,100,4064,2856).centeredFactor(size))
        assertNull(freezeNormal(main,0,2f,2f,1f,2f,6f,10))
        assertNull(freezeNormal(main,0,1f,2f,2f,2f,6f,10))
        assertNull(freezeNormal(main,45,2f,2f,2f,2f,6f,10))
        assertNull(freezeNormal(main,0,2f,2f,2f,.6f,6f,10))
        assertNull(freezeNormal(main,0,2f,2f,2f,2f,12f,10))
        assertNull(freezeNormal(main,0,2f,2f,2f,2f,6f,0))
        assertNull(freezeNormal(main,0,2f,2f,2f,Float.NaN,6f,10))
    }

    @Test fun preferClosestCoveringLensIncludingAdvertisedOpticalStops() {
        val tele = main.copy(physicalId="3",focalMm=12f)
        val zoom3 = tele.copy(focalMm=18f)
        val zoom5 = tele.copy(focalMm=30f)
        val candidates = listOf(main,tele,zoom3,zoom5)
        fun at(z:Float) = nearestNormalLens(main.field.at(z),candidates)
        assertEquals(main,at(1f))
        assertEquals(main,at(1.99f))
        assertEquals(tele,at(2f))
        assertEquals(zoom3,at(3.4f))
        assertEquals(zoom5,at(6f))
        assertNull(at(.6f))
        assertNull(nearestNormalLens(main.field,emptyList()))
        // Same focal length on a smaller sensor does not imply the same FOV.
        assertNull(nearestNormalLens(main.field.at(2f),listOf(tele.copy(sensorHeightMm=5f))))
    }

    @Test fun stillMustProveFrameLensAndUncroppedOrdinaryReadout() {
        fun matches(id:String?="2", focal:Float?=6f, ts:Long?=34L, actual:RawSize=size,
            full:Boolean=true, zoom:Float?=1f, normal:Boolean=true, grouped:Boolean=false, cropped:Boolean=false) =
            normalFrameFailure(freeze(3.4f),id,focal,ts,34,actual,full,zoom,normal,grouped,cropped) == null
        assertTrue(matches())
        assertFalse(matches(id="3"))
        assertFalse(matches(id=null))
        assertFalse(matches(focal=12f))
        assertFalse(matches(focal=null))
        assertFalse(matches(ts=33))
        assertFalse(matches(ts=null))
        assertFalse(matches(actual=RawSize(2032,1528)))
        assertFalse(matches(full=false))
        assertFalse(matches(zoom=3.4f))
        assertFalse(matches(normal=false))
        assertFalse(matches(grouped=true))
        assertFalse(matches(cropped=true))
    }

    @Test fun rejectionAndDeviceLossAreSingleTerminalEvents() {
        val rejected = RawBarrier()
        rejected.beginOpen()
        rejected.rejected()
        assertTrue(rejected.takeCompletion())
        assertFalse(rejected.takeCompletion())
        val lost = RawBarrier()
        lost.beginOpen()
        lost.connected()
        lost.stop()
        assertFalse(lost.takeCompletion())
        lost.closed()
        assertTrue(lost.takeCompletion())
        assertFalse(lost.takeCompletion())
    }

    @Test fun sealedRestartRequiresExactBytesAndSize() {
        val dir = Files.createTempDirectory("normal-raw").toFile()
        try {
            val destination = File(dir,"source.dng")
            val archive = File(dir,"archive.dng")
            val writer = MaxRawStaging(destination)
            val bytes = ByteArray(256) { it.toByte() }
            val dimensions = RawSize(8,8)
            writer.begin()
            writer.part.writeBytes(bytes)
            writer.sealVerified(dimensions,MessageDigest.getInstance("SHA-256").digest(bytes).rawDigestHex())
            val restart = MaxRawStaging(destination)
            assertFalse(restart.recover(archive,RawSize(8,9)))
            writer.part.writeBytes(bytes.reversedArray())
            assertFalse(restart.recover(archive,dimensions))
            assertFalse(destination.exists())
            writer.part.writeBytes(bytes)
            assertTrue(restart.recover(archive,dimensions))
            assertArrayEquals(bytes,destination.readBytes())
            assertFalse(restart.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun ownWriterRequiresFullActiveAreaFocalAndOrientation() {
        val file = File.createTempFile("raw-normal",".dng")
        try {
            val width = 128
            val height = 96
            val size = RawSize(width,height)
            val lens = main.copy(size=size,pre=size)
            val mode = requireNotNull(freezeNormal(lens,0,2f,2f,2f,2f,6f,23L))
            fun ownDng(little: Boolean, orientation:Int=6, focal:Int=600, margin:Int=8, denominator:Int=100) {
                val fields = 15
                val data = 8+2+fields*12+4
                val pixels = data+40
                val b = java.nio.ByteBuffer.allocate(pixels+2*width*height).order(
                    if (little) java.nio.ByteOrder.LITTLE_ENDIAN else java.nio.ByteOrder.BIG_ENDIAN)
                b.putShort(if(little) 0x4949 else 0x4d4d).putShort(42).putInt(8).putShort(fields.toShort())
                fun tag(id:Int,type:Int,count:Int) { b.putShort(id.toShort()).putShort(type.toShort()).putInt(count) }
                fun long(id:Int,n:Int) { tag(id,4,1); b.putInt(n) }
                fun short(id:Int,n:Int) { tag(id,3,1); b.putShort(n.toShort()).putShort(0) }
                long(256,width); long(257,height); short(258,16); short(259,1); short(262,32803)
                long(273,pixels); short(274,orientation); long(279,width*height*2)
                tag(33421,3,2); b.putShort(2).putShort(2)
                tag(33422,1,4); b.put(byteArrayOf(0,1,1,2))
                tag(37386,5,1); b.putInt(data)
                tag(50706,1,4); b.put(byteArrayOf(1,4,0,0))
                tag(50719,4,2); b.putInt(data+8)
                tag(50720,4,2); b.putInt(data+16)
                tag(50829,4,4); b.putInt(data+24)
                b.putInt(0).putInt(focal).putInt(denominator).putInt(margin).putInt(margin)
                b.putInt(width-2*margin).putInt(height-2*margin)
                b.putInt(0).putInt(0).putInt(height).putInt(width)
                file.writeBytes(b.array())
            }
            fun accepted() = verifyMaximumBayerDng(file,size,listOf(0,1,1,2),mode)
            for (little in listOf(true,false)) {
                ownDng(little)
                val bytes = file.readBytes()
                assertTrue(accepted())
                assertArrayEquals(bytes,file.readBytes())
                ownDng(little,orientation=1); assertFalse(accepted())
                ownDng(little,focal=1200); assertFalse(accepted())
                ownDng(little,denominator=0); assertFalse(accepted())
                ownDng(little,margin=24); assertFalse(accepted())
            }
        } finally { file.delete() }
    }
    @Test fun nonzeroSensorOriginMustBeNormalizedOnlyOnce() {
        val full=RawSize(4080,3072)
        val crop=RawWindow(8+1020,12+768,2040,1536)
        assertNull(crop.centeredFactor(full))
        assertEquals(2f,crop.relativeTo(8,12).centeredFactor(full))
        assertNull(crop.relativeTo(9+10,12).centeredFactor(full))
        assertEquals(1f,RawWindow(8,12,4080,3072).relativeTo(8,12).centeredFactor(full))
    }
    @Test fun activeArrayCamera2CropHasZeroOriginEvenWithDngMargins(){
        val width=4000;val height=3000
        val full=RawSize(width,height)
        assertEquals(1f,RawWindow(0,0,width,height).centeredFactor(full))
        assertEquals(2f,RawWindow(1000,750,2000,1500).centeredFactor(full))
        assertNull(RawWindow(1016,762,2000,1500).centeredFactor(full))
    }
}

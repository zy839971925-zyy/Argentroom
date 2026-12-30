// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.*
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MaximumRawGeometryTest {
    // Hypothetical public geometry, not a claim about a tested phone.
    private val g=MaximumRawGeometry(
        RawSize(4096,3072),RawWindow(0,0,4096,3072),
        RawSize(8192,6144),RawWindow(16,12,8160,6120),RawWindow(24,20,8144,6104))
    private val full=g.maximumPixel
    private val active=g.preSize
    private val pattern=listOf(0,1,1,2)

    @Test fun onlyDistinctFullRaw16ExtentsCanBeAdmitted() {
        assertTrue(g.valid)
        assertEquals(listOf(full,active),rawChoices(listOf(g.ordinaryPixel),
            listOf(full,active,RawSize(8192,6142),RawSize(8160,6118))).filter(g::admits))
        assertFalse(g.admits(g.ordinaryPixel))
        assertFalse(g.admits(RawSize(6000,5000)))
        assertFalse(g.copy(ordinaryPixel=full,ordinaryPre=RawWindow(0,0,full.width,full.height)).admits(full))
        assertFalse(g.copy(maximumPre=RawWindow(15,12,8160,6120)).admits(active))
        assertFalse(g.copy(maximumPre=RawWindow(16,12,8178,6120)).valid)
        assertFalse(g.copy(maximumActive=RawWindow(-1,0,8144,6104)).valid)
        assertEquals(listOf(12L,16L,6132L,8176L),g.activeArea(full))
        assertEquals(listOf(0L,0L,6120L,8160L),g.activeArea(active))
    }

    @Test fun fullModeSameShotCannotBeProvedByAnIdenticalSizedSensorCrop() {
        val preWindow=RawWindow(0,0,active.width,active.height)
        val correctedWindow=RawWindow(0,0,g.activeSize.width,g.activeSize.height)
        fun verify(actual:RawSize=full,stamp:Long?=9L,max:Boolean=true,focal:Float?=6.2f,
                   zoom:Float?=1f,advertised:Boolean=true,crop:RawWindow?=preWindow,
                   off:Boolean=true,rawCrop:Boolean=false,physical:RawWindow?=null,
                   domain:RawSize?=null)=maximumFullFrameFailure(g,full,actual,9,stamp,max,
            focal,6.2f,zoom,advertised,crop,off,rawCrop,physical,domain)
        assertNull(verify())
        assertNull(verify(crop=correctedWindow,off=false))
        assertNull(verify(zoom=null,advertised=false))
        assertEquals("max_geometry",verify(actual=active))
        assertEquals("raw_timestamp",verify(stamp=8L))
        assertEquals("raw_pixel_mode",verify(max=false))
        assertEquals("raw_focal",verify(focal=12f))
        assertEquals("raw_focal",verify(focal=null))
        assertEquals("raw_zoom_missing",verify(zoom=null))
        assertEquals("raw_zoom_changed",verify(zoom=2f))
        assertEquals("raw_scaler_crop",verify(crop=correctedWindow))
        assertEquals("raw_scaler_crop",verify(crop=RawWindow(16,12,8160,6120)))
        assertEquals("raw_scaler_crop",verify(crop=RawWindow(2040,1530,4080,3060)))
        assertEquals("raw_cropped",verify(rawCrop=true))
        assertEquals("raw_physical_crop",verify(physical=correctedWindow,domain=active))
        assertEquals("raw_physical_crop",verify(physical=preWindow,domain=null))
        assertNull(verify(physical=preWindow,domain=active))
    }

    @Test fun lastRaw16RowMustActuallyExistAndPackedFormatsAreNotRaw16() {
        val rect=RawWindow(0,0,full.width,full.height)
        val row=full.width*2+64
        val needed=row.toLong()*(full.height-1)+full.width*2
        fun check(format:Int=32,planeCount:Int=1,stride:Int=row,pixel:Int=2,
                  crop:RawWindow?=rect,bytes:Long=needed)=
            maximumRaw16Plane(full,format,32,crop,planeCount,stride,pixel,bytes)
        assertTrue(check())
        assertFalse(check(bytes=needed-1))
        assertFalse(check(format=37)) // Android RAW10, not RAW_SENSOR
        assertFalse(check(format=38)) // Android RAW12
        assertFalse(check(pixel=1))
        val spacedRow=full.width*4+64
        val spacedBytes=spacedRow.toLong()*(full.height-1)+(full.width-1L)*4+2
        assertTrue(check(stride=spacedRow,pixel=4,bytes=spacedBytes))
        assertFalse(check(stride=spacedRow,pixel=4,bytes=spacedBytes-1))
        assertFalse(check(planeCount=2))
        assertFalse(check(stride=full.width*2-1))
        assertFalse(check(crop=RawWindow(1,0,full.width-1,full.height)))
    }

    @Test fun outputCeilingExcludesOpticalMarginsAndNeverUpscalesOrDoubleCrops() {
        val estimate=checkNotNull(g.estimatedDevelopExtent(full))
        assertEquals(RawSize(8144,6104),estimate)
        assertEquals(estimate,g.estimatedDevelopExtent(active))
        assertNull(g.estimatedDevelopExtent(g.ordinaryPixel))
        val unity=cameraCropPixels(estimate.width,estimate.height,1f,false)
        val two=cameraCropPixels(estimate.width,estimate.height,2f,false)
        val normalTwo=cameraCropPixels(4096,3072,2f,false)
        assertEquals(49_710_976L,unity)
        assertEquals(12_427_744L,two)
        assertEquals(3_145_728L,normalTwo)
        assertEquals(CameraPixelLimit.entries,CameraPixelLimit.available(unity))
        assertEquals(listOf(CameraPixelLimit.MP12,CameraPixelLimit.MAX),CameraPixelLimit.available(two))
        assertEquals(3052L*3052,cameraCropPixels(estimate.height,estimate.width,2f,true))
        val print=cameraPrintDimensions(4072,3052,CameraPixelLimit.MP12.pixels)
        assertTrue(print.first<=4072 && print.second<=3052 && print.first.toLong()*print.second<=12_000_000)
        assertEquals(4072 to 3052,cameraPrintDimensions(4072,3052,CameraPixelLimit.MAX.pixels))
        assertEquals(2048 to 1536,cameraPrintDimensions(2048,1536,CameraPixelLimit.MP12.pixels))
    }

    /** Synthetic TIFF metadata only. Sparse payload avoids allocating a 100 MB
     * fake photograph; this tests strip/geometry admission, not sensor pixels. */
    private fun writeShape(file:File, geometry:MaximumRawGeometry,size:RawSize,little:Boolean,
        rows:Int=1,orientation:Int=6,focal:Int=62,shiftActive:Boolean=false,
        wrongCrop:Boolean=false,packedDepth:Boolean=false,shortStrip:Boolean=false,
        repeatedStrip:Boolean=false,wrongPattern:Boolean=false) {
        val n=19
        val header=8+2+12*n+4
        val q=(size.height+rows-1)/rows
        require(q>1)
        val offsets=header
        val counts=offsets+4*q
        val focalPosition=counts+4*q
        val activePosition=focalPosition+8
        val originPosition=activePosition+16
        val cropPosition=originPosition+8
        val imagePosition=cropPosition+8
        val b=ByteBuffer.allocate(imagePosition).order(if(little)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        b.putShort((if(little)0x4949 else 0x4d4d).toShort()).putShort(42.toShort()).putInt(8).putShort(n.toShort())
        fun tag(id:Int,type:Int,count:Int){b.putShort(id.toShort()).putShort(type.toShort()).putInt(count)}
        fun lng(id:Int,v:Int){tag(id,4,1);b.putInt(v)}
        fun sh(id:Int,v:Int){tag(id,3,1);b.putShort(v.toShort()).putShort(0)}
        lng(256,size.width);lng(257,size.height);sh(258,if(packedDepth)12 else 16)
        sh(259,1);sh(262,32803)
        tag(273,4,q);b.putInt(offsets)
        sh(274,orientation);sh(277,1);lng(278,rows)
        tag(279,4,q);b.putInt(counts);sh(284,1)
        tag(33421,3,2);b.putShort(2).putShort(2)
        tag(33422,1,4);(if(wrongPattern)listOf(2,1,1,0)else pattern).forEach{b.put(it.toByte())}
        tag(37386,5,1);b.putInt(focalPosition)
        tag(50706,1,4);b.put(1).put(4).put(0).put(0)
        tag(50719,4,2);b.putInt(originPosition)
        tag(50720,4,2);b.putInt(cropPosition)
        tag(50829,4,4);b.putInt(activePosition)
        // Additional harmless TIFF tag; bounded parser must ignore it.
        lng(254,0);b.putInt(0)
        var pos=imagePosition
        repeat(q){i->
            b.putInt(if(i==1&&repeatedStrip)imagePosition else pos)
            pos+=minOf(rows,size.height-i*rows)*size.width*2
        }
        repeat(q){i->b.putInt(minOf(rows,size.height-i*rows)*size.width*2-
            if(i==q-1&&shortStrip)2 else 0)}
        b.putInt(focal).putInt(10)
        val area=checkNotNull(geometry.activeArea(size)).map(Long::toInt)
        area.forEachIndexed{i,value->b.putInt(value+if(shiftActive&&i%2==0)1 else 0)}
        b.putInt(8).putInt(8)
        b.putInt(geometry.preSize.width-16+if(wrongCrop)2 else 0).putInt(geometry.preSize.height-16)
        check(!b.hasRemaining())
        RandomAccessFile(file,"rw").use{it.setLength(0);it.write(b.array());it.setLength(pos.toLong())}
    }

    @Test fun realAospStyleSixThousandStripsNoLongerHitTheOld4096Limit() {
        val f=File.createTempFile("hypothetical-50mp-shape-",".dng")
        try{
            for(size in listOf(full,active)){
                writeShape(f,g,size,true)
                val before=f.length()
                assertFalse("old generic 4096-strip ceiling",verifyMaximumBayerDng(f,size,pattern))
                assertTrue(verifyMaximumBayerDng(f,size,pattern,maximum=MaximumDngExpectation(g,6,6.2f)))
                assertEquals(before,f.length())
                RandomAccessFile(f,"rw").use{it.setLength(before-2)}
                assertFalse(verifyMaximumBayerDng(f,size,pattern,maximum=MaximumDngExpectation(g,6,6.2f)))
                writeShape(f,g,size,true)
                // The sixth IFD entry is StripOffsets. A hostile count must
                // fail before allocation or reading out-of-range metadata.
                RandomAccessFile(f,"rw").use{it.seek(8+2+5*12+4L);it.writeInt(Integer.reverseBytes(32769))}
                assertFalse(verifyMaximumBayerDng(f,size,pattern,maximum=MaximumDngExpectation(g,6,6.2f)))
            }
        }finally{f.delete()}
    }

    @Test fun dngSelfVerificationRejectsWrongOffsetCropDepthFocalOrientationAndStripBytes() {
        val geometry=MaximumRawGeometry(RawSize(256,192),RawWindow(0,0,256,192),
            RawSize(512,384),RawWindow(4,4,504,376),RawWindow(4,4,504,376))
        val f=File.createTempFile("max-raw-shape-proof-",".dng")
        val ex=MaximumDngExpectation(geometry,6,6.2f)
        try{
            for(size in listOf(geometry.maximumPixel,geometry.preSize))for(little in listOf(true,false)){
                fun valid()=verifyMaximumBayerDng(f,size,pattern,maximum=ex)
                writeShape(f,geometry,size,little,rows=9)
                assertTrue(valid())
                val before=f.readBytes()
                assertTrue(valid());assertArrayEquals(before,f.readBytes())
                writeShape(f,geometry,size,little,shiftActive=true);assertFalse(valid())
                writeShape(f,geometry,size,little,wrongCrop=true);assertFalse(valid())
                writeShape(f,geometry,size,little,packedDepth=true);assertFalse(valid())
                writeShape(f,geometry,size,little,shortStrip=true);assertFalse(valid())
                writeShape(f,geometry,size,little,repeatedStrip=true);assertFalse(valid())
                writeShape(f,geometry,size,little,wrongPattern=true);assertFalse(valid())
                writeShape(f,geometry,size,little,focal=70);assertFalse(valid())
                writeShape(f,geometry,size,little,orientation=1);assertFalse(valid())
            }
        }finally{f.delete()}
    }

    @Test fun publicOrdinaryBayerDngIsNotMislabelledOrModifiedAsMaximum() {
        val file=System.getenv("ARGENTROOM_MAX_ORDINARY_FIXTURE")?.let(::File)
        assumeTrue("optional public HDR+ ordinary Bayer DNG",file?.isFile==true)
        val source=checkNotNull(file)
        fun fingerprint()=source.inputStream().use{stream->
            val md=MessageDigest.getInstance("SHA-256")
            val buffer=ByteArray(65536)
            while(true){val n=stream.read(buffer);if(n<0)break;md.update(buffer,0,n)}
            md.digest().joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        }
        val before=fingerprint()
        assertEquals("a4d69d8fe03fe1d7a6b241f004ccf378c7ea16acc0a96ba35e56f345f0369113",before)
        val ordinary=RawSize(4080,3028)
        assertTrue(verifyMaximumBayerDng(source,ordinary,pattern))
        assertFalse(verifyMaximumBayerDng(source,ordinary,pattern,maximum=MaximumDngExpectation(g,6,6.2f)))
        assertFalse(verifyMaximumBayerDng(source,full,pattern,maximum=MaximumDngExpectation(g,6,6.2f)))
        assertEquals(before,fingerprint())
    }
}

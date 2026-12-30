// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class DngInputCalibrationTest {
    // Independent fixture: fixed classic TIFF directories and rational
    // storage, using both endian orders, tags are not written by the reader.
    private fun fixture(little:Boolean,modify:(ByteBuffer)->Unit={}):File{
        val b=ByteBuffer.allocate(384).order(if(little)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        b.put(0,if(little)0x49 else 0x4d);b.put(1,if(little)0x49 else 0x4d)
        b.putShort(2,42);b.putInt(4,8);b.putShort(8,7)
        fun tag(pos:Int,tag:Int,type:Int,count:Int,value:Int){b.putShort(pos,tag.toShort());b.putShort(pos+2,type.toShort());b.putInt(pos+4,count);b.putInt(pos+8,value)}
        tag(10,50706,1,4,0);b.put(18,1);b.put(19,4)
        tag(22,50728,5,3,192);tag(34,50729,5,2,216);tag(46,50730,10,1,232)
        tag(58,34665,4,1,112);tag(70,33434,5,1,240)
        tag(82,34855,3,1,0);b.putShort(90,200)
        b.putShort(112,2);tag(114,33434,5,1,248);tag(126,34855,4,1,200)
        intArrayOf(1,2,1,1,3,4,3127,10000,3290,10000,-3,4,1,250,2,500).forEachIndexed{i,v->b.putInt(192+i*4,v)}
        modify(b)
        return File.createTempFile("dng-calibration-",".dng").also{it.writeBytes(b.array())}
    }
    private inline fun withFixture(little:Boolean, noinline modify:(ByteBuffer)->Unit={},block:(File)->Unit){
        val f=fixture(little,modify);try{block(f)}finally{f.delete()}
    }
    private val expected=DngInputCalibration(DngNeutral(.5,1.0,.75),DngWhiteXY(.3127,.329),200,.004,-.75)
    @Test fun bothEndianIndependentDirectoriesAndEquivalentRationals(){
        for(little in listOf(true,false))withFixture(little){f->
            val before=f.readBytes();assertEquals(expected,DngInputCalibrationReader.read(f));assertArrayEquals(before,f.readBytes())
        }
    }
    @Test fun malformedOptionalFieldNeverInventsOrSuppressesUnrelatedValues(){
        for(little in listOf(true,false)){
            withFixture(little,{it.putInt(196,0)}){assertEquals(expected.copy(neutral=null),DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(30,-1)}){assertEquals(expected.copy(neutral=null),DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(26,0x7ffffff0)}){assertEquals(expected.copy(neutral=null),DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(130,1).putInt(134,65535)}){assertEquals(expected.copy(iso=null),DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(248,3)}){assertEquals(expected.copy(exposureSeconds=null),DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(216,9999)}){assertEquals(expected.copy(whiteXY=null),DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(236,0)}){assertEquals(expected.copy(baselineExposureEv=null),DngInputCalibrationReader.read(it))}
            // Duplicate neutral, keep all remaining unrelated tags.
            withFixture(little,{it.putShort(34,50728.toShort())}){assertEquals(expected.copy(neutral=null,whiteXY=null),DngInputCalibrationReader.read(it))}
        }
    }
    @Test fun malformedDngIdentityOrDirectoryIsNotAValidReceipt(){
        for(little in listOf(true,false)){
            withFixture(little,{it.put(18,2)}){assertNull(DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putShort(8,1025)}){assertNull(DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putInt(4,-1)}){assertNull(DngInputCalibrationReader.read(it))}
            withFixture(little,{it.putShort(10,50728.toShort())}){assertNull(DngInputCalibrationReader.read(it))}
            withFixture(little){f->f.writeBytes(f.readBytes().copyOf(40));assertNull(DngInputCalibrationReader.read(f))}
            // One unusable EXIF pointer may not discard valid root metadata.
            withFixture(little,{it.putInt(66,8)}){assertEquals(expected,DngInputCalibrationReader.read(it))}
        }
    }
    @Test fun actualPublicDngSamplesAreRecordedNotEstimated(){
        // CI always sets this location after checking the public originals.
        // Do not silently skip the actual file proof.
        val fixturesPath=System.getenv("ARGENTROOM_DNG_CALIBRATION_FIXTURES")
        org.junit.Assume.assumeTrue("external fixture proof is enabled in its dedicated CI",!fixturesPath.isNullOrBlank())
        val dir=File(requireNotNull(fixturesPath))
        val fixtures=listOf(
            Triple("indoor-merged.dng","351f17adc1ef738b9cb3405e6978531e9db3e893a4dde462cafa8b34d2c980e5",
                DngInputCalibration(DngNeutral(.559055,1.0,.409449),null,436,17884158.0/1073741824,-.74)),
            Triple("iphone_xs.dng","50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",
                DngInputCalibration(DngNeutral(465549536.0/1073741824,1.0,554049728.0/1073741824),null,25,1.0/450,null)),
        )
        fun sha(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
        for((name,digest,value) in fixtures){
            val f=dir.resolve(name);assertEquals(digest,sha(f));val actual=DngInputCalibrationReader.read(f)
            assertEquals(value,actual);assertEquals(digest,sha(f));println("DNG file calibration $name $digest: $actual")
        }
    }
}

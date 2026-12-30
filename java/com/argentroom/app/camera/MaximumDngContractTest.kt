// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import com.argentroom.app.camera.maxraw.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class MaximumDngContractTest {
    private val size=RawSize(128,96)
    private val patterns=listOf(listOf(0,1,1,2),listOf(1,0,2,1),listOf(1,2,0,1),listOf(2,1,1,0))
    private fun write(file:File,pattern:List<Int>,little:Boolean,repeatDim:Int=2,
        w:Int=size.width, wrongOffset:Boolean=false, wrongDepth:Boolean=false) {
        val tags=14;val mosaic=8+2+12*tags+4
        val b=ByteBuffer.allocate(mosaic+size.pixels.toInt()*2).order(if(little)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        b.put(if(little) 0x49.toByte() else 0x4d.toByte()).put(if(little) 0x49.toByte() else 0x4d.toByte())
        b.putShort(42.toShort()).putInt(8).putShort(tags.toShort())
        fun head(id:Int,type:Int,count:Int) {b.putShort(id.toShort()).putShort(type.toShort()).putInt(count)}
        fun long(id:Int,value:Int){head(id,4,1);b.putInt(value)}
        fun short(id:Int,value:Int){head(id,3,1);b.putShort(value.toShort()).putShort(0)}
        long(256,w);long(257,size.height);short(258,if(wrongDepth)8 else 16)
        short(259,1);short(262,32803);long(273,if(wrongOffset) Int.MAX_VALUE else mosaic)
        short(277,1);long(278,size.height);long(279,size.pixels.toInt()*2);short(284,1)
        head(33421,3,2);b.putShort(repeatDim.toShort()).putShort(repeatDim.toShort())
        head(33422,1,4);pattern.forEach {b.put(it.toByte())}
        head(50706,1,4);b.put(1.toByte()).put(4.toByte()).put(0.toByte()).put(0.toByte())
        short(274,1); b.putInt(0);repeat(size.pixels.toInt()){b.putShort((it%65535).toShort())}
        file.writeBytes(b.array())
    }
    @Test fun exactBayerFileContractAcrossEndianAndCfaConfigurations() {
        val file=File.createTempFile("raw-header-test-",".dng")
        try {
            for(little in listOf(true,false)) for(pattern in patterns) {
                write(file,pattern,little)
                val before=file.readBytes()
                assertTrue(verifyMaximumBayerDng(file,size,pattern))
                for(other in patterns.filter{it!=pattern}) assertFalse(verifyMaximumBayerDng(file,size,other))
                assertArrayEquals(before,file.readBytes())
            }
        } finally { file.delete() }
    }
    @Test fun malformedAndGroupedHeaderCanNeverBeLabeledRegularBayer() {
        val file=File.createTempFile("raw-header-reject-",".dng")
        val pattern=patterns.first()
        try {
            write(file,pattern,true,repeatDim=4); assertFalse(verifyMaximumBayerDng(file,size,pattern))
            write(file,pattern,false,w=64); assertFalse(verifyMaximumBayerDng(file,size,pattern))
            write(file,pattern,true,wrongOffset=true); assertFalse(verifyMaximumBayerDng(file,size,pattern))
            write(file,pattern,true,wrongDepth=true); assertFalse(verifyMaximumBayerDng(file,size,pattern))
            write(file,pattern,true); file.writeBytes(file.readBytes().dropLast(1).toByteArray())
            assertFalse(verifyMaximumBayerDng(file,size,pattern))
            file.writeBytes(ByteArray(8)); assertFalse(verifyMaximumBayerDng(file,size,pattern))
        } finally {file.delete()}
    }
}

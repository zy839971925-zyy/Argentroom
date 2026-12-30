// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.io.RandomAccessFile

/** Deliberately nonuniform row & column data; the independent TIFF fixture
 * writer does not copy native controller offsets or call its parser. */
class NativeDngSamplesTest {
    private val w=7;private val h=5;private val row=32;private val pixel=4
    private fun sensor(x:Int,y:Int)=100+y*613+x*37
    private fun plane():ByteBuffer{
        val skip=9
        val b=ByteBuffer.allocate(skip+(h-1)*row+(w-1)*pixel+2).order(ByteOrder.nativeOrder())
        for(y in 0 until h)for(x in 0 until w)b.putShort(skip+y*row+x*pixel,sensor(x,y).toShort())
        b.position(skip)
        return b
    }
    private fun fixture(file:File,order:ByteOrder,tiled:Boolean,tamper:Boolean=false,activeArea:List<Int>?=null):Long{
        val blockW=if(tiled)4 else w
        val blockH=if(tiled)3 else 2
        val nx=(w+blockW-1)/blockW
        val ny=(h+blockH-1)/blockH
        val blocks=nx*ny
        val n=(if(tiled)12 else 11)+(if(activeArea!=null)1 else 0)
        val ifdBytes=8+2+n*12+4
        val offsetsAt=ifdBytes
        val countsAt=offsetsAt+blocks*4
        val activeAt=countsAt+blocks*4
        var pos=activeAt+(if(activeArea!=null)16 else 0)
        val offsets=IntArray(blocks)
        val sizes=IntArray(blocks)
        for(i in 0 until blocks){
            offsets[i]=pos
            val rows=if(tiled)blockH else minOf(blockH,h-(i/nx)*blockH)
            sizes[i]=blockW*rows*2
            pos+=sizes[i]
        }
        val b=ByteBuffer.allocate(pos).order(order)
        if(order==ByteOrder.LITTLE_ENDIAN){b.put(73);b.put(73)}else{b.put(77);b.put(77)}
        b.putShort(42);b.putInt(8);b.putShort(n.toShort())
        fun tag(id:Int,type:Int,count:Int,value:Int){
            b.putShort(id.toShort());b.putShort(type.toShort());b.putInt(count)
            if(type==3&&count==1){b.putShort(value.toShort());b.putShort(0)}else b.putInt(value)
        }
        tag(256,4,1,w);tag(257,4,1,h);tag(258,3,1,16);tag(259,3,1,1);tag(262,3,1,32803)
        tag(277,3,1,1);tag(284,3,1,1)
        if(tiled){
            tag(322,4,1,blockW);tag(323,4,1,blockH)
            tag(324,4,blocks,offsetsAt);tag(325,4,blocks,countsAt)
            // extra unrelated tag, intentionally ignored by the witness
            tag(282,4,1,72)
        }else{
            tag(273,4,blocks,offsetsAt);tag(278,4,1,blockH);tag(279,4,blocks,countsAt)
            tag(282,4,1,72)
        }
        if(activeArea!=null)tag(50829,4,4,activeAt)
        b.putInt(0)
        b.position(offsetsAt);offsets.forEach{b.putInt(it)}
        b.position(countsAt);sizes.forEach{b.putInt(it)}
        if(activeArea!=null){b.position(activeAt);activeArea.forEach{b.putInt(it)}}
        var lastAt=0L
        for(y in 0 until h)for(x in 0 until w){
            val i=(y/blockH)*nx+x/blockW
            val at=offsets[i]+((y%blockH)*blockW+x%blockW)*2
            b.putShort(at,(sensor(x,y)+(if(tamper&&x==w-1&&y==h-1)1 else 0)).toShort())
            if(x==w-1&&y==h-1)lastAt=at.toLong()
        }
        file.writeBytes(b.array());return lastAt
    }
    @Test fun stridedLastRowAndNonZeroBufferOffsetMatchLittleAndBigEndianTiff(){
        val dir=Files.createTempDirectory("native-dng-sample").toFile()
        try{
            val p=plane()
            val samples=NativeDngSamples.fromPlane(p,w,h,row,pixel)
            assertEquals(w*h,samples.size);assertEquals(9,p.position())
            for(order in listOf(ByteOrder.LITTLE_ENDIAN,ByteOrder.BIG_ENDIAN))for(tiled in listOf(false,true)){
                val f=File(dir,"witness.dng")
                val at=fixture(f,order,tiled)
                assertTrue("order=$order tiled=$tiled",NativeDngSamples.verify(f,w,h,samples))
                fixture(f,order,tiled,tamper=true)
                assertFalse(NativeDngSamples.verify(f,w,h,samples))
                fixture(f,order,tiled)
                RandomAccessFile(f,"rw").use{it.setLength(at+1)}
                assertFalse(NativeDngSamples.verify(f,w,h,samples))
            }
        }finally{dir.deleteRecursively()}
    }
    @Test fun fullPlaneWithCalibratedActiveAreaRequiresExactWrittenCoordinates(){
        val dir=Files.createTempDirectory("native-dng-active").toFile()
        try {
            val samples=NativeDngSamples.fromPlane(plane(),w,h,row,pixel)
            val expected=listOf(1,1,4,6) // top/left/bottom/right
            for(order in listOf(ByteOrder.LITTLE_ENDIAN,ByteOrder.BIG_ENDIAN))for(tiled in listOf(false,true)){
                val f=File(dir,"active.dng")
                fixture(f,order,tiled,activeArea=expected)
                assertTrue(NativeDngSamples.verify(f,w,h,samples,expected))
                assertFalse(NativeDngSamples.verify(f,w,h,samples,listOf(0,1,3,6)))
                assertFalse(NativeDngSamples.verify(f,w,h,samples,listOf(1,2,4,7)))
                fixture(f,order,tiled,activeArea=listOf(0,0,h,w))
                assertFalse(NativeDngSamples.verify(f,w,h,samples,expected))
                fixture(f,order,tiled)
                assertFalse(NativeDngSamples.verify(f,w,h,samples,expected))
                // The original full-stride witness is intact; no cropping or
                // remapping of the samples was performed by the exception.
                fixture(f,order,tiled,tamper=true,activeArea=expected)
                assertFalse(NativeDngSamples.verify(f,w,h,samples,expected))
            }
        }finally{dir.deleteRecursively()}
    }
    @Test fun aOneByteShortActualSensorPlaneCannotBecomeAReceipt(){
        val p=plane();p.limit(p.limit()-1)
        try{NativeDngSamples.fromPlane(p,w,h,row,pixel);fail("truncated plane accepted")}catch(_:IllegalArgumentException){}
    }
}

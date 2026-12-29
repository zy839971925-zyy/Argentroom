// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.InputStream
import java.nio.ByteBuffer

/** Supplies public DngCreator.writeInputStream with tightly packed RAW16
 * rows without a full-frame copy. AOSP's direct Image writer demands
 * rowStride*height capacity and contiguous per-pixel stride, although the
 * Android Image.Plane contract need not expose last-row padding. */
internal class NativeRaw16InputStream(
    source:ByteBuffer,private val width:Int,private val height:Int,
    private val rowStride:Int,private val pixelStride:Int,
):InputStream(){
    private val buffer=source.duplicate()
    private val origin=buffer.position()
    private val rowBytes=width*2
    private val total=rowBytes.toLong()*height
    private var cursor=0L

    init{require(nativeRaw16Extent(width,height,rowStride,pixelStride,buffer.remaining().toLong()))}
    override fun read():Int{
        if(cursor>=total)return -1
        val y=cursor/rowBytes;val column=cursor%rowBytes
        val position=origin+y*rowStride+(column/2)*pixelStride+(column%2)
        cursor++
        return buffer.get(position.toInt()).toInt() and 255
    }
    override fun read(out:ByteArray,offset:Int,length:Int):Int{
        if(offset<0||length<0||offset>out.size-length)throw IndexOutOfBoundsException()
        if(length==0)return 0
        if(cursor>=total)return -1
        var count=minOf(length.toLong(),total-cursor).toInt()
        val written=count
        var destination=offset
        while(count>0){
            val y=cursor/rowBytes
            val column=(cursor%rowBytes).toInt()
            val n=minOf(count,rowBytes-column)
            val base=origin.toLong()+y*rowStride
            if(pixelStride==2){
                buffer.position((base+column).toInt())
                buffer.get(out,destination,n)
            }else{
                // Preserve both little/native-endian sample bytes exactly;
                // no RAW10/12 interpretation and no arithmetic on samples.
                for(i in 0 until n){
                    val c=column+i
                    val at=base+(c/2L)*pixelStride+c%2
                    out[destination+i]=buffer.get(at.toInt())
                }
            }
            cursor+=n;destination+=n;count-=n
        }
        return written
    }
    override fun skip(n:Long):Long{
        val skipped=n.coerceIn(0,total-cursor);cursor+=skipped;return skipped
    }
    override fun available():Int=(total-cursor).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/** Only the platform writer's provably supported layout uses zero-copy
 * writeImage. The other valid planes use the bounded stream above. */
internal fun nativeDirectRaw16Supported(buffer:ByteBuffer,width:Int,height:Int,rowStride:Int,pixelStride:Int):Boolean=
    nativeRaw16Extent(width,height,rowStride,pixelStride,buffer.remaining().toLong())&&
        buffer.isDirect&&buffer.position()==0&&pixelStride==2&&
        buffer.remaining().toLong()>=rowStride.toLong()*height

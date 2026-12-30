// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/** A bounded, independent sparse witness for Android's *fresh local writer*.
 * This is not a general untrusted DNG decoder and never changes a photo.
 * Compare samples from the actual strided RAW_SENSOR plane against the
 * writer's uncompressed TIFF mosaic (strip or tile), including last rows
 * without driver padding. No pixel values or private image hashes are logged.
 * It cannot detect corruption already present in the HAL's input buffer. */
internal object NativeDngSamples {
    internal data class Sample(val x:Int,val y:Int,val value:Int)

    fun fromPlane(buffer:ByteBuffer,w:Int,h:Int,row:Int,pixel:Int):List<Sample>{
        require(nativeRaw16Extent(w,h,row,pixel,buffer.remaining().toLong()))
        val b=buffer.duplicate().order(ByteOrder.nativeOrder())
        val origin=b.position()
        val xs=(listOf(0,1,w-2,w-1)+(1..12).map{(w-1)*it/13}).filter{it in 0 until w}.distinct()
        val ys=(listOf(0,1,h-2,h-1)+(1..12).map{(h-1)*it/13}).filter{it in 0 until h}.distinct()
        val points=linkedSetOf<Pair<Int,Int>>()
        ys.forEach{y->xs.forEach{x->points.add(x to y)}}
        val random=Random(0x43ac)
        repeat(48){points.add(random.nextInt(w) to random.nextInt(h))}
        return points.map{(x,y)->
            val offset=origin.toLong()+y.toLong()*row+x.toLong()*pixel
            require(offset in 0..(b.limit().toLong()-2))
            Sample(x,y,b.getShort(offset.toInt()).toInt() and 0xffff)
        }
    }

    fun verify(file:File,w:Int,h:Int,samples:List<Sample>,expectedActiveArea:List<Int>?=null):Boolean=runCatching{
        require(w in 1..32768&&h in 1..32768&&samples.isNotEmpty()&&samples.size<=512)
        require(samples.all{it.x in 0 until w&&it.y in 0 until h&&it.value in 0..65535})
        if(expectedActiveArea!=null)require(expectedActiveArea.size==4 &&
            expectedActiveArea[0] in 0 until expectedActiveArea[2] && expectedActiveArea[2]<=h &&
            expectedActiveArea[1] in 0 until expectedActiveArea[3] && expectedActiveArea[3]<=w)
        RandomAccessFile(file,"r").use{f->
            val length=f.length();require(length>=8L)
            val order=f.readUnsignedShort();require(order==0x4949||order==0x4d4d)
            val little=order==0x4949
            fun seek(at:Long,n:Long){require(at in 0..length&&n in 0..(length-at));f.seek(at)}
            fun u16()=f.readUnsignedShort().let{if(little)java.lang.Short.reverseBytes(it.toShort()).toInt() and 65535 else it}
            fun u32()=f.readInt().let{(if(little)Integer.reverseBytes(it)else it).toLong() and 0xffffffffL}
            require(u16()==42)
            val pending=ArrayDeque<Long>();pending.add(u32())
            val seen=mutableSetOf<Long>()
            var matched=0
            data class Tag(val type:Int,val count:Long,val offset:Long)
            val keys=setOf(256,257,258,259,262,273,277,278,279,284,322,323,324,325,330,50829)
            while(pending.isNotEmpty()){
                val at=pending.removeFirst()
                if(at==0L||!seen.add(at))continue
                require(seen.size<=12)
                seek(at,2);val n=u16();require(n<=1024)
                seek(at+2,n*12L+4)
                val tags=mutableMapOf<Int,Tag>()
                repeat(n){
                    val id=u16();val type=u16();val count=u32();val slot=f.filePointer
                    if(id in keys)require(tags.put(id,Tag(type,count,slot))==null)
                    f.seek(slot+4)
                }
                val next=u32();if(next!=0L)pending.add(next)
                fun list(id:Int,max:Int):List<Long>{
                    val t=tags[id]?:return emptyList()
                    val unit=when(t.type){3->2;4,13->4;else->error("native TIFF numeric tag")}
                    require(t.count in 1L..max.toLong())
                    val bytes=t.count*unit
                    seek(t.offset,4)
                    val start=if(bytes<=4)t.offset else u32()
                    seek(start,bytes)
                    return List(t.count.toInt()){if(unit==2)u16().toLong()else u32()}
                }
                list(330,8).filter{it!=0L}.forEach{pending.add(it)}
                fun one(id:Int)=list(id,1).singleOrNull()
                if(one(256)!=w.toLong()||one(257)!=h.toLong()||one(262)!=32803L)continue
                require(one(258)==16L&&(one(259)?:1L)==1L&&(one(277)?:1L)==1L&&(one(284)?:1L)==1L)
                if(expectedActiveArea!=null)require(list(50829,4)==expectedActiveArea.map(Int::toLong))
                matched++
                val tiled=tags.containsKey(324)||tags.containsKey(325)
                require(!tiled||(!tags.containsKey(273)&&!tags.containsKey(279)))
                val offsets=list(if(tiled)324 else 273,32768)
                val sizes=list(if(tiled)325 else 279,32768)
                require(offsets.isNotEmpty()&&offsets.size==sizes.size)
                val tileW=if(tiled)requireNotNull(one(322))else w.toLong()
                val tileH=if(tiled)requireNotNull(one(323))else minOf(one(278)?:h.toLong(),h.toLong())
                require(tileW in 1..32768&&tileH in 1..32768)
                val across=if(tiled)(w+tileW-1)/tileW else 1L
                val down=(h+tileH-1)/tileH
                require(across*down==offsets.size.toLong())
                for(sample in samples){
                    val index=((sample.y/tileH)*across+sample.x/tileW).toInt()
                    val rel=((sample.y%tileH)*tileW+sample.x%tileW)*2
                    require(rel>=0&&rel<=sizes[index]-2)
                    val location=offsets[index]
                    require(location>=8&&location<=length-sizes[index]&&rel<=length-location-2)
                    seek(location+rel,2)
                    if(u16()!=sample.value)return false
                }
            }
            matched==1
        }
    }.getOrDefault(false)
}

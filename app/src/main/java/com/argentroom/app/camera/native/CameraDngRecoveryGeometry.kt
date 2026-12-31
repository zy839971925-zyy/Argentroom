// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.io.RandomAccessFile

/** Read actual CFA IFD geometry, not EXIF JPEG dimensions or embedded previews.
 * Only for restoring a missing private shutter recipe. Never authorizes a RAW
 * capture/decode or changes a user-edited recipe. Ambiguity preserves the full
 * original rather than applying another digital crop to a reduced mosaic. */
internal data class CameraDngRecoveryGeometry(
    val storage:Pair<Int,Int>,val active:Pair<Int,Int>,val visible:Pair<Int,Int>,val rawOrientation:Int?=null,
){
    fun fullFrame(requested:CameraRawFraming):Boolean{
        val dimensions=listOf(storage,active,visible)
        if(requested.fullSizes.isEmpty())return requested.zoom==1f
        // The same admitted stream size must describe all three. A high-res
        // storage plane with a low-res active crop cannot borrow two modes.
        return requested.fullSizes.any{size->
            val single=requested.copy(fullSizes=listOf(size))
            dimensions.all{single.matchesFullFrame(it.first,it.second)}
        }
    }
    fun uprightAspect(orientation:Int?):Float?{
        if(rawOrientation!=null&&rawOrientation!=orientation)return null
        val (w,h)=visible
        return when(orientation){1,3->w.toFloat()/h;6,8->h.toFloat()/w;else->null}
    }
    companion object{
        private data class Tag(val type:Int,val count:Long,val inline:Long,val pointer:Long)
        private val known=setOf(254,256,257,258,259,262,273,274,277,278,279,322,323,324,325,330,33421,33422,50706,50718,50719,50720,50829)
        fun read(file:File):CameraDngRecoveryGeometry?=runCatching{
            RandomAccessFile(file,"r").use{f->
                val length=f.length();require(length>=8)
                val order=f.readUnsignedShort();require(order==0x4949||order==0x4d4d)
                val little=order==0x4949
                fun u16()=f.readUnsignedShort().let{if(little)java.lang.Short.reverseBytes(it.toShort()).toInt() and 65535 else it}
                fun u32()=f.readInt().let{(if(little)Integer.reverseBytes(it)else it).toLong() and 0xffffffffL}
                fun at(o:Long,n:Long){require(o>=8&&o<=length&&n>=0&&n<=length-o);f.seek(o)}
                require(u16()==42);val root=u32()
                val pending=ArrayDeque<Long>();pending.add(root)
                val visited=mutableSetOf<Long>();var result:CameraDngRecoveryGeometry?=null
                while(pending.isNotEmpty()){
                    val o=pending.removeFirst();require(visited.add(o)&&visited.size<=12)
                    at(o,2);val n=u16();require(n<=1024);at(o+2,12L*n+4)
                    val tags=mutableMapOf<Int,Tag>()
                    repeat(n){
                        val t=u16();val k=u16();val c=u32();val inline=f.filePointer;val ptr=u32()
                        if(t in known)require(tags.put(t,Tag(k,c,inline,ptr))==null)
                    }
                    val next=u32();if(next!=0L)pending.add(next)
                    fun readValues(t:Int,count:Int,allowedTypes:Set<Int>):LongArray{
                        val v=checkNotNull(tags[t]);require(v.type in allowedTypes&&v.count in 1L..count.toLong())
                        val width=when(v.type){1->1;3->2;4,13->4;5->8;else->error("type")}
                        val bytes=v.count*width;at(if(bytes<=4)v.inline else v.pointer,bytes)
                        return LongArray(v.count.toInt()){
                            when(v.type){1->f.readUnsignedByte().toLong();3->u16().toLong();4,13->u32()
                                else->{val a=u32();val b=u32();require(b>0&&a%b==0L);a/b}}
                        }
                    }
                    fun one(t:Int):Long?=if(t !in tags)null else readValues(t,1,setOf(3,4)).single()
                    if(o==root)require(readValues(50706,4,setOf(1)).let{it.size==4&&it[0]==1L})
                    if(330 in tags)readValues(330,8,setOf(4,13)).forEach{if(it!=0L)pending.add(it)}
                    require(pending.size+visited.size<=12)
                    if(one(262)!=32803L)continue
                    // Camera Bayer mosaic only. Other RAW formats remain private
                    // originals but are not assumed to match a camera shutter.
                    require(result==null&&(one(254)?:0)==0L&&(one(277)?:1)==1L&&one(258)==16L)
                    require(readValues(33421,2,setOf(3)).contentEquals(longArrayOf(2,2))&&
                        readValues(33422,4,setOf(1)).sorted()==listOf(0L,1L,1L,2L))
                    fun dimension(t:Int)=checkNotNull(one(t)).also{require(it in 1..32768)}
                    val w=dimension(256);val h=dimension(257);require(w*h<=268_435_456)
                    val compression=one(259)?:1L;require(compression==1L||compression==7L)
                    val payload=if(324 in tags||325 in tags){
                        require(273 !in tags&&279 !in tags)
                        val tw=dimension(322);val th=dimension(323)
                        Triple(324,325,((w+tw-1)/tw)*((h+th-1)/th))
                    }else{
                        val rows=checkNotNull(one(278));require(rows>0)
                        Triple(273,279,(h+rows-1)/rows)
                    }
                    require(payload.third in 1..32768)
                    val starts=readValues(payload.first,payload.third.toInt(),setOf(3,4))
                    val counts=readValues(payload.second,payload.third.toInt(),setOf(3,4))
                    require(starts.size.toLong()==payload.third&&starts.size==counts.size)
                    var sum=0L
                    val intervals=starts.indices.sortedBy{starts[it]}
                    var end=8L
                    for(i in intervals){
                        val start=starts[i];val bytes=counts[i]
                        require(start>=end&&start<=length&&bytes in 1..length-start)
                        end=start+bytes;sum+=bytes
                    }
                    if(compression==1L)require(sum>=w*h*2L)
                    val rect=if(50829 in tags)readValues(50829,4,setOf(3,4))else longArrayOf(0,0,h,w)
                    require(rect.size==4&&rect[0]<rect[2]&&rect[1]<rect[3]&&rect[2]<=h&&rect[3]<=w)
                    val aw=rect[3]-rect[1];val ah=rect[2]-rect[0]
                    val origin=if(50719 in tags)readValues(50719,2,setOf(3,4,5))else longArrayOf(0,0)
                    // DefaultCropOrigin is relative to ActiveArea, per DNG.
                    require(origin.size==2&&origin[0]<aw&&origin[1]<ah)
                    val crop=if(50720 in tags)readValues(50720,2,setOf(3,4,5))else longArrayOf(aw-origin[0],ah-origin[1])
                    require(crop.size==2&&crop[0] in 1..aw-origin[0]&&crop[1] in 1..ah-origin[1])
                    // A non-unit default pixel scale would require another
                    // proof of decoder geometry; retain that source without
                    // inferring a crop. Camera DngCreator uses unit scales.
                    if(50718 in tags)require(readValues(50718,2,setOf(3,4,5)).contentEquals(longArrayOf(1,1)))
                    val orientation=one(274)?.also{require(it in 1..8)}?.toInt()
                    result=CameraDngRecoveryGeometry(w.toInt() to h.toInt(),aw.toInt() to ah.toInt(),crop[0].toInt() to crop[1].toInt(),orientation)
                }
                result
            }
        }.getOrNull()
    }
}

/** A recovered source's own upright geometry, not a preview or the requested
 * optical framing. A bounded IFD proof permits an initial crop only; it is
 * never a substitute for the full native decode/admission used for printing.
 * If a real decode already contradicted the shutter, it outranks metadata. */
internal data class PrivateRawFrame(
    val actualAspect:Float?, val framing:CameraRawFraming,
)

internal fun privateRawFrame(
    file:File?, requested:CameraRawFraming,
    decodedAspect:Float?=null, allowRequestedCrop:Boolean=true,
):PrivateRawFrame {
    val decoded=decodedAspect?.takeIf{it.isFinite()&&it>0f}
    val geometry=file?.let(CameraDngRecoveryGeometry::read)
    val metadata=file?.let(CameraDngMetadata::read)
    val rawAspect=if(metadata!=null&&!metadata.malformed)
        geometry?.uprightAspect(metadata.orientation) else null
    val compatibleAspect=decoded==null||rawAspect==null||
        kotlin.math.abs(decoded.toDouble()/rawAspect-1.0)<=.02
    // The logical provider can deliver a full-size mosaic of an already zoomed view.
    // A private/restarted edit has no positive same-shutter scene witness. EXIF, IFD
    // sizes and orientation still describe the original but cannot authorize another crop.
    val proof=allowRequestedCrop&&!requested.verifyCompanionField&&geometry!=null&&metadata!=null&&
        rawAspect!=null&&compatibleAspect&&geometry.fullFrame(requested)&&
        requested.matchesFocalLength(metadata.focalMm)&&
        (requested.expectedOrientation==null||requested.expectedOrientation==metadata.orientation)
    return PrivateRawFrame(decoded?:rawAspect,if(proof)requested else CameraRawFraming())
}

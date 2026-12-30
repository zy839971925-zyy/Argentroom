// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.io.RandomAccessFile

/** Only values recorded by the DNG writer. Not a matched HAL result,
 * illuminant estimate, applied WB, or authority for choosing a RAW route.
 * Neutral is in the file's camera color-channel order, not display RGB. */
internal data class DngNeutral(val first:Double,val second:Double,val third:Double){
    init{require(listOf(first,second,third).all{it.isFinite()&&it>0.0})}
}
internal data class DngWhiteXY(val x:Double,val y:Double){
    init{require(x.isFinite()&&y.isFinite()&&x>0&&y>0&&x+y<1)}
}
internal data class DngInputCalibration(
    val neutral:DngNeutral?=null,
    val whiteXY:DngWhiteXY?=null,
    val iso:Int?=null,
    val exposureSeconds:Double?=null,
    val baselineExposureEv:Double?=null,
){
    init{
        require(iso==null||iso in 1..10_000_000&&iso!=65535)
        require(exposureSeconds==null||exposureSeconds.isFinite()&&exposureSeconds>0&&exposureSeconds<=86400)
        require(baselineExposureEv==null||baselineExposureEv.isFinite()&&baselineExposureEv in -32.0..32.0)
    }
    fun present()=takeIf{neutral!=null||whiteXY!=null||iso!=null||exposureSeconds!=null||baselineExposureEv!=null}
}

/** Bounded classic TIFF IFD0 + at most one EXIF directory, no image data or
 * private/GPS tags. Bad/duplicate optional tags are omitted independently;
 * malformed structural DNG identity never produces a diagnostic. */
internal object DngInputCalibrationReader {
    private const val VERSION=50706
    private const val NEUTRAL=50728
    private const val WHITE_XY=50729
    private const val BASELINE=50730
    private const val EXPOSURE=33434
    private const val ISO=34855
    private const val EXIF=34665
    private val rootTags=setOf(VERSION,NEUTRAL,WHITE_XY,BASELINE,EXPOSURE,ISO,EXIF)
    private val exifTags=setOf(EXPOSURE,ISO)
    private data class Entry(val type:Int,val count:Long,val inline:Long,val pointer:Long)

    fun read(file:File):DngInputCalibration?=runCatching{
        RandomAccessFile(file,"r").use{f->
            val length=f.length()
            require(length>=8)
            val order=f.readUnsignedShort();require(order==0x4949||order==0x4d4d)
            val little=order==0x4949
            fun u16()=f.readUnsignedShort().let{if(little)java.lang.Short.reverseBytes(it.toShort()).toInt() and 65535 else it}
            fun u32()=f.readInt().let{(if(little)Integer.reverseBytes(it)else it).toLong() and 0xffffffffL}
            fun at(offset:Long,size:Long){require(offset>=8&&offset<=length&&size>=0&&size<=length-offset);f.seek(offset)}
            require(u16()==42)
            val root=u32()
            fun directory(offset:Long,wanted:Set<Int>):Map<Int,Entry?>{
                at(offset,2);val n=u16();require(n<=1024)
                at(offset+2,12L*n+4)
                val found=mutableMapOf<Int,Entry?>()
                repeat(n){
                    val tag=u16();val type=u16();val count=u32();val pos=f.filePointer
                    val pointer=u32()
                    if(tag in wanted) found[tag]=if(found.containsKey(tag))null else Entry(type,count,pos,pointer)
                }
                return found
            }
            fun Entry.data(type:Int,count:Int,width:Int){
                require(this.type==type&&this.count==count.toLong())
                val bytes=count.toLong()*width
                at(if(bytes<=4)inline else pointer,bytes)
            }
            fun Entry.positiveRational():Double{val n=u32();val d=u32();require(n>0&&d>0);return n.toDouble()/d}
            fun Entry.signedRational():Double{val n=u32().toInt();val d=u32().toInt();require(d>0);return n.toDouble()/d}
            val main=directory(root,rootTags)
            checkNotNull(main[VERSION]).data(1,4,1);require(f.readUnsignedByte()==1)
            val sub=main[EXIF]?.let{e->runCatching{
                e.data(4,1,4);val offset=u32();require(offset!=root);directory(offset,exifTags)
            }.getOrNull()}.orEmpty()
            fun <T:Any> field(tag:Int,parse:(Entry)->T):T?{
                // If both IFDs record the value, require both to be readable
                // and agree, rather than selecting a contradictory source.
                val present=listOf(main,sub).filter{it.containsKey(tag)}
                val values=present.map{runCatching{parse(checkNotNull(it[tag]))}.getOrNull()}
                return values.firstOrNull()?.takeIf{v->values.all{it==v}}
            }
            val neutral=field(NEUTRAL){e->
                if(e.type==3){e.data(3,3,2);DngNeutral(u16().toDouble(),u16().toDouble(),u16().toDouble())}
                else{e.data(5,3,8);DngNeutral(e.positiveRational(),e.positiveRational(),e.positiveRational())}
            }
            val xy=field(WHITE_XY){e->e.data(5,2,8);DngWhiteXY(e.positiveRational(),e.positiveRational())}
            val baseline=field(BASELINE){e->e.data(10,1,8);e.signedRational().also{require(it in -32.0..32.0)}}
            val exposure=field(EXPOSURE){e->e.data(5,1,8);e.positiveRational().also{require(it<=86400)}}
            val iso=field(ISO){e->
                val v=if(e.type==3){e.data(3,1,2);u16().toLong()}else{e.data(4,1,4);u32()}
                require(v in 1..10_000_000&&v!=65535L);v.toInt()
            }
            DngInputCalibration(neutral,xy,iso,exposure,baseline).present()
        }
    }.getOrNull()
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.io.RandomAccessFile

/** CameraX uses Android's DngCreator, which stores FocalLength (37386) in
 * TIFF IFD0. AndroidX ExifInterface 1.4.2 recognizes it in the EXIF sub-IFD
 * only. Missing and contradictory metadata carry different evidence.
 *
 * Inspect just IFD0 and its EXIF pointer, never arbitrary preview/RAW IFDs.
 * This is bounded metadata reading on an app-owned captured DNG, not a
 * decoder, and it never rewrites the original.
 */
internal data class CameraDngMetadata(
    val focalMm: Float?,
    val orientation: Int?,
    val malformed: Boolean,
) {
    companion object {
        private const val FOCAL = 37386
        private const val ORIENTATION = 274
        private const val EXIF_IFD = 34665
        private const val DNG_VERSION = 50706
        private const val MAX_ENTRIES = 1024

        private data class Rational(val numerator: Long, val denominator: Long) {
            val mm: Float get() = (numerator.toDouble()/denominator).toFloat()
            companion object {
                fun canonical(n:Long,d:Long):Rational{
                    require(n>0&&d>0)
                    var a=n;var b=d
                    while(b!=0L){val t=a%b;a=b;b=t}
                    return Rational(n/a,d/a).also{require(it.mm.isFinite()&&it.mm in .01f..10000f)}
                }
            }
        }
        private data class Directory(
            val focal: Rational? = null, val orientation: Int? = null,
            val exif: Long? = null, val version: Boolean = false,
        )

        fun read(file: File): CameraDngMetadata = runCatching {
            RandomAccessFile(file,"r").use { input ->
                val length=input.length()
                require(length>=8)
                val order=input.readUnsignedShort()
                require(order==0x4949||order==0x4d4d)
                val little=order==0x4949
                fun u16():Int=input.readUnsignedShort().let{if(little)java.lang.Short.reverseBytes(it.toShort()).toInt()and 65535 else it}
                fun u32():Long=input.readInt().let{(if(little)Integer.reverseBytes(it)else it).toLong() and 0xffffffffL}
                fun at(pos:Long,n:Long){
                    require(pos>=8&&pos<=length&&n>=0&&n<=length-pos)
                    input.seek(pos)
                }
                require(u16()==42)
                val root=u32()
                fun directory(offset:Long,allowExif:Boolean):Directory {
                    at(offset,2)
                    val n=u16()
                    require(n<=MAX_ENTRIES)
                    at(offset+2,12L*n+4)
                    var focal:Rational?=null
                    var orient:Int?=null
                    var exif:Long?=null
                    var version=false
                    val used=HashSet<Int>(4)
                    repeat(n){
                        val tag=u16();val type=u16();val count=u32();val pos=input.filePointer
                        val value=u32()
                        val next=input.filePointer
                        when(tag){
                            FOCAL -> {
                                require(used.add(tag)&&type==5&&count==1L)
                                at(value,8)
                                focal=Rational.canonical(u32(),u32())
                            }
                            ORIENTATION -> {
                                require(used.add(tag)&&type==3&&count==1L)
                                at(pos,2)
                                orient=u16().also{require(it in 1..8)}
                            }
                            EXIF_IFD -> {
                                require(allowExif&&used.add(tag)&&type==4&&count==1L&&value!=root)
                                at(value,2)
                                exif=value
                            }
                            DNG_VERSION -> {
                                require(used.add(tag)&&type==1&&count==4L)
                                at(pos,4)
                                require(input.readUnsignedByte()==1)
                                version=true
                            }
                        }
                        input.seek(next)
                    }
                    return Directory(focal,orient,exif,version)
                }
                val main=directory(root,true)
                require(main.version)
                val sub=main.exif?.let{directory(it,false)}
                // Two independently recorded positions are valid only when
                // they describe the same exact rational. Don't infer a focal
                // length from a conflicting or malformed tag.
                require(main.focal==null||sub?.focal==null||main.focal==sub.focal)
                require(main.orientation==null||sub?.orientation==null||main.orientation==sub.orientation)
                CameraDngMetadata((main.focal?:sub?.focal)?.mm,main.orientation?:sub?.orientation,false)
            }
        }.getOrElse{CameraDngMetadata(null,null,true)}
    }
}

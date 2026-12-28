// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import java.nio.ByteBuffer
import java.security.MessageDigest

/** Narrow, non-decoding proof for a full-camera ordinary JPEG companion.
 * A valid MPF/Ultra HDR image is not declared unsupported by the product:
 * this independent no-recompression intake simply does not adopt it yet.
 * Preserve every coding bit and metadata segment other than Exif itself.
 * No scanning arbitrary file paths or trusting ByteBuffer capacity/padding. */
internal data class FreshJpegEnvelope(
    val width: Int, val height: Int, val bytes: Int,
    val codingSha: String, val nonExifMetadataSha: String,
) {
    companion object {
        private const val MAX_BYTES = 128*1024*1024
        private const val MAX_PADDING = 1024*1024
        private val EXIF = byteArrayOf(69,120,105,102,0,0)
        private val MPF = byteArrayOf(77,80,70,0)
        fun inspect(input:ByteBuffer, cancelled:()->Boolean={false}):FreshJpegEnvelope? {
            return try{
            val b=input.asReadOnlyBuffer().apply{rewind()}
            val count=b.limit()
            require(count in 4..MAX_BYTES)
            fun u8(i:Int)=b.get(i).toInt() and 255
            fun u16(i:Int)=(u8(i) shl 8) or u8(i+1)
            fun begins(at:Int,end:Int,prefix:ByteArray)=prefix.size<=end-at&&prefix.indices.all{b.get(at+it)==prefix[it]}
            val coding=MessageDigest.getInstance("SHA-256")
            val metadata=MessageDigest.getInstance("SHA-256")
            fun add(d:MessageDigest,a:Int,z:Int){
                if(z>a)d.update(b.duplicate().apply{position(a);limit(z)})
            }
            require(u16(0)==0xffd8)
            add(coding,0,2)
            var p=2;var w=0;var h=0;var scans=0;var markers=0;var exifCount=0;var inside=false
            while(p<count){
                if(cancelled())throw java.util.concurrent.CancellationException()
                val start:Int
                if(inside){
                    val entropyStart=p
                    // All true scan bytes, stuffed FF00 and restart markers
                    // are retained. A new marker terminates this scan.
                    while(true){
                        require(p<count)
                        if((p and 65535)==0&&cancelled())throw java.util.concurrent.CancellationException()
                        if(u8(p++)!=255)continue
                        val prefix=p-1
                        while(p<count&&u8(p)==255)p++
                        require(p<count)
                        val next=u8(p)
                        if(next==0||next in 0xd0..0xd7){p++;continue}
                        p=prefix;break
                    }
                    add(coding,entropyStart,p)
                    inside=false
                }
                start=p
                require(++markers<=4096&&u8(p++)==255)
                while(p<count&&u8(p)==255)p++
                require(p<count)
                val marker=u8(p++)
                if(marker==0xd9){
                    require(w>0&&h>0&&scans>0)
                    add(coding,start,p)
                    // Some camera readers have unused zero-filled tail bytes.
                    // Never trim another image or an unknown nonzero payload.
                    require(count-p<=MAX_PADDING)
                    for(i in p until count){
                        if((i and 65535)==0&&cancelled())throw java.util.concurrent.CancellationException()
                        require(u8(i)==0)
                    }
                    return FreshJpegEnvelope(w,h,p,coding.digest().hex(),metadata.digest().hex())
                }
                require(marker!=0&&marker!=0xd8&&marker!=1&&marker !in 0xd0..0xd7&&p<=count-2)
                val len=u16(p);require(len>=2&&len<=count-p)
                val data=p+2;val end=p+len
                val sof=marker in 0xc0..0xcf&&marker !in listOf(0xc4,0xc8,0xcc)
                if(sof){
                    require(w==0&&h==0&&len>=11&&u8(data)==8)
                    h=u16(data+1);w=u16(data+3);val components=u8(data+5)
                    require(w in 1..32768&&h in 1..32768&&w.toLong()*h<=120_000_000L&&
                        components in 1..4&&len==8+3*components)
                }
                if(marker==0xda){
                    require(w>0&&h>0&&++scans<=64&&len>=8)
                    val components=u8(data)
                    require(components in 1..4&&len==6+2*components)
                    inside=true
                }
                val appOrComment=marker in 0xe0..0xef||marker==0xfe
                if(marker==0xe2&&begins(data,end,MPF))throw IllegalArgumentException("MPF companion outside proof")
                if(!appOrComment)add(coding,start,end)
                else if(marker==0xe1&&begins(data,end,EXIF))require(++exifCount==1)
                else add(metadata,start,end)
                p=end
            }
            null
        }catch(cancel:java.util.concurrent.CancellationException){throw cancel}
        catch(_:Exception){null}
        }

        private fun ByteArray.hex()=joinToString(""){"%02x".format(it.toInt() and 255)}
    }
}

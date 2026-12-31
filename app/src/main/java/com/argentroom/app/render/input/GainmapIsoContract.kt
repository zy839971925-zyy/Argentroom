// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Known v0 ISO 21496-1 metadata only. The serialized layout is the actual
 * libultrahdr v2.0.2 encode/decodeGainmapMetadata format. No inference from an
 * Android API which cannot report direction or alternate image primaries. */
internal object GainmapIsoContract {
    fun primary(bytes:ByteArray?)=bytes!=null&&bytes.size==4&&bytes.all{it==0.toByte()}

    /** Returns channel count only for validated forward SDR to HDR metadata
     * explicitly using the primary rendition gamut. Reject versions and
     * parameters outside the deliberately supported physical range. */
    fun forwardBaseChannels(bytes:ByteArray?):Int?=runCatching{
        require(bytes!=null&&bytes.size>=5&&bytes.take(4).all{it==0.toByte()})
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        b.position(4)
        val flags=b.get().toInt() and 255
        require(flags and 0xcc==flags&&flags and 0x40!=0&&flags and 4==0)
        val channels=if(flags and 0x80!=0)3 else 1
        val common=flags and 8!=0
        require(bytes.size==if(common)17+20*channels else 21+40*channels)
        fun u32()=b.int.toLong() and 0xffffffffL
        val shared=if(common)u32().also{require(it!=0L)} else 0L
        fun fraction(signed:Boolean):Double{
            val n=if(signed)b.int.toLong() else u32()
            val d=if(common)shared else u32()
            require(d!=0L)
            return n.toDouble()/d.toDouble()
        }
        val min=fraction(false);val max=fraction(false)
        require(min in 0.0..6.0&&max in min..6.0&&max>0.0)
        repeat(channels){
            val lo=fraction(true);val hi=fraction(true)
            val gamma=fraction(false);val epsBase=fraction(true);val epsAlt=fraction(true)
            require(lo in -12.0..6.0&&hi in lo..6.0&&gamma in .1..10.0)
            require(epsBase in 0.0..1.0&&epsAlt in 0.0..1.0)
        }
        require(!b.hasRemaining())
        channels
    }.getOrNull()
}

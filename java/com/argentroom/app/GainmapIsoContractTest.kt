// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.GainmapIsoContract
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class GainmapIsoContractTest {
    private fun hex(s:String)=s.chunked(2).map{it.toInt(16).toByte()}.toByteArray()
    // Exact secondary ISO payloads written by official libultrahdr v2.0.2
    // for the two licensed original Pixel Display P3 JPEG/R gain maps.
    private val first=hex("00000000400000000000000001005503cf002000000000000000000001005503cf00200000000000010000000100000000000000010000000000000001")
    private val second=hex("000000004000000000000000010046919d0020000000000000000000010046919d00200000000000010000000100000000000000010000000000000001")
    @Test fun actualOfficialPayloadsAuthorizeOnlyForwardBaseGamut(){
        assertTrue(GainmapIsoContract.primary(ByteArray(4)))
        assertFalse(GainmapIsoContract.primary(null));assertFalse(GainmapIsoContract.primary(byteArrayOf(0,0,0,1)))
        for(payload in listOf(first,second)){
            assertEquals(1,GainmapIsoContract.forwardBaseChannels(payload))
            for(flags in listOf(0,0x44,0x41,0xc0))
                assertNull(GainmapIsoContract.forwardBaseChannels(payload.copyOf().apply{this[4]=flags.toByte()}))
            for(len in payload.indices)assertNull(GainmapIsoContract.forwardBaseChannels(payload.copyOf(len)))
            assertNull(GainmapIsoContract.forwardBaseChannels(payload+0.toByte()))
            assertNull(GainmapIsoContract.forwardBaseChannels(payload.copyOf().apply{this[3]=1}))
            assertNull(GainmapIsoContract.forwardBaseChannels(payload.copyOf().apply{for(i in 9..12)this[i]=0}))
        }
    }
    @Test fun commonDenominatorAndIndependentChannelMetadataAreBounded(){
        val src=ByteBuffer.allocate(17+20*3).order(ByteOrder.BIG_ENDIAN)
        src.putInt(0);src.put(0xc8.toByte());src.putInt(100);src.putInt(0);src.putInt(300)
        repeat(3){src.putInt(-10);src.putInt(200);src.putInt(100);src.putInt(5);src.putInt(6)}
        assertEquals(3,GainmapIsoContract.forwardBaseChannels(src.array()))
        assertNull(GainmapIsoContract.forwardBaseChannels(src.array().copyOf().apply{for(i in 5..8)this[i]=0}))
        assertNull(GainmapIsoContract.forwardBaseChannels(src.array().copyOf().apply{this[4]=0xcc.toByte()}))
    }
}

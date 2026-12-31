// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

/** Evidence about this exact decoded source, not a file suffix or a device claim.
 * Only a successful gain-plane read from a compatible base, or completed
 * reconstruction, authorizes the user's alternate input choice. */
internal enum class JpegHdrInputEvidence(val cacheCode:Int){
    UNKNOWN(0), NO_GAIN_MAP(1), VERIFIED_SDR_BASE(2), RECONSTRUCTED(3), UNSUPPORTED_GAIN_MAP(4);
    val canChoose get()=this==VERIFIED_SDR_BASE||this==RECONSTRUCTED
    companion object{
        fun fromCacheCode(code:Int)=entries.firstOrNull{it.cacheCode==code}
    }
}

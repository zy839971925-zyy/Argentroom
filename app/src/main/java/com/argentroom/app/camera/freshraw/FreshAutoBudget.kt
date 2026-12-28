// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

/** The experimental memory callback retains both HAL image buffers. This
 * conservative first qualification is ordinary <=20MP only; the dedicated
 * maximum-resolution route remains separate. Unknown geometry is refused. */
internal const val FRESH_AUTO_MAX_PIXELS=20_000_000L
internal fun freshAutoReserveBytes(rawSizes:List<Pair<Int,Int>>,jpegSize:Pair<Int,Int>?):Long?{
    fun pixels(pair:Pair<Int,Int>):Long?{
        val(w,h)=pair
        if(w !in 1..32768||h !in 1..32768)return null
        return (w.toLong()*h).takeIf{it<=FRESH_AUTO_MAX_PIXELS}
    }
    if(rawSizes.isEmpty())return null
    // Do not assume that the device chose the smallest advertised stream.
    val raw=rawSizes.map{pixels(it)?:return null}.maxOrNull()?:return null
    val jpeg=jpegSize?.let(::pixels)?:return null
    return raw*4L+jpeg*4L+64L*1024*1024
}

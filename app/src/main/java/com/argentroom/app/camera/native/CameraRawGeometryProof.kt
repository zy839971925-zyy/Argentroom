// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.render.checkedRgbFloatWindow
import com.argentroom.app.render.engineCropBox
import com.argentroom.engine.LinearImage
import java.io.File
import java.io.FileInputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.pow
import kotlinx.coroutines.CancellationException

/**
 * Camera2 scales from a centered region when JPEG stream and sensor aspect ratios differ.
 * This window is only for comparing the companion: it never crops the preserved DNG nor
 * changes the recipe's chosen output aspect. Keep orientation disagreements and unusually
 * narrow image bands unverified rather than accepting a near-empty scene intersection.
 * See AOSP: https://source.android.com/docs/core/camera/camera3_crop_reprocess
 */
private data class WitnessWindow(val x: Int, val y: Int, val w: Int, val h: Int) {
    fun forStream(sw: Int, sh: Int): WitnessWindow? {
        if (sw <= 0 || sh <= 0 || w <= 0 || h <= 0) return null
        val aspect = w.toDouble() / h
        val stream = sw.toDouble() / sh
        // Ordinary stream rounding follows the original sampling path, bit for bit.
        if (abs(ln(aspect / stream)) <= .1) return this
        if ((aspect > 1.1 && stream < 1 / 1.1) || (aspect < 1 / 1.1 && stream > 1.1)) return null
        val cw = minOf(w, (h * stream).roundToInt()).coerceAtLeast(1)
        val ch = minOf(h, (w / stream).roundToInt()).coerceAtLeast(1)
        if (cw.toLong() * ch < .67 * w.toLong() * h) return null
        return WitnessWindow(x + (w - cw) / 2, y + (h - ch) / 2, cw, ch)
    }
}

/** A tiny source-domain check on the two actual files from a single shutter.
 * Never use the gallery thumbnail, the developed print, or a JPEG as RAW.
 * Unknown/low-texture matches retain the full original rather than guessing. */
internal fun sameShotRawCropMatches(
    image:LinearImage, jpeg:File, framing:CameraRawFraming, checkpoint:()->Unit,
):Boolean {
    if(framing.zoom<=1f||!framing.matchesFullFrame(image.width,image.height))return false
    return try {
        checkpoint()
        val bitmap=FileInputStream(jpeg).use{cameraContactFrame(it,edge=256)}?:return false
        val sw=bitmap.width; val sh=bitmap.height
        val jp=try {
            val w=bitmap.width;val h=bitmap.height
            val pixels=IntArray(w*h);bitmap.getPixels(pixels,0,w,0,0,w,h)
            if (WitnessWindow(0,0,image.width,image.height).forStream(w,h)==null) return false
            val srgb=DoubleArray(256){val c=it/255.0;if(c<=.04045)c/12.92 else ((c+.055)/1.055).pow(2.4)}
            CameraGeometryMatch.sample(w,h,0,0,w,h,{x,y->
                val p=pixels[y*w+x]
                .2126*srgb[(p ushr 16)and 255]+.7152*srgb[(p ushr 8)and 255]+.0722*srgb[p and 255]
            },checkpoint)
        }finally{bitmap.recycle()}
        image.acquireDataLease().use{lease->
            val w=image.width;val h=image.height
            val rgb=checkedRgbFloatWindow(lease.data,w,h,"camera RAW geometry proof")
            val box=engineCropBox(w,h,.5f to .5f,framing.extent(w.toFloat()/h,false))
            val sample:(Int,Int)->Double={x,y->
                val i=(y*w+x)*3
                .2880402*rgb.get(i)+.7118741*rgb.get(i+1)+.0000857*rgb.get(i+2)
            }
            val proposed=WitnessWindow(box.x0,box.y0,box.width,box.height).forStream(sw,sh)?:return false
            val sensor=WitnessWindow(0,0,w,h).forStream(sw,sh)?:return false
            fun read(v:WitnessWindow)=CameraGeometryMatch.sample(w,h,v.x,v.y,v.w,v.h,sample,checkpoint)
            val expected=read(proposed)
            val full=read(sensor)
            CameraGeometryMatch.provesCrop(expected,full,jp)
        }
    }catch(cancelled:CancellationException){throw cancelled}
    catch(_:OutOfMemoryError){false}
    catch(_:Exception){false}
}

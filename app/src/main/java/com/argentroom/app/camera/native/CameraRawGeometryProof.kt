// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.render.checkedRgbFloatWindow
import com.argentroom.app.render.engineCropBox
import com.argentroom.engine.LinearImage
import java.io.File
import java.io.FileInputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlinx.coroutines.CancellationException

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
        val jp=try {
            val w=bitmap.width;val h=bitmap.height
            val pixels=IntArray(w*h);bitmap.getPixels(pixels,0,w,0,0,w,h)
            val aspect=image.width.toDouble()/image.height
            if(abs(ln(aspect/(w.toDouble()/h)))>.1)return false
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
            val expected=CameraGeometryMatch.sample(w,h,box.x0,box.y0,box.width,box.height,sample,checkpoint)
            val full=CameraGeometryMatch.sample(w,h,0,0,w,h,sample,checkpoint)
            CameraGeometryMatch.provesCrop(expected,full,jp)
        }
    }catch(cancelled:CancellationException){throw cancelled}
    catch(_:OutOfMemoryError){false}
    catch(_:Exception){false}
}

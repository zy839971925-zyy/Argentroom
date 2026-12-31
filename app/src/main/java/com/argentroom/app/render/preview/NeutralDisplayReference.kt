// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import android.graphics.Bitmap
import com.argentroom.engine.LinearImage
import com.argentroom.engine.MemoryBudgetStage
import java.util.concurrent.atomic.AtomicBoolean

/** Frozen camera/editor crop in already oriented proxy coordinates. */
internal data class NeutralReferenceCrop(val active:Boolean,val center:Pair<Float,Float>,val size:Pair<Float,Float>){
    fun box(width:Int,height:Int):CropBox{
        if(active){
            val b=engineCropBox(width,height,center,size)
            if(b.width>0&&b.height>0)return b
        }
        return CropBox(0,0,width,height)
    }
}

/** Exact original display pixels, never a rescaled substitute. This optional
 * reference is captured before the independently owned deeper source receives
 * artistic WB. Retains at most 2MP ARGB, not another full FP32 proxy. */
internal class NeutralDisplayReference private constructor(
    val width:Int,val height:Int,val colorSpace:String,
    private val box:CropBox,private val bitmap:Bitmap,
    private val reservation:AutoCloseable,
):AutoCloseable{
    private val closed=AtomicBoolean(false)
    fun covers(region:CropBox):Boolean=
        !closed.get()&&region.width>0&&region.height>0&&region.x0>=box.x0&&region.y0>=box.y0&&
            region.x0.toLong()+region.width<=box.x0.toLong()+box.width&&
            region.y0.toLong()+region.height<=box.y0.toLong()+box.height

    /** Composition gets its own bitmap, never any alias of the cache-owned
     * reference. Callers hold the decoded-source lease throughout this copy. */
    fun copyFor(region:CropBox,checkpoint:()->Unit):Bitmap{
        checkpoint();require(covers(region))
        val cropped=Bitmap.createBitmap(bitmap,region.x0-box.x0,region.y0-box.y0,region.width,region.height)
        val owned=if(cropped===bitmap)bitmap.copy(Bitmap.Config.ARGB_8888,false)
            ?:throw OutOfMemoryError("neutral display copy") else cropped
        return disposeOnFailure(owned,Bitmap::recycle){checkpoint();it}
    }

    override fun close(){
        if(closed.compareAndSet(false,true))try{bitmap.recycle()}finally{reservation.close()}
    }

    companion object{
        const val MAX_PIXELS=2_000_000L
        /** One extra ARGB during creation/copy plus the retained ARGB. If
         * native admission is refused leave the normal adjusted-input view. */
        fun tryCapture(
            neutral:LinearImage,crop:NeutralReferenceCrop,checkpoint:()->Unit,
            reserve:(Long)->AutoCloseable={JvmMemoryReservation.acquire(it,MemoryBudgetStage.DECODE)},
        ):NeutralDisplayReference?{
            checkpoint()
            val box=if(neutral.width.toLong()*neutral.height<=MAX_PIXELS)
                CropBox(0,0,neutral.width,neutral.height) else crop.box(neutral.width,neutral.height)
            val area=box.width.toLong()*box.height
            if(area !in 1..MAX_PIXELS)return null
            var reservation:AutoCloseable?=null
            var bitmap:Bitmap?=null
            var transferred=false
            try{
                val admitted=reserve(area*8+262_144).also{reservation=it}
                val pixels=displayRegionBitmap(neutral,box,checkpoint).also{bitmap=it}
                checkpoint()
                val result=NeutralDisplayReference(neutral.width,neutral.height,neutral.colorSpace,box,pixels,admitted)
                transferred=true;return result
            }catch(_:OutOfMemoryError){return null}
            catch(_:LinkageError){return null}
            finally{
                if(!transferred)try{bitmap?.recycle()}finally{reservation?.close()}
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** The contact sheet keeps only the identity of the exact JPEG it showed. No saved pixels. */
@Immutable
internal data class CameraPrintIdentity(val bytes: Long, val digest: String)

/** Position in the fitted print, not in the differently shaped camera JPEG or the screen. */
internal fun proofPoint(point: Offset, view: IntSize, photo: IntSize): Offset? {
    if (minOf(view.width, view.height, photo.width, photo.height) <= 0) return null
    val scale = minOf(view.width.toFloat() / photo.width, view.height.toFloat() / photo.height)
    val width = photo.width * scale
    val height = photo.height * scale
    val x = (point.x - (view.width - width) / 2) / width
    val y = (point.y - (view.height - height) / 2) / height
    return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
}

/** A pixel is a pixel. Never enlarge a small photo or allocate a sensor-sized bitmap here. */
internal fun proofWindow(point: Offset, view: IntSize, photo: IntSize): IntRect? {
    if (minOf(view.width, view.height, photo.width, photo.height) <= 0 ||
        point.x !in 0f..1f || point.y !in 0f..1f
    ) return null
    val width = minOf(photo.width, view.width, 1024)
    val height = minOf(photo.height, view.height, 1024)
    val x = (point.x.toDouble() * photo.width - width / 2.0).roundToInt().coerceIn(0, photo.width - width)
    val y = (point.y.toDouble() * photo.height - height / 2.0).roundToInt().coerceIn(0, photo.height - height)
    return IntRect(x, y, x + width, y + height)
}

internal class CameraPrintSample(val image: ImageBitmap, val source: IntSize, val region: IntRect)

private const val MAX_PRINT_PROOF_BYTES=64L*1024*1024

/**
 * Both verification passes and the actual image read use the same seekable
 * descriptor. A provider replacing the URI cannot change the handle between
 * bounds/decoding, and a persistently changed in-place file or truncation is
 * rejected after reading as well. No compressed full-frame heap copy.
 */
private fun <T:Any> CameraPrintIdentity.verifiedRead(
    context:Context,uri:Uri,isCurrent:()->Boolean,discard:(T)->Unit,
    read:(ParcelFileDescriptor,ParcelFileDescriptor.AutoCloseInputStream)->T?,
):T?{
    if(bytes !in 1L..MAX_PRINT_PROOF_BYTES||!isCurrent()||
        digest.length!=64||digest.any{it !in '0'..'9'&&it !in 'a'..'f'})return null
    var pending:T?=null
    return try{
        val fd=context.contentResolver.openFileDescriptor(uri,"r")?:return null
        val delivered=ParcelFileDescriptor.AutoCloseInputStream(fd).use{stream->
            fun verified():Boolean{
                if(!isCurrent()||fd.statSize!=bytes)return false
                stream.channel.position(0L)
                return cameraPayloadSha256(stream,bytes,isCurrent)==digest&&isCurrent()&&fd.statSize==bytes
            }
            if(!verified())return null
            stream.channel.position(0L)
            val result=read(fd,stream)?:return null
            pending=result
            if(!verified())return null
            result
        }
        // A failed descriptor close also rejects the result. Do not release
        // ownership from the handoff slot until that close has completed.
        pending=null
        delivered
    }catch(cancelled:kotlinx.coroutines.CancellationException){
        throw cancelled
    }catch(_:Exception){
        null
    }catch(_:OutOfMemoryError){
        // Optional inspection must never make the actual camera unusable.
        null
    }finally{pending?.let(discard)}
}

/** Upgrade the fitted print, not the negative, without accepting a changed
 * gallery row. The result has the same sampling/filter/color policy as the
 * ordinary thumbnail, and belongs exclusively to the inspection UI. */
internal fun CameraPrintIdentity.fitPreview(
    context:Context,uri:Uri,edge:Int,isCurrent:()->Boolean,
):Bitmap?=fitPreviewFor(context,uri,edge,false,isCurrent)

/** Desk compares already published JPEG/PNG, not the camera-only JPEG
 * contact proof. The exact same verified descriptor and sampling own pixels. */
internal fun CameraPrintIdentity.fitDeskPreview(
    context:Context,uri:Uri,edge:Int,isCurrent:()->Boolean,
):Bitmap?=fitPreviewFor(context,uri,edge,true,isCurrent)

private fun CameraPrintIdentity.fitPreviewFor(
    context:Context,uri:Uri,edge:Int,allowPng:Boolean,isCurrent:()->Boolean,
):Bitmap?{
    if(edge !in 1..1440)return null
    return verifiedRead(context,uri,isCurrent,{it:Bitmap->it.recycle()}){_,stream->
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeStream(stream,null,bounds)
        val longEdge=maxOf(bounds.outWidth,bounds.outHeight)
        if(bounds.outWidth<=0||bounds.outHeight<=0||
            (bounds.outMimeType!="image/jpeg"&&!(allowPng&&bounds.outMimeType=="image/png"))||
            !isCurrent())return@verifiedRead null
        var sample=1
        while(longEdge.toLong()/(sample*2L)>=edge)sample*=2
        stream.channel.position(0L)
        val decoded=BitmapFactory.decodeStream(stream,null,
            BitmapFactory.Options().apply{inSampleSize=sample})?:return@verifiedRead null
        var result=decoded
        var handedOff=false
        try{
            if(!isCurrent()||maxOf(decoded.width,decoded.height)>edge*2+1)return@verifiedRead null
            val scale=edge.toFloat()/maxOf(decoded.width,decoded.height)
            if(scale<1f)result=Bitmap.createScaledBitmap(decoded,
                (decoded.width*scale).toInt().coerceAtLeast(1),
                (decoded.height*scale).toInt().coerceAtLeast(1),true)
            result.prepareToDraw()
            handedOff=true
            result
        }finally{
            if(result!==decoded)decoded.recycle()
            if(!handedOff)result.recycle()
        }
    }
}

/**
 * Worker only, on request. Verify and decode through the SAME open handle.
 * Camera exports are upright. This is an SDR detail check, not an HDR
 * screen or colour calibration.
 */
internal fun CameraPrintIdentity.sample(
    context:Context,uri:Uri,point:Offset,view:IntSize,isCurrent:()->Boolean,
):CameraPrintSample?{
    if(minOf(view.width,view.height)<1)return null
    return verifiedRead(context,uri,isCurrent,{it:CameraPrintSample->it.image.asAndroidBitmap().recycle()}){fd,_->
        @Suppress("DEPRECATION")
        val candidate:BitmapRegionDecoder?=if(Build.VERSION.SDK_INT>=31)BitmapRegionDecoder.newInstance(fd)
            else BitmapRegionDecoder.newInstance(fd.fileDescriptor,false)
        val decoder=candidate?:return@verifiedRead null
        var decodedSample:CameraPrintSample?=null
        try{
            val dimensions=IntSize(decoder.width,decoder.height)
            val area=proofWindow(point,view,dimensions)?:return@verifiedRead null
            if(!isCurrent())return@verifiedRead null
            val bitmap=decoder.decodeRegion(Rect(area.left,area.top,area.right,area.bottom),
                BitmapFactory.Options().apply{inSampleSize=1;inScaled=false})?:return@verifiedRead null
            var handedOff=false
            try{
                if(!isCurrent()||bitmap.width!=area.width||bitmap.height!=area.height)return@verifiedRead null
                bitmap.prepareToDraw()
                CameraPrintSample(bitmap.asImageBitmap(),dimensions,area).also{decodedSample=it;handedOff=true}
            }finally{
                if(!handedOff)bitmap.recycle()
            }
        }finally{
            try{decoder.recycle()}catch(failure:Throwable){
                decodedSample?.image?.asAndroidBitmap()?.recycle()
                throw failure
            }
        }
    }
}

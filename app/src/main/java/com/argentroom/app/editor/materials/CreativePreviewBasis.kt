// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import com.argentroom.app.look.CreativeWhiteBalance
import com.argentroom.app.look.FilmStockBalance
import com.argentroom.app.render.NeutralDisplayReference
import com.argentroom.app.render.NeutralReferenceCrop
import com.argentroom.app.render.DecodedSourceCache
import com.argentroom.app.render.SingleFlight
import com.argentroom.app.render.checkedRgbFloatByteCount
import com.argentroom.app.render.checkedRgbFloatByteWindow
import com.argentroom.app.source.SourceKind
import com.argentroom.app.source.SourceDecodeRequest
import com.argentroom.app.source.SourceDecodeResult
import com.argentroom.app.source.NeutralProxyRequest
import com.argentroom.app.source.applySourceArtisticBalance
import com.argentroom.engine.LinearImage
import com.argentroom.engine.NativeBufferOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

// Independent fixed bound: at most 1.96MP / 23.52MB of additional,
// coordinator-admitted FP32 storage. Never lower a requested deep proxy
// to fit this optimization. The existing larger decode path stays intact.
internal const val CREATIVE_BASIS_MAX_EDGE=1400
internal const val CREATIVE_BASIS_MAX_PIXELS=CREATIVE_BASIS_MAX_EDGE*CREATIVE_BASIS_MAX_EDGE

/** One genuine neutral, already calibrated/upright proxy for the fit editor.
 * Active render entries retain their own reference lease; the memo never
 * stores a transformed input or identifies original bytes by an address.
 */
internal class CreativePreviewBasis(
    private val cache:DecodedSourceCache=DecodedSourceCache(),
    private val flight:SingleFlight<Unit> = SingleFlight(),
){
    private val lock=Any()
    private var requested:DecodedSourceCache.Request?=null
    private var blocked:DecodedSourceCache.Request?=null

    /** Called in the same main-thread snapshot as the active source ticket. */
    fun begin(decode:SourceDecodeRequest,active:DecodedSourceCache.Request):NeutralProxyRequest?{
        if(active.maxEdge !in 1..CREATIVE_BASIS_MAX_EDGE){
            invalidate();return null
        }
        val neutral=active.copy(creativeTemp=0f,creativeTint=0f,filmBalance="")
        return synchronized(lock){
            if(requested!=neutral){requested=neutral;blocked=null}
            if(blocked==neutral)return null
            NeutralProxyRequest(decode.copy(creativeTemp=0f,creativeTint=0f,balanceToFilmStock=false),cache.beginRequest(neutral))
        }
    }

    /** A cancelled artistic-slider waiter does not cancel the shared neutral
     * decode. A new source/calibration/geometry ticket supersedes it.
     */
    suspend fun acquire(
        base:NeutralProxyRequest,scope:CoroutineScope,
        decode:suspend (NeutralProxyRequest)->SourceDecodeResult,
        onPlatformFallback:suspend ()->Unit={},
    ):DecodedSourceCache.Lease?{
        cache.acquire(base.ticket)?.let{return it}
        flight.run(base.ticket,scope,authorized={cache.isCurrent(base.ticket)}){
            if(!cache.isCurrent(base.ticket))return@run
            val hit=cache.acquire(base.ticket)
            if(hit!=null){hit.close();return@run}
            val fresh=decode(base)
            val w=fresh.image.width;val h=fresh.image.height
            if(fresh.memoryDegraded||w !in 1..CREATIVE_BASIS_MAX_EDGE||
                h !in 1..CREATIVE_BASIS_MAX_EDGE||w.toLong()*h>CREATIVE_BASIS_MAX_PIXELS){
                // A memory-dependent undersized decode must not become a
                // long-lived neutral cache. Keep the ordinary fallback.
                fresh.image.close();reject(base);return@run
            }
            val accepted=cache.publish(base.ticket,fresh.image,inputHdr=fresh.jpegHdrEvidence,
                inputNativeRaw=base.decode.kind==SourceKind.RAW&&!fresh.usedPlatformFallback)
            if(accepted&&fresh.usedPlatformFallback&&cache.isCurrent(base.ticket))onPlatformFallback()
        }
        return cache.acquire(base.ticket)
    }

    /** A budget refusal retires just this generation. Do not keep allocating
     * on every slider tick, or let an old denial evict a newer source.
     */
    fun reject(base:NeutralProxyRequest){
        synchronized(lock){
            if(requested==base.ticket.request&&cache.invalidateIfCurrent(base.ticket))
                blocked=base.ticket.request
        }
    }

    fun isCurrent(base:NeutralProxyRequest):Boolean=cache.isCurrent(base.ticket)

    fun invalidate(){
        synchronized(lock){requested=null;blocked=null;cache.invalidate();flight.invalidate()}
    }
}

internal fun artisticPreviewNeedsCopy(request:SourceDecodeRequest):Boolean =
    !CreativeWhiteBalance.isNeutral(request.creativeTemp,request.creativeTint)||
        (request.balanceToFilmStock&&FilmStockBalance.isMeaningful(request.context,request.filmProfile))

/** The original is immutable. If the artistic transform is neutral, a
 * shallow DataLease alias is enough; otherwise write an independently
 * admitted FP32 copy, then use the existing exact artistic application
 * (creative Bradford first, film-balance second).
 *
 * Only a valid, already decoded pixel rectangle is copied. No transfer of
 * source mutation rights, no cancellation leak, no fallback ART allocation
 * when the real native coordinator denies this optional copy.
 */
internal fun prepareCreativePreviewInput(
    base:LinearImage,request:SourceDecodeRequest,isCancelled:()->Boolean,
    allocate:(Int,Int,String,Int)->LinearImage={w,h,space,bytes->
        NativeBufferOwner.allocate(bytes.toLong()).use{it.transferToLinearImage(w,h,space)}
    },
):LinearImage{
    require(base.width in 1..CREATIVE_BASIS_MAX_EDGE&&base.height in 1..CREATIVE_BASIS_MAX_EDGE)
    val bytes=checkedRgbFloatByteCount(base.width,base.height,"creative preview")
    if(isCancelled())throw CancellationException("creative preview cancelled")
    if(!artisticPreviewNeedsCopy(request)){
        val data=base.acquireDataLease()
        return LinearImage.fromDataLease(data.data,base.width,base.height,base.colorSpace,data)
    }
    val out=allocate(base.width,base.height,base.colorSpace,bytes)
    try{
        base.acquireDataLease().use{srcLease->
            out.acquireDataLease().use{dstLease->
                val src=checkedRgbFloatByteWindow(srcLease.data,base.width,base.height,"neutral preview")
                val dst=checkedRgbFloatByteWindow(dstLease.data,base.width,base.height,"creative preview")
                val limit=src.limit()
                while(src.remaining()>0){
                    if(isCancelled())throw CancellationException("creative preview copy cancelled")
                    val count=minOf(src.remaining(),1_048_576)
                    src.limit(src.position()+count);dst.put(src);src.limit(limit)
                }
            }
        }
        applySourceArtisticBalance(out,request,isCancelled)
        if(isCancelled())throw CancellationException("creative preview cancelled")
        return out
    }catch(failure:Throwable){out.close();throw failure}
}

/** Exclusively-owned decoded pixels and optional exact neutral SDR region.
 * This helper never accepts a shared cache lease: deep/denied proxies come
 * from an exclusive disk read or fresh decode. No extra full FP32 buffer. */
internal class DeepCreativeInput(
    val decoded:SourceDecodeResult,val reference:NeutralDisplayReference?,
):AutoCloseable{
    override fun close(){try{decoded.image.close()}finally{reference?.close()}}
}

internal fun prepareDeepCreativeInput(
    decoded:SourceDecodeResult,request:SourceDecodeRequest,crop:NeutralReferenceCrop,
    checkpoint:()->Unit,isCancelled:()->Boolean,
    capture:(LinearImage,NeutralReferenceCrop,()->Unit)->NeutralDisplayReference?=
        {image,region,poll->NeutralDisplayReference.tryCapture(image,region,poll)},
):DeepCreativeInput{
    var reference:NeutralDisplayReference?=null
    try{
        checkpoint()
        reference=capture(decoded.image,crop,checkpoint)
        applySourceArtisticBalance(decoded.image,request,isCancelled)
        checkpoint()
        return DeepCreativeInput(decoded,reference)
    }catch(failure:Throwable){
        try{decoded.image.close()}finally{reference?.close()};throw failure
    }
}

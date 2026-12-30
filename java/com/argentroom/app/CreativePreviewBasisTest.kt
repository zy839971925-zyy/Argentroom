// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.net.Uri
import com.argentroom.app.editor.*
import com.argentroom.app.look.FilmStockBalance
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import com.argentroom.engine.IoParams
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import com.argentroom.libraw.WhiteBalance
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],manifest=Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CreativePreviewBasisTest {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private fun request(uri:Uri=Uri.parse("content://session/capture"),kind:SourceKind=SourceKind.RAW)=
        SourceDecodeRequest(ctx,uri,kind,false,WhiteBalance.CUSTOM,4200f,1.15f,SourceRotation.CW90,
            0f,0f,false,"kodak_vision3_500t",jpegBaseOnly=kind==SourceKind.PHOTO)
    private fun key(r:SourceDecodeRequest,edge:Int=1024)=DecodedSourceCache.Request(
        r.uri.toString(),r.kind.name,false,r.rawWhiteBalance,r.rawTemperature,r.rawTint,
        r.creativeTemp,r.creativeTint,if(r.balanceToFilmStock&&FilmStockBalance.isMeaningful(ctx,r.filmProfile))r.filmProfile else "",
        r.rotation.degrees,edge,r.rawHotPixels,r.rawChromaNoise,r.straightenDegrees,r.jpegBaseOnly,r.rawAreaPreview,
    )
    private fun grade(k:DecodedSourceCache.Request)=GradeCache.Key(
        SpektraParams(filmProfile="kodak_vision3_500t",printProfile="kodak_2383",
            io=IoParams(crop=true,cropCenter=.5f to .5f,cropSize=.54f to .4f)),
        GradeCache.DecodeKey(k.uri,k.kind,k.whiteBalance,k.temperature,k.tint,k.creativeTemp,k.creativeTint,
            k.filmBalance,k.rotationDegrees,k.maxEdge,k.hotPixels,k.chromaNoise,k.straightenDegrees,k.jpegBaseOnly,k.rawAreaPreview),
    )
    private fun frame(w:Int=9,h:Int=7,value:Float=.22f,closed:AtomicInteger=AtomicInteger()):LinearImage{
        val b=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        repeat(w*h*3){ b.putFloat(value+(it%13)*.023f) };b.rewind()
        return LinearImage.fromDataLease(b,w,h,lease=AutoCloseable{closed.incrementAndGet()})
    }
    /** Host-only managed allocation; production never uses this after its
     * native coordinator refuses memory. */
    private fun testAllocation(w:Int,h:Int,space:String,bytes:Int)=
        LinearImage(ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()),w,h,space)
    private fun words(image:LinearImage)=image.acquireDataLease().use{
        val b=it.data.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer()
        IntArray(b.remaining()){b.get()}
    }
    private fun rgba(bitmap:android.graphics.Bitmap)=IntArray(bitmap.width*bitmap.height).also{
        bitmap.getPixels(it,0,bitmap.width,0,0,bitmap.width,bitmap.height)
    }

    @Test fun cancelledArtisticWaiterSharesOneNeutralDecodeAndStaleAuthorizationCannotWin()=runBlocking{
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val basis=CreativePreviewBasis();val calls=AtomicInteger();val closed=AtomicInteger()
        try{
            val r=request().copy(creativeTemp=35f,creativeTint=-20f)
            val a=checkNotNull(basis.begin(r,key(r)))
            val b=checkNotNull(basis.begin(r.copy(creativeTemp=-35f),key(r.copy(creativeTemp=-35f))))
            assertEquals(a.ticket,b.ticket);assertEquals(0f,a.decode.creativeTemp);assertFalse(a.decode.balanceToFilmStock)
            val started=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
            val first=async(start=CoroutineStart.UNDISPATCHED){
                basis.acquire(a,scope,decode={calls.incrementAndGet();started.complete(Unit);proceed.await();SourceDecodeResult(frame(closed=closed),false)})
            }
            started.await();first.cancelAndJoin()
            val second=async(start=CoroutineStart.UNDISPATCHED){
                basis.acquire(b,scope,decode={error("same original should not decode again")})
            }
            proceed.complete(Unit)
            val lease=checkNotNull(second.await())
            assertEquals(1,calls.get());assertEquals(0,closed.get())
            // A RAW sensor calibration change really must start a new base.
            val changed=r.copy(rawTemperature=5800f)
            val next=checkNotNull(basis.begin(changed,key(changed)))
            assertNotEquals(a.ticket,next.ticket)
            val newStarted=CompletableDeferred<Unit>();val newProceed=CompletableDeferred<Unit>()
            val nextWait=async(start=CoroutineStart.UNDISPATCHED){
                basis.acquire(next,scope,decode={calls.incrementAndGet();newStarted.complete(Unit);newProceed.await();SourceDecodeResult(frame(value=.34f,closed=closed),false)})
            }
            newStarted.await()
            // An obsolete callback cannot initiate/cancel the new flight.
            val late=runCatching{basis.acquire(a,scope,decode={error("stale decode ran")})}
            assertTrue(late.isFailure)
            basis.reject(a);assertTrue(basis.isCurrent(next))
            newProceed.complete(Unit)
            val replacement=checkNotNull(nextWait.await())
            assertEquals(2,calls.get());assertNotSame(lease.identity,replacement.identity)
            assertEquals(0,closed.get()) // both outstanding cache leases pin their base
            lease.close();assertEquals(1,closed.get())
            replacement.close()
            basis.invalidate();assertEquals(2,closed.get())
        }finally{basis.invalidate();scope.cancel()}
    }

    @Test fun denialDegradedDecodeAndDeepCropUseHonestBoundedFallback()=runBlocking{
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val basis=CreativePreviewBasis();val closed=AtomicInteger()
        try{
            val r=request().copy(creativeTemp=50f)
            val k=key(r)
            val q=checkNotNull(basis.begin(r,k))
            val base=checkNotNull(basis.acquire(q,scope,decode={SourceDecodeResult(frame(closed=closed),false)}))
            val before=words(base.image)
            val denial=runCatching{prepareCreativePreviewInput(base.image,r,{false}){_,_,_,_->throw OutOfMemoryError("coordinator refused")}}
            assertTrue(denial.exceptionOrNull() is OutOfMemoryError)
            assertArrayEquals(before,words(base.image))
            basis.reject(q);assertNull(basis.begin(r.copy(creativeTint=20f),k.copy(creativeTint=20f)))
            assertEquals(0,closed.get());base.close();assertEquals(1,closed.get())
            assertNull(basis.begin(r,k.copy(maxEdge=4096))) // no second full deep-crop frame
            val deepCache=DecodedSourceCache()
            val t=deepCache.beginRequest(k.copy(maxEdge=4096))
            assertTrue(deepCache.publish(t,frame(closed=closed)))
            checkNotNull(deepCache.acquire(t)).use{assertTrue(it.originalIncludesArtisticBalance);assertSame(it.image,it.originalImage)}
            deepCache.invalidate()
            val a=request(uri=Uri.parse("content://session/new"))
            val n=checkNotNull(basis.begin(a,key(a)))
            assertNull(basis.acquire(n,scope,decode={SourceDecodeResult(frame(closed=closed),true,true)}))
            assertNull(basis.begin(a,key(a))) // memory-dependent result not retained
            assertEquals(3,closed.get())
        }finally{basis.invalidate();scope.cancel()}
    }

    @Test fun actualRealJpegCreativeSliderUsesOneIndependentProxyAndExactLegacyPixels():Unit=runBlocking{
        val path=System.getenv("ARGENTROOM_CREATIVE_PREVIEW_REAL_JPEG")
        assumeTrue("real authorized JPEG fixture not supplied",path!=null)
        val file=File(checkNotNull(path));val digest={MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}}
        val originalHash=digest()
        assertEquals("b52c5f4b9f7c8e831ebe78c3338d6ed1b9a4d3aa4b6c30be7a1851294e094403",originalHash)
        val r=request(Uri.fromFile(file),SourceKind.PHOTO);val edge=1024
        assertTrue("real tungsten stock balance",FilmStockBalance.isMeaningful(ctx,r.filmProfile))
        val variants=listOf(r,r.copy(creativeTemp=35f,creativeTint=-20f),r.copy(creativeTemp=-35f,creativeTint=20f),
            r.copy(creativeTemp=100f),r.copy(creativeTint=-100f, balanceToFilmStock=true),
            r.copy(balanceToFilmStock=true),r.copy(creativeTemp=.0005f,creativeTint=-.0005f),r)
        val basis=CreativePreviewBasis();val active=DecodedSourceCache()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        var visible:OriginalPreview?=null
        val bitmaps=mutableSetOf<android.graphics.Bitmap>()
        var neutralPixels:IntArray?=null
        var originalPixels:IntArray?=null
        var count=0;var components=0L
        val oldTimes=mutableListOf<Double>();val memoTimes=mutableListOf<Double>()
        var firstBitmap:android.graphics.Bitmap?=null
        try{
            for((index,target) in variants.withIndex()){
                val k=key(target,edge);val ticket=active.beginRequest(k)
                val q=checkNotNull(basis.begin(target,k))
                val start=System.nanoTime()
                val base=checkNotNull(basis.acquire(q,scope,decode={
                    count++;decodeSourceRequest(it.decode,edge,Dispatchers.Default)
                }))
                if(neutralPixels==null)neutralPixels=words(base.image)
                assertArrayEquals(neutralPixels,words(base.image))
                val corrected=prepareCreativePreviewInput(base.image,target,{false},::testAllocation)
                memoTimes+=(System.nanoTime()-start)/1e6
                val old=System.nanoTime()
                val expected=decodeSourceRequest(target,edge,Dispatchers.Default).image.use{words(it)}
                oldTimes+=(System.nanoTime()-old)/1e6
                assertArrayEquals("creative target $index",expected,words(corrected));components+=expected.size
                assertTrue(active.publish(ticket,corrected,base))
                checkNotNull(active.acquire(ticket)).use{lease->
                    assertFalse(lease.originalIncludesArtisticBalance)
                    assertArrayEquals(neutralPixels,words(lease.originalImage))
                    val next=OriginalPreview.prepare(lease,grade(k),visible)
                    bitmaps+=next.bitmap
                    if(index==0){firstBitmap=next.bitmap;originalPixels=rgba(next.bitmap)}
                    assertSame(firstBitmap,next.bitmap);assertArrayEquals(originalPixels,rgba(next.bitmap))
                    next.markSettled(index.toLong()+1)
                    assertSame(lease.identity,next.proofFrame(k.uri!!,index.toLong()+1))
                    // A proof contact sheet pins the artistic frame, not the
                    // neutral original used for press-and-hold.
                    if(index==1)assertFalse(words(lease.image).contentEquals(words(lease.originalImage)))
                    visible=next
                }
            }
            assertEquals(1,count);assertEquals(originalHash,digest())
            val report=org.json.JSONObject().put("actualSourceSHA",originalHash).put("variants",variants.size)
                .put("componentWordsEqual",components).put("actualSourceDecodes",count)
                .put("legacyDecodes",variants.size).put("originalBitmapReused",true)
                .put("memoHostMs",org.json.JSONArray(memoTimes)).put("legacyHostMs",org.json.JSONArray(oldTimes))
            println(report)
            System.getenv("ARGENTROOM_CREATIVE_PREVIEW_EVIDENCE")?.let{File(it).writeText(report.toString(2))}
        }finally{active.invalidate();basis.invalidate();scope.cancel();bitmaps.forEach{if(!it.isRecycled)it.recycle()}}
    }

    @Test fun genuineLibRawDerivedLinearProxyPreservesBitsAndReferenceUnderBothArtisticMatrices(){
        val path=System.getenv("ARGENTROOM_CREATIVE_PREVIEW_REAL_RAW_LINEAR")
        assumeTrue("actual LibRaw linear fixture not supplied",path!=null)
        val bytes=File(checkNotNull(path)).readBytes();assertEquals(504*378*12,bytes.size)
        val source=LinearImage(ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply{put(bytes);rewind()},504,378)
        try{
            val request=request().copy(creativeTemp=35f,creativeTint=-20f,balanceToFilmStock=true)
            val baseline=testAllocation(source.width,source.height,source.colorSpace,bytes.size)
            baseline.acquireDataLease().use{it.data.duplicate().put(bytes)}
            baseline.use{
                applySourceArtisticBalance(it,request){false}
                prepareCreativePreviewInput(source,request,{false},::testAllocation).use{actual->
                    assertArrayEquals(words(it),words(actual))
                    val original=ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asIntBuffer()
                    assertArrayEquals(IntArray(original.remaining()){original.get()},words(source))
                }
            }
            val neutral=request.copy(creativeTemp=0f,creativeTint=0f,balanceToFilmStock=false)
            prepareCreativePreviewInput(source,neutral,{false}){_,_,_,_->error("neutral zero-copy allocated")}.use{
                assertArrayEquals(words(source),words(it))
            }
            val original=words(source)
            var polls=0
            val result=runCatching{prepareCreativePreviewInput(source,request,{++polls>2},::testAllocation)}
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertArrayEquals(original,words(source))
        }finally{source.close()}
    }

    @Test fun exactDeepCameraCropKeepsTrueOriginalAndLegacyArtisticPixels():Unit=runBlocking{
        val path=System.getenv("ARGENTROOM_CREATIVE_PREVIEW_REAL_JPEG")
        assumeTrue("real authorized JPEG fixture not supplied",path!=null)
        val file=File(checkNotNull(path));val hash={MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}}
        val originalHash=hash()
        val neutral=request(Uri.fromFile(file),SourceKind.PHOTO)
        val target=neutral.copy(creativeTemp=75f,creativeTint=40f,balanceToFilmStock=true)
        // 2048 is the host-compatible managed proxy boundary (>2MP here).
        // ARM64 alone has the native allocator for the larger requested edges.
        val edge=2048;val k=key(target,edge)
        val crop=NeutralReferenceCrop(true,.61f to .35f,(1f/3.4f) to (1f/3.4f))
        val decoded=decodeSourceRequest(neutral,edge,Dispatchers.Default)
        val width=decoded.image.width;val height=decoded.image.height
        assertTrue(width.toLong()*height>NeutralDisplayReference.MAX_PIXELS)
        assertTrue("manual 90 degree turn",height>width)
        val box=crop.box(width,height)
        // Reference is the exact production compare transform on neutral pixels
        // before any artistic correction, not a newly interpolated thumbnail.
        val expected=displayRegionArgb(decoded.image,box)
        val inner=NeutralReferenceCrop(true,crop.center,.18f to .18f)
        val inside=inner.box(width,height)
        val expectedInside=displayRegionArgb(decoded.image,inside)
        val reservation=AtomicInteger();var bytesAdmitted=0L
        val prepared=prepareDeepCreativeInput(decoded,target,crop,{},{false}){img,c,poll->
            NeutralDisplayReference.tryCapture(img,c,poll){bytesAdmitted=it;AutoCloseable{reservation.incrementAndGet()}}
        }
        assertSame(decoded.image,prepared.decoded.image)
        assertTrue(bytesAdmitted in 1..16_262_144)
        val actualRef=checkNotNull(prepared.reference)
        assertTrue(actualRef.covers(box));assertTrue(actualRef.covers(inside))
        assertFalse(actualRef.covers(CropBox(0,0,width,height)))
        assertArrayEquals(expectedInside,actualRef.copyFor(inside){}.let{b->try{rgba(b)}finally{b.recycle()}})
        // The developed input remains *exactly* the old decoder result, not
        // merely close enough looking. Check the complete full proxy.
        decodeSourceRequest(target,edge,Dispatchers.Default).image.use{
            assertArrayEquals(words(it),words(prepared.decoded.image))
        }
        val active=DecodedSourceCache();val ticket=active.beginRequest(k)
        assertTrue(active.publish(ticket,prepared.decoded.image,neutralDisplay=prepared.reference))
        val visible=mutableListOf<android.graphics.Bitmap>()
        fun keyFor(c:NeutralReferenceCrop):GradeCache.Key{
            val base=grade(k)
            return base.copy(engineParams=base.engineParams.copy(io=base.engineParams.io.copy(
                crop=c.active,cropCenter=c.center,cropSize=c.size)))
        }
        try{
            checkNotNull(active.acquire(ticket)).use{lease->
                val first=OriginalPreview.prepare(lease,keyFor(crop),null)
                visible+=first.bitmap;assertFalse(first.includesArtisticBalance);assertArrayEquals(expected,rgba(first.bitmap))
                val smaller=OriginalPreview.prepare(lease,keyFor(inner),first)
                visible+=smaller.bitmap;assertFalse(smaller.includesArtisticBalance);assertArrayEquals(expectedInside,rgba(smaller.bitmap))
                val moved=NeutralReferenceCrop(true,.15f to .8f,.16f to .16f)
                val fallback=OriginalPreview.prepare(lease,keyFor(moved),smaller)
                visible+=fallback.bitmap;assertTrue("honest adjusted-input fallback outside stored ROI",fallback.includesArtisticBalance)
                assertArrayEquals(displayRegionArgb(lease.image,moved.box(width,height)),rgba(fallback.bitmap))
                val restored=OriginalPreview.prepare(lease,keyFor(crop),fallback)
                visible+=restored.bitmap;assertFalse(restored.includesArtisticBalance);assertArrayEquals(expected,rgba(restored.bitmap))
                active.invalidate()
                assertEquals(0,reservation.get()) // lease still holds exact reference
            }
            assertEquals(1,reservation.get())
            assertFalse(actualRef.covers(box))
            assertFalse(visible[0].isRecycled) // published bitmap belongs to UI, not the cache
            assertArrayEquals(expected,rgba(visible[0]))
            assertEquals(originalHash,hash())
            println("deep exact source ${width}x${height}; 3.4x ROI ${box.width}x${box.height}; admitted $bytesAdmitted bytes; ${width.toLong()*height*3} exact FP32 words")
        }finally{active.invalidate();visible.forEach{if(!it.isRecycled)it.recycle()}}
    }

    @Test fun deepReferenceAdmissionCancellationAndStalePublicationReleaseExactlyOnce(){
        val r=request().copy(creativeTemp=90f)
        val crop=NeutralReferenceCrop(true,.5f to .5f,.3f to .3f)
        val closed=AtomicInteger();val reservesClosed=AtomicInteger()
        val deny=prepareDeepCreativeInput(SourceDecodeResult(frame(closed=closed),false),r,crop,{},{false}){img,c,poll->
            NeutralDisplayReference.tryCapture(img,c,poll){throw OutOfMemoryError("budget")}
        }
        assertNull(deny.reference);deny.close();assertEquals(1,closed.get())
        val cancel=runCatching{
            prepareDeepCreativeInput(SourceDecodeResult(frame(closed=closed),false),r,crop,{},{true}){img,c,poll->
                NeutralDisplayReference.tryCapture(img,c,poll){AutoCloseable{reservesClosed.incrementAndGet()}}
            }
        }
        assertTrue(cancel.exceptionOrNull() is CancellationException)
        assertEquals(2,closed.get());assertEquals(1,reservesClosed.get())
        val stale=prepareDeepCreativeInput(SourceDecodeResult(frame(closed=closed),false),r,crop,{},{false}){img,c,poll->
            NeutralDisplayReference.tryCapture(img,c,poll){AutoCloseable{reservesClosed.incrementAndGet()}}
        }
        val active=DecodedSourceCache();val t=active.beginRequest(key(r))
        val next=active.beginRequest(key(r.copy(rawTemperature=6504f)))
        assertFalse(active.publish(t,stale.decoded.image,neutralDisplay=stale.reference))
        assertEquals(3,closed.get());assertEquals(2,reservesClosed.get())
        assertTrue(active.isCurrent(next))
        val captureCancel=runCatching{
            frame(closed=closed).use{img->
                var n=0
                NeutralDisplayReference.tryCapture(img,crop,{if(++n==4)throw CancellationException("after bitmap")}){AutoCloseable{reservesClosed.incrementAndGet()}}
            }
        }
        assertTrue(captureCancel.exceptionOrNull() is CancellationException)
        assertEquals(4,closed.get());assertEquals(3,reservesClosed.get())
    }

    @Test fun neutralReferenceCannotAttachDifferentSourceEvenWithIdenticalDimensions(){
        val r=request().copy(creativeTemp=30f)
        val neutral=DecodedSourceCache();val active=DecodedSourceCache()
        val closed=AtomicInteger()
        val wrong=neutral.beginRequest(key(r.copy(uri=Uri.parse("content://session/other"),creativeTemp=0f)))
        neutral.publish(wrong,frame(closed=closed));val lease=checkNotNull(neutral.acquire(wrong))
        val t=active.beginRequest(key(r))
        neutral.invalidate()
        assertTrue(runCatching{active.publish(t,frame(closed=closed),lease)}.exceptionOrNull() is IllegalArgumentException)
        assertEquals(2,closed.get());assertNull(active.acquire(t));assertTrue(active.isCurrent(t))
    }

    @Test fun fullPreviewKeyCannotAcceptMismatchedArtisticOrSourceCalibration(){
        val r=request().copy(creativeTemp=35f,balanceToFilmStock=true)
        val k=key(r);val d=grade(k).decode
        assertTrue(k.matchesGradeDecode(d))
        for(changed in listOf(d.copy(creativeTemp=-35f),d.copy(creativeTint=1f),d.copy(filmBalance=""),
            d.copy(uri="content://session/other"),d.copy(temperature=6504f),d.copy(rawAreaPreview=true),
            d.copy(jpegBaseOnly=true),d.copy(rotationDegrees=180),d.copy(maxEdge=1400),d.copy(straightenDegrees=2f)))
            assertFalse(k.matchesGradeDecode(changed))
    }
}

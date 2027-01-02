// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One bounded display-sRGB proof. Only luminance and clipped highlight share
 * are used: never copy the ISP's color, contrast curve or metadata into a recipe. */
internal data class ReferenceBrightnessSample(
    val width: Int, val height: Int,
    val quantiles: DoubleArray, val whiteShare: Double, val logTiles: DoubleArray,
)

private val brightnessRanks = doubleArrayOf(.20, .35, .50, .65, .80)
private const val brightnessTileCount = 6
internal const val RAW_REFERENCE_EDGE = 256

private fun referenceLinear(v: Double): Double {
    val s = v.coerceIn(0.0, 1.0)
    return if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)
}
private fun logLight(v: Double): Double = ln(v.coerceAtLeast(1e-6)) / ln(2.0)

/** Central area only; the caller supplies the actual same-framing region.
 * [read] returns display-encoded sRGB, not scene-linear RAW RGB. */
internal fun sampleReferenceBrightness(
    width: Int, height: Int,
    read: (index: Int, channel: Int) -> Double,
): ReferenceBrightnessSample? {
    if (width < 16 || height < 16 || width.toLong()*height > 512L*512) return null
    val mx=width/10;val my=height/10
    val iw=width-2*mx;val ih=height-2*my
    val samples=DoubleArray(iw*ih)
    val tileSums=DoubleArray(brightnessTileCount*brightnessTileCount)
    val tileCounts=IntArray(tileSums.size)
    var valid=0;var fullValid=0;var white=0
    for (y in 0 until height) for (x in 0 until width) {
        val i=y*width+x
        val r=read(i,0);val g=read(i,1);val b=read(i,2)
        if(!r.isFinite()||!g.isFinite()||!b.isFinite())continue
        fullValid++
        if(maxOf(r,g,b)>=250.0/255)white++
        if(x<mx||x>=width-mx||y<my||y>=height-my)continue
        val value=.2126*referenceLinear(r)+.7152*referenceLinear(g)+.0722*referenceLinear(b)
        samples[valid++]=value
        val tile=(y-my)*brightnessTileCount/ih*brightnessTileCount+(x-mx)*brightnessTileCount/iw
        tileSums[tile]+=value
        tileCounts[tile]++
    }
    if(valid<128 || valid<samples.size*.9 || fullValid<width*height*.9) return null
    samples.sort(0,valid)
    val quantiles=DoubleArray(brightnessRanks.size){samples[(brightnessRanks[it]*(valid-1)).toInt()]}
    val logTiles=DoubleArray(tileSums.size){i->
        if(tileCounts[i]==0) Double.NaN else logLight(tileSums[i]/tileCounts[i])
    }
    return ReferenceBrightnessSample(width,height,quantiles,white.toDouble()/fullValid,logTiles)
}

/** Refuse a misleading crop instead of deriving a number from a different
 * scene. Coarse log-luminance correspondence tolerates global brightness and
 * tone mapping. Both genuinely flat references have no spatial contrast to
 * mismatch; a flat and a structured frame never count as a match. The
 * independent same-file JPEG and actual crop/aspect checks still come first. */
internal fun sameReferenceFraming(a: ReferenceBrightnessSample,b: ReferenceBrightnessSample): Boolean {
    val ar=a.width.toDouble()/a.height;val br=b.width.toDouble()/b.height
    if(abs(ln(ar/br))>.04)return false
    val usable=a.logTiles.indices.filter{a.logTiles[it].isFinite()&&b.logTiles[it].isFinite()}
    if(usable.size<24)return false
    val ax=usable.sumOf{a.logTiles[it]}/usable.size
    val bx=usable.sumOf{b.logTiles[it]}/usable.size
    var aa=0.0;var bb=0.0;var ab=0.0
    for(i in usable){
        val x=a.logTiles[i]-ax;val y=b.logTiles[i]-bx
        aa+=x*x;bb+=y*y;ab+=x*y
    }
    val asd=sqrt(aa/usable.size);val bsd=sqrt(bb/usable.size)
    if(asd<.18||bsd<.18)return asd<.18&&bsd<.18
    return ab/sqrt(aa*bb)>=.80
}


/** Map the exact decoded RAW rectangle into an independently embedded JPEG.
 * Round inwards, so bright pixels outside a selected crop cannot bias it.
 * Refuse differently shaped previews; spatial verification is still required. */
internal data class ReferenceCrop(val x: Int, val y: Int, val width: Int, val height: Int)
internal fun mappedReferenceCrop(
    sourceW: Int, sourceH: Int, region: ReferenceCrop, referenceW: Int, referenceH: Int,
): ReferenceCrop? {
    if (sourceW <= 0 || sourceH <= 0 || referenceW <= 0 || referenceH <= 0 ||
        region.x < 0 || region.y < 0 || region.width <= 0 || region.height <= 0 ||
        region.width > sourceW-region.x || region.height > sourceH-region.y
    ) return null
    val ratio=(referenceW.toDouble()/referenceH)/(sourceW.toDouble()/sourceH)
    if (abs(ln(ratio)) > .04) return null
    fun lower(start: Int, from: Int, to: Int) =
        ((start.toLong()*to+from-1)/from).toInt()
    fun upper(end: Int, from: Int, to: Int) = (end.toLong()*to/from).toInt()
    val x=lower(region.x,sourceW,referenceW);val y=lower(region.y,sourceH,referenceH)
    val w=upper(region.x+region.width,sourceW,referenceW)-x
    val h=upper(region.y+region.height,sourceH,referenceH)-y
    return if(w>=16&&h>=16)ReferenceCrop(x,y,w,h) else null
}

internal sealed interface RawReferenceBrightnessResult {
    data object AlreadyMatched : RawReferenceBrightnessResult
    data object InsufficientMidtones : RawReferenceBrightnessResult
    data object NoSafeMatch : RawReferenceBrightnessResult
    /** Signed, relative to the user's current film EV. */
    data class Suggestion(val delta: Float, val highlightLimited: Boolean):RawReferenceBrightnessResult
}

/** One explicit, bounded fit against actual small film-render trials.
 * A few middle quantiles supply a robust luminance error. No guessed middle
 * grey, no camera color LUT, no persisted extra metering mode. The caller
 * owns the source/revision and may cancel any trial. */
internal suspend fun fitRawReferenceBrightness(
    reference: ReferenceBrightnessSample,
    minDelta: Float, maxDelta: Float,
    trial: suspend (Float)->ReferenceBrightnessSample,
): RawReferenceBrightnessResult {
    if(!minDelta.isFinite()||!maxDelta.isFinite()||minDelta>0f||maxDelta<0f)
        return RawReferenceBrightnessResult.NoSafeMatch
    val useful=reference.quantiles.indices.filter{reference.quantiles[it] in 0.02..0.65}
    if(useful.size<3)return RawReferenceBrightnessResult.InsufficientMidtones
    fun error(s:ReferenceBrightnessSample):Double{
        val d=useful.map{logLight(s.quantiles[it])-logLight(reference.quantiles[it])}.sorted()
        return d[d.size/2]
    }
    currentCoroutineContext().ensureActive()
    val baseline=trial(0f)
    val initial=error(baseline)
    if(abs(initial)<=.075)return RawReferenceBrightnessResult.AlreadyMatched
    val endpoint=if(initial<0)maxDelta.coerceAtMost(3f) else minDelta.coerceAtLeast(-3f)
    if(abs(endpoint)<.075)return RawReferenceBrightnessResult.NoSafeMatch
    val budget=maxOf(baseline.whiteShare,reference.whiteShare)+.01
    var bestDelta=0f;var bestError=abs(initial);var limited=false
    fun consider(delta:Float,s:ReferenceBrightnessSample):Double {
        val e=error(s)
        val safe=s.whiteShare<=budget
        if(!safe)limited=true
        if(safe&&abs(e)<bestError){bestError=abs(e);bestDelta=delta}
        return if(!safe)Double.POSITIVE_INFINITY else e
    }
    currentCoroutineContext().ensureActive()
    val edgeError=consider(endpoint,trial(endpoint))
    if (endpoint < 0f && !edgeError.isFinite()) return RawReferenceBrightnessResult.NoSafeMatch
    var lo=minOf(0f,endpoint);var hi=maxOf(0f,endpoint)
    // If the endpoint is a safe root, do no further work. Otherwise at
    // most five intermediate trials (seven real renders including baseline).
    if(abs(edgeError)>.075)repeat(5){
        if(bestError<=.075)return@repeat
        currentCoroutineContext().ensureActive()
        val candidate=(lo+hi)*.5f
        val residual=consider(candidate,trial(candidate))
        if(residual>0)hi=candidate else lo=candidate
    }
    val improvement=abs(initial)-bestError
    // A linked-paper curve can legitimately defeat film-EV matching.
    // Do not change that link or apply a futile three-stop correction.
    val usefulMatch=bestError<=maxOf(.15,minOf(.30,abs(initial)*.35)) ||
        limited&&bestDelta>0f&&improvement>=.22
    if(abs(bestDelta)<.06f||improvement<.08||!usefulMatch)
        return RawReferenceBrightnessResult.NoSafeMatch
    return RawReferenceBrightnessResult.Suggestion(bestDelta,limited&&bestError>.075)
}

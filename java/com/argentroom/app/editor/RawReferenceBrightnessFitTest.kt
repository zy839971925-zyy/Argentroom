// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import kotlinx.coroutines.*
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Test

class RawReferenceBrightnessFitTest {
    private fun encode(v:Double) = if(v<=.0031308) 12.92*v else 1.055*v.pow(1.0/2.4)-.055
    private fun picture(
        w:Int=120,h:Int=80, scene:(Int,Int)->Double,
    ):ReferenceBrightnessSample=checkNotNull(sampleReferenceBrightness(w,h){i,_->
        encode(scene(i%w,i/w).coerceIn(0.0,1.0))
    })
    @Test fun correctlyEncoded18PercentIsNotAnotherExposureAdjustment() = runBlocking {
        val target=picture{_,_->.18}
        assertEquals(.18,target.quantiles[2],1e-12)
        var trials=0
        val result=fitRawReferenceBrightness(target,-3f,3f){trials++;target}
        assertEquals(RawReferenceBrightnessResult.AlreadyMatched,result)
        assertEquals(1,trials)
    }
    @Test fun outsideCropBrightWindowIsExcludedAndWrongAspectRefused() = runBlocking {
        val region=ReferenceCrop(20,10,80,60)
        val mapped=requireNotNull(mappedReferenceCrop(120,80,region,240,160))
        assertEquals(ReferenceCrop(40,20,160,120),mapped)
        assertNull(mappedReferenceCrop(120,80,region,160,240))
        assertNull(mappedReferenceCrop(120,80,ReferenceCrop(110,0,11,60),240,160))
        val target=picture(mapped.width,mapped.height){x,y->
            // Whole JPEG is much brighter everywhere outside the exact crop.
            val sx=x+mapped.x;val sy=y+mapped.y
            if(sx in 40 until 200 && sy in 20 until 140) .18 else 1.0
        }
        val raw=picture(region.width,region.height){_,_->.18}
        assertEquals(0.0,target.whiteShare,0.0)
        assertTrue(sameReferenceFraming(raw,target))
        assertEquals(RawReferenceBrightnessResult.AlreadyMatched,
            fitRawReferenceBrightness(target,-3f,3f){raw})
        assertEquals(ReferenceCrop(23,12,88,66),
            mappedReferenceCrop(120,80,region,134,90))
    }
    @Test fun spatiallyDifferentAndFlatAgainstStructuredDoNotMatch() {
        val ref=picture{x,y->.025+.7*(x/119.0)*(y/79.0)}
        val same=picture{x,y->.05+.8*((x/119.0)*(y/79.0)).pow(.8)}
        val reverse=picture{x,y->.025+.7*((119-x)/119.0)*((79-y)/79.0)}
        assertTrue(sameReferenceFraming(ref,same))
        assertFalse(sameReferenceFraming(ref,reverse))
        assertFalse(sameReferenceFraming(ref,picture{_,_->.18}))
    }
    @Test fun boundedActualTrialFindsNearMatchAndKeepsLinkedPaperUnchanged() = runBlocking {
        val source:(Int,Int)->Double={x,y->.07+.04*(x/119.0)+.11*(y/79.0)}
        val target=picture{x,y->source(x,y)*2}
        var count=0
        val fit=fitRawReferenceBrightness(target,-3f,3f){d->
            count++
            picture{x,y->source(x,y)*2.0.pow(d.toDouble())}
        } as RawReferenceBrightnessResult.Suggestion
        assertEquals(1.0,fit.delta.toDouble(),.10)
        assertTrue(count<=7)
        assertFalse(fit.highlightLimited)
        val linked=fitRawReferenceBrightness(target,-3f,3f){picture(scene=source)}
        assertEquals(RawReferenceBrightnessResult.NoSafeMatch,linked)
    }
    @Test fun highlightProtectionCountsEntireCropIncludingOuterEdges() = runBlocking {
        val target=picture{_,_->.18}
        val clipped=picture{x,_->if(x<9)1.0 else .18}
        assertTrue(clipped.whiteShare>.07)
        assertEquals(.18,clipped.quantiles[2],1e-12)
        val fit=fitRawReferenceBrightness(target,-3f,3f){d->
            picture{x,_->if(d>.7f && x<9)1.0 else .09*2.0.pow(d.toDouble())}
        } as RawReferenceBrightnessResult.Suggestion
        assertTrue(fit.highlightLimited)
        assertTrue(fit.delta in .2f..0.7f)
    }
    @Test fun dimImageWithoutMidtonesDoesNotRenderAndCancelDoesNotApply() = runBlocking {
        var trials=0
        val dark=picture{_,_->.001}
        assertEquals(RawReferenceBrightnessResult.InsufficientMidtones,
            fitRawReferenceBrightness(dark,-3f,3f){trials++;dark})
        assertEquals(0,trials)
        val invoked=CompletableDeferred<Unit>()
        val task=async {
            fitRawReferenceBrightness(picture{_,_->.18},-3f,3f){
                invoked.complete(Unit);awaitCancellation()
            }
        }
        invoked.await()
        task.cancelAndJoin()
        assertTrue(task.isCancelled)
    }
}

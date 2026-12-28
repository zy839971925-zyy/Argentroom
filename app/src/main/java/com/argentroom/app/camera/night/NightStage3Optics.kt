// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Research-only preservation of one known radial optical correction:
 * AOSP one-plane WarpRectilinear or FixVignetteRadial, as emitted by the
 * hash-pinned public iPhone XS DNG. Stage-3 calibration is never applied to
 * Bayer fusion coordinates, and its exact reference bytes are retained.
 * Unknown/multiple/tangential/multiplane or unbounded polynomials fail. */
internal object NightStage3Optics {
    fun validate(payload:ByteArray){
        require(payload.size in setOf(76,88))
        val b=ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        require(b.int==1)
        val id=b.int;require(b.int==0x01030000&&b.int in 0..1)
        when(id){
            1->{require(payload.size==88&&b.int==68&&b.int==1);validateWarp(b)}
            3->{require(payload.size==76&&b.int==56);validateVignette(b)}
            else->error("unsupported stage-3 optics opcode")
        }
        require(!b.hasRemaining())
    }
    private fun validateWarp(b:ByteBuffer){
        val k=DoubleArray(6){b.double}
        val cx=b.double;val cy=b.double
        require(!b.hasRemaining()&&k.all{it.isFinite()}&&cx.isFinite()&&cy.isFinite()&&cx in 0.0..1.0&&cy in 0.0..1.0)
        require(k[0] in .25..4.0&&k.slice(1..3).all{abs(it)<=2.0}&&k[4]==0.0&&k[5]==0.0)
        // d(r * scale(r))/dr on t=r². Bound over the entire interval,
        // with a numerical margin, rather than infer monotonicity from samples.
        require(boundedPolynomial(doubleArrayOf(k[0],3*k[1],5*k[2],7*k[3]),.051,7.999)){
            "unsupported nonmonotone or extreme radial warp"
        }
    }
    private fun validateVignette(b:ByteBuffer){
        val k=DoubleArray(6){if(it==0)1.0 else b.double}
        val cx=b.double;val cy=b.double
        require(k.all{it.isFinite()&&abs(it)<=64.0}&&cx.isFinite()&&cy.isFinite()&&cx in 0.0..1.0&&cy in 0.0..1.0)
        // FixVignetteRadial: g(t)=1+k0*t+...+k4*t^5 on t=r²∈[0,1].
        // Convex hull of Bernstein coefficients proves the range over a
        // complete interval, unlike sampling. Bounded de Casteljau
        // subdivision resolves pessimistic whole-domain coefficients.
        require(boundedPolynomial(k,.251,15.999)){"unsupported vignette gain range"}
    }
    private fun boundedPolynomial(k:DoubleArray,low:Double,high:Double):Boolean{
        val degree=k.lastIndex
        fun choose(n:Int,j:Int):Double{
            var q=1.0
            for(i in 1..j)q=q*(n-i+1)/i
            return q
        }
        val bern=DoubleArray(k.size){i->(0..i).sumOf{j->k[j]*choose(i,j)/choose(degree,j)}}
        fun bounded(values:DoubleArray,depth:Int):Boolean{
            if(values.all{it.isFinite()&&it in low..high})return true
            if(depth>=12)return false
            val t=values.copyOf();val left=DoubleArray(k.size);val right=DoubleArray(k.size)
            left[0]=t[0];right[degree]=t[degree]
            for(i in 1..degree){
                for(j in 0..degree-i)t[j]=(t[j]+t[j+1])*.5
                left[i]=t[0];right[degree-i]=t[degree-i]
            }
            return bounded(left,depth+1)&&bounded(right,depth+1)
        }
        return bounded(bern,0)
    }
}

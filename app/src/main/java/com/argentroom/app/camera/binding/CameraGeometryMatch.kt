// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import kotlin.math.ln
import kotlin.math.sqrt

/** Bounded same-shutter geometry evidence, not a color or beauty score.
 * It can only corroborate an otherwise full-sized sensor frame with missing
 * focal metadata; it cannot override a known contradictory focal length.
 * Sample 48² cells at 4² points, in log luminance to tolerate distinct vendor
 * tone curves. Reject scenes without independently textured regions. */
internal object CameraGeometryMatch {
    const val GRID=48
    private const val SUB=4
    fun sample(width:Int,height:Int,x:Int,y:Int,w:Int,h:Int,
               pixel:(Int,Int)->Double,checkpoint:()->Unit={}):DoubleArray {
        require(width>0&&height>0&&x>=0&&y>=0&&w>0&&h>0&&
            x.toLong()+w<=width&&y.toLong()+h<=height)
        return DoubleArray(GRID*GRID) { k ->
            if(k%GRID==0) checkpoint()
            val i=k%GRID;val j=k/GRID
            var sum=0.0
            for(dy in 0 until SUB)for(dx in 0 until SUB){
                val px=x+(((i*SUB+dx)+.5)*w/(GRID*SUB)).toInt()
                val py=y+(((j*SUB+dy)+.5)*h/(GRID*SUB)).toInt()
                val v=pixel(px,py)
                if(!v.isFinite()) return@DoubleArray Double.NaN
                sum+=v.coerceAtLeast(0.0)
            }
            ln(.002+sum/(SUB*SUB))
        }
    }

    fun score(a:DoubleArray,b:DoubleArray):Double?{
        if(a.size!=GRID*GRID||b.size!=GRID*GRID||a.any{!it.isFinite()}||b.any{!it.isFinite()})return null
        var best:Double?=null
        for(dy in -2..2)for(dx in -2..2){
            val ae=DoubleArray(16);val be=DoubleArray(16)
            var ax2=0.0;var ay2=0.0;var bx2=0.0;var by2=0.0;var dot=0.0
            var sumA=0.0;var sumB=0.0;var sumAA=0.0;var sumBB=0.0;var sumAB=0.0
            for(y in 4 until 44)for(x in 4 until 44){
                val i=y*GRID+x;val j=(y+dy)*GRID+x+dx
                val ax=a[i+1]-a[i-1];val ay=a[i+GRID]-a[i-GRID]
                val bx=b[j+1]-b[j-1];val by=b[j+GRID]-b[j-GRID]
                val block=((y-4)/10)*4+(x-4)/10
                ae[block]+=ax*ax+ay*ay;be[block]+=bx*bx+by*by
                ax2+=ax*ax;ay2+=ay*ay;bx2+=bx*bx;by2+=by*by;dot+=ax*bx+ay*by
                val av=a[i];val bv=b[j]
                sumA+=av;sumB+=bv;sumAA+=av*av;sumBB+=bv*bv;sumAB+=av*bv
            }
            val enA=ax2+ay2;val enB=bx2+by2
            if((0..15).count{ae[it]>.4&&be[it]>.4}<5||
                minOf(ax2,ay2)/maxOf(enA,1e-30)<.05||minOf(bx2,by2)/maxOf(enB,1e-30)<.05)continue
            val g=dot/sqrt(maxOf(1e-30,enA*enB))
            val n=1600.0
            val l=(sumAB-sumA*sumB/n)/sqrt(maxOf(1e-30,(sumAA-sumA*sumA/n)*(sumBB-sumB*sumB/n)))
            val s=.8*g+.2*l
            if(s.isFinite()&&(best==null||s>best))best=s
        }
        return best
    }

    fun provesCrop(expected:DoubleArray,full:DoubleArray,companion:DoubleArray):Boolean{
        val chosen=score(expected,companion)?:return false
        val alternate=score(full,companion)?:return false
        return chosen>=.75&&chosen-alternate>=.15
    }
}

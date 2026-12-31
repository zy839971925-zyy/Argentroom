// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import com.argentroom.app.look.ExposureMeterAnchor
import com.argentroom.engine.LinearImage
import kotlin.math.ln
import kotlin.math.roundToInt

internal data class MeteringRegion(val x:Int,val y:Int,val width:Int,val height:Int){
    init{require(x>=0&&y>=0&&width>0&&height>0)}
}

/** PreviewView uses centre-fill. Apply that same centered visible gate
 * inside the verified capture/RAW crop, without changing the image itself.
 * An implausible aspect (including a wrong quarter turn) is not measured. */
internal fun centeredFinderRegion(region:MeteringRegion,aspect:Float):MeteringRegion?{
    if(!aspect.isFinite()||aspect !in .1f..10f)return null
    val a=region.width.toFloat()/region.height
    if(a/aspect !in .65f..1.55f)return null
    val w=minOf(region.width,(region.height*aspect).roundToInt()).coerceAtLeast(1)
    val h=minOf(region.height,(region.width/aspect).roundToInt()).coerceAtLeast(1)
    return MeteringRegion(region.x+(region.width-w)/2,region.y+(region.height-h)/2,w,h)
}

/** Spot exposure uses a small true scene-linear patch, not the display
 * swatch or processed film RGB. Its middle 60% of log luminance limits
 * individual hot pixels. The selected patch is an explicit middle-grey
 * exposure target; the separate film EV remains available for a highlight
 * or low-key subject. No camera hardware AE claim. */
internal fun measurePointExposure(
    sourceWidth:Int,sourceHeight:Int,region:MeteringRegion,nx:Float,ny:Float,
    rotation:Int?,sample:(Int,Int)->Double,checkpoint:()->Unit = {},
):ExposureMeterAnchor?{
    if(sourceWidth<=0||sourceHeight<=0||!nx.isFinite()||!ny.isFinite()||
        nx !in 0f..1f||ny !in 0f..1f||region.x.toLong()+region.width>sourceWidth||
        region.y.toLong()+region.height>sourceHeight)return null
    val cx=region.x+(nx*(region.width-1)).roundToInt()
    val cy=region.y+(ny*(region.height-1)).roundToInt()
    val radius=(minOf(region.width,region.height)*.0225f).roundToInt().coerceIn(2,128)
    val x0=maxOf(region.x,cx-radius);val x1=minOf(region.x+region.width,cx+radius+1)
    val y0=maxOf(region.y,cy-radius);val y1=minOf(region.y+region.height,cy+radius+1)
    val values=DoubleArray((x1-x0)*(y1-y0));var i=0;var nonzero=false
    val floor=.184/4096.0
    for(y in y0 until y1){
        checkpoint()
        for(x in x0 until x1){
            val v=sample(x,y)
            if(!v.isFinite())return null
            nonzero=nonzero||v>floor
            values[i++]=ln(v.coerceAtLeast(floor))
        }
    }
    if(!nonzero)return null
    values.sort()
    val lo=(.2*(values.size-1)).toInt();val hi=(.8*(values.size-1)).toInt()
    var sum=0.0;for(k in lo..hi)sum+=values[k]
    val stops=((ln(.184)-sum/(hi-lo+1))/ln(2.0)).coerceIn(-6.0,6.0).toFloat()
    return ExposureMeterAnchor("spot_point",stops,(cx+.5f)/sourceWidth,(cy+.5f)/sourceHeight,rotation)
}

/** The actual input received by the film engine, after source calibration.
 * Existing creative WB may be part of that source; the reference picture
 * only identifies geometry. The EV is frozen at confirmation. */
internal fun measureLinearPoint(image:LinearImage,region:MeteringRegion,nx:Float,ny:Float,rotation:Int?,
                                checkpoint:()->Unit={}):ExposureMeterAnchor?{
    if(image.colorSpace!="ProPhoto RGB")return null
    return image.acquireDataLease().use{lease->
        val f=checkedRgbFloatWindow(lease.data,image.width,image.height,"source point exposure")
        measurePointExposure(image.width,image.height,region,nx,ny,rotation,{x,y->
            val i=(y*image.width+x)*3
            .288*f.get(i)+.7119*f.get(i+1)+.0001*f.get(i+2)
        },checkpoint)
    }
}

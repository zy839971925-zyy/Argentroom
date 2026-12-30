// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.content.Context
import com.argentroom.app.look.CreativeWhiteBalance
import com.argentroom.app.look.FilmStockBalance
import com.argentroom.app.source.rawAreaPreviewAllowed
import com.argentroom.app.source.rawCropFitAllowed
import com.argentroom.app.render.*
import kotlin.math.abs

/** Metadata for one explicit async gray selection. A source identity can be
 * re-used, so pair it with its retirement epoch, full edit and latest ticket. */
internal class GrayPointRequestGate {
    private var sequence=0L
    class Ticket internal constructor(val serial:Long,val epoch:Long,val source:EditorSourceState,val edit:EditSnapshot)
    @Synchronized fun begin(epoch:Long,source:EditorSourceState,edit:EditSnapshot):Ticket=
        Ticket(++sequence,epoch,source,edit)
    @Synchronized fun accepts(ticket:Ticket,epoch:Long,source:EditorSourceState,edit:EditSnapshot):Boolean=
        sequence==ticket.serial&&epoch==ticket.epoch&&source==ticket.source&&edit==ticket.edit&&!source.authorizationRequired
    @Synchronized fun invalidate(){sequence++}
}

/** Verify the actual displayed anchor still represents live calibration
 * and geometry before taking the complete edit snapshot. A control can have
 * changed before Compose increments its render revision. */
internal fun GraySamplingAnchor.matchesCurrent(session:EditorSession,ctx:Context,cropToolOpen:Boolean):Boolean{
    val src=session.source.value
    val p=session.params
    val film=if(p.balanceToFilmStock&&FilmStockBalance.isMeaningful(ctx,p.filmProfile))p.filmProfile else ""
    val appliedCrop=p.crop&&!cropToolOpen
    return !frame.retired&&!src.authorizationRequired&&decode.uri==src.uri&&decode.kind==src.kind.name&&
        decode.whiteBalance==p.rawWhiteBalance&&decode.temperature==p.rawTemperature&&decode.tint==p.rawTint&&
        decode.creativeTemp==p.creativeWbTemp&&decode.creativeTint==p.creativeWbTint&&decode.filmBalance==film&&
        decode.rotationDegrees==session.rotation.value.degrees&&decode.straightenDegrees==p.straightenDegrees&&
        decode.hotPixels==p.rawHotPixels&&decode.chromaNoise==p.rawChromaNoise&&decode.jpegBaseOnly==p.cameraJpegBaseOnly&&
        decode.rawAreaPreview==rawAreaPreviewAllowed(src.kind,p.rawAreaPreview,p.rawChromaNoise,decode.maxEdge)&&
        decode.rawCropFit==rawCropFitAllowed(src.kind,p.rawAreaPreview,appliedCrop,p.cropSize,
            p.previewMaxSize.coerceAtLeast(256),decode.maxEdge)&&
        crop==appliedCrop&&(!crop||cropCenter==p.cropCenter&&cropSize==p.cropSize)
}

internal data class GrayPointResult(
    val temperature:Float,val tint:Float,
    val sourceBox:CropBox,
    val recoveredMean:Triple<Float,Float,Float>,
    val independentNeutral:Boolean,
)

private fun vector(m:DoubleArray,r:Double,g:Double,b:Double)=doubleArrayOf(
    m[0]*r+m[1]*g+m[2]*b,m[3]*r+m[4]*g+m[5]*b,m[6]*r+m[7]*g+m[8]*b,
)

/** Exact patch of the same oriented, cropped reference shown in the picker.
 * The decoded-source lease, not the rendered preview or its SDR swatch,
 * supplies the numbers. No second decode, full-image allocation, border,
 * resize, film colour or display transfer enters this calculation. */
internal fun solveRegisteredGrayPoint(
    lease:DecodedSourceCache.Lease,
    anchor:GraySamplingAnchor,nx:Float,ny:Float,
    stockMatrix:(String)->FloatArray,
    checkpoint:()->Unit={},
):GrayPointResult?{
    if(!nx.isFinite()||!ny.isFinite()||lease.identity!==anchor.frame||lease.identity.retired||
        !lease.request.matchesGradeDecode(anchor.decode))return null
    checkpoint()
    val independent=lease.originalIdentity!==lease.identity
    val source=if(independent)lease.originalImage else lease.image
    val region=anchor.region
    if(region.x0<0||region.y0<0||region.width<1||region.height<1||
        region.width>source.width-region.x0||region.height>source.height-region.y0||
        source.colorSpace!="ProPhoto RGB")return null
    val patch=centredCropBox(region.width,region.height,nx,ny,5,5)
    val box=CropBox(region.x0+patch.x0,region.y0+patch.y0,patch.width,patch.height)
    // Rendering applies creative Bradford first, FilmStockBalance second,
    // both unclamped in linear FP32. Invert in the actual reverse order only
    // when no separately pinned neutral FP32 proxy is available. Never try
    // to invert the clamped SDR bitmap used for display.
    val undoStock=if(!independent&&lease.request.filmBalance.isNotEmpty())
        CreativeWhiteBalance.inverseForSampling(stockMatrix(lease.request.filmBalance))?:return null else null
    val undoCreative=if(!independent&&!CreativeWhiteBalance.isNeutral(lease.request.creativeTemp,lease.request.creativeTint))
        CreativeWhiteBalance.inverseForSampling(CreativeWhiteBalance.matrix(lease.request.creativeTemp,lease.request.creativeTint))
            ?:return null else null
    var r=0.0;var g=0.0;var b=0.0
    source.acquireDataLease().use{borrowed->
        val f=checkedRgbFloatWindow(borrowed.data,source.width,source.height,"gray source patch")
        for(y in box.y0 until box.y0+box.height){
            checkpoint()
            for(x in box.x0 until box.x0+box.width){
                val i=(y*source.width+x)*3
                var q=doubleArrayOf(f.get(i).toDouble(),f.get(i+1).toDouble(),f.get(i+2).toDouble())
                if(undoStock!=null)q=vector(undoStock,q[0],q[1],q[2])
                if(undoCreative!=null)q=vector(undoCreative,q[0],q[1],q[2])
                // Reject untrustworthy neutral targets: clipped display
                // patches, zero/negative/NaN values or noninvertible CAT.
                // Leave the user's edit alone instead of resetting WB.
                if(q.any{!it.isFinite()||it<=0.0}||grayPointDisplayClipped(q[0],q[1],q[2]))return null
                r+=q[0];g+=q[1];b+=q[2]
            }
        }
    }
    val count=box.width*box.height
    val mean=Triple((r/count).toFloat(),(g/count).toFloat(),(b/count).toFloat())
    checkpoint()
    val (temp,tint)=CreativeWhiteBalance.solveNeutral(mean.first,mean.second,mean.third)
    if(!temp.isFinite()||!tint.isFinite())return null
    val m=CreativeWhiteBalance.matrix(temp,tint)
    val q=vector(DoubleArray(9){m[it].toDouble()},mean.first.toDouble(),mean.second.toDouble(),mean.third.toDouble())
    val center=q.average()
    // A point so colored that the existing sliders cannot make it neutral
    // is not presented as a successful neutral calibration. No global LUT
    // or arbitrary gain is introduced to make an impossible point fit.
    if(!center.isFinite()||center<=1e-6||q.sumOf{abs(it-center)}/center>.12)return null
    checkpoint()
    return GrayPointResult(temp,tint,box,mean,independent)
}


/** Same actual source lease and displayed ROI as the original comparison.
 * Exposure reads the currently calibrated linear film input, not its SDR
 * preview. Unlike neutral WB, it does not invert artistic white balance:
 * the aim is a frozen exposure decision for the measured current scene. */
internal fun solveRegisteredExposurePoint(
    lease:DecodedSourceCache.Lease,anchor:GraySamplingAnchor,nx:Float,ny:Float,
    checkpoint:()->Unit={},
):com.argentroom.app.look.ExposureMeterAnchor?{
    if(lease.identity!==anchor.frame||lease.identity.retired||
        !lease.request.matchesGradeDecode(anchor.decode))return null
    val region=anchor.region
    if(region.x0<0||region.y0<0||region.width<1||region.height<1||
        region.width>lease.image.width-region.x0||region.height>lease.image.height-region.y0)
        return null
    return com.argentroom.app.render.measureLinearPoint(lease.image,
        com.argentroom.app.render.MeteringRegion(region.x0,region.y0,region.width,region.height),
        nx,ny,anchor.decode.rotationDegrees,checkpoint)
}

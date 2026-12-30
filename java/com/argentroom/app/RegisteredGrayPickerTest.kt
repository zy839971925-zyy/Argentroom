// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.net.Uri
import com.argentroom.app.editor.*
import com.argentroom.app.look.CreativeWhiteBalance
import com.argentroom.app.look.FilmStockBalance
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import com.argentroom.engine.*
import com.argentroom.libraw.WhiteBalance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],manifest=Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RegisteredGrayPickerTest {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val film="kodak_vision3_500t"
    private fun key(uri:String="content://capture/gray",kind:String="RAW",temp:Float=0f,tint:Float=0f,stock:Boolean=false,rotation:Int=0,edge:Int=1024)=
        DecodedSourceCache.Request(uri,kind,false,WhiteBalance.AS_SHOT,6504f,1f,temp,tint,if(stock)film else "",rotation,edge)
    private fun grade(k:DecodedSourceCache.Request,center:Pair<Float,Float>,extent:Pair<Float,Float>,crop:Boolean=true)=
        GradeCache.Key(SpektraParams(filmProfile=film,printProfile="kodak_2383",
            camera=CameraParams(filmEdge=FilmEdgeParams(active=true,format="120_645",leaks=1f)),
            io=IoParams(crop=crop,cropCenter=center,cropSize=extent)),
            GradeCache.DecodeKey(k.uri,k.kind,k.whiteBalance,k.temperature,k.tint,k.creativeTemp,k.creativeTint,
                k.filmBalance,k.rotationDegrees,k.maxEdge,k.hotPixels,k.chromaNoise,k.straightenDegrees,k.jpegBaseOnly,k.rawAreaPreview))
    private fun frame(w:Int,h:Int,fn:(Int,Int)->FloatArray):LinearImage{
        val b=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        repeat(h){y->repeat(w){x->fn(x,y).forEach(b::putFloat)}};b.rewind()
        return LinearImage(b,w,h)
    }
    private fun clone(src:LinearImage):LinearImage{
        val b=src.acquireDataLease().use{
            ByteBuffer.allocateDirect(it.data.remaining()).order(ByteOrder.nativeOrder()).apply{put(it.data.duplicate());rewind()}
        }
        return LinearImage(b,src.width,src.height,src.colorSpace)
    }
    private fun words(src:LinearImage):IntArray=src.acquireDataLease().use{
        val f=it.data.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer();IntArray(f.remaining()){f.get()}
    }
    private fun artist(src:LinearImage,k:DecodedSourceCache.Request){
        src.acquireDataLease().use{
            val n=src.width*src.height
            if(!CreativeWhiteBalance.isNeutral(k.creativeTemp,k.creativeTint))
                CreativeWhiteBalance.applyInPlace(it.data,n,CreativeWhiteBalance.matrix(k.creativeTemp,k.creativeTint))
            if(k.filmBalance.isNotEmpty())CreativeWhiteBalance.applyInPlace(it.data,n,FilmStockBalance.matrix(ctx,k.filmBalance))
        }
    }
    private fun sample(src:LinearImage,k:DecodedSourceCache.Request,g:GradeCache.Key,nx:Float,ny:Float,independent:Boolean):GrayPointResult?{
        // Clone the exclusively owned source, exactly as active decoded
        // input would be constructed; optionally pin a neutral linear basis.
        val active=DecodedSourceCache();val base=DecodedSourceCache()
        val t=active.beginRequest(k);val adjusted=clone(src);artist(adjusted,k)
        val neutral=if(independent){
            val bt=base.beginRequest(k.copy(creativeTemp=0f,creativeTint=0f,filmBalance=""))
            base.publish(bt,clone(src));checkNotNull(base.acquire(bt))
        }else null
        active.publish(t,adjusted,neutral)
        try{
            return checkNotNull(active.acquire(t)).use{lease->
                val visible=OriginalPreview.prepare(lease,g,null)
                try{
                    assertNull(visible.graySamplingAnchor(k.uri,k.kind,1))
                    visible.markSettled(7)
                    assertNull(visible.graySamplingAnchor(k.uri,k.kind,8))
                    val anchor=checkNotNull(visible.graySamplingAnchor(k.uri,k.kind,7))
                    assertEquals(visible.bitmap.width,anchor.region.width)
                    assertEquals(visible.bitmap.height,anchor.region.height)
                    solveRegisteredGrayPoint(lease,anchor,nx,ny,{FilmStockBalance.matrix(ctx,it)})
                }finally{visible.bitmap.recycle()}
            }
        }finally{active.invalidate();base.invalidate()}
    }
    private fun same(a:GrayPointResult,b:GrayPointResult){
        assertEquals(a.sourceBox,b.sourceBox)
        assertEquals(a.recoveredMean.first,b.recoveredMean.first,2e-6f)
        assertEquals(a.recoveredMean.second,b.recoveredMean.second,2e-6f)
        assertEquals(a.recoveredMean.third,b.recoveredMean.third,2e-6f)
        assertEquals(a.temperature,b.temperature,.06f);assertEquals(a.tint,b.tint,.06f)
    }
    private fun chroma(temp:Float,tint:Float,mean:Triple<Float,Float,Float>):Double{
        val m=CreativeWhiteBalance.matrix(temp,tint)
        val r=mean.first;val g=mean.second;val b=mean.third
        val q=DoubleArray(3){i->(m[i*3]*r+m[i*3+1]*g+m[i*3+2]*b).toDouble()}
        val center=q.average()
        return q.sumOf{abs(it-center)}/center
    }
    @Test fun threePointFourTimesCropWithFilmEdgeSamplesTheRegisteredSourceNotTheFullSensor(){
        val w=153;val h=204;val center=.78f to .27f
        val extent=(1f/3.4f) to (1f/3.4f)
        val roi=engineCropBox(w,h,center,extent)
        frame(w,h){x,y->if(x in roi.x0 until roi.x0+roi.width&&y in roi.y0 until roi.y0+roi.height)
            floatArrayOf(.44f,.34f,.25f)else floatArrayOf(.20f,.32f,.49f)
        }.use{src->
            val k=key(temp=42f,tint=-24f,stock=true,rotation=90);val g=grade(k,center,extent)
            val baseline=checkNotNull(sample(src,key(rotation=90),grade(key(rotation=90),center,extent),.5f,.5f,false))
            val direct=checkNotNull(sample(src,k,g,.5f,.5f,true))
            val inverse=checkNotNull(sample(src,k,g,.5f,.5f,false))
            same(baseline,direct);same(baseline,inverse)
            assertEquals(roi.x0+roi.width/2-2,direct.sourceBox.x0)
            assertEquals(roi.y0+roi.height/2-2,direct.sourceBox.y0)
            assertEquals(5,direct.sourceBox.width);assertEquals(5,direct.sourceBox.height)
            assertTrue(direct.temperature<0f)
            val oldWrong=CreativeWhiteBalance.solveNeutral(.20f,.32f,.49f)
            assertTrue(oldWrong.first>0f)
            assertTrue(chroma(inverse.temperature,inverse.tint,inverse.recoveredMean)<.04)
            // At the boundary every sample remains INSIDE the selected ROI.
            val edge=checkNotNull(sample(src,k,g,1f,0f,false))
            assertEquals(roi.x0+roi.width-5,edge.sourceBox.x0);assertEquals(roi.y0,edge.sourceBox.y0)
        }
    }
    @Test fun noUnreliableClippedDarkOrSingularTargetsArePresentedAsNeutral(){
        val k=key();val g=grade(k,.5f to .5f,1f to 1f,crop=false)
        for(v in listOf(floatArrayOf(0f,0f,0f),floatArrayOf(1.2f,1.2f,1.2f),
            floatArrayOf(Float.NaN,.2f,.2f),floatArrayOf(.4f,-.1f,.2f))){
            frame(9,7){_,_->v}.use{assertNull(sample(it,k,g,.5f,.5f,false))}
        }
        assertNull(CreativeWhiteBalance.inverseForSampling(FloatArray(9)))
        assertNull(CreativeWhiteBalance.inverseForSampling(floatArrayOf(Float.NaN,0f,0f,0f,1f,0f,0f,0f,1f)))
    }
    @Test fun completeEditSourceRetirementAndLatestRequestAreAllRequired(){
        val gate=GrayPointRequestGate()
        val source=EditorSourceState("content://capture/one",SourceKind.RAW,"one",false)
        val session=EditorSession(null,0,source)
        val edit=session.snapshot();val first=gate.begin(3L,source,edit)
        assertTrue(gate.accepts(first,3L,source,edit))
        session.params.creativeWbTemp=23f
        assertFalse(gate.accepts(first,3L,source,session.snapshot()))
        session.params.creativeWbTemp=0f
        assertFalse(gate.accepts(first,4L,source,edit))
        assertFalse(gate.accepts(first,3L,source.copy(uri="content://capture/two"),edit))
        assertFalse(gate.accepts(first,3L,source.copy(authorizationRequired=true),edit))
        val latest=gate.begin(3L,source,edit)
        assertFalse(gate.accepts(first,3L,source,edit));assertTrue(gate.accepts(latest,3L,source,edit))
        gate.invalidate();assertFalse(gate.accepts(latest,3L,source,edit))
    }
    @Test fun actualNativeDecodedSyntheticTungstenAndLedGrayChartsAreStable(){
        val folder=System.getenv("ARGENTROOM_GRAY_CHARTS")
        assumeTrue("synthetic DNG chart outputs not supplied",folder!=null)
        for(name in listOf("tungsten","neutral-led")){
            val bytes=File(checkNotNull(folder),"$name-legacy.f32").readBytes()
            assertEquals(320*160*12,bytes.size)
            LinearImage(ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply{put(bytes);rewind()},320,160).use{src->
                val center=.5f to .5f;val extent=1f to 1f
                val neutral=key()
                val altered=key(temp=68f,tint=-40f,stock=true)
                for(x in listOf(.1f,.3f,.5f)){
                    val expected=checkNotNull(sample(src,neutral,grade(neutral,center,extent,false),x,.25f,false))
                    val actual=checkNotNull(sample(src,altered,grade(altered,center,extent,false),x,.25f,false))
                    same(expected,actual)
                    assertTrue(chroma(actual.temperature,actual.tint,actual.recoveredMean)<.12)
                }
            }
        }
    }

    @Test fun indoorRawAndActualRotatedJpegMaintainTheSameGraySelectionUnderCreativeAndStockBalance():Unit=runBlocking{
        val rawPath=System.getenv("ARGENTROOM_GRAY_INDOOR_RAW_F32")
        val jpegPath=System.getenv("ARGENTROOM_GRAY_INDOOR_JPEG")
        assumeTrue("authorized HDR+ actual indoor fixtures not supplied",rawPath!=null&&jpegPath!=null)
        val raw=File(checkNotNull(rawPath));val jpeg=File(checkNotNull(jpegPath))
        fun sha(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
        assertEquals("dc88df90e0cda07b60ec770dcdb563acbb0b5e21a82168aef4c00f411cdc9e3b",sha(raw))
        assertEquals("b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137",sha(jpeg))
        val bytes=raw.readBytes();assertEquals(759*1012*12,bytes.size)
        val images=listOf(
            LinearImage(ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply{put(bytes);rewind()},759,1012) to (.80f to .38f),
            decodeSourceRequest(SourceDecodeRequest(ctx,Uri.fromFile(jpeg),SourceKind.PHOTO,false,WhiteBalance.AS_SHOT,
                6504f,1f,SourceRotation.CW90,0f,0f,false,film),1024,Dispatchers.Default).image to (.62f to .80f),
        )
        val records=org.json.JSONArray()
        for((index,pair) in images.withIndex())pair.first.use{src->
            val original=words(src)
            val center=pair.second
            val extent=(1f/3.4f) to (1f/3.4f)
            val neutralKey=key(kind=if(index==0)"RAW" else "PHOTO",rotation=if(index==0)0 else 90)
            val g=grade(neutralKey,center,extent)
            val baseline=checkNotNull(sample(src,neutralKey,g,.5f,.5f,false))
            for((t,ti) in listOf(35f to -20f,-48f to 24f,0f to 0f,90f to 45f)){
                val k=neutralKey.copy(creativeTemp=t,creativeTint=ti,filmBalance=film)
                val altered=grade(k,center,extent)
                val direct=checkNotNull(sample(src,k,altered,.5f,.5f,true))
                val inverse=checkNotNull(sample(src,k,altered,.5f,.5f,false))
                same(baseline,direct);same(baseline,inverse)
            }
            // A/B against old inversion (which only removed creative WB).
            val k=neutralKey.copy(creativeTemp=35f,creativeTint=-20f,filmBalance=film)
            val old=clone(src).use{image->
                artist(image,k)
                val box=baseline.sourceBox;var r=0f;var gr=0f;var b=0f
                image.acquireDataLease().use{l->
                    val f=l.data.asFloatBuffer()
                    for(y in box.y0 until box.y0+box.height)for(x in box.x0 until box.x0+box.width){
                        val i=(y*image.width+x)*3;r+=f.get(i);gr+=f.get(i+1);b+=f.get(i+2)
                    }
                }
                CreativeWhiteBalance.solveNeutral(r/25,gr/25,b/25,35f,-20f)
            }
            val before=chroma(old.first,old.second,baseline.recoveredMean)
            val after=chroma(baseline.temperature,baseline.tint,baseline.recoveredMean)
            assertTrue("old inversion should undo intended stock warmth and mis-set source WB; old=$before new=$after",after<before*.6)
            assertArrayEquals(original,words(src))
            records.put(org.json.JSONObject().put("route",neutralKey.kind).put("proxy","${src.width}x${src.height}")
                .put("patch",baseline.sourceBox.toString()).put("oldChroma",before).put("newChroma",after)
                .put("neutralTemperature",baseline.temperature).put("neutralTint",baseline.tint))
        }
        println(records)
        System.getenv("ARGENTROOM_GRAY_REPORT")?.let{File(it).writeText(records.toString(2))}
    }
}

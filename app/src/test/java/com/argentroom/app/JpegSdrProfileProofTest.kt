// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.look.ParamsState
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraEngine
import com.argentroom.libraw.WhiteBalance
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegSdrProfileProofTest {
    private val fixtures get() = File(checkNotNull(System.getenv("ARGENTROOM_JPEG_SDR_PROOF")))
    private val cases get() = JSONObject(File(fixtures,"manifest.json").readText()).getJSONArray("cases")
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun sha(file: File): String = file.inputStream().use { input ->
        MessageDigest.getInstance("SHA-256").apply {
            val buffer = ByteArray(65536)
            while (true) { val n=input.read(buffer); if(n<0)break; update(buffer,0,n) }
        }.digest().joinToString("") { "%02x".format(it) }
    }
    private fun sha(frame: LinearImage): String = frame.acquireDataLease().use { lease ->
        MessageDigest.getInstance("SHA-256").apply { update(lease.data.duplicate()) }
            .digest().joinToString("") { "%02x".format(it) }
    }
    private fun src(record: JSONObject) = File(fixtures,record.getString("name")).also {
        assertEquals(record.getString("sha"),sha(it))
    }
    private fun profiledBitmap(file:File):Bitmap {
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,bounds)
        val options=BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888}
        BitmapInputProfile.request(bounds,options)
        return requireNotNull(BitmapFactory.decodeFile(file.path,options))
    }
    private fun oracleError(frame:LinearImage,case:JSONObject):Double =
        frame.acquireDataLease().use{lease->
            assertEquals(case.getInt("width"),frame.width)
            assertEquals(case.getInt("height"),frame.height)
            val f=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
            var worst=0.0
            for(p in case.getJSONArray("patches").objects()){
                val x=p.getInt("x");val y=p.getInt("y");val size=p.getInt("size")
                val target=p.getJSONArray("rgb")
                val actual=DoubleArray(3)
                for(dy in 0 until size)for(dx in 0 until size)for(c in 0..2)
                    actual[c]+=f.get(((y+dy)*frame.width+x+dx)*3+c).toDouble()
                for(c in 0..2)worst=maxOf(worst,abs(actual[c]/(size*size)-target.getDouble(c)))
            }
            worst
        }
    @Test fun actualSourceDecodeAgreesWithIndependentIccOracleAndLegacyScalarOnModernAndroid()=runBlocking {
        assumeTrue("External proof fixtures",System.getenv("ARGENTROOM_JPEG_SDR_PROOF")!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val assets=checkNotNull(System.getenv("ARGENTROOM_JPEG_HOST_ENGINE_ASSETS"))
        SpektraEngine(assets).use { engine ->
            for(record in cases.objects()){
                val file=src(record);val space=record.getString("space")
                val wide=space=="p3"||space.startsWith("adobe")
                val inspected=profiledBitmap(file)
                val actualTag=inspected.colorSpace
                val canPreserve=wide&&BitmapInputProfile.table(actualTag)!=null
                if(space=="adobe"&&actualTag!=null&&actualTag.id<0&&!actualTag.isWideGamut&&canPreserve) {
                    // An unqualified custom Adobe base must not change the
                    // existing independent gain-map path's admission policy.
                    assertNull(BitmapInputProfile.table(actualTag,allowAdobeEquivalent=false))
                }
                println("JPEG_SDR_TAG file="+file.name+" id="+actualTag?.id+" name="+actualTag?.name+
                    " wide="+actualTag?.isWideGamut+" approved="+canPreserve)
                if(actualTag is android.graphics.ColorSpace.Rgb) println("JPEG_SDR_TAG_GEOM "+file.name+
                    " primaries="+actualTag.primaries.joinToString(",")+" white="+actualTag.whitePoint.joinToString(",")+
                    " eotf="+actualTag.eotf.applyAsDouble(.5))
                inspected.recycle()
                if(wide) assertTrue("pinned qualified P3/Adobe source must remain recognised",canPreserve)
                val state=ParamsState().apply {
                    filmProfile="fujifilm_velvia_100"
                    scanFilm=true;grainActive=false;halationActive=false;autoExposure=false
                    crop=false;balanceToFilmStock=false
                }
                val request=SourceDecodeRequest(ctx,Uri.fromFile(file),SourceKind.PHOTO,false,
                    WhiteBalance.AS_SHOT,6500f,0f,SourceRotation.NONE,0f,0f,false,state.filmProfile)
                val start=System.nanoTime()
                val decoded=decodeSourceRequest(request,EXPORT_MAX_EDGE_PX,Dispatchers.Default)
                val decodeMs=(System.nanoTime()-start)/1e6
                val fromEntry=decoded.image.use{frame->
                    assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,decoded.jpegHdrEvidence)
                    val worst=oracleError(frame,record)
                    if(!wide||canPreserve) assertTrue("LCMS "+file.name+" worst $worst",worst<.012)
                    else println("JPEG_SDR_UNSUPPORTED_FILE_PROFILE "+file.name+" fileOracleWorst="+worst)
                    // A real native render, not a substitute JPEG-as-RAW model.
                    if(file.name=="source-0.jpg"||file.name=="gamut-p3.jpg"){
                        val begin=System.nanoTime()
                        engine.simulatePreview(frame,state.toParams(previewMaxSizeOverride=768)).use{rendered->
                            rendered.acquireDataLease().use{ held ->
                                val f=held.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                                repeat(f.remaining()){assertTrue(f.get().isFinite())}
                            }
                        }
                        println("JPEG_SDR_ENGINE name="+file.name+" previewMs="+(System.nanoTime()-begin)/1e6)
                    }
                    println("JPEG_SDR_SOURCE name="+file.name+" space=$space worstPatch=$worst decodeMs=$decodeMs")
                    sha(frame)
                }
                if(wide&&canPreserve){
                    val bitmap=profiledBitmap(file)
                    try{
                        assertFalse(bitmap.hasAlpha())
                        assertNotNull(BitmapInputProfile.table(bitmap.colorSpace))
                        // Same decoded Bitmap after Android has selected/converted its
                        // profile; never reapply the *file's* ICC to these encoded data.
                        val oldTiming=DecodeTimings()
                        val old=bitmapToLinearProPhoto(bitmap,true,timings=oldTiming,preferProfiledSoftwareBands=false)
                            .use{sha(it)}
                        assertTrue(oldTiming.preservedWideGamut)
                        assertFalse(oldTiming.usedNativeIngress)
                        assertFalse(oldTiming.usedProfiledSoftwareBands)
                        val newTiming=DecodeTimings()
                        val modern=bitmapToLinearProPhoto(bitmap,true,timings=newTiming).use{sha(it)}
                        assertTrue(newTiming.usedProfiledSoftwareBands)
                        assertEquals(old,modern)
                        assertEquals(fromEntry,modern)
                        if(record.getBoolean("benchmark")){
                            val before=DoubleArray(5);val after=DoubleArray(5)
                            repeat(5){round->
                                for(useBands in (if(round%2==0)listOf(false,true)else listOf(true,false))){
                                    val t=System.nanoTime(); val timing=DecodeTimings()
                                    val result=bitmapToLinearProPhoto(bitmap,true,timings=timing,preferProfiledSoftwareBands=useBands)
                                    val elapsed=(System.nanoTime()-t)/1e6
                                    result.use{assertEquals(old,sha(it))}
                                    assertEquals(useBands,timing.usedProfiledSoftwareBands)
                                    if(useBands)after[round]=elapsed else before[round]=elapsed
                                }
                            }
                            println("JPEG_SDR_BENCH name="+file.name+" oldMs="+before.joinToString(",")+
                                " newMs="+after.joinToString(",")+" oldP50="+before.sorted()[2]+" newP50="+after.sorted()[2])
                        }
                    } finally { bitmap.recycle() }
                } else if(wide) {
                    val bmp=profiledBitmap(file)
                    try {
                        val old=bitmapToLinearProPhoto(bmp,true,preferProfiledSoftwareBands=false).use{sha(it)}
                        assertEquals("unqualified actual tag preserves existing interpretation",old,fromEntry)
                    } finally { bmp.recycle() }
                }
                assertEquals(record.getString("sha"),sha(file))
            }
        }
    }

    @Test @Config(sdk=[28,29])
    fun supportedOlderAndroidUsesProfileOfDecodedJpegInsteadOfSrgbClipping(){
        assumeTrue("External proof fixtures",System.getenv("ARGENTROOM_JPEG_SDR_PROOF")!=null)
        val ctx=RuntimeEnvironment.getApplication()
        for(record in cases.objects().filter{it.getString("name").startsWith("gamut-")}){
            val file=src(record);val timing=DecodeTimings()
            val inspected=profiledBitmap(file)
            val tag=inspected.colorSpace
            val supported=BitmapInputProfile.table(tag)!=null
            println("JPEG_SDR_LEGACY_TAG sdk="+Build.VERSION.SDK_INT+" file="+file.name+" id="+tag?.id+
                " name="+tag?.name+" wide="+tag?.isWideGamut+" approved="+supported)
            if(tag is android.graphics.ColorSpace.Rgb) println("JPEG_SDR_LEGACY_TAG_GEOM "+file.name+
                " primaries="+tag.primaries.joinToString(",")+" white="+tag.whitePoint.joinToString(",")+
                " eotf="+tag.eotf.applyAsDouble(.5))
            inspected.recycle()
            assertTrue("pinned qualified P3/Adobe source must remain recognised",supported)
            var candidateError=0.0
            decodeToLinearProPhoto(ctx,Uri.fromFile(file),2048,timings=timing).use{
                val worst=oracleError(it,record)
                candidateError=worst
                if(supported) {
                    assertTrue(file.name+" legacy supported error "+worst,worst<.012)
                    assertTrue(timing.preservedWideGamut)
                    assertTrue(timing.usedProfiledSoftwareBands)
                } else {
                    assertFalse(timing.usedProfiledSoftwareBands)
                    println("JPEG_SDR_LEGACY_UNSUPPORTED "+file.name+" unresolvedFileOracleError=$worst")
                }
                assertFalse(timing.usedNativeIngress)
                println("JPEG_SDR_LEGACY sdk="+Build.VERSION.SDK_INT+" name="+file.name+" worst=$worst")
            }
            val bitmap=profiledBitmap(file)
            try{
                val w=bitmap.width;val h=bitmap.height
                // Previous implementation on these two APIs used the exact
                // framework getPixels sRGB bridge, clipping wider primaries.
                val c=IntArray(w*h);bitmap.getPixels(c,0,w,0,0,w,h)
                val old=Bitmap.createBitmap(c,w,h,Bitmap.Config.ARGB_8888)
                try{
                    val oldError=bitmapToLinearProPhoto(old).use{oracleError(it,record)}
                    if(supported) assertTrue("older clipped sRGB bridge should materially differ",oldError>.035)
                    else assertEquals("unsupported tag still reflects actual platform sRGB",oldError,candidateError,.0001)
                    println("JPEG_SDR_OLD_CLIPPING sdk="+Build.VERSION.SDK_INT+" name="+file.name+" worst=$oldError")
                }finally{old.recycle()}
            }finally{bitmap.recycle()}
            assertEquals(record.getString("sha"),sha(file))
        }
    }
}

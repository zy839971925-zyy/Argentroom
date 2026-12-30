// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.net.Uri
import com.argentroom.app.render.*
import com.argentroom.app.editor.ExifOrientation
import com.argentroom.app.editor.SourceRotation
import java.util.concurrent.CancellationException
import kotlin.math.abs
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import com.argentroom.libraw.WhiteBalance
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegHdrInputEvidenceTest {
    private fun digest(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes())
        .joinToString(""){"%02x".format(it)}
    private fun words(img:LinearImage)=img.acquireDataLease().use{
        val floats=it.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        FloatArray(floats.remaining()){floats.get()}
    }

    private data class Ref(val x:Int,val y:Int,val r:Float,val g:Float,val b:Float)
    // Independent official libultrahdr v2.0.2, linear Display P3 RGBA-half,
    // full 4080x3072. Convert via Bradford D65->D50 to linear ROMM and
    // average an 11x11 spatial patch around each normalized proxy coordinate.
    // These low-variance patches span both entire frames and real HDR range.
    // Skia's JPEG DCT sampling and bilinear gain interpolation differ from the
    // official decoder's Shepard interpolation, so this is NOT a byte oracle.
    private val officialRef01=listOf(
        Ref(104,118,.870398f,.929216f,1.369304f),Ref(243,48,.982562f,1.064856f,1.701622f),
        Ref(298,111,1.143605f,1.241565f,1.804301f),Ref(437,62,2.118205f,2.227597f,2.761774f),
        Ref(27,231,1.204182f,1.266320f,1.541453f),Ref(201,182,.880539f,.917496f,1.168758f),
        Ref(312,154,1.466807f,1.579047f,2.147346f),Ref(416,182,1.421668f,1.507146f,2.001646f),
        Ref(48,358,.123140f,.136667f,.242332f),Ref(229,260,1.507430f,1.570579f,1.916865f),
        Ref(312,337,1.071633f,1.110514f,1.367639f),Ref(451,344,.199757f,.209233f,.318095f))
    private val officialRef05=listOf(
        Ref(76,118,.162836f,.175273f,.284044f),Ref(208,104,4.559083f,4.558396f,4.558012f),
        Ref(284,62,.175748f,.188556f,.300626f),Ref(402,111,.104050f,.111100f,.187874f),
        Ref(97,203,.133424f,.143764f,.250815f),Ref(194,175,1.355330f,1.387831f,1.656953f),
        Ref(291,196,.464144f,.484455f,.683036f),Ref(416,217,.349513f,.356584f,.447786f),
        Ref(90,281,.238173f,.252944f,.361121f),Ref(222,274,.362786f,.377983f,.510478f),
        Ref(312,274,.356884f,.368739f,.486711f),Ref(395,274,.213459f,.224723f,.322461f))
    private fun compareOfficial(name:String,hdr:LinearImage,hv:FloatArray){
        val refs=if(name.contains("01"))officialRef01 else officialRef05
        val errors=refs.flatMap{p->
            val x=((p.x+.5)*hdr.width/512).toInt();val y=((p.y+.5)*hdr.height/385).toInt()
            listOf(p.r,p.g,p.b).mapIndexed{c,v->abs(hv[(y*hdr.width+x)*3+c]-v)/maxOf(.05f,v)}
        }
        println("$name official libultrahdr ROMM 36 samples relative mean=${errors.average()} max=${errors.max()}")
        assertTrue("independent reference local mean < 4%",errors.average()<.04)
        assertTrue("independent reference local worst < 12%",errors.max()<.12f)
    }

    /** These are actual camera JPEG_R files, not a mocked Gainmap property.
     * The dated CC-BY 4.0 fixture is fetched by the isolated CI workflow. */
    @Test fun realPixelP3JpegCanSelectBothSourcesWithoutChangingOriginal(){
        val fixture=System.getenv("ARGENTROOM_JPEG_HDR_FIXTURES")
        assumeTrue("external licensed original fixtures not requested",fixture!=null)
        val ctx=RuntimeEnvironment.getApplication()
        for((name,sha) in listOf(
            "ultrahdr-01.jpg" to "b52c5f4b9f7c8e831ebe78c3338d6ed1b9a4d3aa4b6c30be7a1851294e094403",
            "ultrahdr-05.jpg" to "9db9e5476c9075dfcdb2ba88843c3f81ceba1b515db2ad7cef415828026ba852",
        )){
            val f=File(fixture,name)
            assertEquals(sha,digest(f))
            val a=DecodeTimings();val b=DecodeTimings()
            val hdr=decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,timings=a)
            try{
                val sdr=decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,timings=b,jpegBaseOnly=true)
                try{
                    assertEquals("genuine actual HDR reconstruction",JpegHdrInputEvidence.RECONSTRUCTED,a.jpegHdrEvidence)
                    assertEquals(JpegHdrInputEvidence.VERIFIED_SDR_BASE,b.jpegHdrEvidence)
                    assertTrue(a.preservedWideGamut);assertTrue(b.preservedWideGamut)
                    assertTrue(a.reconstructedHdrGainMap);assertFalse(b.reconstructedHdrGainMap)
                    assertEquals(hdr.width,sdr.width);assertEquals(hdr.height,sdr.height)
                    val hv=words(hdr);val sv=words(sdr)
                    assertTrue(hv.all{it.isFinite()}&&sv.all{it.isFinite()})
                    assertTrue("actual HDR adds meaningful headroom",hv.indices.any{sv[it]>.05f&&hv[it]>sv[it]*1.1f})
                    compareOfficial(name,hdr,hv)
                    val turned=DecodeTimings()
                    decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,timings=turned,
                        exif=ExifOrientation(SourceRotation.CW90,true)).use{rotated->
                        val rv=words(rotated)
                        assertEquals(hdr.height,rotated.width);assertEquals(hdr.width,rotated.height)
                        assertTrue(turned.reconstructedHdrGainMap)
                        val expected=FloatArray(hv.size)
                        for(y in 0 until hdr.height)for(x in 0 until hdr.width){
                            val dx=hdr.height-1-y;val dy=hdr.width-1-x
                            hv.copyInto(expected,(dy*rotated.width+dx)*3,(y*hdr.width+x)*3,(y*hdr.width+x)*3+3)
                        }
                        assertArrayEquals("real gain-map source, mirror then rotate true linear pixels",expected,rv,0f)
                    }
                    println("$name ${hdr.width}x${hdr.height} HDR max=${hv.max()} SDR max=${sv.max()} distinct=${hv.indices.count{hv[it].toRawBits()!=sv[it].toRawBits()}}")
                }finally{sdr.close()}
            }finally{hdr.close()}
            assertEquals("original unchanged",sha,digest(f))
        }
    }

    @Test fun exactLegacyContainerAndMalformedGainMapCannotAuthorizeReconstruction(){
        val folder=System.getenv("ARGENTROOM_JPEG_HDR_FIXTURES")
        assumeTrue("external licensed original fixtures not requested",folder!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val f=File(folder,"ultrahdr-01.jpg");val source=f.readBytes()
        val header=JpegGainMapFallback.inspect(source.inputStream());val loc=checkNotNull(header.location)
        assertTrue(header.advertised&&header.containsIcc);assertEquals(2684148L,loc.offset);assertEquals(62570,loc.size)
        fun replace(bytes:ByteArray,old:String,new:String):ByteArray{
            assertEquals(old.length,new.length)
            val needle=old.encodeToByteArray();val replacement=new.encodeToByteArray()
            val copy=bytes.copyOf();val p=bytes.indices.firstOrNull{i->i+needle.size<=bytes.size&&needle.indices.all{j->bytes[i+j]==needle[j]}}
            assertNotNull(p);replacement.copyInto(copy,checkNotNull(p));return copy
        }
        val malformedDirectory=replace(source,"Item:Length=\"62570\"","Item:Length=\"62571\"")
        assertNull(JpegGainMapFallback.inspect(malformedDirectory.inputStream()).location)
        val invalidMetadata=replace(source,"hdrgm:GainMapMax=\"2.656715\"","hdrgm:GainMapMax=\"NaN     \"")
        val base=Bitmap.createBitmap(512,385,Bitmap.Config.ARGB_8888,false,ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
        try{
            val actual=checkNotNull(JpegGainMapFallback.attach(source,header,base))
            try{
                val plane=checkNotNull(tryExtractGainMap(base))
                assertTrue(plane.singleChannel);assertEquals(1020,plane.width);assertEquals(768,plane.height)
                assertEquals(6.30596f,plane.params.ratioMax[0],.0001f);assertEquals(1f,plane.params.gamma[0],0f)
            }finally{base.gainmap=null;actual.recycle()}
            for(invalid in listOf(source.copyOf(source.size-1),invalidMetadata,
                source.copyOf().apply{this[loc.offset.toInt()-2]=0})){
                val verified=JpegGainMapFallback.inspect(invalid.inputStream())
                assertNull(JpegGainMapFallback.attach(invalid,verified,base));assertFalse(base.hasGainmap())
            }
            var cancelled=false
            try{JpegGainMapFallback.snapshot(ctx,Uri.fromFile(f)){true}}catch(_:CancellationException){cancelled=true}
            assertTrue("snapshots cancel instead of claiming an SDR success",cancelled)
        }finally{base.recycle()}
    }

    @Test fun ordinaryJpegNeverAdvertisesGainMapChoiceAndBothModesAgree(){
        val ctx=RuntimeEnvironment.getApplication()
        val f=File.createTempFile("ordinary-sdr",".jpg",ctx.cacheDir)
        val bitmap=Bitmap.createBitmap(31,25,Bitmap.Config.ARGB_8888,false,ColorSpace.get(ColorSpace.Named.SRGB))
        try{
            bitmap.eraseColor(0xff9d7462.toInt());assertTrue(f.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,100,it)})
            val sha=digest(f);val a=DecodeTimings();val b=DecodeTimings()
            decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,timings=a).use{hdr->
                decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,timings=b,jpegBaseOnly=true).use{base->
                    assertArrayEquals(words(hdr),words(base),0f)
                }
            }
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,a.jpegHdrEvidence)
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,b.jpegHdrEvidence)
            assertFalse(a.jpegHdrEvidence.canChoose);assertFalse(b.jpegHdrEvidence.canChoose)
            assertEquals(sha,digest(f))
        }finally{bitmap.recycle();f.delete()}
    }

    @Test fun incompatibleTransparentBaseAndTooLargeProbeCannotPromiseHdr(){
        val srgb=ColorSpace.get(ColorSpace.Named.SRGB)
        val unsupported=Bitmap.createBitmap(30,20,Bitmap.Config.ARGB_8888,true,srgb)
        val opaque=Bitmap.createBitmap(30,20,Bitmap.Config.ARGB_8888,false,srgb)
        val gain=Bitmap.createBitmap(5,4,Bitmap.Config.ARGB_8888,false,srgb)
        try{
            gain.eraseColor(0xffdddddd.toInt())
            val gm=Gainmap(gain)
            gm.setRatioMin(1f,1f,1f);gm.setRatioMax(4f,4f,4f)
            gm.setGamma(1f,1f,1f);gm.setEpsilonSdr(0f,0f,0f);gm.setEpsilonHdr(0f,0f,0f)
            gm.displayRatioForFullHdr=4f;gm.minDisplayRatioForHdrTransition=1f
            opaque.gainmap=gm;unsupported.gainmap=gm
            assertNotNull(tryExtractGainMap(opaque))
            assertNull(tryExtractGainMap(opaque,maxScratchBytes=1))
            assertNull(tryExtractGainMap(unsupported))
            val t=DecodeTimings()
            bitmapToLinearProPhoto(unsupported,timings=t).close()
            assertEquals(JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP,t.jpegHdrEvidence)
            assertFalse(t.reconstructedHdrGainMap)
        }finally{opaque.recycle();unsupported.recycle();gain.recycle()}
    }

    @Test fun cacheEvidenceBelongsOnlyToExactSettledSourceAndSourceIntent(){
        val cache=DecodedSourceCache()
        val request=DecodedSourceCache.Request("content://sample/a","PHOTO",false,WhiteBalance.AS_SHOT,
            5500f,1f,0f,0f,"",0,512)
        val ticket=cache.beginRequest(request)
        val bytes=ByteBuffer.allocateDirect(4*5*12).order(ByteOrder.nativeOrder())
        val f=bytes.asFloatBuffer();while(f.hasRemaining())f.put(.184f)
        assertTrue(cache.publish(ticket,LinearImage(bytes,4,5),inputHdr=JpegHdrInputEvidence.RECONSTRUCTED))
        val decode=GradeCache.DecodeKey(request.uri,request.kind,request.whiteBalance,request.temperature,
            request.tint,0f,0f,"",0,512)
        val key=GradeCache.Key(SpektraParams(filmProfile="fujifilm_velvia_100",printProfile="kodak_2383"),decode)
        val before=checkNotNull(cache.acquire(ticket)).use{OriginalPreview.prepare(it,key,null)}
        try{
            assertEquals(JpegHdrInputEvidence.UNKNOWN,before.jpegHdrEvidence(request.uri,request.kind,false))
            before.markSettled(1)
            assertEquals(JpegHdrInputEvidence.RECONSTRUCTED,before.jpegHdrEvidence(request.uri,request.kind,false))
            assertEquals(JpegHdrInputEvidence.UNKNOWN,before.jpegHdrEvidence("content://sample/b","PHOTO",false))
            assertEquals(JpegHdrInputEvidence.UNKNOWN,before.jpegHdrEvidence(request.uri,request.kind,true))
            cache.beginRequest(request.copy(jpegBaseOnly=true))
            assertEquals(JpegHdrInputEvidence.UNKNOWN,before.jpegHdrEvidence(request.uri,request.kind,false))
        }finally{cache.invalidate();before.bitmap.recycle()}
    }
}

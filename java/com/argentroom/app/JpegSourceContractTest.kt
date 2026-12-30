// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.net.Uri
import com.argentroom.app.render.*
import com.argentroom.engine.LinearImage
import java.io.File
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
class JpegSourceContractTest {
    private fun folder():File {
        val path=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        assumeTrue("real licensed and official ISO repack fixtures not requested",path!=null)
        return File(checkNotNull(path))
    }
    private fun digest(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
    private fun words(image:LinearImage)=image.acquireDataLease().use{lease->
        val f=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        FloatArray(f.remaining()){f.get()}
    }

    @Test fun actualOfficialIsoRenditionDirectionAndGamutMustBeProvenBeforeOlderAndroidReconstruction(){
        val dir=folder();val ctx=RuntimeEnvironment.getApplication()
        for(id in listOf("01","05")){
            val legacy=File(dir,"ultrahdr-$id.jpg");val iso=File(dir,"iso-$id.jpg")
            for(src in listOf(legacy,iso)){
                val bytes=src.readBytes();val header=JpegGainMapFallback.inspect(bytes.inputStream())
                assertTrue(src.name,JpegGainMapFallback.nativeForwardBaseGamut(bytes,header))
            }
            val sourceSha=digest(iso);val hdrTiming=DecodeTimings();val baseTiming=DecodeTimings()
            val hdr=decodeToLinearProPhoto(ctx,Uri.fromFile(iso),512,timings=hdrTiming).use(::words)
            val base=decodeToLinearProPhoto(ctx,Uri.fromFile(iso),512,timings=baseTiming,jpegBaseOnly=true).use(::words)
            if(hdrTiming.jpegHdrEvidence==JpegHdrInputEvidence.RECONSTRUCTED){
                assertEquals(JpegHdrInputEvidence.VERIFIED_SDR_BASE,baseTiming.jpegHdrEvidence)
                assertTrue(hdr.indices.any{hdr[it]>1f&&hdr[it]>base[it]})
                val legacyHdr=decodeToLinearProPhoto(ctx,Uri.fromFile(legacy),512).use(::words)
                val mean=hdr.indices.sumOf{kotlin.math.abs(hdr[it]-legacyHdr[it]).toDouble()}/hdr.size
                assertTrue("actual ISO vs original legacy mean abs difference $mean",mean<.05)
            }else{
                // The native codec may omit ISO maps entirely on this SDK;
                // the metadata proof alone never authorizes fake reconstruction.
                assertEquals(JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP,hdrTiming.jpegHdrEvidence)
                assertEquals(JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP,baseTiming.jpegHdrEvidence)
                assertArrayEquals(base,hdr,0f)
            }
            assertEquals(sourceSha,digest(iso))
            println("ISO real ${iso.name} actual Android codec result=${hdrTiming.jpegHdrEvidence} source=$sourceSha")
        }
        for(name in listOf("iso-alternate.jpg","iso-backward-marker.jpg")){
            val f=File(dir,name);val bytes=f.readBytes();val sha=digest(f)
            val header=JpegGainMapFallback.inspect(bytes.inputStream())
            assertTrue(header.advertised)
            assertFalse(name,JpegGainMapFallback.nativeForwardBaseGamut(bytes,header))
            val timing=DecodeTimings()
            val actual=decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,timings=timing).use(::words)
            val base=decodeToLinearProPhoto(ctx,Uri.fromFile(f),512,jpegBaseOnly=true).use(::words)
            assertEquals(JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP,timing.jpegHdrEvidence)
            assertArrayEquals(base,actual,0f);assertFalse(timing.jpegHdrEvidence.canChoose)
            assertEquals(sha,digest(f))
        }
    }

    @Test fun refusedGainPlanesCannotPinAnUnverifiedDevelopInputInTheDiskProxy()=kotlinx.coroutines.runBlocking{
        val ctx=RuntimeEnvironment.getApplication()
        val file=File(folder(),"iso-alternate.jpg")
        val uri=Uri.fromFile(file)
        val r=com.argentroom.app.source.SourceDecodeRequest(ctx,uri,com.argentroom.app.source.SourceKind.PHOTO,
            false,com.argentroom.libraw.WhiteBalance.AS_SHOT,6504f,1f,
            com.argentroom.app.editor.SourceRotation.NONE,0f,0f,false,"fujifilm_velvia_100")
        val k=DecodedSourceCache.Request(uri.toString(),r.kind.name,false,r.rawWhiteBalance,r.rawTemperature,r.rawTint,
            0f,0f,"",0,512)
        val key=checkNotNull(ProxyDiskCache.keyFor(ctx,uri,k))
        repeat(2){
            val d=com.argentroom.app.source.decodeSourceRequestDiskCached(r,k,512,kotlinx.coroutines.Dispatchers.Default)
            d.image.close()
            assertEquals(JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP,d.jpegHdrEvidence)
            assertNull("resource refusal cannot be made durable",ProxyDiskCache.read(ctx,key))
        }
    }

    @Test fun actualLegacyGainPlaneSceneInputDoesNotDependOnDisplayCapacityMetadata(){
        val bytes=File(folder(),"ultrahdr-01.jpg").readBytes()
        val header=JpegGainMapFallback.inspect(bytes.inputStream())
        val base=Bitmap.createBitmap(512,385,Bitmap.Config.ARGB_8888,false,ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
        try{
            base.eraseColor(0xffabbccc.toInt())
            val gain=checkNotNull(JpegGainMapFallback.attach(bytes,header,base))
            try{
                val gm=checkNotNull(base.gainmap)
                val initial=bitmapToLinearProPhoto(base).use(::words)
                for(full in floatArrayOf(2f,4f,12f)){
                    gm.minDisplayRatioForHdrTransition=1f;gm.displayRatioForFullHdr=full
                    base.gainmap=gm
                    val t=DecodeTimings();val result=bitmapToLinearProPhoto(base,timings=t).use(::words)
                    assertTrue(t.reconstructedHdrGainMap);assertArrayEquals(initial,result,0f)
                }
                assertTrue(initial.any{it>1f})
            }finally{base.gainmap=null;gain.recycle()}
        }finally{base.recycle()}
    }
}

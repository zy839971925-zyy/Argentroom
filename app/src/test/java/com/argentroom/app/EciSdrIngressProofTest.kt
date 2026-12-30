// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import com.argentroom.app.export.SourceDigests
import java.util.concurrent.atomic.AtomicInteger
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.net.Uri
import android.graphics.Gainmap
import android.os.Build
import com.argentroom.app.editor.ExifOrientation
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.editor.orientedForDecode
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.ColorSpace as EngineColorSpace
import com.argentroom.engine.SpektraEngine
import com.argentroom.engine.SpektraParams
import com.argentroom.libraw.WhiteBalance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import com.argentroom.engine.LinearImage
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual independent file/Android codec observations, not a mocked ColorSpace. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EciSdrIngressProofTest {
    private val root:File get() {
        val path=System.getenv("ARGENTROOM_ECI_FIXTURES")
        if(System.getenv("ARGENTROOM_ECI_REQUIRED")=="1") require(!path.isNullOrBlank())
        assumeTrue("external CC BY-SA public photo and original synthetic chart",!path.isNullOrBlank())
        return File(requireNotNull(path))
    }
    private fun fixture(name:String):Pair<File,JSONObject> {
        val cases=JSONObject(File(root,"manifest.json").readText()).getJSONArray("cases")
        val entry=(0 until cases.length()).map{cases.getJSONObject(it)}.single{it.getString("name")==name}
        val file=File(root,name)
        assertEquals(entry.getString("sha256"),digest(file))
        return file to entry
    }
    private fun digest(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun matrixRgb(bitmap:Bitmap):ColorSpace.Rgb = requireNotNull(bitmap.colorSpace as? ColorSpace.Rgb)
    private fun directLinear(bitmap:Bitmap):FloatArray {
        val input=matrixRgb(bitmap)
        val connector=ColorSpace.connect(input,ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB),ColorSpace.RenderIntent.RELATIVE)
        val pro=ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB) as ColorSpace.Rgb
        return FloatArray(bitmap.width*bitmap.height*3).also { out ->
            var n=0
            for(y in 0 until bitmap.height)for(x in 0 until bitmap.width){
                val colour=bitmap.getColor(x,y)
                val encoded=connector.transform(colour.red(),colour.green(),colour.blue())
                for(c in 0..2)out[n++]=pro.eotf.applyAsDouble(encoded[c].toDouble()).toFloat()
            }
        }
    }
    private fun actual(image:LinearImage):FloatArray=image.acquireDataLease().use{lease->
        val f=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        FloatArray(image.width*image.height*3).also{f.get(it)}
    }
    private fun patch(data:FloatArray,w:Int,entry:JSONObject):FloatArray{
        val x=entry.getInt("x");val y=entry.getInt("y");val r=entry.getInt("radius")
        val out=FloatArray(3);var n=0
        for(yy in (y-r)..(y+r))for(xx in (x-r)..(x+r)){
            for(c in 0..2)out[c]+=data[(yy*w+xx)*3+c]
            n++
        }
        return out.map{it/n}.toFloatArray()
    }
    private fun expected(entry:JSONObject)=FloatArray(3){entry.getJSONArray("linear").getDouble(it).toFloat()}

    @Test fun actualEciBitmapNormalJpegEntryPreservesPreviouslyCollapsedRedGamut(){
        val (file,entry)=fixture("eci-tiles.jpg")
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,bounds)
        val space=requireNotNull(bounds.outColorSpace as? ColorSpace.Rgb)
        println("eci-bounds id=${space.id} wide=${space.isWideGamut} parametric=${space.transferParameters!=null}")
        assertNotNull("actual ICC must be represented as matrix/TRC by Android",space.transferParameters)
        assertFalse("legal eciRGB is not an Android fully enclosing wide gamut",space.isWideGamut)
        assertNull("default RAW/HDR policy still rejects this custom SDR gamut",BitmapInputProfile.table(space))
        assertNotNull("narrow normal SDR admission recognises the ACTUAL matrix/TRC",BitmapInputProfile.table(space,allowEciEquivalent=true))
        val explicit=BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=space
        }
        val tagged=requireNotNull(BitmapFactory.decodeFile(file.path,explicit))
        try{
            assertFalse(tagged.hasAlpha())
            val actualSpace=matrixRgb(tagged)
            assertNotNull(actualSpace.transferParameters)
            assertFalse(actualSpace.isWideGamut)
            assertNull(BitmapInputProfile.table(actualSpace))
            val terms=requireNotNull(BitmapInputProfile.table(actualSpace,allowEciEquivalent=true))
            var nextRow=0
            assertTrue(tryOpaqueWideBands(tagged,63,{false},allowEciEquivalent=true){y,count,bandTerms->
                assertEquals(nextRow,y);nextRow+=count
                assertArrayEquals(terms,bandTerms,0f);true
            })
            assertEquals(tagged.height,nextRow)
            val expectedMatrix=JSONObject(File(root,"manifest.json").readText()).getJSONArray("eci_matrix_d50_column_major")
            val adapted=ColorSpace.adapt(actualSpace,ColorSpace.ILLUMINANT_D50,ColorSpace.Adaptation.BRADFORD) as ColorSpace.Rgb
            for(i in 0..8)assertEquals(expectedMatrix.getDouble(i),adapted.transform[i].toDouble(),.004)
            val direct=directLinear(tagged)
            val samples=entry.getJSONArray("samples")
            val ctx=RuntimeEnvironment.getApplication()
            // Prior proof committed the old normal URI result in CI. The
            // still-unmodified RAW platform fallback explicitly exercises
            // that previous conservative profile policy on the same JPEG.
            val old=decodeViaPlatform(ctx,Uri.fromFile(file),640).use(::actual)
            val newTiming=DecodeTimings()
            val converted=decodeToLinearProPhoto(ctx,Uri.fromFile(file),640,timings=newTiming).use{image->
                assertEquals(tagged.width,image.width);assertEquals(tagged.height,image.height);actual(image)
            }
            assertTrue(newTiming.preservedWideGamut)
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,newTiming.jpegHdrEvidence)
            assertArrayEquals(converted,bitmapToLinearProPhoto(tagged,
                allowEciEquivalent=true,preferProfiledSoftwareBands=false).use(::actual),0f)
            assertArrayEquals(old,bitmapToLinearProPhoto(tagged,allowEciEquivalent=false).use(::actual),0f)
            // Actual mirrored EXIF + quarter turn, no separate recrop, is
            // exactly the same source pixels in the existing geometry mapping.
            val rotated=decodeToLinearProPhoto(ctx,Uri.fromFile(file),640,
                exif=ExifOrientation(SourceRotation.CW90,true)).use{image->
                    assertEquals(tagged.height,image.width);assertEquals(tagged.width,image.height);actual(image)
                }
            val rotatedOracle=bitmapToLinearProPhoto(tagged,allowEciEquivalent=true).orientedForDecode(
                ExifOrientation(SourceRotation.CW90,true),SourceRotation.NONE).use(::actual)
            assertArrayEquals(rotatedOracle,rotated,0f)
            val oldReds=ArrayList<List<Int>>()
            val trueReds=ArrayList<Float>()
            var maxOracleError=0f
            var maxActualError=0f
            for(i in 0 until samples.length()){
                val s=samples.getJSONObject(i)
                val mean=patch(direct,tagged.width,s)
                val ref=expected(s)
                val actualMean=patch(converted,tagged.width,s)
                for(c in 0..2){
                    maxOracleError=maxOf(maxOracleError,abs(mean[c]-ref[c]))
                    maxActualError=maxOf(maxActualError,abs(actualMean[c]-ref[c]))
                }
                if(i<6){
                    assertEquals(0xffff0000.toInt(),tagged.getPixel(s.getInt("x"),s.getInt("y")))
                    val clipped=patch(old,tagged.width,s)
                    assertArrayEquals(floatArrayOf(.5290825f,.0982640f,.0167029f),clipped,.001f)
                    oldReds.add(clipped.map{(it*10000).toInt()})
                    trueReds.add(actualMean[0])
                }
            }
            assertTrue("independent JPEG/ICC oracle tolerance",maxOracleError<.008f)
            assertTrue("actual normal JPEG entry oracle tolerance",maxActualError<.008f)
            assertEquals(1,oldReds.distinct().size)
            assertTrue("six genuinely distinct red samples collapse to one",trueReds.last()-trueReds.first()>.20)
            println("eci-gamut-proof actual-srgb-coded-old=${oldReds.distinct()} actual-URI-preserved-red=$trueReds direct-oracle-error=$maxOracleError actual-oracle-error=$maxActualError profiled-strip=${newTiming.usedProfiledSoftwareBands}")
            assertEquals(entry.getString("sha256"),digest(file))
        }finally{tagged.recycle()}
    }

    @Test fun realPublicJpegEciDerivativeHasIndependentColorimetricReferenceNotInventedRaw(){
        val (eci,ref)=fixture("real-eci.jpg")
        val (srgb,sRef)=fixture("real-srgb.jpg")
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(eci.path,bounds)
        val options=BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=bounds.outColorSpace}
        val tagged=requireNotNull(BitmapFactory.decodeFile(eci.path,options))
        try{
            assertEquals(ref.getInt("width"),tagged.width);assertEquals(ref.getInt("height"),tagged.height)
            val timing=DecodeTimings()
            val ctx=RuntimeEnvironment.getApplication()
            val linear=decodeToLinearProPhoto(ctx,Uri.fromFile(eci),640,timings=timing).use(::actual)
            val controlLinear=decodeToLinearProPhoto(ctx,Uri.fromFile(srgb),640).use(::actual)
            assertTrue(timing.preservedWideGamut)
            assertArrayEquals(controlLinear,decodeViaPlatform(ctx,Uri.fromFile(srgb),640).use(::actual),0f)
            val items=ref.getJSONArray("samples")
            val sItems=sRef.getJSONArray("samples")
            var oracle=0.0;var matched=0.0;var actualMatched=0.0;var count=0
            for(i in 0 until items.length()){
                val e=items.getJSONObject(i);val other=sItems.getJSONObject(i)
                val predicted=expected(e);val control=expected(other)
                val sample=patch(linear,tagged.width,e)
                val actualControl=patch(controlLinear,tagged.width,other)
                for(c in 0..2){
                    oracle+=abs(sample[c]-predicted[c])
                    matched+=abs(predicted[c]-control[c]);actualMatched+=abs(sample[c]-actualControl[c]);count++
                }
            }
            assertTrue("independent actual decoded ECI oracle",oracle/count<.006)
            assertTrue("the real photo conversions preserve the same authored SDR colors",matched/count<.01)
            assertTrue("same actual photo rendered from both standard SDR encodings",actualMatched/count<.01)
            println("eci-real-photo ${tagged.width}x${tagged.height} patches=${items.length()} android-oracle-mae=${oracle/count} color-matched-control-mae=${matched/count} actual-normal-entry-paired-mae=${actualMatched/count}")
            assertEquals(ref.getString("sha256"),digest(eci));assertEquals(sRef.getString("sha256"),digest(srgb))
        }finally{tagged.recycle()}
    }

    @Test fun aProfileNameCannotAuthorizeAnUnknownMatrixOrTransferOrHdr(){
        val (file,_)=fixture("eci-tiles.jpg")
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,opts)
        val real=requireNotNull(opts.outColorSpace as? ColorSpace.Rgb)
        val wrongGamma=ColorSpace.Rgb("eciRGB v2",real.primaries,real.whitePoint,2.2)
        val wrongPrimaries=ColorSpace.Rgb("eciRGB v2",floatArrayOf(.63f,.33f,.21f,.71f,.14f,.08f),
            real.whitePoint,requireNotNull(real.transferParameters))
        for(space in listOf(wrongGamma,wrongPrimaries)){
            assertFalse(space.isWideGamut)
            assertNull(BitmapInputProfile.table(space,allowAdobeEquivalent=false,allowEciEquivalent=true))
        }
        assertNull(BitmapInputProfile.table(ColorSpace.get(ColorSpace.Named.SRGB),allowEciEquivalent=true))
        assertNull(BitmapInputProfile.table(ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB),allowEciEquivalent=true))
        for(name in listOf(ColorSpace.Named.DISPLAY_P3,ColorSpace.Named.ADOBE_RGB,
            ColorSpace.Named.PRO_PHOTO_RGB,ColorSpace.Named.DCI_P3,ColorSpace.Named.BT2020)){
            val space=ColorSpace.get(name)
            assertArrayEquals(BitmapInputProfile.table(space),BitmapInputProfile.table(space,allowEciEquivalent=true),0f)
        }
        val base=BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=real})
        val gain=Bitmap.createBitmap(4,3,Bitmap.Config.ARGB_8888,false)
        try{
            gain.eraseColor(0xffdddddd.toInt())
            val gm=Gainmap(gain)
            gm.setRatioMin(1f,1f,1f);gm.setRatioMax(4f,4f,4f)
            gm.setGamma(1f,1f,1f);gm.setEpsilonSdr(0f,0f,0f);gm.setEpsilonHdr(0f,0f,0f)
            gm.displayRatioForFullHdr=4f;gm.minDisplayRatioForHdrTransition=1f
            base.gainmap=gm
            assertNull(tryExtractGainMap(base))
            assertFalse(tryOpaqueWideBands(base,3,{false},allowEciEquivalent=true){_,_,_->error("HDR entered SDR native path")})
            val t=DecodeTimings()
            val before=bitmapToLinearProPhoto(base,allowEciEquivalent=false).use(::actual)
            val after=bitmapToLinearProPhoto(base,timings=t,allowEciEquivalent=true).use(::actual)
            assertArrayEquals(before,after,0f)
            assertEquals(JpegHdrInputEvidence.UNSUPPORTED_GAIN_MAP,t.jpegHdrEvidence)
        }finally{base.gainmap=null;base.recycle();gain.recycle()}
    }

    @Test fun ordinaryStandardP3AdobeAndSrgbFilesRemainBitIdenticalToThePriorPolicy(){
        val ctx=RuntimeEnvironment.getApplication()
        for(name in listOf(ColorSpace.Named.SRGB,ColorSpace.Named.DISPLAY_P3,ColorSpace.Named.ADOBE_RGB)){
            val file=File.createTempFile("icc-control-",".jpg",ctx.cacheDir)
            val bitmap=Bitmap.createBitmap(257,129,Bitmap.Config.ARGB_8888,false,ColorSpace.get(name))
            try{
                val data=ByteBuffer.allocate(bitmap.byteCount)
                repeat(bitmap.height){y->
                    repeat(bitmap.width){x->
                        data.put(((x*7+y*3) and 255).toByte()).put(((x*11+y*13) and 255).toByte())
                            .put(((x*19+y*23) and 255).toByte()).put(255.toByte())
                    }
                    repeat(bitmap.rowBytes-bitmap.width*4){data.put(0)}
                }
                data.rewind();bitmap.copyPixelsFromBuffer(data)
                assertTrue(file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,100,it)})
                val sha=digest(file)
                val timing=DecodeTimings()
                val new=decodeToLinearProPhoto(ctx,Uri.fromFile(file),640,timings=timing).use(::actual)
                assertArrayEquals(decodeViaPlatform(ctx,Uri.fromFile(file),640).use(::actual),new,0f)
                assertEquals(257*129*3,new.size)
                assertEquals(sha,digest(file))
                assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,timing.jpegHdrEvidence)
                if(name!=ColorSpace.Named.SRGB)assertTrue(timing.preservedWideGamut)
                println("unchanged actual $name JPEG ${new.size} FP32 values/profile=${timing.bitmapProfileId}")
            }finally{bitmap.recycle();file.delete()}
        }
    }

    private fun request(file:File,kind:SourceKind=SourceKind.PHOTO,camera:Boolean=false)=
        SourceDecodeRequest(RuntimeEnvironment.getApplication(),Uri.fromFile(file),kind,false,
            WhiteBalance.AS_SHOT,6500f,0f,SourceRotation.NONE,0f,0f,false,"kodak_portra_400",
            jpegBaseOnly=camera,cameraJpegPixelLimit=if(camera)12_000_000L else null)
    private fun proxyRequest(r:SourceDecodeRequest) = DecodedSourceCache.Request(
        r.uri.toString(),r.kind.name,false,r.rawWhiteBalance,r.rawTemperature,r.rawTint,0f,0f,"",0,640)
    private fun oldProxyKey(r: DecodedSourceCache.Request, source:String, app:String):String {
        val canonical=buildString {
            appendLine("format=4");appendLine(app);appendLine(source)
            appendLine("uri=${r.uri}");appendLine("kind=${r.kind}")
            appendLine("wb=${r.whiteBalance.name}");appendLine("temp=${r.temperature.toRawBits()}")
            appendLine("tint=${r.tint.toRawBits()}");appendLine("ctemp=${r.creativeTemp.toRawBits()}")
            appendLine("ctint=${r.creativeTint.toRawBits()}");appendLine("film=${r.filmBalance}")
            appendLine("rot=${r.rotationDegrees}");appendLine("edge=${r.maxEdge}")
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    // The default Robolectric Linux fstat shadow has no actual inode/size.
    // This one method uses the project's real-open-FD shadow and a read-only
    // file-backed provider; production still refuses unidentified providers.
    @Config(shadows=[ActualFixtureFstatShadow::class])
    @Test fun oldClippedProxyAndExportIdentityCannotAliasNewJpegButRawIdentityIsUnchanged()=runBlocking{
        val (file,entry)=fixture("eci-tiles.jpg")
        val ctx=RuntimeEnvironment.getApplication()
        val authority="eci-fd-fixture"
        val uri=Uri.parse("content://$authority/source")
        val opens=AtomicInteger()
        val provider=object:ContentProvider(){
            override fun onCreate()=true
            override fun getType(uri:Uri)="image/jpeg"
            override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
                val cols=projection?:arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
                return MatrixCursor(cols).apply{addRow(Array<Any?>(cols.size){i->when(cols[i]){
                    OpenableColumns.DISPLAY_NAME->file.name;OpenableColumns.SIZE->file.length();else->null
                }})}
            }
            override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
                if(mode!="r")throw FileNotFoundException("read-only fixture")
                opens.incrementAndGet()
                return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).also{
                    ActualFixtureFstatShadow.register(it)
                }
            }
            override fun insert(uri:Uri,values:ContentValues?):Uri?=error("read-only fixture")
            override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=error("read-only fixture")
            override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=error("read-only fixture")
        }
        provider.attachInfo(ctx,ProviderInfo().apply{this.authority=authority})
        ShadowContentResolver.registerProviderInternal(authority,provider)
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri){file.inputStream()}
        assertEquals(digest(file) to file.length(),SourceDigests.of(ctx,uri))
        assertTrue(opens.get()>=2)
        val photo=request(file).copy(uri=uri);val raw=photo.copy(kind=SourceKind.RAW)
        val pk=proxyRequest(photo);val rk=proxyRequest(raw)
        val info=ctx.packageManager.getPackageInfo(ctx.packageName,0)
        val app="app=${info.longVersionCode}@${info.lastUpdateTime}/api${Build.VERSION.SDK_INT}"
        val source="bytes=${file.length()};sha256=${digest(file)}"
        val legacy=oldProxyKey(pk,source,app)
        assertEquals(oldProxyKey(rk,source,app),ProxyDiskCache.cacheKey(rk,source,app))
        val newKey=requireNotNull(ProxyDiskCache.keyFor(ctx,requireNotNull(photo.uri),pk))
        assertEquals(ProxyDiskCache.cacheKey(pk,source,app),newKey)
        assertNotEquals(legacy,newKey)
        val oldExport="kind=RAW;rot=NONE;rawWb=AS_SHOT;rawTemp=6500.0;rawTint=0.0;temp=0.0;tint=0.0;balance=false;film=kodak_portra_400"
        assertEquals(oldExport,decodeIdentityOf(raw))
        assertEquals(oldExport.replace("kind=RAW","kind=PHOTO")+";photoIcc=sdr-icc-v2",decodeIdentityOf(photo))
        decodeViaPlatform(ctx,requireNotNull(photo.uri),640).use{before->
            ProxyDiskCache.write(ctx,legacy,before,false,JpegHdrInputEvidence.NO_GAIN_MAP)
        }
        assertNotNull(ProxyDiskCache.read(ctx,legacy)?.also{it.image.close()})
        val first=decodeSourceRequestDiskCached(photo,pk,640,Dispatchers.Default)
        val fresh=first.image.use(::actual)
        assertFalse(first.persistentProxyHit)
        val second=decodeSourceRequestDiskCached(photo,pk,640,Dispatchers.Default)
        assertTrue(second.persistentProxyHit)
        assertArrayEquals(fresh,second.image.use(::actual),0f)
        assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,second.jpegHdrEvidence)
        println("actual full-hash/real-fstat cache: legacy key distinct, raw key unchanged, fresh->warm frame equality=${fresh.size}, descriptor probes=${opens.get()}")
        assertEquals(entry.getString("sha256"),digest(file))
    }

    @Test fun actualImportedJpegReachesTheSharedPhysicalFilmEngineWithPreservedColor()=runBlocking{
        val assets=System.getenv("ARGENTROOM_ECI_ENGINE_ASSETS")
        if(System.getenv("ARGENTROOM_ECI_REQUIRED")=="1")require(!assets.isNullOrBlank())
        assumeTrue("real production host JNI requested",!assets.isNullOrBlank())
        val (tiles,entry)=fixture("eci-tiles.jpg")
        val (eci,realEntry)=fixture("real-eci.jpg")
        val (srgb,srgbEntry)=fixture("real-srgb.jpg")
        val new=decodeSourceRequest(request(tiles),640,Dispatchers.Default)
        val camera=decodeSourceRequest(request(tiles,camera=true),640,Dispatchers.Default)
        val realEci=decodeSourceRequest(request(eci),640,Dispatchers.Default)
        val realSrgb=decodeSourceRequest(request(srgb),640,Dispatchers.Default)
        val old=decodeViaPlatform(RuntimeEnvironment.getApplication(),Uri.fromFile(tiles),640)
        val state=ParamsState().apply{
            filmProfile="kodak_portra_400";printProfile="kodak_portra_endura"
            scanFilm=false;digitalIntermediate=false;autoExposure=false
            grainActive=false;halationActive=false;glareActive=false;couplersActive=false
            scanLensBlur=0f;scanUnsharpMask=0f to 0f;extendedDynamicRange=false
            outputColorSpace=EngineColorSpace.SRGB;savingCctfEncoding=true
        }
        fun params(fast:Boolean):SpektraParams=state.toParams(previewMaxSizeOverride=640).let{
            it.copy(settings=it.settings.copy(fastRender=fast,gpuPreview=false,gpuExport=false,
                useEnlargerLut=false,useScannerLut=false,fastExportNoise=false))}
        try{
            assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,new.jpegHdrEvidence)
            assertArrayEquals(actual(new.image),actual(camera.image),0f)
            SpektraEngine(requireNotNull(assets)).use{engine->
                fun render(input:LinearImage,p:SpektraParams):FloatArray=engine.simulate(input,p).use{result->
                    assertEquals(input.width,result.width);assertEquals(input.height,result.height)
                    result.acquireDataLease().use{lease->
                        val f=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                        FloatArray(f.remaining()).also{v->f.get(v);result.reportOutcome(AppRenderOutcome.CONSUMED)}
                    }.also{assertTrue(it.all{v->v.isFinite()})}
                }
                val before=render(old,params(false))
                val after=render(new.image,params(false))
                assertArrayEquals(after,render(camera.image,params(false)),0f)
                val chart=entry.getJSONArray("samples")
                val first=patch(before,old.width,chart.getJSONObject(0))
                val last=patch(before,old.width,chart.getJSONObject(5))
                val newFirst=patch(after,new.image.width,chart.getJSONObject(0))
                val newLast=patch(after,new.image.width,chart.getJSONObject(5))
                val oldDistance=(0..2).sumOf{abs(first[it]-last[it]).toDouble()}
                val newDistance=(0..2).sumOf{abs(newFirst[it]-newLast[it]).toDouble()}
                // The legacy input clipped all six patches, so no color
                // response could separate them. Real physical development
                // must now retain the measured distinction.
                assertTrue("Portra/Endura actual separation after ingress",newDistance>oldDistance+.005)
                val fast=render(new.image,params(true))
                val fastError=after.indices.sumOf{abs(after[it]-fast[it]).toDouble()}/after.size
                val a=render(realEci.image,params(false));val b=render(realSrgb.image,params(false))
                val points=realEntry.getJSONArray("samples")
                var difference=0.0
                for(i in 0 until points.length()){
                    val point=points.getJSONObject(i)
                    val x=patch(a,realEci.image.width,point);val y=patch(b,realSrgb.image.width,point)
                    difference+=(0..2).sumOf{abs(x[it]-y[it]).toDouble()}
                }
                val pairedError=difference/(points.length()*3)
                assertTrue("same real photo & film on both valid SDR encodings",pairedError<.02)
                println("actual Portra400/Endura CPU Exact chart patch separation old=$oldDistance new=$newDistance; same-camera-gallery exact bits=${after.size}; Fast-vs-Exact MAE=$fastError; real eci/sRGB film patch MAE=$pairedError")
            }
        }finally{listOf(new.image,camera.image,realEci.image,realSrgb.image,old).forEach{it.close()}}
        assertEquals(entry.getString("sha256"),digest(tiles))
        assertEquals(realEntry.getString("sha256"),digest(eci));assertEquals(srgbEntry.getString("sha256"),digest(srgb))
    }
}

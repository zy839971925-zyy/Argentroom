// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.argentroom.app.camera.*
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.editor.prepareIncomingImage
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SpektraEngine
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/** Real photo bytes -> production import and recipe store -> cache/reopen ->
 * actual Kotlin/JNI CPU optical engine -> production JPEG MediaStore writer.
 * The file-backed providers emulate Android storage only, not optical results.
 * Renderer is the actual host build of Android's spektra_jni.cpp and C++ list;
 * Android Bitmap JNI hardware ingress and phone performance remain untested. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],shadows=[ActualFixtureFstatShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActualGalleryJpegRoundTripTest {
    private fun sha(file:File)=sha(ByteBuffer.wrap(file.readBytes()))
    private fun sha(data:ByteBuffer):String{
        val digest=MessageDigest.getInstance("SHA-256");digest.update(data.duplicate())
        return digest.digest().joinToString(""){"%02x".format(it)}
    }
    private fun request(ctx:Application,uri:Uri,s:ParamsState,rotation:SourceRotation)=
        SourceDecodeRequest(ctx,uri,SourceKind.PHOTO,false,s.rawWhiteBalance,s.rawTemperature,s.rawTint,
            rotation,s.creativeWbTemp,s.creativeWbTint,s.balanceToFilmStock,s.filmProfile,
            straightenDegrees=s.straightenDegrees,jpegBaseOnly=s.cameraJpegBaseOnly)
    private fun cacheRequest(r:SourceDecodeRequest,edge:Int)=DecodedSourceCache.Request(
        r.uri.toString(),r.kind.name,r.authorizationRequired,r.rawWhiteBalance,r.rawTemperature,r.rawTint,
        r.creativeTemp,r.creativeTint,r.filmProfile.takeIf{r.balanceToFilmStock}.orEmpty(),r.rotation.degrees,edge,
        straightenDegrees=r.straightenDegrees,jpegBaseOnly=r.jpegBaseOnly)
    private fun <T:ContentProvider> attach(ctx:Application,authority:String,p:T):T{
        p.attachInfo(ctx,ProviderInfo().apply{this.authority=authority})
        ShadowContentResolver.registerProviderInternal(authority,p);return p
    }

    @Test fun twoActualOrdinaryJpegsImportReopenAndPublishWithRealOpticalEngine()=runBlocking {
        val folder=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        val assets=System.getenv("ARGENTROOM_JPEG_HOST_ENGINE_ASSETS")
        assumeTrue("real fixtures and actual native host JNI not requested",folder!=null&&assets!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val records=listOf(
            Triple("indoor-0006.jpg","b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137","fujifilm_velvia_100"),
            Triple("scene-0043.jpg","2b5a500bcd7d37ec9d20e748eb9f824116d77d6e9ae79c2c17eae3dacf689c0a","kodak_portra_400"),
        )
        SpektraEngine(checkNotNull(assets)).use{engine->
            val profiles=engine.listProfiles()
            for((index,record) in records.withIndex()){
                val (name,expectedSha,film)=record;val file=File(checkNotNull(folder),name)
                assertEquals(expectedSha,sha(file));assertTrue(film in profiles)
                val authority="jpeg-fixture-$index";val source=Uri.parse("content://$authority/photo")
                val provider=attach(ctx,authority,Original(file))
                val streams=AtomicInteger()
                shadowOf(ctx.contentResolver).registerInputStreamSupplier(source){streams.incrementAndGet();file.inputStream()}
                val imported=prepareIncomingImage(ctx,source,preferOriginal=true){true}
                assertEquals(source,imported.source);assertEquals(SourceFileKind.PHOTO,imported.metadata.kind)
                assertFalse(imported.copied||imported.copyFailed)
                val sourceKey=checkNotNull(Recipes.keyFor(source))
                val state=ParamsState().apply{
                    filmProfile=film;scanFilm=index==0;crop=false;cameraJpegBaseOnly=false;outputColorSpace=ColorSpace.SRGB
                    grainActive=false;creativeWbTemp=18f;creativeWbTint=-9f;balanceToFilmStock=false
                    exposureCompensationEv=.25f
                }
                val rotation=if(index==0)SourceRotation.CW90 else SourceRotation.NONE
                val recipeJson=Presets.toJsonString(state)
                assertTrue(Recipes.saveJson(ctx,sourceKey,recipeJson,name,rotation.degrees))
                val edge=1024
                val r=request(ctx,source,state,rotation);val k=cacheRequest(r,edge)
                ctx.contentResolver.openFileDescriptor(source,"r")!!.use{fd->
                    val observed=android.system.Os.fstat(fd.fileDescriptor)
                    assertTrue(observed.st_dev!=0L&&observed.st_ino!=0L)
                    assertEquals(file.length(),observed.st_size)
                }
                val cacheKey=checkNotNull(ProxyDiskCache.keyFor(ctx,source,k))
                // Unique source URI and a fresh run; no hidden pre-fixture cache.
                assertNull(ProxyDiskCache.read(ctx,cacheKey))
                val coldStreams=streams.get();val coldFds=provider.opens.get()
                val coldStart=System.nanoTime()
                val cold=decodeSourceRequestDiskCached(r,k,edge,Dispatchers.Default)
                val coldMs=(System.nanoTime()-coldStart)/1_000_000
                val firstInputStreams=streams.get()-coldStreams;val firstFds=provider.opens.get()-coldFds
                assertFalse(cold.persistentProxyHit)
                // Arbitrary provider: two complete identity reads, plus
                // actual EXIF/bounds/pixel decode streams.
                assertTrue(firstInputStreams>=5)
                val (decodedSha,renderedSha,previewMillis)=cold.image.use{linear->
                    assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,cold.jpegHdrEvidence)
                    assertFalse(cold.usedPlatformFallback||cold.memoryDegraded)
                    val sourceDigest=linear.acquireDataLease().use{sha(it.data)}
                    val t=System.nanoTime()
                    val previewDigest=engine.simulatePreview(linear,state.toParams(previewMaxSizeOverride=edge)).use{result->
                        result.acquireDataLease().use{sha(it.data)}
                    }
                    Triple(sourceDigest,previewDigest,(System.nanoTime()-t)/1_000_000)
                }
                assertNotNull(ProxyDiskCache.read(ctx,cacheKey)?.also{it.image.close()})
                // Fresh state from the same real on-disk recipe, and no live in-memory proxy.
                val reopened=ParamsState()
                val read=Recipes.loadResult(ctx,sourceKey,reopened)
                assertEquals(RecipeLoadResult.Loaded(rotation),read)
                assertEquals(recipeJson,Presets.toJsonString(reopened))
                val restoredRequest=request(ctx,source,reopened,rotation)
                assertEquals(k,cacheRequest(restoredRequest,edge))
                val warmStreams=streams.get();val warmFds=provider.opens.get()
                val warmStart=System.nanoTime()
                val warm=decodeSourceRequestDiskCached(restoredRequest,k,edge,Dispatchers.Default)
                val warmMs=(System.nanoTime()-warmStart)/1_000_000
                val warmInputStreams=streams.get()-warmStreams;val warmFdCount=provider.opens.get()-warmFds
                assertTrue("actual validated disk proxy hit",warm.persistentProxyHit)
                // This unversioned external provider must be hashed before
                // and after the hit. No separate EXIF, bounds or pixel
                // decoder is invoked. Do not count hashes as codec work.
                assertEquals("only two identity reads on disk proxy hit",2,warmInputStreams)
                assertEquals(JpegHdrInputEvidence.NO_GAIN_MAP,warm.jpegHdrEvidence)
                var warmPreviewMs=0L
                warm.image.use{linear->
                    assertEquals(decodedSha,linear.acquireDataLease().use{sha(it.data)})
                    val begin=System.nanoTime()
                    engine.simulatePreview(linear,reopened.toParams(previewMaxSizeOverride=edge)).use{result->
                        assertEquals(renderedSha,result.acquireDataLease().use{sha(it.data)})
                    }
                    warmPreviewMs=(System.nanoTime()-begin)/1_000_000
                }
                assertEquals(expectedSha,sha(file))
                val row=File(ctx.cacheDir,"ordinary-roundtrip-$index.jpg")
                val gallery=attach(ctx,MediaStore.AUTHORITY,Gallery(row,100L+index))
                shadowOf(ctx.contentResolver).apply{
                    registerOutputStreamSupplier(gallery.uri){row.outputStream()}
                    registerInputStreamSupplier(gallery.uri){row.inputStream()}
                }
                val listed=resolveBatchSources(ctx,listOf(source)).single()
                assertEquals(SourceKind.PHOTO,listed.kind);assertEquals(source,listed.uri)
                var decodedWidth=0;var decodedHeight=0
                var stageBytes=0L;var stageSha:String?=null;var reserved:Uri?=null
                var encodedGeometry:com.argentroom.app.camera.CaptureExtent?=null
                val exportSource=listed.copy(
                    onDecodedGeometry={decodedWidth=it.decoded.width;decodedHeight=it.decoded.height},
                    onPrepared={bytes,digest->stageBytes=bytes;stageSha=digest},
                    onReserved={reserved=it},onEncodedGeometry={encodedGeometry=it})
                val exportStart=System.currentTimeMillis()
                val exportStreams=streams.get()
                val outcome=runBatchExport(ctx,engine,listOf(exportSource),
                    BatchEditSource.OwnEdits{ownEditFor(Recipes.peek(ctx,sourceKey),profiles){_,_->}},
                    ExportOptions(ExportFormat.JPEG,95,ExportSize.FULL,0,"roundtrip-$index",renderMode=ExportRenderMode.EXACT),
                    false,exportStart,BatchExportProgress(index.toLong()+1,1,0,0,null,false),
                    fastNoiseOverride=false)
                val diagnostic=org.robolectric.shadows.ShadowLog.getLogsForTag("Spektra").takeLast(35).joinToString("\n")
                assertTrue("$outcome staged=$stageBytes reserved=$reserved inserts=${gallery.inserts} publishes=${gallery.publishes} deletes=${gallery.deletes} queries=${gallery.queries}\n$diagnostic",
                    outcome is ExportTerminalOutcome.Success)
                assertEquals(1,gallery.inserts);assertEquals(1,gallery.publishes);assertEquals(0,gallery.deletes)
                assertEquals(gallery.uri,reserved)
                assertEquals(gallery.uri.toString(),(outcome as ExportTerminalOutcome.Success).publishedUri)
                assertEquals(row.length(),stageBytes);assertEquals(sha(row),stageSha)
                assertEquals(com.argentroom.app.camera.CaptureExtent(4048,3036),encodedGeometry)
                assertEquals(4048,decodedWidth);assertEquals(3036,decodedHeight)
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeFile(row.absolutePath,bounds)
                assertEquals(4048,bounds.outWidth);assertEquals(3036,bounds.outHeight)
                assertEquals(expectedSha,sha(file));assertNotEquals(expectedSha,sha(row))
                assertEquals(recipeJson,Presets.toJsonString(ParamsState().also{assertTrue(Recipes.load(ctx,sourceKey,it))}))
                val line="ACTUAL_JPEG_ROUNDTRIP $name source_sha=$expectedSha film=$film cold_ms=$coldMs cold_input_streams=$firstInputStreams cold_fds=$firstFds warm_ms=$warmMs warm_input_streams=$warmInputStreams warm_pixel_decoder_streams=0 warm_fds=$warmFdCount native_preview_cold_ms=$previewMillis native_preview_warm_ms=$warmPreviewMs full_export_ms=${System.currentTimeMillis()-exportStart} export_source_streams=${streams.get()-exportStreams} decoded_sha=$decodedSha preview_sha=$renderedSha exported_sha=${sha(row)} output_bytes=${row.length()} geometry=${bounds.outWidth}x${bounds.outHeight}"
                println(line)
                System.getenv("ARGENTROOM_JPEG_SOURCE_EVIDENCE")?.let{File(it).appendText(line+"\n")}
            }
        }
    }

    @Test fun actualRenderedCameraExposureReceiptObservesTheFrozenNativeParametersOnly()=runBlocking{
        val assets=System.getenv("ARGENTROOM_JPEG_HOST_ENGINE_ASSETS")
        if(System.getenv("ARGENTROOM_METER_RECEIPT_PROOF")!="1")
            assumeTrue("actual native host JNI not requested",assets!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val edgeProof = System.getenv("ARGENTROOM_EXPORT_EDGE_PROOF") == "1"
        if (edgeProof) com.argentroom.app.diagnostics.DiagLog.init(ctx)
        var lastEdgeRenderId: String? = null
        val deepCrop=System.getenv("ARGENTROOM_METER_CROP_INTEGRATION")=="1"
        val file=File(ctx.cacheDir,"meter-capture-fixture.jpg")
        val bitmap=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        // Real JPEG codec input of a generated bright-window/dark-subject scene.
        bitmap.setPixels(IntArray(320*240){i->
            val x=i%320;val y=i/320
            val v=if(x>210&&y<150)225+(x+y)%25 else 26+(x/6+y/7)%28
            Color.rgb(v,v,v)
        },0,320,0,0,320,240)
        file.outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,96,it))}
        bitmap.recycle()
        val sourceSha=sha(file)
        val uri=Uri.parse("content://meter-native-proof/photo")
        attach(ctx,"meter-native-proof",Original(file))
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri){file.inputStream()}
        val settings=CameraShotSettings("fujifilm_velvia_100","kodak_2383",ColourIntent.CLASSIC,
            ColorSpace.SRGB,95,FrameSpec.NONE,false,false,false)
        SpektraEngine(requireNotNull(assets)).use{engine->
            val profiles=engine.listProfiles()
            val outputs=ArrayList<String>()
            val modes=listOf(SpCameraMetering.ADAPTIVE_MATRIX,SpCameraMetering.SPOT_POINT,
                SpCameraMetering.CENTER_WEIGHTED,SpCameraMetering.OFF,SpCameraMetering.ADAPTIVE_MATRIX)
            for((index,mode) in modes.withIndex()){
                val observe=index!=4 // identical first measurement, no receipt observer
                val photo=File(ctx.cacheDir,"meter-proof-$index.jpg")
                val gallery=attach(ctx,MediaStore.AUTHORITY,Gallery(photo,200L+index))
                shadowOf(ctx.contentResolver).apply{
                    registerOutputStreamSupplier(gallery.uri){photo.outputStream()}
                    registerInputStreamSupplier(gallery.uri){photo.inputStream()}
                }
                val facts=CameraAttemptFacts(CaptureActualInput.JPEG,CaptureFallback.NONE)
                var anchor:ExposureMeterAnchor?=null
                var receipt:CameraCaptureReport?=null
                val shotTrace=if(index==4)"invalid-test-source-name" else
                    String.format(java.util.Locale.ROOT,"%016x",index+1)
                val src=BatchExportSource(uri,file.name,SourceKind.PHOTO,
                    cameraShotTrace=if(edgeProof)shotTrace else null,
                    onSourceDecoded={state,image->
                        anchor=when(mode){
                            SpCameraMetering.ADAPTIVE_MATRIX->{
                                val p=state.toParams()
                                val measured=engine.meterExposureEv(image,p)
                                if(deepCrop) assertEquals(engine.meterExposureEv(image,p.copy(io=p.io.copy(crop=false))),measured,0.0)
                                ExposureMeterAnchor("adaptive_matrix",measured.toFloat())
                            }
                            SpCameraMetering.SPOT_POINT->{
                                val box=if(deepCrop)engineCropBox(image.width,image.height,state.cropCenter,state.cropSize)
                                    else CropBox(0,0,image.width,image.height)
                                checkNotNull(measureLinearPoint(image,MeteringRegion(box.x0,box.y0,box.width,box.height),.20f,.70f,0))
                            }
                            else->null
                        }
                        state.meteringAnchor=anchor
                        if(mode==SpCameraMetering.SPOT_POINT) state.autoExposureMethod="spot_point"
                    },
                    onDecodedGeometry={facts.decoded=it},
                    onRenderGeometry={facts.rendered=it},
                    onEncodedGeometry={facts.encoded=it},
                    onCaptureDevelopExposure=if(observe)facts::observeDevelopExposure else null,
                    onPrepared={_,_->receipt=checkNotNull(facts.report(settings,file))})
                val result=runBatchExport(ctx,engine,listOf(src),
                    BatchEditSource.OwnEdits{ownEditFor(null,profiles){state,_->
                        state.filmProfile="fujifilm_velvia_100";state.scanFilm=true;state.crop=deepCrop
                        if(deepCrop){state.cropCenter=.5f to .5f;state.cropSize=.4f to .3f}
                        state.outputColorSpace=ColorSpace.SRGB
                        state.grainActive=false;state.halationActive=false
                        state.autoExposure=mode.method!=null
                        state.autoExposureMethod=if(mode==SpCameraMetering.SPOT_POINT)"center_weighted" else mode.method?:"center_weighted"
                        state.exposureCompensationEv=.75f
                    }},
                    ExportOptions(ExportFormat.JPEG,95,ExportSize.FULL,0,"meter-proof-$index",
                        renderMode=ExportRenderMode.EXACT),false,System.currentTimeMillis(),
                    BatchExportProgress(2700L+index,1,0,0,null,false),fastNoiseOverride=false)
                assertTrue(result.toString(),result is ExportTerminalOutcome.Success)
                if (edgeProof) {
                    // This is the actual camera/batch renderer, not an editor or
                    // mocked counter. Await asynchronous local log publication.
                    val deadline = System.nanoTime() + 5_000_000_000L
                    var records = emptyList<String>()
                    while (System.nanoTime() < deadline) {
                        val log = com.argentroom.app.diagnostics.DiagLog.read(ctx,128*1024)
                        val route = Regex("""export-route trace=(\d+) render=(\d+) kind=batch""").findAll(log).lastOrNull()
                        if (route != null && route.groupValues[1] != lastEdgeRenderId) {
                            val id = route.groupValues[1]
                            val renderId=route.groupValues[2]
                            records = log.lines().filter { it.contains("trace=$id ") }
                            if (records.any { it.contains("export-batch-timeline trace=$id ") } &&
                                (index==4 || records.any{it.contains("export-camera-publication trace=$id ")})) {
                                assertTrue(id.toLong() > 0L)
                                assertTrue(renderId.toLong() > 0L)
                                assertTrue(records.any { it.contains("export-batch-engine trace=$id render=$renderId ms ") })
                                assertTrue(records.any { it.contains("format=JPEG") && it.contains("kind=batch") })
                                for (stage in ExportEdgeEvidence.Stage.entries) {
                                    assertEquals("actual render $id $stage",1,records.count {
                                        it.contains("stage=$stage ") && !it.contains("unavailable")
                                    })
                                }
                                assertTrue(records.any { it.contains("encoded=320x240") &&
                                    it.contains("published=true") } || deepCrop && records.any {
                                    it.contains("encoded=128x96")&&it.contains("published=true")
                                })
                                assertTrue(records.none { it.contains("meter-capture-fixture") ||
                                    it.contains("content://") || it.contains("sha=") ||
                                    it.contains("invalid-test-source-name") })
                                val associations=records.filter{it.contains("export-camera-publication ")}
                                if(index==4)assertTrue(associations.isEmpty())
                                else assertEquals(1,associations.count{
                                    it.contains("trace=$id render=$renderId shot=$shotTrace published=true")})
                                lastEdgeRenderId = id
                                break
                            }
                        }
                        Thread.sleep(20)
                    }
                    assertTrue("actual encoded export diagnostics did not complete",
                        records.any { it.contains("export-encoded") && it.contains("published=true") } &&
                            records.any { it.contains("export-batch-timeline") })
                    println("EDGE_BATCH_NATIVE_PROOF " + records.joinToString("\nEDGE_BATCH_NATIVE_PROOF "))
                }
                assertEquals(1,gallery.inserts);assertEquals(1,gallery.publishes);assertEquals(0,gallery.deletes)
                val record=checkNotNull(receipt)
                assertEquals(if(deepCrop)CaptureExtent(128,96)else CaptureExtent(320,240),record.encoded)
                val observed=record.developExposure
                if(observe){
                    assertEquals(CaptureDevelopExposure(mode,.75f,anchor),observed)
                    assertEquals(record,CameraCaptureReport.read(record.json()))
                }else assertNull(observed)
                if(mode==SpCameraMetering.SPOT_POINT){
                    assertNotNull(anchor);assertTrue(anchor!!.ev>0f)
                    assertEquals(if(deepCrop)121.5f/320 else .20f,anchor!!.x!!,.005f)
                    assertEquals(if(deepCrop)139.5f/240 else .70f,anchor!!.y!!,.005f)
                }
                if(mode==SpCameraMetering.ADAPTIVE_MATRIX)assertNotNull(anchor)
                val decoded=checkNotNull(BitmapFactory.decodeFile(photo.absolutePath))
                try{
                    val pixels=IntArray(decoded.width*decoded.height)
                    decoded.getPixels(pixels,0,decoded.width,0,0,decoded.width,decoded.height)
                    val b=ByteBuffer.allocate(pixels.size*4);pixels.forEach{b.putInt(it)};b.flip()
                    outputs+=sha(b)
                }finally{decoded.recycle()}
                assertEquals(sourceSha,sha(file))
                println("DEVELOP_RECEIPT mode=${mode.name} recorded=$observe filmEV=.75 frozen=${anchor?.ev} point=${anchor?.x},${anchor?.y} pixels_sha=${outputs.last()}")
            }
            // A duplicate exact recipe without the passive observer must
            // produce the same encoded photo pixels; spot and classic are
            // separate routes, not assumed equivalent to a matrix.
            assertEquals(outputs.first(),outputs.last())
        }
    }

    @Test fun overBudgetSparseProxyRejectsBeforeAnyNativeAllocation(){
        val ctx=RuntimeEnvironment.getApplication()
        val dir=File(ctx.cacheDir,"proxy-cache-v1").apply{mkdirs()}
        val key="e".repeat(64);val suspect=File(dir,"$key.bin")
        try{
            val header=ProxyHeader(8192,8192,"ProPhoto RGB",false)
            val encoded=header.encode()
            java.io.RandomAccessFile(suspect,"rw").use{file->
                while(encoded.hasRemaining())file.channel.write(encoded)
                // The OS creates a sparse synthetic file, not an enormous
                // buffer; the cache must reject its dimensions before allocation.
                file.setLength(encoded.capacity()+header.payloadBytes())
            }
            assertTrue(suspect.length()>ProxyDiskCache.MAX_TOTAL_BYTES)
            assertNull(ProxyDiskCache.read(ctx,key));assertFalse(suspect.exists())
        }finally{suspect.delete()}
    }

    @Test fun sameLengthAndMtimeDifferentJpegBodyCannotReuseOldProxy()=runBlocking{
        val folder=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        assumeTrue("real licensed fixture not requested",folder!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val original=File(checkNotNull(folder),"indoor-0006.jpg").readBytes()
        assertEquals("b115870ca7b9b9607c1b5266fea4e3f29e3cceefb9ed6833cd48bfa2ddee8137",sha(ByteBuffer.wrap(original)))
        val updated=original.clone().apply{this[831053]=(this[831053].toInt() xor 4).toByte()}
        assertEquals("1907a52e62b0900d7cf859cb66f8397346924cd317ca38ed8b984f30ee9e78e5",sha(ByteBuffer.wrap(updated)))
        assertEquals(original.size,updated.size)
        assertArrayEquals(original.copyOfRange(0,65536),updated.copyOfRange(0,65536))
        assertArrayEquals(original.copyOfRange(original.size-65536,original.size),updated.copyOfRange(updated.size-65536,updated.size))
        val file=File.createTempFile("proxy-source-change",".jpg",ctx.cacheDir)
        val uri=Uri.parse("content://proxy-source-change/photo")
        try{
            file.writeBytes(original)
            val stamp=file.lastModified()
            attach(ctx,"proxy-source-change",Original(file))
            val streams=AtomicInteger()
            val swapDuringDecode=java.util.concurrent.atomic.AtomicBoolean(false)
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri){
                val n=streams.incrementAndGet()
                if(swapDuringDecode.get()&&n==2){
                    // Source fingerprint A was confirmed. A legitimate provider
                    // now exposes a different same-length revision while the
                    // application is opening the actual decoder input.
                    file.writeBytes(updated);check(file.setLastModified(stamp))
                }
                file.inputStream()
            }
            val state=ParamsState().apply{filmProfile="fujifilm_velvia_100";balanceToFilmStock=false}
            val r=request(ctx,uri,state,SourceRotation.NONE)
            val edge=1024
            val k=cacheRequest(r,edge)
            val before=checkNotNull(ProxyDiskCache.keyFor(ctx,uri,k))
            val old=decodeSourceRequestDiskCached(r,k,edge,Dispatchers.Default)
            assertFalse(old.persistentProxyHit)
            val oldPixels=old.image.use{im->im.acquireDataLease().use{sha(it.data)}}
            assertNotNull(ProxyDiskCache.read(ctx,before)?.also{it.image.close()})
            // The source changes only after the first identity read of a
            // real disk hit. The old buffered image must never be delivered.
            streams.set(0);swapDuringDecode.set(true)
            val staleHit=runCatching{decodeSourceRequestDiskCached(r,k,edge,Dispatchers.Default)}
            staleHit.getOrNull()?.image?.close()
            assertTrue("changed source at confirmed disk hit must not publish",staleHit.exceptionOrNull() is ExportSourceChangedException)
            assertEquals(sha(ByteBuffer.wrap(updated)),sha(file))
            swapDuringDecode.set(false)
            // Old file is still a valid cache of exactly the OLD bytes; it
            // cannot alias the updated photo under its new strong key.
            assertNotNull(ProxyDiskCache.read(ctx,before)?.also{it.image.close()})
            file.writeBytes(updated);assertTrue(file.setLastModified(stamp))
            assertEquals(stamp,file.lastModified())
            val after=checkNotNull(ProxyDiskCache.keyFor(ctx,uri,k))
            assertNotEquals(before,after)
            val newer=decodeSourceRequestDiskCached(r,k,edge,Dispatchers.Default)
            assertFalse(newer.persistentProxyHit)
            val newPixels=newer.image.use{im->im.acquireDataLease().use{sha(it.data)}}
            assertNotEquals(oldPixels,newPixels)
            val reopened=decodeSourceRequestDiskCached(r,k,edge,Dispatchers.Default)
            assertTrue(reopened.persistentProxyHit)
            reopened.image.use{im->assertEquals(newPixels,im.acquireDataLease().use{sha(it.data)})}
            assertEquals(ByteBuffer.wrap(updated).remaining().toLong(),file.length())
            assertEquals(sha(ByteBuffer.wrap(updated)),sha(file))
            // Force a genuinely uncached decode size, then replace the file
            // after the first identity read but before EXIF/pixel decoding.
            file.writeBytes(original);assertTrue(file.setLastModified(stamp))
            val k2=cacheRequest(r,768)
            val oldKey2=checkNotNull(ProxyDiskCache.keyFor(ctx,uri,k2))
            assertNull(ProxyDiskCache.read(ctx,oldKey2))
            streams.set(0);swapDuringDecode.set(true)
            val failed=runCatching{decodeSourceRequestDiskCached(r,k2,768,Dispatchers.Default)}
            failed.getOrNull()?.image?.close()
            assertTrue("changed source must not publish",failed.exceptionOrNull() is ExportSourceChangedException)
            assertEquals(sha(ByteBuffer.wrap(updated)),sha(file))
            assertNull(ProxyDiskCache.read(ctx,oldKey2))
            swapDuringDecode.set(false)
            val recovered=decodeSourceRequestDiskCached(r,k2,768,Dispatchers.Default)
            assertFalse(recovered.persistentProxyHit);recovered.image.close()
            val reused=decodeSourceRequestDiskCached(r,k2,768,Dispatchers.Default)
            assertTrue(reused.persistentProxyHit);reused.image.close()
            println("ACTUAL_PROXY_SOURCE_CHANGE $before -> $after oldPixels=$oldPixels newPixels=$newPixels")
        }finally{file.delete()}
    }

    @Test fun openEditorCannotFollowAReplacementBeforeZoomOrExport()=runBlocking{
        val folder=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        assumeTrue("real licensed fixture not requested",folder!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val bytes=File(checkNotNull(folder),"indoor-0006.jpg").readBytes()
        val updated=bytes.clone().apply{this[831053]=(this[831053].toInt() xor 4).toByte()}
        val expected=sha(ByteBuffer.wrap(bytes)) to bytes.size.toLong()
        val newer=sha(ByteBuffer.wrap(updated)) to updated.size.toLong()
        assertNotEquals(expected,newer)
        val file=File.createTempFile("editor-live-source",".jpg",ctx.cacheDir)
        val uri=Uri.parse("content://editor-live-source/photo")
        try{
            file.writeBytes(bytes);val stamp=file.lastModified()
            attach(ctx,"editor-live-source",Original(file))
            val streams=AtomicInteger()
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri){streams.incrementAndGet();file.inputStream()}
            val r=request(ctx,uri,ParamsState(),SourceRotation.NONE)
            val gate=EditorSourceRevisionGate()
            val binding=checkNotNull(gate.begin(uri.toString(),SourceKind.PHOTO))
            val fit=decodeSourceRequestDiskCached(r,cacheRequest(r,768),768,Dispatchers.Default,binding)
            val first=fit.image.use{it.acquireDataLease().use{lease->sha(lease.data)}}
            assertEquals(expected,gate.expected(uri.toString(),SourceKind.PHOTO))
            // A later export must not apply the visible edit to the modified source.
            file.writeBytes(updated);assertTrue(file.setLastModified(stamp))
            assertEquals(newer,SourceDigests.of(ctx,uri))
            assertThrows(ExportSourceChangedException::class.java){
                requireSameExportSource(checkNotNull(gate.expected(uri.toString(),SourceKind.PHOTO)),SourceDigests.of(ctx,uri))
            }
            // A new zoom / decode (including a non-disk-cache-eligible target) must also refuse
            // before any platform codec or cached old proxy is requested.
            streams.set(0)
            val blocked=runCatching{
                decodeSourceRequestDiskCached(r,cacheRequest(r,4096),4096,Dispatchers.Default,binding)
            }
            blocked.getOrNull()?.image?.close()
            assertTrue(blocked.exceptionOrNull() is ExportSourceChangedException)
            assertEquals(1,streams.get())
            assertEquals(expected,gate.expected(uri.toString(),SourceKind.PHOTO))
            // Explicit reopen starts a different source generation, never alters the source file.
            gate.retire()
            val fresh=checkNotNull(gate.begin(uri.toString(),SourceKind.PHOTO))
            val reopened=decodeSourceRequestDiskCached(r,cacheRequest(r,768),768,Dispatchers.Default,fresh)
            reopened.image.use{im->assertNotEquals(first,im.acquireDataLease().use{sha(it.data)})}
            assertEquals(newer,gate.expected(uri.toString(),SourceKind.PHOTO))
            assertEquals(newer.first,sha(file))
        }finally{file.delete()}
    }

    @Test fun absentDescriptorEvidenceCannotAuthorizePersistentReuse()=runBlocking{
        val folder=System.getenv("ARGENTROOM_JPEG_SOURCE_CONTRACT")
        assumeTrue("real licensed fixture not requested",folder!=null)
        val ctx=RuntimeEnvironment.getApplication()
        val file=File(checkNotNull(folder),"indoor-0006.jpg")
        val uri=Uri.parse("content://proxy-no-stat/photo")
        attach(ctx,"proxy-no-stat",Original(file,registerFstat=false))
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri){file.inputStream()}
        ctx.contentResolver.openFileDescriptor(uri,"r")!!.use{fd->
            val observed=android.system.Os.fstat(fd.fileDescriptor)
            // Locked Robolectric 4.17's ShadowLinux.fstat delegates to stat(null).
            assertEquals(0L,observed.st_dev);assertEquals(0L,observed.st_ino)
        }
        val r=request(ctx,uri,ParamsState(),SourceRotation.NONE)
        val k=cacheRequest(r,768)
        assertNull(SourceDigests.of(ctx,uri));assertNull(ProxyDiskCache.keyFor(ctx,uri,k))
        val first=decodeSourceRequestDiskCached(r,k,768,Dispatchers.Default)
        assertFalse(first.persistentProxyHit)
        val a=first.image.use{it.acquireDataLease().use{lease->sha(lease.data)}}
        val second=decodeSourceRequestDiskCached(r,k,768,Dispatchers.Default)
        assertFalse(second.persistentProxyHit)
        second.image.use{assertEquals(a,it.acquireDataLease().use{lease->sha(lease.data)})}
    }

    private class Original(private val file:File,private val registerFstat:Boolean=true):ContentProvider(){
        val opens=AtomicInteger()
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/jpeg"
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
            val cols=projection?:arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE,"last_modified")
            return MatrixCursor(cols).apply{addRow(Array<Any?>(cols.size){i->when(cols[i]){
                OpenableColumns.DISPLAY_NAME->file.name;OpenableColumns.SIZE->file.length()
                "last_modified","date_modified"->file.lastModified();else->null
            }})}
        }
        override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
            if(mode!="r")throw FileNotFoundException("readonly source")
            opens.incrementAndGet()
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).also{
                if(registerFstat)ActualFixtureFstatShadow.register(it)
            }
        }
        override fun insert(uri:Uri,values:ContentValues?):Uri?=error("readonly source")
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=error("readonly source")
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=error("readonly source")
    }
    private class Gallery(private val row:File,private val id:Long):ContentProvider(){
        val uri:Uri=Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,id.toString())
        var inserts=0;var publishes=0;var deletes=0;var pending:Int?=null
        val queries=mutableListOf<String>()
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/jpeg"
        override fun insert(uri:Uri,values:ContentValues?):Uri{
            check(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING)==1)
            pending=1;inserts++;return this.uri
        }
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
            val cols=projection?:arrayOf(MediaStore.Images.Media._ID,MediaStore.Images.Media.IS_PENDING)
            // Real MediaStore.setIncludePending adds a query parameter to
            // the item URI. The row identity is its authority/path, not the
            // entire URI string. Pending discovery is a distinct collection
            // query and must not enumerate a published row.
            val item=uri.authority==this.uri.authority&&uri.path==this.uri.path
            val collection=uri.authority==this.uri.authority&&uri.path==MediaStore.Images.Media.EXTERNAL_CONTENT_URI.path
            queries.add("${uri.path} includePending=${uri.query!=null} item=$item pending=$pending")
            return MatrixCursor(cols).apply{
                if(pending!=null&&(item||collection&&pending==1))
                    addRow(Array<Any?>(cols.size){i->when(cols[i]){
                        MediaStore.Images.Media._ID->id;MediaStore.Images.Media.IS_PENDING->pending
                        OpenableColumns.SIZE->row.length();else->null
                    }})
            }
        }
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int{
            check(values?.getAsInteger(MediaStore.Images.Media.IS_PENDING)==0&&pending==1)
            pending=0;publishes++;return 1
        }
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int{
            check(pending==1);deletes++;pending=null;row.delete();return 1
        }
    }
}

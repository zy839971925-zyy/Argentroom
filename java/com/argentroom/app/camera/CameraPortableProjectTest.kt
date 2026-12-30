// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.editor.prepareIncomingImage
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.source.SharedSourceCopies
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraPortableProjectTest {
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun providers()=bindCameraTestProviders(app)

    private fun digest(bytes:ByteArray)=ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun file(uri:Uri)=File(SpCameraStorage.directory(app),checkNotNull(uri.lastPathSegment))
    private fun destination(name:String="saved.argentroom"):Pair<File,Uri> {
        val f=File(app.filesDir,"shared-sources/$name").apply { parentFile!!.mkdirs(); createNewFile() }
        return f to FileProvider.getUriForFile(app,SharedSourceCopies.authority(app),f)
    }
    // Storage contract fixture, not an image-decoder accuracy test.
    private fun raw():Uri {
        val shot=SpCameraStorage.newCapture(app,1720000000000L)
        val bytes=ByteArray(131072) { (it%251).toByte() }
        byteArrayOf(73,73,42,0).copyInto(bytes)
        shot.dng.writeBytes(bytes)
        return SpCameraStorage.uriFor(app,shot.retainDngOnly())
    }
    private fun jpeg():Uri {
        val shot=SpCameraStorage.newCapture(app,1720000000100L)
        val bitmap=Bitmap.createBitmap(19,31,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff327ba3.toInt())
        try { shot.jpeg.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)) } }
        finally { bitmap.recycle() }
        ExifInterface(shot.jpeg).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        return SpCameraStorage.uriFor(app,checkNotNull(shot.retainCompleted(false)))
    }
    private fun params(ev:Float)=Presets.toJsonString(ParamsState().apply {
        filmProfile="cinestill_800t"; crop=true; cropCenter=.4f to .6f; cropSize=.32f to .41f
        exposureCompensationEv=ev; rawTemperature=3430f; creativeWbTint=7f; straightenDegrees=2.5f
    })

    @Test fun retainedDngOriginalAndExactCurrentRecipeRoundTripAndDistinctReimport() {
        val source=raw(); val original=file(source).readBytes(); val sourceKey=checkNotNull(Recipes.keyFor(source))
        val saved=params(.6f)
        assertTrue(Recipes.saveJson(app,sourceKey,saved,file(source).name,270))
        SpCaptureShotExif.restorePortable(SpCameraStorage.directory(app),file(source),
            mapOf(ExifInterface.TAG_MAKE to "Camera Lab",ExifInterface.TAG_FOCAL_LENGTH to "65/10"))
        val (pack,uri)=destination()
        assertEquals(CameraProjectCodec.RecipeState.EDITED,CameraPortableProject.export(app,source,uri))
        val packageHash=digest(pack.readBytes())
        val imported=CameraPortableProject.restore(app,uri)
        assertNotEquals(source,imported)
        assertArrayEquals(original,file(imported).readBytes())
        val prepared=prepareIncomingImage(app,imported,false){true}
        assertFalse(prepared.copied)
        assertEquals(imported,prepared.source)
        val newKey=checkNotNull(Recipes.keyFor(imported))
        val restored=checkNotNull(Recipes.peek(app,newKey))
        assertEquals(270,restored.manualRotationDeg)
        val live=ParamsState()
        assertTrue(Recipes.load(app,newKey,live))
        assertEquals(saved,Presets.toJsonString(live))
        assertEquals("65/10",SpCaptureShotExif.resolve(app,imported,emptyMap())[ExifInterface.TAG_FOCAL_LENGTH])
        assertEquals(SpCameraStorage.shutterDate(app,source),SpCameraStorage.shutterDate(app,imported))
        assertNull(CameraPrintLedger(app).latestPublishedForOriginal(imported))
        // Later editing must win over the archive's immutable recovery snapshot.
        assertTrue(Recipes.saveJson(app,newKey,params(1.25f),file(imported).name,90))
        assertTrue(CameraPortableProject.restoreMissing(app,imported))
        assertEquals(90,Recipes.peek(app,newKey)?.manualRotationDeg)
        val again=CameraPortableProject.restore(app,uri)
        assertNotEquals(imported,again)
        assertEquals(270,Recipes.peek(app,Recipes.keyFor(again))?.manualRotationDeg)
        assertEquals(90,Recipes.peek(app,newKey)?.manualRotationDeg)
        assertArrayEquals(original,file(source).readBytes())
        assertEquals(packageHash,digest(pack.readBytes()))
    }

    @Test fun sourceOnlyAndResetHaveDifferentDurableStateAndKeepJpegExif() {
        val source=jpeg(); val bytes=file(source).readBytes(); val key=checkNotNull(Recipes.keyFor(source))
        val (_,uri)=destination()
        assertEquals(CameraProjectCodec.RecipeState.ORIGINAL_ONLY,CameraPortableProject.export(app,source,uri))
        val restored=CameraPortableProject.restore(app,uri)
        assertFalse(Recipes.exists(app,Recipes.keyFor(restored)))
        assertFalse(Recipes.wasCleared(app,checkNotNull(Recipes.keyFor(restored))))
        assertArrayEquals(bytes,file(restored).readBytes())
        assertEquals(6,ExifInterface(file(restored)).getAttributeInt(ExifInterface.TAG_ORIENTATION,-1))
        Recipes.delete(app,key)
        assertEquals(CameraProjectCodec.RecipeState.RESET,CameraPortableProject.export(app,source,uri))
        val reset=CameraPortableProject.restore(app,uri)
        assertTrue(Recipes.wasCleared(app,checkNotNull(Recipes.keyFor(reset))))
        assertFalse(Recipes.exists(app,Recipes.keyFor(reset)))
        assertArrayEquals(bytes,file(reset).readBytes())
    }

    @Test fun processInterruptionAfterVisibilityRecoversMissingEditWithoutRepublishing() {
        val source=raw(); val key=checkNotNull(Recipes.keyFor(source))
        Recipes.saveJson(app,key,params(.8f),file(source).name,180)
        val (_,dest)=destination()
        CameraPortableProject.export(app,source,dest)
        val existing=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        // Cut precisely after the no-replace link but before Recipes.saveJson.
        assertTrue(runCatching { CameraPortableProject.restore(app,dest,afterPublish={error("interruption")}) }.isFailure)
        val imported=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet().minus(existing).single()
        assertFalse(Recipes.exists(app,Recipes.keyFor(imported)))
        assertArrayEquals(file(source).readBytes(),file(imported).readBytes())
        val opened=prepareIncomingImage(app,imported,false){true}
        assertEquals(imported,opened.source)
        assertEquals(180,Recipes.peek(app,Recipes.keyFor(imported))?.manualRotationDeg)
        Recipes.delete(app,Recipes.keyFor(imported))
        assertTrue(CameraPortableProject.restoreMissing(app,imported))
        assertFalse(Recipes.exists(app,Recipes.keyFor(imported)))
        assertNull(CameraPrintLedger(app).latestPublishedForOriginal(imported))
    }

    @Test fun corruptTruncatedTrailingAndCancelledPackagesNeverPublishASource() {
        val source=raw(); val (pack,uri)=destination()
        Recipes.saveJson(app,checkNotNull(Recipes.keyFor(source)),params(.25f),file(source).name)
        CameraPortableProject.export(app,source,uri)
        val correct=pack.readBytes()
        val archived=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        val changed=correct.copyOf().apply { this[size-100]=(this[size-100].toInt() xor 1).toByte() }
        for(bad in listOf(correct.copyOf(correct.size-1),changed,correct+1.toByte(),correct.copyOf(11))) {
            pack.writeBytes(bad)
            assertTrue(runCatching { CameraPortableProject.restore(app,uri) }.isFailure)
            assertEquals(archived,CameraOriginalArchive.list(app).originals.map{it.uri}.toSet())
        }
        // Cancel during transfer, not merely before opening the provider.
        pack.writeBytes(correct); var polls=0
        assertTrue(runCatching { CameraPortableProject.restore(app,uri,isCurrent={++polls<3}) }.isFailure)
        assertEquals(archived,CameraOriginalArchive.list(app).originals.map{it.uri}.toSet())
        assertTrue(File(SpCameraStorage.directory(app),"portable-import").listFiles().orEmpty().isEmpty())
    }

    @Test fun manifestBoundsAndExactFramingRejectBeforeAllocatingOriginalOutput() {
        val bytes=byteArrayOf(73,73,42,0,5,6,7)
        val m=CameraProjectCodec.Manifest("Argentroom_20260102_030405_006.dng",bytes.size.toLong(),digest(bytes),
            CameraProjectCodec.Edit(CameraProjectCodec.RecipeState.EDITED,params(.4f)),emptyMap())
        val out=ByteArrayOutputStream()
        val sha=CameraProjectCodec.write(out,m,ByteArrayInputStream(bytes)){true}
        val data=out.toByteArray()
        assertEquals(sha,CameraProjectCodec.read(ByteArrayInputStream(data),{CameraProjectCodec.discardOutput()}){true}.containerSha)
        fun malicious(text:String):ByteArray {
            val header=text.toByteArray()
            return data.copyOfRange(0,8)+ByteBuffer.allocate(4).putInt(header.size).array()+header+bytes+ByteArray(32)
        }
        val text=CameraProjectCodec.encode(m).toString(Charsets.UTF_8)
        val variants=listOf(
            malicious(text.replace(m.name,"../"+m.name)),malicious(text.replace("\"version\":1","\"version\":2")),
            malicious(text.replace("\"sourceBytes\":7","\"sourceBytes\":536870913")),
            malicious(text.replace("\"sourceBytes\":7","\"sourceBytes\":7.5")),
            data.copyOfRange(0,8)+ByteBuffer.allocate(4).putInt(Int.MAX_VALUE).array(),
        )
        for(bad in variants) {
            var allocated=false
            assertTrue(runCatching { CameraProjectCodec.read(ByteArrayInputStream(bad),{
                allocated=true;CameraProjectCodec.discardOutput()
            }){true} }.isFailure)
            assertFalse(allocated)
        }
    }

    @Test fun cameraProviderCanReadButCannotTruncateOrDeleteAnyOriginal() {
        val original=raw();val bytes=file(original).readBytes()
        assertArrayEquals(bytes,app.contentResolver.openInputStream(original)!!.use{it.readBytes()})
        assertTrue(runCatching { app.contentResolver.openFileDescriptor(original,"rwt")?.close() }.isFailure)
        assertTrue(runCatching { app.contentResolver.delete(original,null,null) }.isFailure)
        assertArrayEquals(bytes,file(original).readBytes())
    }
    /** CI supplies a pinned real CC0 camera DNG, not a generated TIFF header.
     * The artifact is the actual Android export path's output; other platforms
     * consume these bytes, not a locally reconstructed imitation. */
    @Test fun actualAndroidPortableArtifactFromLicensedCameraDng() {
        val input=System.getenv("ARGENTROOM_PROJECT_DNG")
        val result=System.getenv("ARGENTROOM_PROJECT_PROOF")
        org.junit.Assume.assumeTrue("external licensed proof not supplied",input!=null&&result!=null)
        val fixture=File(checkNotNull(input))
        val expect="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        fun fileDigest(f:File)=f.inputStream().use { checkNotNull(cameraPayloadSha256(it,f.length()) {true}) }
        assertEquals(expect,fileDigest(fixture))
        val capture=SpCameraStorage.newCapture(app,1720000123456L)
        fixture.inputStream().use { i -> capture.dng.outputStream().use { o -> i.copyTo(o,65536) } }
        val source=SpCameraStorage.uriFor(app,capture.retainDngOnly())
        val state=ParamsState().apply {
            filmProfile="kodak_portra_400"; printProfile="kodak_2383"
            exposureCompensationEv=.5f; cameraToneShadows=25f; cameraToneHighlights=-15f
            grainActive=false; halHalationAmount=.75f; halationHeadroomEv=3f
            rawWhiteBalance=com.argentroom.libraw.WhiteBalance.CUSTOM
            rawTemperature=4200f;rawTint=1.15f
        }
        val saved=Presets.toJsonString(state)
        assertTrue(Recipes.saveJson(app,checkNotNull(Recipes.keyFor(source)),saved,file(source).name,0))
        val (packageFile,uri)=destination("actual-android-cc0.argentroom")
        assertEquals(CameraProjectCodec.RecipeState.EDITED,CameraPortableProject.export(app,source,uri))
        val restored=CameraPortableProject.restore(app,uri)
        val loaded=ParamsState()
        assertTrue(Recipes.load(app,Recipes.keyFor(restored),loaded))
        assertEquals(saved,Presets.toJsonString(loaded))
        assertEquals(expect,fileDigest(file(restored)))
        val out=File(checkNotNull(result)).apply {mkdirs()}
        val project=File(out,"android-actual-cc0.argentroom")
        packageFile.copyTo(project,overwrite=false)
        assertEquals(fileDigest(packageFile),fileDigest(project))
        File(out,"android-project-evidence.json").writeText(org.json.JSONObject()
            .put("sourceLicence","CC0-1.0").put("sourceSha256",expect)
            .put("sourceBytes",fixture.length()).put("packageSha256",fileDigest(project))
            .put("packageBytes",project.length()).put("savedRecipe",Presets.parseImportJson(saved))
            .put("manualRotationDeg",0).toString(2))
        assertEquals(expect,fileDigest(fixture))
    }

    /** Actual Android producer for the presently representable native stock/paper subset. */
    @Test fun actualStandardMaterialFixtureForPortableBridge() {
        val root=System.getenv("ARGENTROOM_MATERIAL_ROOT")
        val input=System.getenv("ARGENTROOM_PROJECT_DNG")
        org.junit.Assume.assumeTrue("licensed material proof not requested",root!=null&&input!=null)
        val original=File(checkNotNull(input))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        assertEquals(sha,digest(original.readBytes()))
        val shot=SpCameraStorage.newCapture(app,1720000123456L)
        original.inputStream().use{src->shot.dng.outputStream().use{dst->src.copyTo(dst,65536)}}
        val source=SpCameraStorage.uriFor(app,shot.retainDngOnly())
        val state=ParamsState().apply{
            filmProfile="kodak_portra_400";printProfile="kodak_2383"
            scanFilm=false;digitalIntermediate=false;extendedDynamicRange=false
            filmDevelopmentSeconds=0;printDevelopmentSeconds=0;paperGrade="2"
            exposureCompensationEv=.5f;cameraToneShadows=25f;cameraToneHighlights=-15f
            grainActive=false;halHalationAmount=.75f;halationHeadroomEv=3f
            rawWhiteBalance=com.argentroom.libraw.WhiteBalance.CUSTOM;rawTemperature=4200f;rawTint=1.15f
        }
        val recipe=Presets.toJsonString(state)
        assertTrue(Recipes.saveJson(app,checkNotNull(Recipes.keyFor(source)),recipe,file(source).name,0))
        val (pack,uri)=destination("standard-materials.argentroom")
        assertEquals(CameraProjectCodec.RecipeState.EDITED,CameraPortableProject.export(app,source,uri))
        val restored=CameraPortableProject.restore(app,uri)
        assertEquals(sha,digest(file(restored).readBytes()))
        val live=ParamsState();assertTrue(Recipes.load(app,Recipes.keyFor(restored),live))
        assertEquals(recipe,Presets.toJsonString(live))
        val out=File(checkNotNull(root)).apply{mkdirs()}
        pack.copyTo(File(out,"standard-materials.argentroom"),overwrite=false)
        assertEquals(sha,digest(original.readBytes()))
        File(out,"standard-android-recipe.json").writeText(recipe)
    }

    @Test fun actualPortableMaterialDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_MATERIAL_ROOT")
        org.junit.Assume.assumeTrue("licensed material derivatives not requested",root!=null)
        val dir=File(checkNotNull(root))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        data class Expect(val name:String,val film:String,val print:String,val scan:Boolean,val frame:Boolean=false)
        val cases=listOf(
            Expect("slide","fujifilm_velvia_100","kodak_2383",true),
            Expect("negative","kodak_vision3_500t","fujifilm_crystal_archive_typeii",false),
            Expect("silver","kodak_tri_x_400","ilford_multigrade_iv_rc",false),
            Expect("paper","kodak_portra_400","kodak_portra_endura",false),
            Expect("frame","kodak_portra_400","kodak_2383",false,true),
            Expect("frameoff","kodak_portra_400","kodak_2383",false),
            Expect("slide-to-negative","kodak_portra_400","kodak_portra_endura",false),
            Expect("lc-exit","fujifilm_velvia_100","kodak_2383",true))
        val parent=File(dir,"standard-materials.argentroom")
        val original=parent.readBytes();val parentSha=digest(original)
        val results=org.json.JSONArray();val seen=mutableSetOf<String>()
        for(case in cases){
            val current=File(File(dir,"derived"),case.name+".argentroom")
            val packageSHA=digest(current.readBytes())
            val (providerFile,uri)=destination(case.name+".argentroom")
            current.copyTo(providerFile,overwrite=true)
            val source=CameraPortableProject.restore(app,uri)
            assertEquals(sha,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source))
            assertTrue("each derivative has independent source identity",seen.add(key))
            val st=ParamsState()
            assertTrue(Recipes.load(app,key,st))
            assertEquals(case.film,st.filmProfile);assertEquals(case.print,st.printProfile)
            assertEquals(case.scan,st.scanFilm);assertFalse(st.digitalIntermediate)
            assertFalse(st.extendedDynamicRange);assertEquals(0,st.filmDevelopmentSeconds)
            assertEquals(0,st.printDevelopmentSeconds);assertFalse(st.filmicLc)
            val native=st.toParams()
            assertEquals(case.film,native.filmProfile);assertEquals(case.print,native.printProfile)
            assertEquals(case.scan,native.io.scanFilm);assertFalse(native.io.digitalIntermediate)
            assertEquals(case.frame,native.camera.filmEdge.active)
            if(case.name=="silver"){
                assertFalse(native.settings.neutralPrintFiltersFromDatabase)
                assertEquals(68f,native.enlarger.yFilterNeutral,.00001f)
                assertEquals(0f,native.enlarger.mFilterNeutral,.00001f)
                assertEquals(1f,native.enlarger.printExposure,.00001f)
            }
            if(case.name=="lc-exit"){
                val saved=checkNotNull(Recipes.peek(app,key))
                assertEquals(9007199254740993L,saved.params.getJSONObject("grade")
                    .getJSONObject("unmappedFuture").getLong("large"))
            }
            assertEquals(case.frame,st.filmEdge.active)
            if(case.frame){
                assertEquals("120_645",st.filmEdge.format);assertTrue(st.filmEdge.preserveComposition)
                assertEquals(.6f,st.filmEdge.fog,.00001f);assertEquals(.35f,st.filmEdge.leaks,.00001f)
            }
            assertEquals(.5f,st.exposureCompensationEv,.00001f)
            assertEquals(25f,st.cameraToneShadows,.00001f);assertEquals(-15f,st.cameraToneHighlights,.00001f)
            assertEquals(4200f,st.rawTemperature,.00001f)
            assertEquals(1.15f,st.rawTint,.00001f)
            assertEquals(packageSHA,digest(current.readBytes()))
            results.put(org.json.JSONObject().put("file",case.name).put("packageSha",packageSHA)
                .put("sourceSha",sha).put("recipe",Presets.parseImportJson(Presets.toJsonString(st))))
        }
        assertEquals(parentSha,digest(parent.readBytes()))
        File(dir,"android-import-evidence.json").writeText(results.toString(2))
    }

    @Test fun actualNativePrintHighlightExpansionDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_EDR_ROOT")
        org.junit.Assume.assumeTrue("real print highlight expansion proof not requested",root!=null)
        val dir=File(checkNotNull(root))
        val original="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        data class EDR(val name:String,val film:String,val paper:String,val enabled:Boolean,val scan:Boolean=false)
        val cases=listOf(
            EDR("edr-off","kodak_portra_400","kodak_2383",false),
            EDR("edr-on","kodak_portra_400","kodak_2383",true),
            EDR("edr-switch","kodak_vision3_500t","kodak_2383",true),
            EDR("edr-enable-switch","kodak_portra_400","kodak_portra_endura",true),
            EDR("edr-disable-switch","kodak_vision3_500t","kodak_2383",false),
            EDR("edr-positive","fujifilm_velvia_100","kodak_2383",true,true))
        val expected=org.json.JSONObject(File(dir,"edr-fixtures-evidence.json").readText())
        val results=org.json.JSONArray();val keys=mutableSetOf<String>()
        for(case in cases){
            val input=File(dir,case.name+".argentroom");val packageSha=digest(input.readBytes())
            assertEquals(expected.getJSONObject(case.name).getString("sha"),packageSha)
            val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
            val source=CameraPortableProject.restore(app,uri);assertEquals(original,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source));assertTrue(keys.add(key))
            val live=ParamsState();assertTrue(Recipes.load(app,key,live))
            assertEquals(case.enabled,live.extendedDynamicRange);assertEquals(case.film,live.filmProfile)
            assertEquals(case.paper,live.printProfile);assertEquals(case.scan,live.scanFilm)
            val native=live.toParams();assertEquals(case.enabled,native.printRender.extendedDynamicRange)
            assertEquals(case.scan,native.io.scanFilm);assertFalse(native.io.digitalIntermediate)
            assertEquals(.5f,live.exposureCompensationEv,.00001f);assertEquals(4200f,live.rawTemperature,.00001f)
            assertEquals(packageSha,digest(input.readBytes()))
            results.put(org.json.JSONObject().put("package",case.name).put("packageSha",packageSha)
                .put("sourceSha",original).put("extendedDynamicRange",live.extendedDynamicRange)
                .put("scanFilm",live.scanFilm))
        }
        File(dir,"android-edr-import-evidence.json").writeText(results.toString(2))
    }

    @Test fun actualNativeScanAndDIDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_SCAN_ROOT")
        org.junit.Assume.assumeTrue("real scan and DI proof not requested",root!=null)
        val dir=File(checkNotNull(root))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        data class Route(val name:String,val scan:Boolean,val di:Boolean,val blue:Boolean,
            val film:String="kodak_portra_400",val frame:Boolean=false)
        val cases=listOf(Route("route-scan",true,false,false),Route("route-di",false,true,false),
            Route("route-blue",false,true,true),Route("route-di-frame",false,true,false,frame=true),
            Route("route-di-film",false,true,true,"kodak_vision3_500t"),
            Route("route-scan-film",true,true,true,"kodak_vision3_500t"),
            Route("route-positive",true,false,true,"fujifilm_velvia_100"),
            Route("route-back-negative",false,false,true),Route("route-back-print",false,false,true))
        val expected=org.json.JSONObject(File(dir,"scan-fixtures-evidence.json").readText())
        val results=org.json.JSONArray();val keys=mutableSetOf<String>()
        for(case in cases){
            val input=File(dir,case.name+".argentroom");val fileSHA=digest(input.readBytes())
            assertEquals(expected.getJSONObject(case.name).getString("sha"),fileSHA)
            val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
            val source=CameraPortableProject.restore(app,uri);assertEquals(sha,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source));assertTrue(keys.add(key))
            val st=ParamsState();assertTrue(Recipes.load(app,key,st))
            val params=st.toParams()
            assertEquals(case.scan,st.scanFilm);assertEquals(case.di,st.digitalIntermediate)
            assertEquals(case.blue,st.digitalIntermediateBlueCompensation)
            assertEquals(case.scan,params.io.scanFilm);assertEquals(case.di,params.io.digitalIntermediate)
            assertEquals(case.blue,params.io.digitalIntermediateBlueCompensation)
            assertEquals(case.film,params.filmProfile)
            assertTrue(params.printRender.extendedDynamicRange)
            assertEquals(case.frame,st.filmEdge.active)
            assertEquals(case.frame,params.camera.filmEdge.active)
            if(case.frame){
                assertTrue(st.filmEdge.preserveComposition);assertEquals("135",st.filmEdge.format)
                assertEquals(.5f,st.filmEdge.fog,.00001f);assertTrue(params.io.crop)
                assertEquals(.55f,params.io.cropSize.first,.00001f)
                assertEquals(.4f,params.io.cropSize.second,.00001f)
            }
            assertEquals(.5f,st.exposureCompensationEv,.00001f);assertEquals(4200f,st.rawTemperature,.00001f)
            assertEquals(fileSHA,digest(input.readBytes()))
            results.put(org.json.JSONObject().put("name",case.name).put("sha",fileSHA).put("sourceSHA",sha)
                .put("scan",params.io.scanFilm).put("di",params.io.digitalIntermediate)
                .put("blue",params.io.digitalIntermediateBlueCompensation)
                .put("edr",params.printRender.extendedDynamicRange).put("frame",params.camera.filmEdge.active))
        }
        File(dir,"android-scan-import-evidence.json").writeText(results.toString(2))
    }

    @Test fun actualNativeCreativeGradeDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_GRADE_PROJECT_ROOT")
        org.junit.Assume.assumeTrue("real creative grade proof not requested",root!=null)
        val dir=File(checkNotNull(root))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        data class Grade(val name:String,val sat:Float,val vib:Float,val gamut:Float,val shadows:Float=25f)
        val cases=listOf(Grade("grade-mixed",28f,-19f,53f),Grade("grade-muted",-45f,32f,18f),
            Grade("grade-neutral",0f,0f,0f),Grade("grade-other",28f,-19f,53f,-12f))
        val expected=org.json.JSONObject(File(dir,"grade-fixtures-evidence.json").readText())
        val results=org.json.JSONArray();val ids=mutableSetOf<String>()
        for(c in cases){
            val input=File(dir,c.name+".argentroom");val fileSHA=digest(input.readBytes())
            assertEquals(expected.getJSONObject(c.name).getString("sha"),fileSHA)
            val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
            val source=CameraPortableProject.restore(app,uri);assertEquals(sha,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source));assertTrue(ids.add(key))
            val st=ParamsState();assertTrue(Recipes.load(app,key,st))
            assertEquals(c.sat,st.saturation,.00001f);assertEquals(c.vib,st.vibrance,.00001f)
            assertEquals(c.gamut,st.gamutCompress,.00001f);assertEquals(c.shadows,st.cameraToneShadows,.00001f)
            assertFalse(st.toneCurveActive);assertEquals(0f,st.contrast,.00001f)
            assertEquals("kodak_portra_400",st.filmProfile);assertEquals("kodak_2383",st.printProfile)
            assertTrue(st.toParams().printRender.extendedDynamicRange);assertFalse(st.scanFilm);assertFalse(st.digitalIntermediate)
            assertEquals(4200f,st.rawTemperature,.00001f)
            assertEquals(fileSHA,digest(input.readBytes()))
            results.put(org.json.JSONObject().put("name",c.name).put("sha",fileSHA).put("sourceSHA",sha)
                .put("saturation",st.saturation).put("vibrance",st.vibrance).put("gamut",st.gamutCompress))
        }
        File(dir,"android-grade-import-evidence.json").writeText(results.toString(2))
    }
    @Test fun actualNativeCreativeWBDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_WB_PROJECT_ROOT")
        org.junit.Assume.assumeTrue("real creative WB proof not requested",root!=null)
        val dir=File(checkNotNull(root))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        data class WB(val name:String,val temp:Float,val tint:Float,val shadows:Float=25f)
        val cases=listOf(WB("wb-warm",35f,-20f),WB("wb-cold",-35f,20f),
            WB("wb-neutral",0f,0f),WB("wb-other",35f,-20f,-12f))
        val expected=org.json.JSONObject(File(dir,"wb-fixtures-evidence.json").readText())
        val results=org.json.JSONArray();val ids=mutableSetOf<String>()
        for(c in cases){
            val input=File(dir,c.name+".argentroom");val fileSHA=digest(input.readBytes())
            assertEquals(expected.getJSONObject(c.name).getString("sha"),fileSHA)
            val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
            val source=CameraPortableProject.restore(app,uri);assertEquals(sha,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source));assertTrue(ids.add(key))
            val st=ParamsState();assertTrue(Recipes.load(app,key,st))
            assertEquals(c.temp,st.creativeWbTemp,.00001f);assertEquals(c.tint,st.creativeWbTint,.00001f);assertFalse(st.balanceToFilmStock)
            assertEquals(0f,st.saturation,.00001f);assertEquals(0f,st.vibrance,.00001f);assertEquals(0f,st.gamutCompress,.00001f);assertEquals(c.shadows,st.cameraToneShadows,.00001f)
            assertFalse(st.toneCurveActive);assertEquals(0f,st.contrast,.00001f)
            assertEquals("kodak_portra_400",st.filmProfile);assertEquals("kodak_2383",st.printProfile)
            assertTrue(st.toParams().printRender.extendedDynamicRange);assertFalse(st.scanFilm);assertFalse(st.digitalIntermediate)
            assertEquals(4200f,st.rawTemperature,.00001f);assertEquals(1.15f,st.rawTint,.00001f);assertEquals("CUSTOM",st.rawWhiteBalance.name)
            assertEquals(fileSHA,digest(input.readBytes()))
            results.put(org.json.JSONObject().put("name",c.name).put("sha",fileSHA).put("sourceSHA",sha)
                .put("temperature",st.creativeWbTemp).put("tint",st.creativeWbTint).put("rawTemperature",st.rawTemperature))
        }
        File(dir,"android-wb-import-evidence.json").writeText(results.toString(2))
    }

    @Test fun actualNativeOrthogonalGeometryDerivativeRoundTrips(){
        val root=System.getenv("ARGENTROOM_ORTHOGONAL_PROJECT_ROOT")
        org.junit.Assume.assumeTrue("real orthogonal geometry fixture not supplied",root!=null)
        val dir=File(checkNotNull(root))
        val input=File(dir,"orthogonal-180-crop.argentroom")
        val sha="b54eac7b178a282a9fb814338db0d299aea6510186c71e838209cea255514eb2"
        val packageSha=digest(input.readBytes())
        assertEquals("cacc9eef7c769847fd64802c002212c71c6356842684ee8f8fc7cd16758e1579",packageSha)
        val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
        val source=CameraPortableProject.restore(app,uri)
        assertEquals(sha,digest(file(source).readBytes()))
        val key=checkNotNull(Recipes.keyFor(source))
        val st=ParamsState();assertTrue(Recipes.load(app,key,st))
        assertEquals(180,Recipes.peek(app,key)?.manualRotationDeg)
        assertEquals("kodak_vision3_500t",st.filmProfile)
        assertEquals(.6f,st.exposureCompensationEv,.00001f)
        assertEquals(13f,st.creativeWbTemp,.00001f)
        assertTrue(st.crop)
        assertEquals(.38f,st.cropCenter.first,.00001f);assertEquals(.57f,st.cropCenter.second,.00001f)
        assertEquals(.47f,st.cropSize.first,.00001f);assertEquals(.37f,st.cropSize.second,.00001f)
        assertEquals(0f,st.straightenDegrees,.00001f)
        val params=st.toParams();assertTrue(params.io.crop)
        assertEquals(st.cropCenter,params.io.cropCenter);assertEquals(st.cropSize,params.io.cropSize)
        val prepared=prepareIncomingImage(app,source,false){true}
        assertEquals(source,prepared.source);assertFalse(prepared.copied)
        assertEquals(packageSha,digest(input.readBytes()))
        File(dir,"android-orthogonal-import-evidence.json").writeText(org.json.JSONObject()
            .put("packageSha",packageSha).put("sourceSha",sha).put("manualRotation",180)
            .put("cropCenter",org.json.JSONArray(listOf(st.cropCenter.first,st.cropCenter.second)))
            .put("cropSize",org.json.JSONArray(listOf(st.cropSize.first,st.cropSize.second)))
            .put("creativeWB",st.creativeWbTemp).put("film",st.filmProfile).toString(2))
    }

    @Test fun actualNativeToneCurveDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_TONE_PROJECT_ROOT")
        org.junit.Assume.assumeTrue("real native tone curve proof not requested",root!=null)
        val dir=File(checkNotNull(root))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        val expected=org.json.JSONObject(File(dir,"tone-fixtures-evidence.json").readText())
        val results=org.json.JSONArray();val ids=mutableSetOf<String>()
        for(name in listOf("tone-mixed","tone-dormant","tone-neutral","tone-other","tone-mixed-parent")){
            val input=File(dir,name+".argentroom");val fileSHA=digest(input.readBytes())
            val e=expected.getJSONObject(name)
            assertEquals(e.getString("sha"),fileSHA)
            val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
            val source=CameraPortableProject.restore(app,uri);assertEquals(sha,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source));assertTrue(ids.add(key))
            val st=ParamsState();assertTrue(Recipes.load(app,key,st))
            assertEquals(e.getBoolean("active"),st.toneCurveActive)
            assertEquals(e.getDouble("contrast").toFloat(),st.contrast,0f)
            assertEquals(e.getDouble("saturation").toFloat(),st.saturation,0f)
            assertEquals(e.getDouble("shadows").toFloat(),st.cameraToneShadows,0f)
            val points=e.getJSONObject("points")
            fun actual(channel:String):List<Pair<Float,Float>> {
                val a=points.getJSONArray(channel)
                return (0 until a.length()).map{val point=a.getJSONArray(it);point.getDouble(0).toFloat() to point.getDouble(1).toFloat()}
            }
            assertEquals(actual("master"),st.toneCurveMaster)
            assertEquals(actual("red"),st.toneCurveRed)
            assertEquals(actual("green"),st.toneCurveGreen)
            assertEquals(actual("blue"),st.toneCurveBlue)
            val params=st.toParams()
            assertEquals(st.toneCurveActive,params.toneCurve.active)
            assertEquals(com.argentroom.app.look.ContrastCurve.composeMaster(st.toneCurveMaster,st.contrast),params.toneCurve.master.points)
            assertEquals(st.toneCurveRed,params.toneCurve.red.points)
            assertEquals(st.toneCurveGreen,params.toneCurve.green.points)
            assertEquals(st.toneCurveBlue,params.toneCurve.blue.points)
            assertEquals("kodak_portra_400",st.filmProfile);assertEquals("kodak_2383",st.printProfile)
            assertTrue(params.printRender.extendedDynamicRange);assertEquals(4200f,st.rawTemperature,.00001f)
            assertEquals(fileSHA,digest(input.readBytes()))
            results.put(org.json.JSONObject().put("name",name).put("sha",fileSHA).put("sourceSHA",sha)
                .put("active",st.toneCurveActive).put("contrast",st.contrast).put("channels",4))
        }
        File(dir,"android-tone-import-evidence.json").writeText(results.toString(2))
    }

    @Test fun actualNativeDevelopmentClockDerivativesRoundTrip() {
        val root=System.getenv("ARGENTROOM_DEVELOPMENT_PROJECT_ROOT")
        org.junit.Assume.assumeTrue("real native development proof not requested",root!=null)
        val dir=File(checkNotNull(root))
        val sha="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        val expected=org.json.JSONObject(File(dir,"development-fixtures-evidence.json").readText())
        val results=org.json.JSONArray();val ids=mutableSetOf<String>()
        val film=com.argentroom.engine.CinemaDevelopment.FILM;val paper=com.argentroom.engine.CinemaDevelopment.PRINT
        for(name in listOf("development-lab","development-short","development-long","development-standard",
            "development-print-only","development-di","development-dormant","development-reactivate")){
            val input=File(dir,name+".argentroom");val fileSHA=digest(input.readBytes())
            val e=expected.getJSONObject(name)
            assertEquals(e.getString("sha"),fileSHA)
            val (copy,uri)=destination(input.name);input.copyTo(copy,overwrite=true)
            val source=CameraPortableProject.restore(app,uri);assertEquals(sha,digest(file(source).readBytes()))
            val key=checkNotNull(Recipes.keyFor(source));assertTrue(ids.add(key))
            val st=ParamsState();assertTrue(Recipes.load(app,key,st))
            assertEquals(e.getString("film"),st.filmProfile);assertEquals(e.getString("paper"),st.printProfile)
            assertEquals(e.getInt("filmTime"),st.filmDevelopmentSeconds)
            assertEquals(e.getInt("printTime"),st.printDevelopmentSeconds)
            assertEquals(e.getBoolean("di"),st.digitalIntermediate);assertFalse(st.scanFilm)
            assertEquals(4200f,st.rawTemperature,.00001f);assertFalse(st.toneCurveActive)
            val params=st.toParams()
            assertEquals(st.filmDevelopmentSeconds,params.filmDevelopmentSeconds)
            assertEquals(st.printDevelopmentSeconds,params.printDevelopmentSeconds)
            assertEquals(st.filmProfile,params.filmProfile);assertEquals(st.printProfile,params.printProfile)
            val filmAsset=film.asset(params.filmProfile,params.filmDevelopmentSeconds)
            val printAsset=paper.asset(params.printProfile,params.printDevelopmentSeconds)
            if(name=="development-dormant"){assertEquals("kodak_portra_400",filmAsset);assertEquals("kodak_2383",printAsset)}
            if(name=="development-reactivate"||name=="development-short"){
                assertEquals("lab_double_x_240s",filmAsset);assertEquals("lab_print_2302_120s",printAsset)
            }
            assertEquals(fileSHA,digest(input.readBytes()))
            results.put(org.json.JSONObject().put("name",name).put("sha",fileSHA).put("sourceSHA",sha)
                .put("filmTime",st.filmDevelopmentSeconds).put("printTime",st.printDevelopmentSeconds)
                .put("filmAsset",filmAsset).put("printAsset",printAsset).put("di",st.digitalIntermediate))
        }
        File(dir,"android-development-import-evidence.json").writeText(results.toString(2))
    }

}

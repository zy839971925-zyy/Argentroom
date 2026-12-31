// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.export.BatchPhotoEdit
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FrameSpec
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.engine.ColorSpace
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraPrivateRecipeRecoveryTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val film="fujifilm_velvia_100"
    @Before fun providers()=bindCameraTestProviders(app)
    private fun request(framing:CameraRawFraming,square:Boolean=false):SpCameraCaptureFiles.Request {
        val shot=CameraShotSettings(film,"kodak_2383",ColourIntent.CLASSIC,ColorSpace.SRGB,95,
            FrameSpec(FilmBorder.STRIP_135),false,true,false,rawFraming=framing)
        return SpCameraDevelop.shutterRequest(SpCameraRecipe(film,SpCameraMetering.BALANCED,.75f,square,
            shotSettings=shot),useDng=true,appOnly=true)
    }

    @Test fun failedDevelopCannotPersistUnprovenDigitalCropButConfirmedFrameKeepsExactRecipe(){
        val source=publicDngGeometryFixtures().resolve("indoor-merged.dng")
        val sha=shaGeometry(source)
        assertEquals("351f17adc1ef738b9cb3405e6978531e9db3e893a4dde462cafa8b34d2c980e5",sha)
        val requested=CameraRawFraming(3.4f,listOf(4048 to 3044),4.67f,true,6)
        val state=ParamsState()
        state.exposureCompensationEv=.75f
        val plan=CameraDevelopPlan(BatchPhotoEdit(state,SourceRotation.NONE,emptyList()),false)
        val aspect=3020f/4032f
        plan.selectSource(requested.copy(fullSizes=listOf(8192 to 6144)),4f/3f)
        assertTrue(state.crop) // old provisional request was a crop of a small JPEG
        plan.recoverUnconfirmedRaw(source,4f/3f)
        assertFalse(state.crop);assertEquals(.1f to .1f,state.cropSize)
        assertEquals(cameraFilmFormatMm(aspect),state.filmFormatMm,0f)
        assertEquals(.75f,state.exposureCompensationEv,0f)
        // A rejected native framing cannot be reintroduced merely by an IFD.
        plan.selectSource(requested,4f/3f)
        plan.decoded(state,aspect)
        plan.rejectRawGeometry()
        plan.recoverUnconfirmedRaw(source,4f/3f)
        assertFalse(state.crop)
        // The same actually validated frame keeps its full crop and recipe
        // even when a later film render/encode failed.
        plan.selectSource(requested,4f/3f)
        plan.decoded(state,aspect)
        plan.confirmRawGeometry()
        val before=plan.recipeJson()
        plan.recoverUnconfirmedRaw(source,4f/3f)
        assertEquals(before,plan.recipeJson())
        assertEquals(requested.extent(aspect,false),state.cropSize)
        assertEquals(sha,shaGeometry(source))
    }

    @Test fun retainedShutterRestoresRealPortraitAndDoesNotReplaceUsersEditOrReset(){
        val source=publicDngGeometryFixtures().resolve("indoor-merged.dng")
        val sha=shaGeometry(source)
        val correct=CameraRawFraming(3.4f,listOf(4048 to 3044),4.67f,true,6)
        val wrong=correct.copy(fullSizes=listOf(8192 to 6144))
        // The third request has matching dimensions, focal and orientation but the logical
        // owner never established an optical field. A header-only reopen has no pixel witness.
        val ambiguous=correct.copy(verifyCompanionField=true)
        for((index,framing) in listOf(correct,wrong,ambiguous).withIndex()){
            val capture=SpCameraStorage.newCapture(app,1726789012345L+index*1000)
            try{
                capture.recordShutter(request(framing))
                source.copyTo(capture.dng)
                val original=capture.retainDngOnly()
                val uri=SpCameraStorage.uriFor(app,original)
                val key=checkNotNull(Recipes.keyFor(uri))
                assertEquals(sha,shaGeometry(original))
                assertTrue(SpCameraDevelop.restoreShutterVersion(app,uri))
                val state=ParamsState()
                assertTrue(Recipes.load(app,key,state))
                assertEquals(framing==correct,state.crop)
                assertEquals(cameraFilmFormatMm(3020f/4032f),state.filmFormatMm,0f)
                assertEquals(.75f,state.exposureCompensationEv,0f)
                if(framing==correct)assertEquals(correct.extent(3020f/4032f,false),state.cropSize)
                else assertEquals(.1f to .1f,state.cropSize)
                state.exposureCompensationEv=1.4f
                assertTrue(Recipes.saveJson(app,key,Presets.toJsonString(state),original.name,180))
                val edited=checkNotNull(Recipes.peek(app,key))
                assertTrue(SpCameraDevelop.restoreShutterVersion(app,uri))
                val reopened=checkNotNull(Recipes.peek(app,key))
                assertEquals(edited.params.toString(),reopened.params.toString())
                assertEquals(180,reopened.manualRotationDeg)
                Recipes.delete(app,key)
                assertTrue(SpCameraDevelop.restoreShutterVersion(app,uri))
                assertNull(Recipes.peek(app,key))
                assertEquals(sha,shaGeometry(original))
            }finally{
                capture.original(true).delete()
                capture.discard()
            }
        }
        assertEquals(sha,shaGeometry(source))
    }

    @Test fun actualPrivateWorkerBindsSameSafeRecipeToTheUntouchedFiledRaw()= runBlocking {
        val fixture=publicDngGeometryFixtures().resolve("indoor-merged.dng")
        val sha=shaGeometry(fixture)
        val settings=CameraRawFraming(3.4f,listOf(8192 to 6144),4.67f,true,6)
        val saved=request(settings)
        val capture=SpCameraStorage.newCapture(app,1726789056789L)
        try{
            capture.recordShutter(saved)
            fixture.copyTo(capture.dng)
            val recipe=SpCameraRecipe(saved.film,SpCameraMetering.parse(saved.metering),
                saved.exposureEv,saved.square,shotSettings=saved.shotSettings)
            val id=checkNotNull(SpCameraDevelop.submit(app,capture,recipe,useDng=true,appOnly=true))
            val shot=withTimeout(25_000){
                SpCameraDevelop.shots.first{roll->roll.any{it.id==id&&it.phase in
                    setOf(SpShotPhase.APP_ONLY,SpShotPhase.FAILED,SpShotPhase.RETAIN_FAILED)}}
                    .single{it.id==id}
            }
            assertEquals(SpShotPhase.APP_ONLY,shot.phase);assertFalse(shot.failed)
            assertNull(shot.resultUri);assertTrue(SpCameraStorage.isRetainedOriginal(app,shot.original))
            assertEquals(sha,shaGeometry(capture.original(true)))
            val key=checkNotNull(Recipes.keyFor(shot.original))
            val state=ParamsState()
            assertTrue(Recipes.load(app,key,state))
            assertFalse(state.crop);assertEquals(.1f to .1f,state.cropSize)
            assertEquals(cameraFilmFormatMm(3020f/4032f),state.filmFormatMm,0f)
            assertEquals(.75f,state.exposureCompensationEv,0f)
            assertFalse(state.inputCctfDecoding)
            val recipeBefore=checkNotNull(Recipes.peek(app,key)).params.toString()
            assertTrue(SpCameraDevelop.restoreShutterVersion(app,shot.original))
            assertEquals(recipeBefore,checkNotNull(Recipes.peek(app,key)).params.toString())
            assertNull(capture.readQueued());assertNull(capture.readInterrupted())
            assertEquals(sha,shaGeometry(fixture))
            Recipes.delete(app,key)
        }finally{
            capture.original(true).delete()
            capture.discard()
        }
    }

    @Test fun conflictingRealDngCannotInstallTheNewRecipeOnTheOldArchive()=runBlocking{
        val fixtures=publicDngGeometryFixtures()
        val prior=fixtures.resolve("iphone_xs.dng");val fresh=fixtures.resolve("indoor-merged.dng")
        val previousSha=shaGeometry(prior);val freshSha=shaGeometry(fresh)
        assertNotEquals(previousSha,freshSha)
        val capture=SpCameraStorage.newCapture(app,1726789876543L)
        val uri=SpCameraStorage.uriFor(app,capture.original(true))
        val key=checkNotNull(Recipes.keyFor(uri))
        val requested=request(CameraRawFraming(3.4f,listOf(4048 to 3044),4.67f,true,6))
        try{
            assertFalse(SpCameraDevelop.saveInitialCameraRecipe(app,uri,Presets.toJsonString(ParamsState())))
            assertFalse(Recipes.exists(app,key))
            capture.recordShutter(requested)
            prior.copyTo(capture.original(true));fresh.copyTo(capture.dng)
            val recipe=SpCameraRecipe(requested.film,SpCameraMetering.BALANCED,requested.exposureEv,
                requested.square,shotSettings=requested.shotSettings)
            val id=checkNotNull(SpCameraDevelop.submit(app,capture,recipe,useDng=true,appOnly=true))
            val shot=withTimeout(25_000){
                SpCameraDevelop.shots.first{roll->roll.any{it.id==id&&it.phase in
                    setOf(SpShotPhase.APP_ONLY,SpShotPhase.FAILED,SpShotPhase.RETAIN_FAILED)}}.single{it.id==id}
            }
            assertEquals(SpShotPhase.RETAIN_FAILED,shot.phase);assertTrue(shot.failed)
            assertNull(shot.resultUri)
            assertFalse(SpCameraDevelop.restoreShutterVersion(app,uri))
            assertFalse(Recipes.exists(app,key))
            // APP_ONLY never starts a public render, so its exact durable
            // request is still the pending (not running) private admission.
            assertEquals(requested,capture.readQueued());assertNull(capture.readInterrupted())
            assertEquals(requested,capture.readShutter())
            assertEquals(previousSha,shaGeometry(capture.original(true)));assertEquals(freshSha,shaGeometry(capture.dng))
        }finally{
            capture.original(true).delete()
            capture.discard()
            Recipes.delete(app,key)
        }
    }

    @Test fun unavailableRawAspectDoesNotPretendAnEmbeddedPreviewCanAuthorizeSquare(){
        val state=ParamsState()
        applyCameraFilmFormat(state,4f/3f,true,CameraRawFraming(3f,listOf(4032 to 3024)))
        applyPrivateRawFrame(state,privateRawFrame(null,CameraRawFraming()),4f/3f,true)
        assertFalse(state.crop);assertEquals(.1f to .1f,state.cropSize)
        val valid=privateRawFrame(publicDngGeometryFixtures().resolve("iphone_xs.dng"),CameraRawFraming())
        applyPrivateRawFrame(state,valid,null,true)
        assertTrue(state.crop);assertEquals(.75f to .75f,state.cropSize)
    }
    @Test fun explicitSquareAlreadySquarePrivateSourceKeepsFullGate(){
        val state=ParamsState()
        applyCameraFilmFormat(state,4f/3f,true,CameraRawFraming(2f,listOf(4032 to 3024)))
        assertTrue(state.crop)
        applyPrivateRawFrame(state,PrivateRawFrame(1f,CameraRawFraming()),null,true)
        assertFalse(state.crop)
        assertEquals(1f to 1f,state.cropSize)
        assertEquals(.5f to .5f,state.cropCenter)
    }
}

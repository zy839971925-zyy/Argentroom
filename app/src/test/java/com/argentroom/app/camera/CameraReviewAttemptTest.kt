// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CameraReviewAttemptTest {
    private fun uri(name:String,stage:Boolean=false)=Uri.parse("content://com.argentroom.app.camera/captures/"+(if(stage)"staging/" else "")+name)
    private fun shot(id:Long,name:String,phase:SpShotPhase=SpShotPhase.DONE,stage:Boolean=false)=
        SpCameraShot(id,uri(name,stage),name,"stock",phase,null,null,null)
    @Test fun failureOrUnboundNewShutterCannotBrowsePreviousEvenWhenLateOldShotArrives(){
        val previous=shot(7,"Argentroom_20261228_102030_001.dng")
        val token=CameraReviewAttempts.arm()
        assertNull(resolveCameraEditorTarget(CameraReviewAttempts.current.value,listOf(previous),previous.original))
        CameraReviewAttempts.bind(token,"Argentroom_20261228_102030_002.dng")
        val late=previous.copy(id=9)
        assertNull(resolveCameraEditorTarget(CameraReviewAttempts.current.value,listOf(previous,late),previous.original))
        CameraReviewAttempts.retain(token,previous.original)
        assertNull(resolveCameraEditorTarget(CameraReviewAttempts.current.value,listOf(previous,late),previous.original))
    }
    @Test fun sameAdmittedShotMovesFromStagingToDurableOriginalNotPublicPrint(){
        val name="Argentroom_20261228_102030_002.dng"
        val token=CameraReviewAttempts.arm();CameraReviewAttempts.bind(token,name)
        val pending=shot(10,name,SpShotPhase.DEVELOPING,true)
        val before=resolveCameraEditorTarget(CameraReviewAttempts.current.value,listOf(pending),null)!!
        assertTrue(before.waitingForEditor());assertFalse(before.readyForEditor())
        val done=pending.copy(original=uri(name),phase=SpShotPhase.DONE,resultUri=Uri.parse("content://media/external/images/media/77"))
        val after=resolveCameraEditorTarget(CameraReviewAttempts.current.value,listOf(done),null)!!
        assertTrue(before.sameShot(after));assertTrue(after.readyForEditor())
        assertEquals(uri(name),after.original);assertNotEquals(done.resultUri,after.original)
        assertFalse(before.sameShot(CameraEditorTarget(done.copy(id=11),done.original)))
    }
    @Test fun actualPrivateNativeRawAndRestartUseOnlyTheExactRetainedSource(){
        val name="Argentroom_20261228_102030_003.dng"
        val token=CameraReviewAttempts.arm();CameraReviewAttempts.bind(token,name);CameraReviewAttempts.retain(token,uri(name))
        val private=resolveCameraEditorTarget(CameraReviewAttempts.current.value,emptyList(),uri("old.dng"))!!
        assertEquals(uri(name),private.original);assertTrue(private.readyForEditor())
        val afterRestart=resolveCameraEditorTarget(null,emptyList(),uri(name))!!
        assertEquals(private.original,afterRestart.original)
        val newer=CameraReviewAttempts.arm()
        CameraReviewAttempts.retain(token,uri(name))
        assertEquals(newer,CameraReviewAttempts.current.value?.token)
        assertNull(resolveCameraEditorTarget(CameraReviewAttempts.current.value,emptyList(),uri(name)))
    }
    @Test fun failedRawWithActualSameShutterCompanionIsNotPretendedToBeRaw(){
        val stem="Argentroom_20261228_102030_004"
        val token=CameraReviewAttempts.arm();CameraReviewAttempts.bind(token,"$stem.dng")
        val jpeg=shot(12,"$stem.jpg",SpShotPhase.FAILED).copy(rawUnavailable=true)
        val target=resolveCameraEditorTarget(CameraReviewAttempts.current.value,listOf(jpeg),null)!!
        assertEquals(uri("$stem.jpg"),target.original)
        assertTrue(target.readyForEditor());assertTrue(target.shot!!.rawUnavailable)
    }
}

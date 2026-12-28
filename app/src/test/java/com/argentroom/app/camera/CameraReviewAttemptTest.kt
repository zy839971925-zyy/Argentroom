// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import android.net.Uri
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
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
    @Test fun pendingLatestOpensRetainedOriginalBeforeUnrelatedPublicationCompletes()=runBlocking{
        val pending=shot(20,"Argentroom_20261228_102030_005.dng",SpShotPhase.DEVELOPING,true)
        val token=77L
        val attempts=MutableStateFlow<CameraReviewAttempt?>(CameraReviewAttempt(token,pending.name.substringBeforeLast('.')))
        val shots=MutableStateFlow(listOf(pending))
        val target=checkNotNull(resolveCameraEditorTarget(attempts.value,shots.value,null))
        val wait=async(start=CoroutineStart.UNDISPATCHED){awaitCameraEditorTarget(target,token,attempts,shots,null)}
        assertNull(withTimeoutOrNull(200){wait.await()})
        assertTrue(wait.isActive)
        val owned=pending.copy(original=uri(pending.name),editorReady=true)
        assertEquals(SpShotPhase.DEVELOPING,owned.phase);assertNull(owned.resultUri)
        shots.value=listOf(owned)
        val ready=withTimeout(2_000){wait.await()}
        assertEquals(owned.original,ready?.original)
        assertTrue(ready!!.readyForEditor());assertFalse(ready.waitingForEditor())
        assertEquals(owned.original,owned.reviewOriginalIfCurrent(owned))
        assertNull(pending.reviewOriginalIfCurrent(owned)) // stale staging URI
    }
    @Test fun newAdmittedShutterRevokesOldWaitEvenWithoutANewRollItem()=runBlocking{
        val pending=shot(21,"Argentroom_20261228_102030_006.dng",SpShotPhase.WAITING,true)
        val token=78L
        val attempts=MutableStateFlow<CameraReviewAttempt?>(CameraReviewAttempt(token,pending.name.substringBeforeLast('.')))
        val shots=MutableStateFlow(listOf(pending))
        val target=checkNotNull(resolveCameraEditorTarget(attempts.value,shots.value,null))
        val wait=async(start=CoroutineStart.UNDISPATCHED){awaitCameraEditorTarget(target,token,attempts,shots,null)}
        assertNull(withTimeoutOrNull(200){wait.await()})
        attempts.value=CameraReviewAttempt(token+1)
        assertNull(withTimeout(2_000){wait.await()})
        // A late completion of the previous print does not resurrect its editor.
        shots.value=listOf(pending.copy(phase=SpShotPhase.DONE,original=uri(pending.name)))
        assertNull(resolveCameraEditorTarget(attempts.value,shots.value,uri(pending.name)))
    }
    @Test fun cancelledWaitCannotNavigateLaterAndRetainFailureIsNotReady()=runBlocking{
        val pending=shot(22,"Argentroom_20261228_102030_007.dng",SpShotPhase.DEVELOPING,true)
        val token=79L
        val attempts=MutableStateFlow<CameraReviewAttempt?>(CameraReviewAttempt(token,pending.name.substringBeforeLast('.')))
        val shots=MutableStateFlow(listOf(pending))
        val target=checkNotNull(resolveCameraEditorTarget(attempts.value,shots.value,null))
        val cancelled=async(start=CoroutineStart.UNDISPATCHED){awaitCameraEditorTarget(target,token,attempts,shots,null)}
        cancelled.cancelAndJoin()
        shots.value=listOf(pending.copy(phase=SpShotPhase.RETAIN_FAILED))
        assertTrue(cancelled.isCancelled)
        assertNull(awaitCameraEditorTarget(target,token,attempts,shots,null))
        shots.value=listOf(pending.copy(phase=SpShotPhase.FAILED,original=uri(pending.name),retainOnlyRaw=true))
        assertEquals(uri(pending.name),awaitCameraEditorTarget(target,token,attempts,shots,null)?.original)
    }
}

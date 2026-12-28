// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Tracks the latest *admitted shutter*, independent of completion order.
 * A failed shutter with no source must not open the previous photograph.
 * A late callback may preserve its own original without changing this owner. */
internal data class CameraReviewAttempt(val token:Long,val stem:String?=null,val retained:Uri?=null)
internal object CameraReviewAttempts {
    private val sequence=AtomicLong()
    private val mutable=MutableStateFlow<CameraReviewAttempt?>(null)
    val current=mutable.asStateFlow()
    fun arm():Long{
        val token=sequence.incrementAndGet()
        mutable.value=CameraReviewAttempt(token)
        return token
    }
    fun bind(token:Long,name:String)=mutable.update{attempt->
        if(attempt?.token==token)attempt.copy(stem=name.substringBeforeLast('.'))else attempt
    }
    fun retain(token:Long,source:Uri)=mutable.update{attempt->
        if(attempt?.token==token&&attempt.stem!=null&&source.lastPathSegment?.substringBeforeLast('.')==attempt.stem)
            attempt.copy(retained=source)else attempt
    }
}
internal data class CameraEditorTarget(val shot:SpCameraShot?,val original:Uri)
internal fun resolveCameraEditorTarget(attempt:CameraReviewAttempt?,shots:List<SpCameraShot>,previous:Uri?):CameraEditorTarget? {
    if(attempt==null)return shots.lastOrNull()?.let{CameraEditorTarget(it,it.original)}
        ?:previous?.let{CameraEditorTarget(null,it)}
    val stem=attempt.stem?:return null
    val shot=shots.lastOrNull{it.name.substringBeforeLast('.')==stem}
    return shot?.let{CameraEditorTarget(it,it.original)}
        ?:attempt.retained?.takeIf{it.lastPathSegment?.substringBeforeLast('.')==stem}?.let{CameraEditorTarget(null,it)}
}
/** The same shot may move from staging to its final private URI or retain
 * its real companion after an explicit RAW failure. No other stem is valid. */
internal fun CameraEditorTarget.sameShot(next:CameraEditorTarget?):Boolean=next!=null&&when{
    shot!=null&&next.shot!=null->shot.id==next.shot.id&&shot.name.substringBeforeLast('.')==next.shot.name.substringBeforeLast('.')
    shot==null&&next.shot==null->original==next.original
    else->false
}
internal fun SpCameraShot.editorCanOpen():Boolean=
    phase in setOf(SpShotPhase.DONE,SpShotPhase.FAILED,SpShotPhase.APP_ONLY)||
    (phase==SpShotPhase.DEVELOPING&&editorReady)

internal fun CameraEditorTarget.readyForEditor():Boolean=shot==null||shot.editorCanOpen()

internal fun CameraEditorTarget.waitingForEditor():Boolean=!readyForEditor()&&
    shot?.phase in setOf(SpShotPhase.WAITING,SpShotPhase.DEVELOPING)

/** Wait on the actual owning shutter, not an arbitrary time limit. Observe
 * BOTH flows so an admitted newer shutter revokes the old navigation even
 * before it produces a roll item. The caller's lifecycle owns cancellation. */
internal suspend fun awaitCameraEditorTarget(
    intended:CameraEditorTarget,token:Long?,attempts:StateFlow<CameraReviewAttempt?>,
    shots:StateFlow<List<SpCameraShot>>,previous:Uri?,
):CameraEditorTarget? {
    val target=combine(attempts,shots){attempt,roll->
        if(attempt?.token!=token)null else resolveCameraEditorTarget(attempt,roll,previous)
    }.first{next->!intended.sameShot(next)||next?.waitingForEditor()!=true}
    return target?.takeIf{intended.sameShot(it)&&it.readyForEditor()}
}

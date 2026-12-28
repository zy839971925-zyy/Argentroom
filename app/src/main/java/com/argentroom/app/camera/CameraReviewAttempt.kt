// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import java.util.concurrent.atomic.AtomicLong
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
internal fun CameraEditorTarget.readyForEditor():Boolean=shot==null||
    shot.phase in setOf(SpShotPhase.DONE,SpShotPhase.FAILED,SpShotPhase.APP_ONLY)

internal fun CameraEditorTarget.waitingForEditor():Boolean=shot?.phase in setOf(SpShotPhase.WAITING,SpShotPhase.DEVELOPING)

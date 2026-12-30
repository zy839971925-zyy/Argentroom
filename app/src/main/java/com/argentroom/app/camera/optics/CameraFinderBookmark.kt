/* Session-only finder continuity, never a photo recipe or persisted preference. GPLv3. */
package com.argentroom.app.camera

internal data class FinderOptic(val id:String,val logicalId:String,val physicalId:String?,val front:Boolean){
    companion object {
        fun from(lens:CameraHardwareLens)=FinderOptic(lens.id,lens.logicalId,lens.physicalId,lens.front)
    }
    fun find(catalog:List<CameraHardwareLens>)=catalog.singleOrNull { from(it)==this }
}

/** The actual bound logical session plus an optional requested, pinned optic.
 * A matching logical ID is not a claim about which Auto physical module
 * will be active after the new preview settles. */
internal data class FinderSession(val logicalId:String,val front:Boolean,val optic:FinderOptic?)

internal data class CameraFinderBookmark(
    val session:FinderSession?,
    val zoom:Float?,
    val sensorEv:Float?,
    val filmEv:Float,
    val quick:Boolean,
    val filmicLc:Boolean,
    val nativeOptic:NativeOpticBookmark?=null,
){
    fun controlsFor(actual:FinderSession?,physicalProven:Boolean):FinderControls? {
        if(session==null||session!=actual||(session.optic?.physicalId!=null&&!physicalProven))return null
        val zoomValue=zoom?.takeIf{it.isFinite()&&it>0f}
        val evValue=sensorEv?.takeIf{it.isFinite()}
        return if(zoomValue!=null||evValue!=null)FinderControls(zoomValue,evValue) else null
    }
    val creativeEv get()=filmEv.takeIf{it.isFinite()}
        ?.coerceIn(SpCameraDevelop.EV_MIN,SpCameraDevelop.EV_MAX)?:0f
}

internal data class FinderControls(val zoom:Float?,val sensorEv:Float?)

/** Restore an explicit lens only before the new ordinary preview is usable.
 * If capabilities aren't known by then, don't surprise a user with a
 * delayed lens jump or gate the shutter. */
internal enum class FinderRestoreLens { WAIT, REQUEST, USE_SESSION, ABANDON }
internal fun finderRestoreLens(
    wanted:FinderOptic?,selected:FinderOptic?,catalogReady:Boolean,matchExists:Boolean,
    previewUsable:Boolean,alreadyRequested:Boolean,
):FinderRestoreLens = when {
    wanted==null -> if(selected==null)FinderRestoreLens.USE_SESSION else FinderRestoreLens.ABANDON
    wanted==selected -> FinderRestoreLens.USE_SESSION
    alreadyRequested || previewUsable -> FinderRestoreLens.ABANDON
    !catalogReady -> FinderRestoreLens.WAIT
    !matchExists -> FinderRestoreLens.ABANDON
    else -> FinderRestoreLens.REQUEST
}


/** A new Nav3 destination's pre-transition lifecycle is a wait, not a
 * cancellation. A new shot, explicit user surface or compatibility rebind
 * always supersedes this optional continuation. */
internal enum class FinderResumeAdmission { WAIT, ABANDON, READY }
internal fun finderResumeAdmission(resumed:Boolean,sameShutterGeneration:Boolean,
    adjustable:Boolean,basicPreview:Boolean):FinderResumeAdmission=when{
    !sameShutterGeneration||!adjustable||basicPreview->FinderResumeAdmission.ABANDON
    !resumed->FinderResumeAdmission.WAIT
    else->FinderResumeAdmission.READY
}

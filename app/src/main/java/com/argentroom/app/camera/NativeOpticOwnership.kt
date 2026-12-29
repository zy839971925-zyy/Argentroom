// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.annotation.MainThread
import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide fence between the existing CameraX finder and the opt-in
 * native finder. Main thread only. Native ownership includes the closing
 * CameraDevice and the in-progress file writer; it is not released by a
 * timeout or by disappearance of a composable. */
internal object NativeOpticOwnership {
    private val waiting=mutableMapOf<LiveData<CameraState>,Observer<CameraState>>()
    private val bound=java.util.IdentityHashMap<Any,Camera>()
    private val mutableDrained=MutableStateFlow(true)
    val cameraXDrained=mutableDrained.asStateFlow()
    private val mutableHeld=MutableStateFlow(false)
    val nativeHeld=mutableHeld.asStateFlow()
    private var owner:Any?=null

    @MainThread fun expectCameraXClose(camera:Camera?){
        val live=camera?.cameraInfo?.cameraState?:return
        if(live in waiting || live.value?.type==CameraState.Type.CLOSED)return
        val observer=Observer<CameraState>{state->
            if(state.type==CameraState.Type.CLOSED){
                waiting.remove(live)?.let(live::removeObserver)
                refreshDrained()
            }
        }
        waiting[live]=observer
        refreshDrained()
        live.observeForever(observer)
    }
    private fun refreshDrained(){mutableDrained.value=waiting.isEmpty()&&bound.isEmpty()}
    @MainThread fun cameraXBound(token:Any,camera:Camera){
        bound[token]=camera;refreshDrained()
    }
    @MainThread fun cameraXUnbound(token:Any){
        val camera=bound.remove(token)
        expectCameraXClose(camera);refreshDrained()
    }
    @MainThread fun acquire(token:Any):Boolean{
        if(owner!=null||!mutableDrained.value||MaxRawRuntime.busy.value||SpCameraIntake.state.value.busy)return false
        owner=token;mutableHeld.value=true;return true
    }
    @MainThread fun released(token:Any){
        if(owner===token){owner=null;mutableHeld.value=false}
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.hardware.DataSpace
import android.os.PowerManager
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.ExportRuntimeState
import com.argentroom.app.export.ExportWorkRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One observation of the actual CameraX surface request, not a guessed device capability. */
internal data class CameraLookSurface(val serial:Long,val sdr:Boolean)
private data class CameraLookSource(val serial:Long,val dataSpace:Int?)
internal enum class CameraLiveLookStatus { OFF, PREPARING, ACTIVE, ASSUMED_ACTIVE, ORIGINAL }
internal enum class CameraLiveLookAdmission { STANDARD, ASSUMED, DENIED }
internal data class CameraLiveLookPresentation(
    val status:CameraLiveLookStatus, val unknownSurfaceSerial:Long?,
)

/** An unknown *reported* SDR tag can only be assumed after an explicit
 * grant for this exact surface. A missing/unreadable tag, new surface,
 * known wide gamut or HDR is not that grant. */
@RequiresApi(33)
internal fun cameraLiveLookAdmission(
    negotiatedSdr:Boolean, dataSpace:Int?, sourceSerial:Long?, grantedSerial:Long?,
):CameraLiveLookAdmission = when {
    !negotiatedSdr||sourceSerial==null -> CameraLiveLookAdmission.DENIED
    cameraLiveLookStandardSdr(dataSpace) -> CameraLiveLookAdmission.STANDARD
    dataSpace==DataSpace.DATASPACE_UNKNOWN&&sourceSerial==grantedSerial -> CameraLiveLookAdmission.ASSUMED
    else -> CameraLiveLookAdmission.DENIED
}

/** Never turn a requested mode or a finished bake into a claim that real
 * preview pixels are affected. The renderer must report attachment. */
internal fun cameraLiveLookStatus(
    requested:Boolean, available:Boolean, failed:Boolean,
    tableReady:Boolean, installed:Boolean, assumed:Boolean=false,
):CameraLiveLookStatus = when {
    !requested -> CameraLiveLookStatus.OFF
    !available||failed -> CameraLiveLookStatus.ORIGINAL
    installed&&tableReady -> if(assumed)CameraLiveLookStatus.ASSUMED_ACTIVE else CameraLiveLookStatus.ACTIVE
    !tableReady -> CameraLiveLookStatus.PREPARING
    else -> CameraLiveLookStatus.ORIGINAL
}

internal fun isCameraLiveLookEligible(app:Context):Boolean {
    if(Build.VERSION.SDK_INT<33)return false
    val memory=app.getSystemService(ActivityManager::class.java)?:return false
    val power=app.getSystemService(PowerManager::class.java)?:return false
    return !memory.isLowRamDevice&&!power.isPowerSaveMode&&
        power.currentThermalStatus<PowerManager.THERMAL_STATUS_SEVERE
}

/** No SurfaceView, no photograph readback. A TextureView renders into its
 * parent's hardware display list; its ancestor effect filters only the finder
 * content. The AndroidView parent itself contains no Compose controls. */
internal fun finderTexture(view:View):TextureView? {
    fun visit(v:View):List<TextureView>? {
        return when(v){
            is android.view.SurfaceView -> null
            is TextureView -> listOf(v)
            is ViewGroup -> {
                val out=mutableListOf<TextureView>()
                for(i in 0 until v.childCount)out.addAll(visit(v.getChildAt(i))?:return null)
                out
            }
            else -> emptyList()
        }
    }
    return visit(view)?.singleOrNull()
}

/** DynamicRange.SDR alone is not a color gamut. The TextureView's actual
 * SurfaceTexture has a public latest-frame dataspace since API33. The
 * inspected RenderEffect backend is proven for standard SDR RGB / YUV
 * display input, not out-of-sRGB Display P3/BT2020 or unspecified sources.
 * These ordinary YUV tags are color-converted by Android display composition;
 * the LUT is applied to rendered display RGB, never to the original YUV. */
@RequiresApi(33)
internal fun cameraLiveLookStandardSdr(dataSpace:Int?):Boolean = when(dataSpace){
    DataSpace.DATASPACE_SRGB,DataSpace.DATASPACE_SRGB_LINEAR,
    DataSpace.DATASPACE_BT709,DataSpace.DATASPACE_BT601_525,
    DataSpace.DATASPACE_BT601_625,DataSpace.DATASPACE_JFIF -> true
    else -> false // unknown, wide gamut, extended/HDR: honest original finder
}

@RequiresApi(33)
private fun observedCameraLookDataSpace(view:View):Int?=runCatching{
    finderTexture(view)?.takeIf{it.isAttachedToWindow&&it.isAvailable&&it.isHardwareAccelerated}
        ?.surfaceTexture?.dataSpace
}.getOrNull()

/** Installed solely on the compatible finder view. Revocation is synchronous;
 * any driver/renderer failure leaves the ordinary view untouched. */
@RequiresApi(33)
private class FinderEffect(
    val view: PreviewView, table:CameraLiveLookTable,
    val currentSerial:Long, val grantedUnknownSerial:Long?, val expectedAdmission:CameraLiveLookAdmission,
    val changed:(Boolean)->Unit,
):AutoCloseable {
    private val effect=CameraLiveLookShader.effect(table)
    private var attached=false
    private var closed=false
    private val layout=View.OnLayoutChangeListener{_,_,_,_,_,_,_,_,_->refresh()}
    private val attach=object:View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v:View)=refresh()
        override fun onViewDetachedFromWindow(v:View)=remove()
    }

    init {
        view.addOnLayoutChangeListener(layout)
        view.addOnAttachStateChangeListener(attach)
        refresh()
    }
    private fun refresh() {
        if(closed)return
        val texture=finderTexture(view)
        val ready=view.isAttachedToWindow&&view.isHardwareAccelerated&&
            view.width>0&&view.height>0&&texture?.isAvailable==true&&texture.isHardwareAccelerated&&
            cameraLiveLookAdmission(true,observedCameraLookDataSpace(view),currentSerial,grantedUnknownSerial)==expectedAdmission
        if(!ready){remove();return}
        if(!attached) {
            try {
                view.setRenderEffect(effect)
                attached=true
                changed(true)
            } catch(failure:RuntimeException) {
                Diag.w("camera live look unsupported: ${failure.javaClass.simpleName}")
                remove()
            }
        }
    }
    private fun remove() {
        if(attached){
            runCatching{view.setRenderEffect(null)}
            attached=false
            changed(false)
        }
    }
    override fun close() {
        closed=true
        view.removeOnLayoutChangeListener(layout)
        view.removeOnAttachStateChangeListener(attach)
        remove()
    }
}

/** A session-local optional monitor. Not a use case or a camera binding key.
 * One last matching cube is kept (144 KB at 33³); no per-frame Kotlin work,
 * disk cache, image capture, or second analysis surface. */
@Composable
internal fun rememberCameraLiveLook(
    app: Context, preview:PreviewView, requested:Boolean, recipe:SpCameraRecipe?,
    surface:CameraLookSurface?, streaming:Boolean, visible:Boolean, captureBusy:Boolean,
    unknownGrantSerial:Long?=null,
):CameraLiveLookPresentation {
    val allowed by produceState(false,app,requested,visible) {
        value=false
        if(requested&&visible){
            while(true){
                value=runCatching{isCameraLiveLookEligible(app)}.getOrDefault(false)
                delay(2000)
            }
        }
    }
    // Metadata-only, bounded polling, only after the user opts in. No
    // pixel readback, listener replacement or additional camera surface.
    val observed by produceState<CameraLookSource?>(null,requested,visible,streaming,surface){
        value=null
        if(Build.VERSION.SDK_INT>=33&&requested&&visible&&streaming&&surface?.sdr==true){
            while(true){
                value=CameraLookSource(surface.serial,observedCameraLookDataSpace(preview))
                delay(250)
            }
        }
    }
    val source=observed?.takeIf{it.serial==surface?.serial}
    val admission=if(Build.VERSION.SDK_INT>=33)cameraLiveLookAdmission(surface?.sdr==true,
        source?.dataSpace,source?.serial,unknownGrantSerial)else CameraLiveLookAdmission.DENIED
    // Expose the consent action only after real UNKNOWN=0, not before
    // metadata arrives or when its accessor fails; never for HDR/P3.
    val unknownSurface=source?.serial?.takeIf{requested&&visible&&streaming&&
        surface?.sdr==true&&source?.dataSpace==DataSpace.DATASPACE_UNKNOWN}
    LaunchedEffect(source,requested,admission){
        if(requested&&source!=null&&source.dataSpace!=null)
            Diag.i("camera live look source surface=${source.serial} dataspace=${source.dataSpace} admission=${admission.name}")
    }
    val exports by ExportWorkRuntime.state.collectAsStateWithLifecycle()
    val exportBusy=exports is ExportRuntimeState.Running
    var cached by remember{mutableStateOf<Pair<SpCameraRecipe,CameraLiveLookTable>?>(null)}
    var failed by remember(requested,recipe){mutableStateOf(false)}
    val available=requested&&visible&&allowed&&streaming&&surface?.sdr==true&&admission!=CameraLiveLookAdmission.DENIED
    val cube=cached?.takeIf{it.first==recipe}?.second
    // A changed recipe instantly removes its old effect. Native work is
    // cooperatively cancelled on camera closure, newer recipe or shutter.
    // A completed cube can remain visible during a shutter, but no new bake.
    LaunchedEffect(available,captureBusy,exportBusy,recipe,failed,cube) {
        if(!available||captureBusy||exportBusy||failed||cube!=null||recipe==null)return@LaunchedEffect
        delay(300)
        if(SpCameraIntake.state.value.busy||ExportWorkRuntime.state.value is ExportRuntimeState.Running)
            return@LaunchedEffect
        try {
            val table=withContext(ProcessDispatchers.default){bakeCameraLiveLook(app,recipe)}
            cached=recipe to table
        } catch(c:CancellationException){throw c}
        catch(t:Throwable){
            Diag.w("camera live look bake unavailable: ${t.javaClass.simpleName}")
            failed=true
        }
    }
    var installed by remember{mutableStateOf(false)}
    val drawable=available&&cube!=null&&!failed
    DisposableEffect(preview,drawable,cube,surface,admission,unknownGrantSerial) {
        installed=false
        if(!drawable||Build.VERSION.SDK_INT<33||cube==null||surface==null)return@DisposableEffect onDispose{}
        val binding=try {
            FinderEffect(preview,cube,surface.serial,unknownGrantSerial,admission){active->
                installed=active
                Diag.i("camera live look render-node active=$active surface=${surface.serial} range=SDR admission=${admission.name}")
            }
        } catch(t:Throwable) {
            Diag.w("camera live look renderer unavailable: ${t.javaClass.simpleName}")
            null
        }
        onDispose { binding?.close();installed=false }
    }
    return CameraLiveLookPresentation(cameraLiveLookStatus(requested,available,failed,cube!=null,
        installed&&drawable,assumed=admission==CameraLiveLookAdmission.ASSUMED),unknownSurface)
}

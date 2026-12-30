// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import java.io.InputStream
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun OpticRecoveryDialog(native:()->Unit,system:()->Unit,dismiss:()->Unit){
    AlertDialog(onDismissRequest=dismiss,title={Text(stringResource(R.string.camera_optic_recheck))},
        text={Text(stringResource(R.string.camera_optic_recheck_note))},
        confirmButton={TextButton(onClick=native){Text(stringResource(R.string.camera_native_optics))}},
        dismissButton={Column {
            TextButton(onClick=system){Text(stringResource(R.string.camera_system_title))}
            TextButton(onClick=dismiss){Text(stringResource(android.R.string.cancel))}
        }})
}

// Only a browse hint. The editor decoder still validates the actual source.
// Read at most the first 64 KiB of TIFF IFD0, never infer RAW from a filename.
internal fun dngHeader(input:InputStream):Boolean {
    val b=ByteArray(65536)
    var count=0
    fun fill(n:Int):Boolean {
        if(n !in 0..b.size)return false
        while(count<n){
            val read=input.read(b,count,n-count)
            if(read<=0)return false
            count+=read
        }
        return true
    }
    if(!fill(8))return false
    val little=b[0]==73.toByte()
    if(b[0]!=b[1] || (!little && b[0]!=77.toByte()))return false
    val buffer=java.nio.ByteBuffer.wrap(b).order(if(little)java.nio.ByteOrder.LITTLE_ENDIAN else java.nio.ByteOrder.BIG_ENDIAN)
    if(buffer.getShort(2).toInt()!=42)return false
    val offset=buffer.getInt(4)
    if(offset !in 8..65534 || !fill(offset+2))return false
    val entries=buffer.getShort(offset).toInt() and 65535
    if(!fill(offset+2+entries*12))return false
    for(i in 0 until entries){
        val pos=offset+2+i*12
        if((buffer.getShort(pos).toInt() and 65535)==50706 && buffer.getShort(pos+2).toInt()==1 &&
            buffer.getInt(pos+4)==4 && b[pos+8].toInt()==1)return true
    }
    return false
}

private enum class ExternalFinderActivity { CAMERA, DOCUMENT }

/** Mounted instead of both in-app viewfinders. Never scan a user's library or
 * trust result.data from the camera. Only the user's OpenDocument grant is read. */
@Composable
internal fun SystemCameraReturn(close:()->Unit,open:(Uri,Boolean)->Unit){
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val scope=rememberCoroutineScope()
    var returned by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    // External activities can outlive this Activity instance. The registry's
    // result clears the same saved flight, irrespective of RESULT_OK/CANCELED.
    var external by rememberSaveable { mutableStateOf<ExternalFinderActivity?>(null) }
    fun idle()=!starting&&!reading&&external==null
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        if(external!=ExternalFinderActivity.CAMERA)return@rememberLauncherForActivityResult
        external=null
        // This says only that the camera activity returned, never that it saved a file.
        returned=true
        Diag.i("system finder returned")
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
        if(external!=ExternalFinderActivity.DOCUMENT)return@rememberLauncherForActivityResult
        external=null
        if(uri==null)return@rememberLauncherForActivityResult
        if(uri.scheme!="content"){failed=true;return@rememberLauncherForActivityResult}
        reading=true
        scope.launch {
            val hint=withContext(ProcessDispatchers.io){
                runCatching{
                    val resolver=context.contentResolver
                    val raw=checkNotNull(resolver.openInputStream(uri)).use { dngHeader(it) }
                    runCatching{resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
                    raw
                }.getOrNull()
            }
            lifecycle.withResumed {
                reading=false
                if(hint==null)failed=true else {
                    Diag.i("system import dngHeader=$hint")
                    open(uri,hint)
                }
            }
        }
    }
    fun canLaunch()=lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    fun launchCamera(){
        if(!idle() || !canLaunch())return
        failed=false
        starting=true
        scope.launch{
            val drained=withTimeoutOrNull(4500L){
                // All leases must be clear together. Do not launch with an
                // earlier, stale observation after waiting for another owner.
                combine(NativeOpticOwnership.cameraXDrained,NativeOpticOwnership.nativeHeld,
                    MaxRawRuntime.busy,SpCameraIntake.state){cameraX,native,maxRaw,intake->
                    cameraX&&!native&&!maxRaw&&!intake.busy
                }.first{it}
            }==true
            starting=false
            if(!drained || !canLaunch() || !NativeOpticOwnership.cameraXDrained.value ||
                NativeOpticOwnership.nativeHeld.value || MaxRawRuntime.busy.value || SpCameraIntake.state.value.busy){
                failed=true
                return@launch
            }
            // Still mode exposes the OEM mode selector. IMAGE_CAPTURE can return
            // just a thumbnail and cannot request a vendor RAW/high-res mode.
            external=ExternalFinderActivity.CAMERA
            runCatching { camera.launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
                .onFailure {
                    external=null
                    failed=true;Diag.w("system finder failed ${it.javaClass.simpleName}")
                }
        }
    }
    fun chooseOriginal(){
        if(!idle() || !canLaunch())return
        failed=false
        external=ExternalFinderActivity.DOCUMENT
        runCatching{picker.launch(arrayOf("image/*","application/octet-stream","image/x-adobe-dng"))}
            .onFailure{external=null;failed=true}
    }
    fun dismiss(){
        if(reading||external!=null)return
        // The user may cancel while we are still waiting for the in-app
        // camera to close. Never start the OEM camera after this cancellation.
        scope.coroutineContext.cancelChildren()
        starting=false
        close()
    }
    val launchLabel=stringResource(if(returned)R.string.camera_system_reopen else R.string.camera_system_launch)
    val importLabel=stringResource(R.string.camera_system_import)
    AlertDialog(onDismissRequest=::dismiss,
        title={Text(stringResource(R.string.camera_system_title))},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(stringResource(if(returned)R.string.camera_system_return else R.string.camera_system_note))
            val status=when{
                starting->R.string.camera_system_wait_release
                external==ExternalFinderActivity.CAMERA->R.string.camera_system_wait_camera
                external==ExternalFinderActivity.DOCUMENT->R.string.camera_system_wait_document
                reading->R.string.camera_system_reading
                failed->R.string.camera_system_failed
                else->null
            }
            if(status!=null)Text(stringResource(status),
                color=if(failed)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
            // Keep both actions available again after either external result.
            // Full-width, scrollable controls avoid clipping at large text sizes.
            if(returned){
                Button(onClick=::chooseOriginal,enabled=idle(),modifier=Modifier.fillMaxWidth()){Text(importLabel)}
                OutlinedButton(onClick=::launchCamera,enabled=idle(),modifier=Modifier.fillMaxWidth()){Text(launchLabel)}
            }else{
                Button(onClick=::launchCamera,enabled=idle(),modifier=Modifier.fillMaxWidth()){Text(launchLabel)}
                OutlinedButton(onClick=::chooseOriginal,enabled=idle(),modifier=Modifier.fillMaxWidth()){Text(importLabel)}
            }
        }},
        confirmButton={TextButton(enabled=!reading&&external==null,onClick=::dismiss){Text(stringResource(android.R.string.cancel))}})
}

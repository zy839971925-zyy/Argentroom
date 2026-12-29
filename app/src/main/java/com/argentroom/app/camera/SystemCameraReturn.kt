// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.diagnostics.Diag
import java.io.InputStream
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
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        returned=true
        Diag.i("system finder returned")
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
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
    fun launchCamera(){
        if(starting || reading)return
        starting=true
        scope.launch{
            val drained=withTimeoutOrNull(4500L){
                NativeOpticOwnership.cameraXDrained.first{it}
                NativeOpticOwnership.nativeHeld.first{!it}
                MaxRawRuntime.busy.first{!it}
                SpCameraIntake.state.first{!it.busy}
                true
            }==true
            starting=false
            if(!drained || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)){
                failed=true
                return@launch
            }
            // Still mode exposes the OEM mode selector. IMAGE_CAPTURE can return
            // just a thumbnail and cannot request a vendor RAW/high-res mode.
            failed=false
            returned=true
            runCatching { camera.launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
                .onFailure { failed=true;Diag.w("system finder failed ${it.javaClass.simpleName}") }
        }
    }
    AlertDialog(onDismissRequest={if(!reading)close()},
        title={Text(stringResource(R.string.camera_system_title))},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text(stringResource(if(returned)R.string.camera_system_return else R.string.camera_system_note))
            if(failed)Text(stringResource(R.string.camera_system_failed))
        }},
        confirmButton={Column{
            if(!returned || failed)TextButton(enabled=!starting&&!reading,onClick=::launchCamera){
                Text(stringResource(R.string.camera_system_launch))
            }
            TextButton(enabled=!starting&&!reading,onClick={
                failed=false
                runCatching{picker.launch(arrayOf("image/*","application/octet-stream","image/x-adobe-dng"))}
                    .onFailure{failed=true}
            }){Text(stringResource(R.string.camera_system_import))}
        }},
        dismissButton={TextButton(enabled=!reading,onClick=close){Text(stringResource(android.R.string.cancel))}})
}

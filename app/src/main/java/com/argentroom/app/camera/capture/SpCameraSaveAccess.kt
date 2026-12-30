/* Argentroom — legacy public album writes are not a prerequisite for taking a photo. GPLv3. */
package com.argentroom.app.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.export.EXPORT_BRAND
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun Context.canPublishCameraShot(): Boolean =
    Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(
        this, Manifest.permission.WRITE_EXTERNAL_STORAGE,
    ) == PackageManager.PERMISSION_GRANTED

/** Retained originals have no gallery row. Reopen them after restart through the camera's
 * thumbnail and the existing editor swipe strip. Only names in our own private directory
 * are indexed, off the UI thread; there is no device photos query or bitmap decode. */
@Composable
internal fun rememberCameraRoll(): List<Uri> {
    // API 29+ only lifted the permission requirement for publishing the developed JPEG.
    // The editable camera negative is still private on ALL API levels.
    val app = LocalContext.current.applicationContext
    val archive by produceState(emptyList<Uri>(), app) {
        value = withContext(ProcessDispatchers.io) {
            val cc=currentCoroutineContext()
            SpCameraCaptureFiles.retainedOriginals(SpCameraStorage.directory(app),EXPORT_BRAND){cc.ensureActive()}
                .mapNotNull { file -> cc.ensureActive();runCatching { SpCameraStorage.uriFor(app, file) }.getOrNull() }
        }
    }
    val session by SpCameraDevelop.shots.collectAsStateWithLifecycle()
    return remember(session, archive) {
        val current = session.asReversed().filter {
            it.phase == SpShotPhase.APP_ONLY || it.phase == SpShotPhase.DONE || it.phase == SpShotPhase.FAILED
        }
        (current.map { it.original } + archive).distinct()
    }
}

/**
 * This is reached by the shutter, not by opening or recomposing a preview. Never automatically
 * take a picture on return from Android: the viewfinder may no longer face the same subject.
 */
@Composable
internal fun rememberCameraSaveChoice(): () -> CameraSaveChoice {
    if (Build.VERSION.SDK_INT >= 29) return { CameraSaveChoice.ALBUM }
    val context = LocalContext.current
    var appOnly by rememberSaveable { mutableStateOf(false) }
    var review by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var unavailable by rememberSaveable { mutableStateOf(false) }
    fun reset() {
        appOnly = false
        review = false
        denied = false
        unavailable = false
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (context.canPublishCameraShot()) reset() else {
            denied = true
            review = true
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (context.canPublishCameraShot()) reset()
    }
    if (review) AlertDialog(
        onDismissRequest = { review = false },
        title = { Text(stringResource(R.string.studio_access_save)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.studio_camera_storage_note))
                if (unavailable) Text(stringResource(R.string.studio_access_failed))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    unavailable = runCatching {
                        if (denied) {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        } else {
                            launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                    }.isFailure
                    if (unavailable) denied = true
                },
            ) {
                Text(stringResource(if (denied) R.string.spcam_open_settings else R.string.studio_camera_allow_save))
            }
        },
        dismissButton = {
            TextButton(onClick = { appOnly = true; review = false }) {
                Text(stringResource(R.string.studio_camera_private_action))
            }
        },
    )
    return {
        val choice = cameraSaveChoice(Build.VERSION.SDK_INT, context.canPublishCameraShot(), appOnly)
        if (choice == CameraSaveChoice.REVIEW) review = true
        if (choice == CameraSaveChoice.ALBUM) reset()
        choice
    }
}

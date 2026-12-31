// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.camera.maxraw.NormalRawCamera
import com.argentroom.app.camera.maxraw.NormalRawLens
import kotlinx.coroutines.withContext

internal data class FinderHardwareInventory(
    val cameraX: List<CameraHardwareLens>,
    val native: List<NativeOpticModule>,
)

/** A new provider, route set or demand starts with an empty snapshot in THIS composition.
 * Merely changing produceState's effect keys reuses the previous published value until
 * the new effect writes; a slow old CameraManager call must not leak a stale capability. */
@Composable
internal fun <T> rememberFinderInventory(
    owner: Any?, routes: Any?, enabled: Boolean, empty: T, load: suspend () -> T,
): T = key(owner, routes, enabled) {
    produceState(empty) { if (owner != null && enabled) value = load() }.value
}

@Composable
internal fun rememberFinderHardwareInventory(context: Context, provider: ProcessCameraProvider?, revision: Int = 0): FinderHardwareInventory? =
    rememberFinderInventory(provider, routes = revision, enabled = true, empty = null) {
        val current = provider ?: return@rememberFinderInventory null
        withContext(ProcessDispatchers.io) {
            val cameraX = runCatching { cameraHardwareCatalog(context, current) }.getOrDefault(emptyList())
            val native = if (Build.VERSION.SDK_INT >= 28) runCatching {
                context.getSystemService(CameraManager::class.java)?.let(::nativeOpticCatalog).orEmpty()
            }.getOrDefault(emptyList()) else emptyList()
            FinderHardwareInventory(cameraX, native)
        }
    }

/** Opening output settings while RAW is already requested does not query every piece
 * of sensor metadata again. This is enumeration only, never a camera/session open. */
@Composable
internal fun rememberFinderRawInventory(
    context: Context, owner: Any?, routes: List<CameraHardwareLens>,
    supported: Boolean, wantsRaw: Boolean, selectingOutput: Boolean,
): List<NormalRawLens> = rememberFinderInventory(owner, routes,
    enabled = supported && routes.isNotEmpty() && (wantsRaw || selectingOutput), empty = emptyList()) {
    withContext(ProcessDispatchers.io) {
        val manager = context.getSystemService(CameraManager::class.java) ?: return@withContext emptyList()
        routes.map { it.logicalId to it.physicalId }.distinct().flatMap { (parent, child) ->
            NormalRawCamera.probe(manager, parent, child)
        }
    }
}

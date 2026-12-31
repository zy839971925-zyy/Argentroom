// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.CameraSelector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.argentroom.app.diagnostics.Diag

/** CameraProvider.hasCamera returning false is evidence; a failed query is not. */
internal data class FinderFacings(val back: Boolean?, val front: Boolean?) {
    val none get() = back == false && front == false
    val uncertain get() = back == null || front == null
    val mayFlip get() = back != false && front != false

    fun useFront(requested: Boolean): Boolean = if (requested) front != false else back == false && front != false
}

@Composable
internal fun rememberFinderFacings(owner: Any?, revision: Int, has: (CameraSelector) -> Boolean): FinderFacings =
    remember(owner, revision) {
        fun available(selector: CameraSelector): Boolean? = if (owner == null) null else try {
            has(selector)
        } catch (failure: Exception) {
            // Permission still belongs to Android and the outer permission screen. Here a
            // temporary discovery failure must not prevent the ordinary bind from being tried.
            val side = if (selector === CameraSelector.DEFAULT_FRONT_CAMERA) "front" else "rear"
            Diag.w("finder inventory unknown facing=$side retry=$revision error=${failure.javaClass.simpleName}")
            null
        }
        FinderFacings(available(CameraSelector.DEFAULT_BACK_CAMERA), available(CameraSelector.DEFAULT_FRONT_CAMERA))
    }

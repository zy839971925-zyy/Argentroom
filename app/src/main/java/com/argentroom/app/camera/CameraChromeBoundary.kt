// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Keep the camera's presentation in a real, non-inline composition
 * boundary. Box itself is inline; embedding the whole camera UI in the
 * hardware/session owner also inlines its Compose-generated bookkeeping
 * into one pathological DEX method. The child may read visual state without
 * invalidating the owner solely for that read.
 *
 * Same Box layout, modifier, scope, semantics and content identity; this
 * is not an extra view/layout node and owns no camera resource or shutter.
 */
@Composable
internal fun CameraChromeBoundary(
    modifier:Modifier,
    content:@Composable BoxScope.()->Unit,
){
    Box(modifier=modifier,content=content)
}

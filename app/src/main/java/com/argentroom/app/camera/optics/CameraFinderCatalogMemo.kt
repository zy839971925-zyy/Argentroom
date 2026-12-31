// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Static public inventory and its distinct menu routes. The camera's actual
 * active module, matching physical frame, live zoom and RAW evidence must
 * still be resolved per observation/shutter; none are cached here.
 *
 * The inventory is the immutable value returned by the provider probe, not
 * a mutable CameraCharacteristics object. The provider owner, content and
 * facing invalidate together. A new generation with equal inventory still
 * cannot retain this generation's reference object.
 */
internal class FacingCameraCatalog(
    val routes:List<CameraHardwareLens>,
    val selectable:List<CameraHardwareLens>,
)

@Composable
internal fun rememberFacingCameraCatalog(
    providerOwner:Any?,inventory:List<CameraHardwareLens>?,front:Boolean,
):FacingCameraCatalog = remember(providerOwner,inventory,front){
    val routes=inventory.orEmpty().filter { it.front==front }
    FacingCameraCatalog(routes,publicCameraLensChoices(routes))
}

/** RAW readout main eligibility and the observed optical unity are distinct.
 * Keep their existing precedence, even on a variable-optical parent.
 */
internal class FinderOpticalReference(
    val main:CameraHardwareLens?,
    val unity:CameraHardwareLens?,
    val anchors:List<OpticAnchor>,
)

@Composable
internal fun rememberFinderOpticalReference(
    catalog:FacingCameraCatalog,observedAtUnity:String?,unityFocal:FinderUnityFocal?=null,
):FinderOpticalReference = remember(catalog,observedAtUnity,unityFocal){
    val main=catalog.routes.singleOrNull { it.mainMatch }
        ?:catalog.routes.singleOrNull { it.id==observedAtUnity }
        ?:catalog.routes.singleOrNull()?.takeIf{it.physicalId==null}
    val unity=finderOpticalUnity(catalog.routes,observedAtUnity)
    FinderOpticalReference(main,unity,opticalAnchors(unity,catalog.selectable,unityFocal))
}

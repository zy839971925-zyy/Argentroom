// SPDX-License-Identifier: GPL-3.0-or-later
// Physical camera picker and the distinction between a requested and an observed lens.
@file:JvmName("SpCameraControlsKt")
@file:JvmMultifileClass

package com.argentroom.app.camera

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spClickable
import com.argentroom.app.ui.StudioDropdown
import com.argentroom.app.ui.StudioDropdownItem
import com.argentroom.app.ui.StudioMenuAnchor
import com.argentroom.app.ui.glassPalette
import kotlin.math.max

@Composable
internal fun FinderLensOptions(
    lenses: List<CameraHardwareLens>,
    selectedLens: CameraHardwareLens?,
    onSelect: (CameraHardwareLens?) -> Unit,
) {
    for (choice in listOf<CameraHardwareLens?>(null) + lenses) {
        val label = when {
            choice == null -> stringResource(R.string.camera_lens_auto)
            choice.equivalentMm != null -> stringResource(R.string.camera_lens_mm,
                choice.equivalentMm, choice.physicalId ?: choice.logicalId)
            else -> stringResource(R.string.camera_lens_id, choice.physicalId ?: choice.logicalId)
        }
        StudioDropdownItem(
            text = {
                Column{
                    Text(label, style = SpDesign.parameter, color = glassPalette().ink)
                    if(choice!=null)Text(stringResource(when(choice.opticalRawSupport){
                        true->R.string.camera_lens_raw_advertised
                        false->R.string.camera_lens_no_raw
                        null->R.string.camera_lens_raw_unknown
                    }),style=SpDesign.help,color=glassPalette().ink.copy(alpha=.78f))
                }
            },
            leadingIcon = { CheckSlot(choice == selectedLens) },
            modifier = Modifier.semantics { selected = choice == selectedLens },
            onClick = { onSelect(choice) },
        )
    }
}

@Composable
internal fun CameraLensDial(
    lenses: List<CameraHardwareLens>,
    current: CameraHardwareLens?,
    enabled: Boolean,
    finder:FinderOpticLabel?=null,
    openNative: (() -> Unit)?=null,
    openSystem:(()->Unit)?=null,
    select: (CameraHardwareLens?) -> Unit,
) {
    var open by remember(enabled, current) { mutableStateOf(false) }
    val short = current?.equivalentMm?.let { "$it mm" } ?: current?.physicalId ?: current?.logicalId
        ?: stringResource(R.string.studio_auto)
    val live=finder?.let { liveFinderOpticText(it) }
    val description = listOfNotNull(stringResource(R.string.camera_lenses) + " · " + short,live).joinToString(" · ")
    StudioMenuAnchor {
        Box(
            Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp, max = 172.dp)
                .spClickable(enabled) { open = true }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Column {
                Text(stringResource(R.string.camera_lens_control,short),style=SpDesign.parameter,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=if(current!=null)SpStyle.accent else SpStyle.primary)
                if(live!=null)Text(live,style=SpDesign.label,maxLines=2,overflow=TextOverflow.Ellipsis,color=SpStyle.primary)
            }
        }
        StudioDropdown(expanded = enabled && open, onDismissRequest = { open = false }) {
            FinderLensOptions(lenses, current) { choice ->
                open = false
                if (enabled) select(choice)
            }
            if(openSystem!=null)StudioDropdownItem(
                text={Text(stringResource(R.string.camera_system_title),style=SpDesign.parameter,color=glassPalette().ink)},
                onClick={open=false;if(enabled)openSystem()},
            )
            if(openNative!=null) StudioDropdownItem(
                text={Column{
                    Text(stringResource(R.string.camera_native_optics),style=SpDesign.parameter,color=glassPalette().ink)
                    Text(stringResource(R.string.camera_native_optics_menu_note),style=SpDesign.help,color=glassPalette().ink.copy(alpha=.78f))
                }},
                onClick={open=false;if(enabled)openNative()},
            )
        }
    }
}

@Composable
internal fun liveFinderOpticText(note:FinderOpticLabel):String {
        val module=listOfNotNull(note.id?.let{"#$it"},note.equivalent?.let{"≈$it mm"}).joinToString(" · ")
        return when(note.proof){
            FinderOpticProof.IDLE->stringResource(R.string.camera_optic_wait)
            FinderOpticProof.UNKNOWN->stringResource(R.string.camera_optic_unknown)
            FinderOpticProof.NOT_CONFIRMED->stringResource(R.string.camera_optic_not_confirmed)
            FinderOpticProof.CONFIRMED->stringResource(R.string.camera_optic_live,module)
            FinderOpticProof.LOGICAL_ACTIVE->stringResource(R.string.camera_optic_active,module)
        }
    }

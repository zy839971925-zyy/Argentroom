/* Argentroom — compact camera output controls, no live-render side effects. GPL-3.0-or-later. */
package com.argentroom.app.camera

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.ui.EnhancedSlider
import com.argentroom.app.ui.StudioButton
import com.argentroom.app.ui.StudioQuietButton

private val cameraFormats = listOf(
    "135" to R.string.sp_edge_135, "135_half" to R.string.sp_edge_half,
    "120_645" to R.string.sp_edge_645, "120_6x6" to R.string.sp_edge_6x6,
    "120_6x7" to R.string.sp_edge_6x7, "120_6x8" to R.string.sp_edge_6x8,
    "120_6x9" to R.string.sp_edge_6x9, "135_xpan" to R.string.sp_edge_xpan,
    "120_6x12" to R.string.sp_edge_6x12, "120_6x17" to R.string.sp_edge_6x17,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CameraOutputDialog(current: CameraOutputPreset?, pixelLimit: CameraPixelLimit, availablePixels: Long,
    separatelyAdvertisedRawPixels: Long? = null,
    onDismiss: () -> Unit, onApply: (CameraOutputPreset?, CameraPixelLimit) -> Unit) {
    var draft by remember(current) { mutableStateOf(current ?: CameraOutputPreset()) }
    var limit by remember(pixelLimit) { mutableStateOf(pixelLimit) }
    val reduce = LocalSpReduceMotion.current

    fun edgeChange(value: CameraOutputPreset) {
        draft = if (value.canStamp) value else value.copy(stamp = CameraStamp.NONE)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.camera_output_title)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.camera_output_next_shot), fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.camera_output_description), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(stringResource(R.string.camera_output_pixels), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.camera_output_pixels_note), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                separatelyAdvertisedRawPixels?.let {
                    Text(stringResource(R.string.camera_independent_sensor_mode, it / 1_000_000),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (choice in (CameraPixelLimit.available(availablePixels) + limit).distinct().sortedBy { it.ordinal }) {
                        FilterChip(selected = choice == limit, onClick = { limit = choice },
                            label = { Text(when (choice) {
                                CameraPixelLimit.MP12 -> "12 MP"
                                CameraPixelLimit.MP24 -> "24 MP"
                                CameraPixelLimit.MP48 -> "48 MP"
                                CameraPixelLimit.MAX -> stringResource(R.string.camera_output_highest)
                            }) })
                    }
                }
                CaptureOutputSwitch(stringResource(R.string.sp_edge_show), draft.filmEdge) {
                    edgeChange(draft.copy(filmEdge = it))
                }
                AnimatedVisibility(draft.filmEdge, enter = SpMotion.revealPanel(reduce), exit = SpMotion.hidePanel(reduce)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.sp_edge_format), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.camera_output_format_note), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            cameraFormats.forEach { (id, label) ->
                                FilterChip(selected = id == draft.format, onClick = { edgeChange(draft.copy(format = id)) },
                                    label = { Text(stringResource(label)) })
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((id, label) in listOf("strip" to R.string.sp_edge_strip, "filed" to R.string.sp_edge_filed))
                                FilterChip(selected = draft.mode == id, onClick = { draft = draft.copy(mode = id) },
                                    label = { Text(stringResource(label)) })
                        }
                        EnhancedSlider(stringResource(R.string.sp_edge_fog), draft.fog, 0f..4f,
                            { draft = draft.copy(fog = it) }, step = 0f, decimals = 2, default = 1f)
                        EnhancedSlider(stringResource(R.string.sp_edge_leaks), draft.leaks, 0f..4f,
                            { draft = draft.copy(leaks = it) }, step = 0f, decimals = 2, default = 0f)
                    }
                }
                Text(stringResource(R.string.camera_output_stamp_title), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(CameraStamp.NONE to R.string.frame_caption_none,
                        CameraStamp.DATE to R.string.frame_caption_date,
                        CameraStamp.DATA to R.string.frame_caption_shot,
                        CameraStamp.BOTH to R.string.camera_output_both).forEach { (mode, label) ->
                        FilterChip(selected = draft.stamp == mode, enabled = draft.canStamp || mode == CameraStamp.NONE,
                            onClick = { draft = draft.copy(stamp = mode) }, label = { Text(stringResource(label)) })
                    }
                }
                Text(stringResource(when {
                    !draft.canStamp -> R.string.camera_output_pano_note
                    draft.filmEdge -> R.string.camera_output_rebate_note
                    else -> R.string.camera_output_footer_note
                }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (draft.stamp == CameraStamp.DATE || draft.stamp == CameraStamp.BOTH)
                    CaptureOutputSwitch(stringResource(R.string.sp_edge_date_dots), draft.dotDate) {
                        draft = draft.copy(dotDate = it)
                    }
                Text(stringResource(R.string.camera_output_glow_title), style = MaterialTheme.typography.titleSmall)
                CaptureOutputSwitch(stringResource(R.string.camera_output_override_halo), draft.halation != null) {
                    draft = draft.copy(halation = if (it) 1f else null)
                }
                draft.halation?.let { amount ->
                    EnhancedSlider(stringResource(R.string.editor_hal_amount), amount, 0f..4f,
                        { draft = draft.copy(halation = it) }, step = 0f, decimals = 2, default = 1f)
                }
                CaptureOutputSwitch(stringResource(R.string.camera_output_headroom), draft.headroomEv != null) {
                    draft = draft.copy(headroomEv = if (it) 4f else null)
                }
                draft.headroomEv?.let { ev ->
                    EnhancedSlider(stringResource(R.string.camera_output_headroom), ev, 0f..8f,
                        { draft = draft.copy(headroomEv = it) }, step = 0f, decimals = 2, default = 4f)
                }
                StudioQuietButton(onClick = { onApply(null, limit) }) { Text(stringResource(R.string.camera_output_inherit)) }
            }
        },
        confirmButton = { StudioButton(onClick = { onApply(draft, limit) }, enabled = draft.valid()) {
            Text(stringResource(R.string.camera_output_apply))
        } },
        dismissButton = { StudioQuietButton(onClick = onDismiss) { Text(stringResource(R.string.editor_cancel)) } },
    )
}

@Composable
private fun CaptureOutputSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

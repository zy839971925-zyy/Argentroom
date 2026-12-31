// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.argentroom.app.R
import com.argentroom.app.look.ContactFrames

/** Non-persistent low-resolution impressions of the *same* existing source revision.
 * Selecting a proof only changes this magnifier. The user's recipe is written on Apply. */
internal data class ProofPlate(val id: String, val label: String, val pixels: ImageBitmap)

internal fun proofPlates(labels: Map<String, String>, frames: ContactFrames): List<ProofPlate> {
    if (frames.unavailable) return emptyList()
    // The renderer already limits its memory; keep four plates on this table, never originals.
    // Frames are an LRU: old offscreen impressions may legitimately still be in memory.
    // Present only the ordered (visible, eligible) catalog supplied by the picker.
    return labels.asSequence().mapNotNull { (id, title) ->
        val image = frames.images[id] ?: return@mapNotNull null
        if (image.width in 1..256 && image.height in 1..256) ProofPlate(id, title, image) else null
    }.take(4).toList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioProofTableEntry(
    plates: List<ProofPlate>, generation: Any?, current: String, enabled: Boolean,
    canApply: () -> Boolean, onApply: (String) -> Unit,
) {
    // Do not save pixels, a URI or a pending choice to a Bundle. Changing images invalidates
    // this temporary mount; process death and cancelling the comparison cannot edit a photo.
    var mounted by remember(generation) { mutableStateOf<List<ProofPlate>?>(null) }
    val currentApply by rememberUpdatedState(onApply)
    val valid by rememberUpdatedState(canApply)
    val guest = rememberProofGuest(
        generation, current, valid = { enabled && valid() },
        commit = { id -> if (enabled && valid() && id != current) currentApply(id) },
        fallback = { mounted = it },
    )
    val available = enabled && generation != null && plates.size >= 2
    // Native proofing remains one tap away; the animated surface is a separate
    // deliberate opt-in, with no prewarmed engine or changed rendering pipeline.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(
            modifier = Modifier.testTag("proof-table.open"),
            enabled = available,
            onClick = { if (valid() && plates.size >= 2) mounted = plates.toList() },
        ) { Text(stringResource(R.string.proof_table)) }
        if (guest != null) {
            TextButton(
                modifier = Modifier.testTag("proof-table.motion"),
                enabled = available,
                onClick = { if (valid()) guest(plates) },
            ) { Text(stringResource(R.string.proof_table_motion)) }
        }
    }
    val shown = mounted ?: return
    StudioProofTableDialog(
        shown, current, enabled = enabled, onCancel = { mounted = null },
        onCommit = { id ->
            mounted = null
            if (valid() && enabled && shown.any { it.id == id } && id != current) currentApply(id)
        },
    )
}

@Composable
internal fun StudioProofTableDialog(
    plates: List<ProofPlate>, current: String, enabled: Boolean,
    onCancel: () -> Unit, onCommit: (String) -> Unit,
) {
    var selected by remember(plates) {
        mutableStateOf(plates.firstOrNull { it.id == current }?.id ?: plates.first().id)
    }
    val plate = plates.first { it.id == selected }
    val reference = plates.firstOrNull { it.id == current } ?: plates.first()
    val reduced = LocalSpReduceMotion.current
    // Navigator chrome follows the user's daylight/darkroom setting; the actual proof and its
    // surrounding viewing matte have identical pixel colours in both themes.
    val dark = com.argentroom.app.ui.LocalStudioResolvedDark.current
    val colors = if (dark) com.argentroom.app.ui.spektraDarkScheme() else com.argentroom.app.ui.spektraLightScheme()
    Dialog(onDismissRequest = onCancel) {
        MaterialTheme(colorScheme = colors) {
            Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp) {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    val wide = maxWidth >= 480.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.6f
                    val proofHeight = (maxHeight * .39f).coerceIn(72.dp, 240.dp)
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.proof_table), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.proof_table_screen_proofs), style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().height(proofHeight), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            // Keep one real reference pinned as the candidate changes. Only split
                            // wide viewports; a small screen gets one legible image, not two stamps.
                            if (wide && reference.id != selected) {
                                Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xff131313))
                                    .testTag("proof-table.reference")) { ProofWindow(reference) }
                            }
                            Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xff131313)),
                                contentAlignment = Alignment.Center) {
                                if (reduced) ProofWindow(plate) else Crossfade(
                                    targetState = plate, animationSpec = SpMotion.easeOut(120), label = "proofLoupe",
                                ) { ProofWindow(it) }
                            }
                        }
                        Text(if (wide && reference.id != selected) reference.label + "  /  " + plate.label else plate.label,
                            style = MaterialTheme.typography.titleMedium)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            plates.forEach { choice ->
                                FilterChip(
                                    selected = choice.id == selected,
                                    onClick = { selected = choice.id },
                                    label = { Text(choice.label) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("proof-table.pick." + choice.id),
                                )
                            }
                        }
                        // Wrap instead of clipping action labels at 2× font on narrow handsets.
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                            Button(
                                enabled = enabled && selected != current,
                                onClick = { onCommit(selected) },
                                modifier = Modifier.testTag("proof-table.apply"),
                            ) { Text(stringResource(R.string.proof_table_use)) }
                            TextButton(onClick = onCancel, modifier = Modifier.testTag("proof-table.close")) {
                                Text(stringResource(android.R.string.cancel))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProofWindow(plate: ProofPlate) {
    Image(plate.pixels, contentDescription = plate.label, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
}

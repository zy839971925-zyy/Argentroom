/*
 * Argentroom for Android — optional, same-frame 800T headroom comparison. GPLv3.
 */
package com.argentroom.app.silverphase

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.argentroom.app.R
import com.argentroom.app.look.CineStillHalo
import com.argentroom.app.look.ContactFrames
import com.argentroom.app.look.HeadroomDraft
import com.argentroom.app.look.LiveContact
import java.text.NumberFormat
import kotlinx.coroutines.flow.flowOf

/** Unlike a quick chip, this opens a private draft. No edit or image work until a tap. */
@Composable
internal fun SpHeadroomPhoto(
    halo: CineStillHalo,
    contact: LiveContact,
    enabled: Boolean,
    onApply: (Float) -> Unit,
) {
    val owner = LocalLifecycleOwner.current.lifecycle
    val title = stringResource(R.string.sp_800t_proof)
    val ready = enabled && halo.canAdjustHeadroom && contact.revision != null
    var open by remember(contact.uri, contact.revision, halo, owner, ready) { mutableStateOf(false) }
    SpTextAction(title, ready, color = SpStyle.accent) {
        if (owner.currentState == Lifecycle.State.RESUMED && contact.canUseNow()) open = true
    }
    if (!open || !ready) return

    // A new generation never inherits a photo or an uncommitted choice. A custom value
    // stays intact: 1 EV is only the initially inspected example when none matches.
    var choice by remember {
        mutableStateOf(HeadroomDraft.entries.firstOrNull { it.ev == halo.headroomEv } ?: HeadroomDraft.SOFT)
    }
    var frames by remember { mutableStateOf(ContactFrames()) }
    var finished by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_DESTROY) {
                open = false
                frames = ContactFrames()
            }
        }
        owner.addObserver(observer)
        onDispose { owner.removeObserver(observer) }
    }
    LaunchedEffect(owner, contact.revision) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!open || finished) return@repeatOnLifecycle
            // One compact source, three serial previews, then release. Switching between
            // the finished images below has no callback into the engine.
            contact.watch(flowOf(HeadroomDraft.entries.map { it.name })) { update ->
                if (open && owner.currentState == Lifecycle.State.RESUMED) frames = update
            }
            finished = true
        }
    }

    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.widthIn(max = 416.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                .semantics { paneTitle = title },
            shape = RoundedCornerShape(22.dp),
            color = SpStyle.canvas,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val locale = LocalConfiguration.current.locales[0]
                val current = remember(locale, halo.headroomEv) {
                    NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 6 }
                        .format(halo.headroomEv.toDouble())
                }
                Text(
                    stringResource(R.string.sp_800t_proof_current, current),
                    modifier = Modifier.semantics { heading() }, style = SpDesign.panelTitle,
                )
                val displayedChoice = choice
                val image = frames.images[displayedChoice.name]
                SpProofLimits(image) { mask, _ ->
                    Box(
                        Modifier.fillMaxWidth().height(178.dp).clip(RoundedCornerShape(10.dp)).background(SpStyle.ink),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (image != null) {
                            // Deliberately no crossfade between light levels.
                            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            ProofHatch(mask)
                        } else {
                            Text(
                                stringResource(if (finished) R.string.sp_800t_proof_failed else R.string.editor_status_rendering_preview),
                                style = SpDesign.parameter, color = SpStyle.secondaryText, textAlign = TextAlign.Center,
                            )
                        }
                    }
                    HeadroomThumbnails(frames, choice, finished) { choice = it }
                }
                Text(
                    stringResource(R.string.sp_800t_proof_tip),
                    style = SpDesign.panelSummary, color = SpStyle.secondaryText,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.End),
                ) {
                    SpTextAction(stringResource(R.string.editor_cancel)) { open = false }
                    SpTextAction(
                        stringResource(R.string.sp_800t_proof_apply, displayedChoice.ev.toInt()),
                        enabled = image != null && displayedChoice.ev != halo.headroomEv,
                        color = SpStyle.accent,
                    ) {
                        // Re-check both the owner and the image named on the button. A second
                        // tap can arrive after another choice but before the next composition.
                        if (!open || !contact.canUseNow() || owner.currentState != Lifecycle.State.RESUMED) {
                            open = false
                        } else if (image != null && choice == displayedChoice && displayedChoice.ev != halo.headroomEv &&
                            frames.images[displayedChoice.name] === image
                        ) {
                            open = false
                            onApply(displayedChoice.ev)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeadroomThumbnails(
    frames: ContactFrames,
    choice: HeadroomDraft,
    finished: Boolean,
    select: (HeadroomDraft) -> Unit,
) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in HeadroomDraft.entries) {
            val picture = frames.images[option.name]
            val active = option == choice
            val label = stringResource(option.label)
            val status = if (picture != null) label else label + " · " +
                stringResource(if (finished) R.string.sp_800t_proof_failed else R.string.editor_status_rendering_preview)
            val shape = RoundedCornerShape(10.dp)
            Column(
                Modifier.weight(1f).heightIn(min = SpDesign.hitSize)
                    .semantics { contentDescription = status; selected = active }
                    .spPressable(enabled = picture != null, role = Role.RadioButton) { select(option) }
                    .clip(shape).background(SpStyle.well)
                    .border(1.5.dp, if (active) SpStyle.accent else Color.Transparent, shape)
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(56.dp)) {
                    if (picture != null) SpContactProof(picture)
                }
                Text(
                    stringResource(R.string.sp_800t_proof_ev, option.ev.toInt()),
                    color = if (active) SpStyle.accent else SpStyle.primary, style = SpDesign.parameter,
                    modifier = Modifier.padding(top = 5.dp, bottom = 2.dp).clearAndSetSemantics {},
                )
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.silverphase

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.argentroom.app.R
import com.argentroom.app.editor.FoliageBook
import com.argentroom.app.editor.DirTrial
import com.argentroom.app.editor.LightBracket
import com.argentroom.app.editor.lightSettings
import com.argentroom.app.editor.CURRENT_PLATE
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.ContactFrames
import com.argentroom.app.look.LiveContact
import kotlinx.coroutines.flow.flowOf

internal enum class SpPhotoProof { HEADROOM, PAPER, LUMEN, INTENT, LIGHT, SIBLING, DIR }

/**
 * Optional same-source comparison. The split position is not an edit: neither
 * dragging nor closing this view goes through a render or the history stack.
 */
@Composable
internal fun SpPaperPhoto(pair: FoliageBook.Pairing, contact: LiveContact, enabled: Boolean) {
    PhotoGate(pair, contact, enabled, "paper", R.string.lab_proof_open_photo) {
        MatchedPlates(
            "paper", contact, pair.base.id, pair.alternative.id,
            pair.base.name, pair.alternative.name, R.string.lab_proof_slide, R.string.lab_proof_photo_failed,
        )
    }
}

/** Photo dry run for two specific papers; this is independent of the foliage chart. */
@Composable
internal fun SpLumenPhoto(host: SpEditorHost, proof: (@Composable (SpPhotoProof) -> LiveContact?)?) {
    if (host.scanFilm || host.digitalIntermediate) return
    val other = when (host.printId) {
        "kodak_ultra_endura" -> "lab_lumen_40"
        "lab_lumen_40" -> "kodak_ultra_endura"
        else -> return
    }
    val ctx = LocalContext.current
    val film = SpCatalog.stock(ctx, host.filmId) ?: return
    if (!film.isFilm || film.isPositive || film.isMonochrome) return
    val left = SpCatalog.stock(ctx, host.printId) ?: return
    val right = SpCatalog.stock(ctx, other) ?: return
    if (!left.isPaper || !right.isPaper || left.isMonochrome || right.isMonochrome) return
    val contact = proof?.invoke(SpPhotoProof.LUMEN) ?: return
    val view = LocalView.current
    PhotoGate(film.id to left.id, contact, host.enabled, "lumen", R.string.lumen_open) {
        MatchedPlates(
            "lumen", contact, left.id, right.id, left.name, right.name, R.string.lumen_guide, R.string.lumen_error,
        ) {
            SpTextAction(stringResource(R.string.intent_apply, right.name), host.enabled, SpStyle.accent) {
                if (host.enabled && !host.scanFilm && !host.digitalIntermediate &&
                    host.filmId == film.id && host.printId == left.id && contact.canUseNow()
                ) {
                    host.setPaper(right)
                    SpHaptics.select(view)
                }
            }
        }
    }
}

/** Keep this list short: these direct positives differ only where the
 * optical model changes. No substrate guess or negative re-pairing here. */
private fun SpEditorHost.slideSibling(): String? {
    if (!scanFilm || state.digitalIntermediate) return null
    return when (filmId) {
        "kodak_kodachrome_25" -> "lab_quartz_25"
        "lab_quartz_25" -> "kodak_kodachrome_25"
        "kodak_kodachrome_64" -> "lab_prism_64"
        "lab_prism_64" -> "kodak_kodachrome_64"
        else -> null
    }
}

/** The lab sheet uses the same retargeting, edge labels and shared contact
 * lane as the film browser. Nothing is decoded until the user opens it. */
@Composable
internal fun SpSiblingPhoto(
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)?,
) {
    val candidate = host.slideSibling() ?: return
    val ctx = LocalContext.current
    val left = SpCatalog.stock(ctx, host.filmId) ?: return
    val right = SpCatalog.stock(ctx, candidate) ?: return
    if (!left.isPositive || !right.isPositive || left.targetPrint != null || right.targetPrint != null) return
    val contact = proof?.invoke(SpPhotoProof.SIBLING) ?: return
    val quartz = left.id == "lab_quartz_25" || right.id == "lab_quartz_25"
    val view = LocalView.current
    PhotoGate(left.id to right.id, contact, host.enabled, "sibling", R.string.sibling_open) {
        MatchedPlates(
            "sibling", contact, left.id, right.id, left.name, right.name,
            if (quartz) R.string.sibling_quartz else R.string.sibling_prism, R.string.sibling_error,
        ) {
            SpTextAction(stringResource(R.string.intent_apply, right.name), host.enabled, SpStyle.accent) {
                if (host.enabled && contact.canUseNow() && host.slideSibling() == right.id) {
                    host.setFilm(right)
                    SpHaptics.select(view)
                }
            }
        }
    }
}

/** Compare without replacing a custom intent. One explicit action applies both fields. */
@Composable
internal fun SpIntentPhoto(
    host: SpEditorHost,
    contact: LiveContact,
    current: ColourIntent?,
    choices: List<ColourIntent>,
) {
    if (choices.isEmpty()) return
    val s = host.state
    val identity = Triple(s.inputGamutCompress, s.outputGamutCompress, choices)
    TrialPhoto(
        host, contact, "intent", identity, R.string.intent_open, R.string.intent_guide, R.string.intent_error,
        current = stringResource(current?.title ?: R.string.sp_custom),
        choices = choices.map { it.name to spS(it.title) }, preferred = ColourIntent.BALANCED.name,
    ) { ColourIntent.valueOf(it).applyTo(s) }
}

@Composable
internal fun SpBracketPhoto(
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)?,
) {
    if (host.digitalIntermediate) return
    val contact = proof?.invoke(SpPhotoProof.LIGHT) ?: return
    val s = host.state
    val anchor = lightSettings(s)
    val base = anchor.filmEv
    if (base !in -4f..4f) return
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) {
        java.text.NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
    }
    fun label(ev: Float): String {
        val rounded = if (kotlin.math.abs(ev) < .005f) 0f else ev
        return (if (rounded > 0f) "+" else "") + format.format(rounded.toDouble()) + " EV"
    }
    val choices = LightBracket.entries.mapNotNull { bracket ->
        bracket.from(base)?.let { bracket.name to label(it) }
    }
    val preferred = LightBracket.MINUS_TWO_THIRDS.takeIf { it.from(base) != null } ?: LightBracket.PLUS_TWO_THIRDS
    TrialPhoto(
        host, contact, "light", anchor,
        R.string.light_open, R.string.light_guide, R.string.light_error,
        current = label(base), choices = choices, preferred = preferred.name,
    ) { id ->
        val ev = LightBracket.valueOf(id).from(base)
        if (ev != null && lightSettings(s) == anchor) s.exposureCompensationEv = ev
    }
}

/** DIR changes the emulsion response, not just green hue. Keep this
 * experiment in the Pro negative-development panel, not the first desk. */
@Composable
internal fun SpDirPhoto(
    host: SpEditorHost,
    proof: (@Composable (SpPhotoProof) -> LiveContact?)?,
) {
    if (host.digitalIntermediate || host.scanFilm) return
    val contact = proof?.invoke(SpPhotoProof.DIR) ?: return
    val anchor = host.state.dirSettings()
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) {
        java.text.NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 2 }
    }
    val off = spS(R.string.dir_trial_off)
    fun label(amount: Float?) = if (amount == null) off else "DIR " + format.format(amount.toDouble())
    val choices = DirTrial.entries.filter { it.differs(anchor) }.map { it.name to label(it.amount) }
    val preferred = if (anchor.couplersActive && anchor.couplersAmount <= .75f) {
        DirTrial.NOMINAL
    } else {
        DirTrial.SOFT
    }
    TrialPhoto(
        host, contact, "couplers", anchor,
        R.string.dir_trial_open, R.string.dir_trial_guide, R.string.dir_trial_error,
        current = label(anchor.couplersAmount.takeIf { anchor.couplersActive }),
        choices = choices, preferred = preferred.name,
    ) { id -> host.state.acceptDirTrial(anchor, DirTrial.valueOf(id).amount) }
}

@Composable
private fun TrialPhoto(
    host: SpEditorHost,
    contact: LiveContact,
    tag: String,
    identity: Any,
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes guide: Int,
    @androidx.annotation.StringRes error: Int,
    current: String,
    choices: List<Pair<String, String>>,
    preferred: String,
    apply: (String) -> Unit,
) {
    val view = LocalView.current
    PhotoGate(identity, contact, host.enabled, tag, title) {
        var selected by remember { mutableStateOf(
            choices.firstOrNull { it.first == preferred }?.first ?: choices.first().first
        ) }
        val entry = choices.firstOrNull { it.first == selected } ?: return@PhotoGate
        val label = entry.second
        SpChoice(spS(R.string.intent_candidate), selected, choices) {
            if (it != selected) {
                selected = it
                SpHaptics.select(view)
            }
        }
        val showing = entry.first
        key(showing) {
            MatchedPlates(tag, contact, CURRENT_PLATE, showing, current, label, guide, error) {
                SpTextAction(stringResource(R.string.intent_apply, label), host.enabled, SpStyle.accent) {
                    if (host.enabled && contact.canUseNow() && showing == selected) {
                        apply(showing)
                        SpHaptics.select(view)
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoGate(
    identity: Any, contact: LiveContact, enabled: Boolean, tag: String,
    @androidx.annotation.StringRes titleId: Int, content: @Composable () -> Unit,
) {
    val owner = LocalLifecycleOwner.current.lifecycle
    val ready = enabled && contact.revision != null
    val view = LocalView.current
    key(owner, identity, contact.uri, contact.revision, ready) {
        var open by remember { mutableStateOf(false) }
        val title = stringResource(if (open) R.string.lab_proof_close_photo else titleId)
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize).testTag("$tag.photo.toggle")
                .spPressable(ready, role = Role.Button) {
                    if (open || (owner.currentState == Lifecycle.State.RESUMED && contact.canUseNow())) {
                        SpHaptics.select(view)
                        open = !open
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(title, style = SpDesign.parameter, color = if (ready) SpStyle.accent else SpStyle.secondaryText)
        }
        if (open && ready) {
            DisposableEffect(owner) {
                val listener = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_DESTROY) {
                        open = false
                    }
                }
                owner.addObserver(listener)
                onDispose { owner.removeObserver(listener) }
            }
            content()
        }
    }
}

@Composable
private fun MatchedPlates(
    tag: String, contact: LiveContact, idA: String, idB: String, labelA: String, labelB: String,
    @androidx.annotation.StringRes guide: Int, @androidx.annotation.StringRes failure: Int,
    onReady: @Composable () -> Unit = {},
) {
    val owner = LocalLifecycleOwner.current.lifecycle
    var frames by remember { mutableStateOf(ContactFrames()) }
    var finished by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (finished) return@repeatOnLifecycle
            contact.watch(flowOf(listOf(idA, idB))) { update ->
                if (owner.currentState == Lifecycle.State.RESUMED && contact.canUseNow()) {
                    frames = update
                }
            }
            finished = true
        }
    }
    val left = frames.images[idA]
    val right = frames.images[idB]
    if (left != null && right != null && left.width == right.width && left.height == right.height) {
        PlateSplit(left, right, tag, labelA, labelB, stringResource(guide))
        onReady()
    } else {
        SpHelp(stringResource(if (finished) failure else R.string.editor_status_rendering_preview))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlateSplit(
    left: ImageBitmap, right: ImageBitmap, tag: String, labelA: String, labelB: String, guide: String,
) {
    val divider = remember { SliderState(.5f, 0, 0f..1f) }
    val cursor = remember(left, right) { mutableStateOf<Offset?>(null) }
    val view = LocalView.current
    fun moveTo(position: Float) {
        if (!position.isFinite()) return
        val target = position.coerceIn(0f, 1f)
        val split = divider.value
        // A centre detent for deliberate sweeps, no vibration on every pixel.
        if ((split < .5f && target >= .5f) || (split > .5f && target <= .5f)) {
            SpHaptics.tick(view, major = true)
        }
        divider.value = target
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SpStyle.ink)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(labelA, Modifier.weight(1f), style = SpDesign.label, color = SpStyle.primary)
            Text(labelB, Modifier.weight(1f), style = SpDesign.label, color = SpStyle.primary)
        }
        SpProofLimits(left, right) { leftMask, rightMask ->
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ratio = left.width.toFloat() / left.height
                val width = minOf(maxWidth, 200.dp * ratio)
                Box(
                    Modifier.size(width, width / ratio).clip(RoundedCornerShape(6.dp))
                        .testTag("$tag.photo.image")
                        .then(patchGestures(cursor))
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { if (size.width > 0) moveTo(it.x / size.width) },
                                onHorizontalDrag = { change, _ ->
                                    if (size.width > 0) moveTo(change.position.x / size.width)
                                },
                            )
                        },
                ) {
                    Image(right, null, Modifier.fillMaxSize())
                    ProofHatch(rightMask)
                    Box(Modifier.fillMaxSize().drawWithContent {
                        val split = divider.value
                        val x = split * size.width
                        clipRect(right = x) { this@drawWithContent.drawContent() }
                        if (split > 0f && split < 1f) {
                            drawLine(SpStyle.ink.copy(alpha = .65f), Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                            drawLine(SpStyle.primary, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        }
                    }) {
                        Image(left, null, Modifier.fillMaxSize())
                        ProofHatch(leftMask)
                    }
                    ProofLoupe(cursor.value, left)
                }
            }
            Slider(
                state = divider, onValueChange = { moveTo(it) }, onValueChangeFinished = {},
                modifier = Modifier.fillMaxWidth().testTag("$tag.photo.slider").semantics {
                    contentDescription = guide + " · " + labelA + " / " + labelB
                },
                colors = SliderDefaults.colors(
                    thumbColor = SpStyle.accent, activeTrackColor = SpStyle.accent, inactiveTrackColor = SpStyle.well,
                ),
            )
        }
        Text(guide, style = SpDesign.help, color = SpStyle.secondaryText)
        ProofPatch(tag, cursor, left, right)
    }
}

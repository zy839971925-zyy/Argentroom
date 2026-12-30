/* Argentroom — workspace density belongs to the photographer, never to the negative. GPLv3. */
package com.argentroom.app.editor

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpectraIcons

// Preserve the full desk for people who already opened the old editor. The legacy
// marker is only a migration hint: an explicit workspace always wins.
internal fun simpleByDefault(saved: Boolean?, usedEditor: Boolean) = saved ?: !usedEditor

/** Project the open tools onto the visible tabs. Never write this projection back to the
 * underlying tool cursor: Pro → Simple → Pro must reopen a hidden stage unchanged. */
internal val simpleStages = listOf(SpStage.FILM, SpStage.CAMERA, SpStage.OUTPUT, SpStage.GEOMETRY, SpStage.FILM_EDGE)

internal fun SpStage?.onDesk(simple: Boolean): SpStage? = if (!simple) this else when (this) {
    SpStage.PRINT, SpStage.DEVELOPMENT -> SpStage.FILM
    else -> this
}

internal fun SpStage.labelOnDesk(simple: Boolean, short: Boolean = false): Int = when {
    simple && this == SpStage.CAMERA -> R.string.desk_light
    simple && this == SpStage.OUTPUT -> R.string.desk_color
    short -> shortRes
    else -> titleRes
}

internal val simpleTools = listOf(Category.SIMULATION, Category.EXPOSURE, Category.SAT_VIB, Category.FRAME)

internal fun Category?.onDesk(simple: Boolean): Category? = if (!simple || this == null) this else when (this) {
    Category.PAPER, Category.PRESETS, Category.FRAME -> this
    else -> when (stage) {
        Stage.LIGHT -> Category.EXPOSURE
        Stage.COLOR, Stage.OUTPUT -> Category.SAT_VIB
        else -> Category.SIMULATION
    }
}

internal class EditorWorkspace(
    val simple: Boolean,
    val enabled: Boolean,
    private val switch: () -> Unit,
) {
    val action get() = if (simple) R.string.desk_use_pro else R.string.desk_use_simple
    fun setSimple(value: Boolean) {
        if (enabled && simple != value) switch()
    }

    fun select(studioTouch: SpHaptics) {
        if (!enabled) return
        setSimple(!simple)
        studioTouch.select()
    }
}

// Null keeps standalone previews, screenshots and the camera independent of the editor.
internal val LocalEditorWorkspace = compositionLocalOf<EditorWorkspace?> { null }

@Composable
internal fun rememberEditorWorkspace(settings: AppSettings, enabled: Boolean): EditorWorkspace {
    var simple by rememberSaveable { mutableStateOf(simpleByDefault(settings.simpleEditor, settings.seenEditorCoach)) }
    return remember(simple, enabled, settings) {
        val next = !simple
        EditorWorkspace(simple, enabled) {
            // One preference, no ParamsState, preset, preview tick, history or render key.
            settings.simpleEditor = next
            simple = next
        }
    }
}

/** Show both modes whenever their localized labels and touch targets fit.
 * Keep the current mode plus a change affordance on narrow rails. */
@Composable
internal fun DeskSwitch(desk: EditorWorkspace, width: Dp = 48.dp) {
    val studioTouch = rememberSpHaptics()
    val reduce = LocalSpReduceMotion.current
    val action = stringResource(desk.action)
    val simple = stringResource(R.string.desk_simple)
    val pro = stringResource(R.string.desk_pro)
    val current = if (desk.simple) simple else pro
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val segmentStyle = MaterialTheme.typography.labelMedium
    val dual = remember(measure, density, segmentStyle, width, simple, pro) {
        width >= 96.dp && listOf(simple, pro).all {
            val size = measure.measure(it, segmentStyle, maxLines = 1).size
            with(density) { size.width <= (width / 2 - 10.dp).roundToPx() && size.height <= 30.dp.roundToPx() }
        }
    }
    if (dual) {
        SpOptionRail(
            options = listOf(true to simple, false to pro), current = desk.simple,
            modifier = Modifier.width(width).spControlId("ar_workspace_modes"),
            labelStyle = segmentStyle, enabled = desk.enabled, role = Role.RadioButton,
            pageNavigation = true,
            actionLabel = { if (it == desk.simple) null else action },
            onSelect = desk::setSimple,
        )
        return
    }
    val bg = animateColorAsState(
        if (desk.simple) colors.secondaryContainer else colors.surfaceContainerHighest,
        if (reduce) SpMotion.snap() else SpMotion.easeOut(180), label = "deskWell",
    )
    val style = if (width >= 62.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall
    val fits = remember(measure, density, style, simple, pro, width) {
        listOf(simple, pro).all { word ->
            val size = measure.measure(word, style, maxLines = 1).size
            with(density) { size.width <= (width - 8.dp).roundToPx() && size.height <= 32.dp.roundToPx() }
        }
    }
    val arrow = fits && listOf(simple, pro).all {
        val text = measure.measure(it, style, maxLines = 1).size.width
        with(density) { text <= (width - 30.dp).roundToPx() }
    }
    // Narrow panes still accept a horizontal swipe, with one accessible tap target.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var drag by remember(desk, rtl) { mutableStateOf(0f) }
    val swipe = if (!desk.enabled) Modifier else Modifier.pointerInput(desk, rtl) {
        detectHorizontalDragGestures(
            onDragStart = { drag = 0f },
            onDragCancel = { drag = 0f },
            onDragEnd = {
                if (kotlin.math.abs(drag) > 10.dp.toPx()) {
                    val simpleTarget = if (rtl) drag > 0 else drag < 0
                    if (simpleTarget != desk.simple) desk.select(studioTouch)
                }
                drag = 0f
            },
        ) { change, dx ->
            change.consume()
            drag += dx
        }
    }
    Box(
        Modifier.size(width, 48.dp).spControlId("ar_workspace_toggle")
            .then(swipe)
            .graphicsLayer {
                alpha = if (desk.enabled) 1f else .46f
                val strain = if (reduce) 0f else drag / (kotlin.math.abs(drag) + 22.dp.toPx())
                translationX = strain * 7.dp.toPx()
                scaleX = 1f + .08f * kotlin.math.abs(strain)
                scaleY = 1f - .05f * kotlin.math.abs(strain)
            }
            .clip(CircleShape).background(bg.value)
            .semantics { contentDescription = action; stateDescription = current }
            .spPressable(enabled = desk.enabled) { desk.select(studioTouch) },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            desk.simple, transitionSpec = spSwapTransition(reduce, desk.simple),
            modifier = Modifier.clearAndSetSemantics {}, label = "editorDesk",
        ) { isSimple ->
            val ink = if (isSimple) colors.onSecondaryContainer else colors.onSurface
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (fits) Text(if (isSimple) simple else pro, color = ink, style = style, maxLines = 1)
                else Icon(if (isSimple) SpectraIcons.StageFilm else SpectraIcons.StageLook, null, tint = ink)
                if (arrow) Icon(SpectraIcons.ChevronDown, null, Modifier.size(14.dp), tint = ink)
            }
        }
    }
}

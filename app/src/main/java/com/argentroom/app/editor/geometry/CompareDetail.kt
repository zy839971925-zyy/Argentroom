/*
 * Argentroom for Android · paired inspection of the same point on two existing previews.
 * GPLv3. Film modeling powered by spektrafilm.
 */
package com.argentroom.app.editor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable
import com.argentroom.app.ui.SpektraBrand
import kotlin.math.roundToInt

@Stable
internal class ComparisonFocus {
    var y by mutableFloatStateOf(.5f)
        private set
    var zoom by mutableIntStateOf(4)
    var expanded by mutableStateOf(true)
    var available by mutableStateOf(false)
    val active: Boolean get() = available && expanded

    fun move(value: Float): Boolean {
        if (!value.isFinite()) return false
        val next = value.coerceIn(0f, 1f)
        if (y == next) return false
        y = next
        return true
    }
}

/**
 * A sibling of the slider, never an overlay on the photo. Only subcompose controls when
 * there is room for the whole pair. Resizing a sheet does not recompose the main plates.
 * The caller owns both read leases. There is no bitmap copy, new decode or native request.
 */
@Composable
internal fun CompareDetail(
    before: ImageBitmap,
    after: ImageBitmap,
    focus: ComparisonFocus,
    split: () -> Float,
    modifier: Modifier,
    beforeIncludesArtisticBalance:Boolean=false,
) {
    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val room = comparisonSpace(
            IntSize(width, height), IntSize(before.width, before.height),
            IntSize(after.width, after.height), density,
        )
        if (room == null) {
            layout(width, height) {}
        } else {
            val detail = subcompose(Unit) {
                DisposableEffect(focus) {
                    focus.available = true
                    onDispose { focus.available = false }
                }
                ComparisonStrip(before, after, focus, split, width,beforeIncludesArtisticBalance)
            }.single().measure(Constraints.fixed(room.width, room.height))
            layout(width, height) { detail.place(room.left, room.top) }
        }
    }
}

@Composable
private fun ComparisonStrip(
    before: ImageBitmap,
    after: ImageBitmap,
    focus: ComparisonFocus,
    split: () -> Float,
    displayWidth: Int,
    beforeIncludesArtisticBalance:Boolean,
) {
    val reduce = LocalSpReduceMotion.current
    val open = focus.expanded
    val horizontalPadding = if (LocalDensity.current.fontScale > 1.4f) 3.dp else 7.dp
    val reveal = animateFloatAsState(
        if (open) 1f else 0f, if (reduce) SpMotion.snap() else SpMotion.easeOut(160),
        label = "comparison detail",
    )
    val zoom = animateFloatAsState(
        focus.zoom.toFloat(), if (reduce) SpMotion.snap() else SpMotion.easeInOut(180),
        label = "comparison magnification",
    )
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            DetailToggle(focus, split, Modifier.weight(1f).fillMaxHeight())
            Row(Modifier.selectableGroup()) {
                for (level in listOf(2, 4)) {
                    val active = level == focus.zoom
                    val label = stringResource(R.string.tool_viewer_detail_zoom, level)
                    Box(
                        Modifier.size(48.dp)
                            .semantics { contentDescription = label; selected = active }
                            .spPressable(role = Role.RadioButton) {
                                focus.zoom = level
                                focus.expanded = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$level×",
                            color = if (active) SpStyle.accent else SpStyle.secondaryText,
                            style = MaterialTheme.typography.labelMedium, maxLines = 1,
                            modifier = Modifier.clearAndSetSemantics {}
                                .background(
                                    if (active) SpStyle.accent.copy(alpha = .15f) else Color.Transparent,
                                    RoundedCornerShape(12.dp),
                                ).padding(horizontal = horizontalPadding, vertical = 4.dp),
                        )
                    }
                }
            }
        }
        // Drop both drawing nodes as soon as the collapse completes, without
        // composing this row on every animation frame. The main plates stay mounted.
        val drawPair by remember(reveal) { derivedStateOf { reveal.value > 0f } }
        if (!open && !drawPair) return@Column
        // Keep the same physical image order as the wipe. Let the layout, captions and
        // controls follow the system direction; exchange the two images in RTL instead.
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Row(
            Modifier.fillMaxWidth().weight(1f).graphicsLayer {
                alpha = reveal.value
                translationY = -4.dp.toPx() * (1f - reveal.value)
            },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            for (index in 0..1) {
                val original = (index == 0) != rtl
                val image = if (original) before else after
                val caption = if (original) {if(beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_basis_tag else R.string.tool_viewer_before_tag} else R.string.tool_viewer_after_tag
                DetailPlate(image, caption, displayWidth, split, focus, cell) { zoom.value }
            }
        }
    }
}

@Composable
private fun DetailToggle(focus: ComparisonFocus, split: () -> Float, modifier: Modifier) {
    val label = stringResource(
        if (focus.expanded) R.string.tool_viewer_detail_hide else R.string.tool_viewer_detail_show,
    )
    val resources = LocalResources.current
    val up = stringResource(R.string.tool_viewer_detail_up)
    val down = stringResource(R.string.tool_viewer_detail_down)
    Row(
        modifier.semantics {
            contentDescription = label
            if (focus.expanded) {
                stateDescription = resources.getString(
                    R.string.tool_viewer_detail_position,
                    (split() * 100f).roundToInt(), (focus.y * 100f).roundToInt(),
                )
                customActions = listOf(
                    CustomAccessibilityAction(up) { focus.move(focus.y - .1f) },
                    CustomAccessibilityAction(down) { focus.move(focus.y + .1f) },
                )
            }
        }.onKeyEvent { event ->
            if (!focus.expanded || event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionUp -> focus.move(focus.y - .05f)
                Key.DirectionDown -> focus.move(focus.y + .05f)
                else -> false
            }
        }.spPressable { focus.expanded = !focus.expanded },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SpGlyphIcon(SpGlyph.SEARCH, SpStyle.accent, Modifier.size(17.dp))
        Text(
            stringResource(R.string.tool_viewer_detail), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium, color = SpStyle.primary,
            modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics {},
        )
        SpGlyphIcon(
            if (focus.expanded) SpGlyph.CHEVRON_DOWN else SpGlyph.CHEVRON_RIGHT,
            SpStyle.secondaryText, Modifier.size(14.dp),
        )
    }
}

@Composable
private fun DetailPlate(
    image: ImageBitmap,
    caption: Int,
    displayWidth: Int,
    split: () -> Float,
    focus: ComparisonFocus,
    modifier: Modifier,
    zoom: () -> Float,
) {
    val shape = RoundedCornerShape(11.dp)
    val source = IntSize(image.width, image.height)
    Box(
        modifier.clip(shape).border(1.dp, SpStyle.primary.copy(alpha = .19f), shape)
            .clearAndSetSemantics {},
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val rect = comparisonWindow(source, displayWidth, target, zoom(), split(), focus.y)
                ?: return@Canvas
            drawImage(
                image, srcOffset = rect.topLeft, srcSize = rect.size,
                dstSize = target, filterQuality = FilterQuality.Low,
            )
        }
        Text(
            stringResource(caption), maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = SpektraBrand.onCanvas, style = MaterialTheme.typography.labelSmall,
            // A close-up of a corner must not be hidden behind its own caption.
            // Read pan and zoom only during placement, never during composition.
            modifier = Modifier.layout { measurable, constraints ->
                val label = measurable.measure(constraints)
                val target = IntSize(constraints.maxWidth, constraints.maxHeight)
                val margin = 3.dp.roundToPx()
                val rtl = layoutDirection == LayoutDirection.Rtl
                layout(target.width, target.height) place@{
                    val x = split()
                    val y = focus.y
                    val window = comparisonWindow(source, displayWidth, target, zoom(), x, y)
                        ?: return@place
                    val px = (x * source.width - window.left) * target.width / window.width
                    val py = (y * source.height - window.top) * target.height / window.height
                    val fromStart = if (rtl) target.width - px else px
                    val bottom = target.height - label.height
                    when {
                        fromStart >= label.width + margin || py <= bottom - margin -> label.placeRelative(0, bottom)
                        py >= label.height + margin -> label.placeRelative(0, 0)
                        // With very large text, both edges may cover the point. Omit this
                        // decorative duplicate, not the accessible controls or the detail.
                    }
                }
            }.padding(5.dp)
                .background(SpektraBrand.scrim.copy(alpha = .76f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

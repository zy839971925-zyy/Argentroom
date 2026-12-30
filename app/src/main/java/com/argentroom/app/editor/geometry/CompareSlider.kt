/*
 * Argentroom for Android — before/after compare slider. GPLv3.
 * Film modeling powered by spektrafilm. Split out of Viewer.kt (#273).
 */
package com.argentroom.app.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.render.rememberLeasedImage
import com.argentroom.app.ui.SpektraBrand
import kotlin.math.roundToInt

/**
 * Wipe between the already registered, leased source and processed frames. The split is
 * physical (left is always before, including in RTL). Dragging only updates drawing, tag
 * placement and accessibility; it never recomposes the photos or requests another render.
 */
@Composable
fun CompareSlider(
    before: Bitmap,
    after: Bitmap,
    modifier: Modifier = Modifier,
    showOriginal: Boolean = false,
    beforeIncludesArtisticBalance:Boolean=false,
    referencePinned: Boolean = false,
) {
    var split by remember { mutableFloatStateOf(0.5f) }
    val focus = remember(before) { ComparisonFocus() }
    val beforeImg = rememberLeasedImage(before) ?: return
    val afterImg = rememberLeasedImage(after) ?: return
    val resources = LocalResources.current
    val compareDesc = stringResource(if(beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_compare_desc else R.string.tool_viewer_compare_desc)
    val showBefore = stringResource(if(beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_show_before else R.string.tool_viewer_compare_show_before)
    val showAfter = stringResource(R.string.tool_viewer_compare_show_after)
    val splitHalf = stringResource(R.string.tool_viewer_compare_split_half)

    fun move(value: Float): Boolean {
        if (!value.isFinite()) return false
        val next = value.coerceIn(0f, 1f)
        if (split == next) return false
        split = next
        return true
    }

    fun point(position: Offset, size: IntSize) {
        if (size.width > 0) move(position.x / size.width)
        if (size.height > 0 && focus.active) focus.move(position.y / size.height)
    }

    val controls = if (showOriginal) {
        // Holding the toolbar Compare key must not destroy a carefully positioned divider.
        // The canvas already labels a pinned reference and offers the inverse action.
        if (referencePinned) Modifier else Modifier.semantics { contentDescription = resources.getString(if(beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_basis_desc else R.string.sp_state_original) }
    } else {
        Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = compareDesc
                stateDescription = resources.getString(
                    if(beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_compare_state else R.string.tool_viewer_compare_state, (split * 100f).roundToInt(),
                )
                progressBarRangeInfo = ProgressBarRangeInfo(split, 0f..1f)
                setProgress { move(it) }
                customActions = listOf(
                    CustomAccessibilityAction(showBefore) { split = 1f; true },
                    CustomAccessibilityAction(showAfter) { split = 0f; true },
                    CustomAccessibilityAction(splitHalf) { split = .5f; focus.move(.5f); true },
                )
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> move(split - .05f)
                    Key.DirectionRight -> move(split + .05f)
                    Key.DirectionUp -> focus.active && focus.move(focus.y - .05f)
                    Key.DirectionDown -> focus.active && focus.move(focus.y + .05f)
                    else -> false
                }
            }
            .focusable()
            .pointerInput(focus) {
                detectTapGestures { position -> point(position, size) }
            }
            .pointerInput(focus) {
                detectDragGestures { change, _ ->
                    point(change.position, size)
                    change.consume()
                }
            }
    }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.aspectRatio(after.width.toFloat() / after.height)
                .clipToBounds().then(controls),
            contentAlignment = Alignment.Center,
        ) {
            if (!showOriginal) Image(afterImg, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Image(
                bitmap = beforeImg, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().drawWithContent {
                    if (showOriginal) drawContent()
                    else clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                },
            )
            if (!showOriginal) {
                CompareHandle(focus) { split }
                CompareTag(stringResource(if(beforeIncludesArtisticBalance)R.string.tool_viewer_adjusted_basis_tag else R.string.tool_viewer_before_tag), before = true) { split }
                CompareTag(stringResource(R.string.tool_viewer_after_tag), before = false) { split }
            }else if(beforeIncludesArtisticBalance){
                CompareTag(stringResource(R.string.tool_viewer_adjusted_basis_tag),before=true){1f}
            }
        }
        if (!showOriginal) {
            CompareDetail(beforeImg, afterImg, focus, { split }, Modifier.matchParentSize(),beforeIncludesArtisticBalance)
        }
    }
}

@Composable
private fun CompareHandle(focus: ComparisonFocus, split: () -> Float) {
    Canvas(Modifier.fillMaxSize()) {
        val x = size.width * split()
        val light = SpektraBrand.onCanvas
        val dark = SpektraBrand.scrim
        // A dark keyline and a white core stay visible on snow and night streets alike.
        drawLine(dark.copy(alpha = .6f), Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
        drawLine(light, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
        val radius = minOf(16.dp.toPx(), size.minDimension / 5f)
        if (radius < 6.dp.toPx()) return@Canvas
        val row = if (focus.active) focus.y else .5f
        val middle = Offset(x, (size.height * row).coerceIn(radius, size.height - radius))
        drawCircle(dark.copy(alpha = .82f), radius, middle)
        drawCircle(light, radius, middle, style = Stroke(1.5.dp.toPx()))
        for (side in -1..1 step 2) {
            val tip = middle + Offset(side * radius * .56f, 0f)
            val tail = side * radius * .27f
            val dy = radius * .3f
            drawLine(light, middle + Offset(tail, -dy), tip, 1.6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(light, middle + Offset(tail, dy), tip, 1.6.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun CompareTag(text: String, before: Boolean, split: () -> Float) {
    Text(
        text, color = SpektraBrand.onCanvas, style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        modifier = Modifier.clearAndSetSemantics {}
            .layout { measurable, constraints ->
                val label = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    // Never draw "Before" over an entirely processed photograph (or vice versa).
                    val available = constraints.maxWidth * if (before) split() else 1f - split()
                    if (label.width <= available) {
                        label.place(if (before) 0 else constraints.maxWidth - label.width, 0)
                    }
                }
            }
            .padding(8.dp)
            .background(SpektraBrand.scrim.copy(alpha = .76f), RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

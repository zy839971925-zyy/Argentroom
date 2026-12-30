/* Argentroom for Android — in-canvas readouts without changing the photograph. GPLv3. */
package com.argentroom.app.editor

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The readouts overlay the fitted preview; they never take height from it. Keep the plot
 * anchored when work starts or finishes. Wide captions wrap to a second row. If even
 * that would obscure a very short preview, the current status gets priority. Measuring
 * an unplaced chart keeps its existing bins and read lease policy, never a second sample.
 */
@Composable
internal fun BoxScope.PreviewInstruments(
    histogram: Bitmap?,
    exporting: Boolean,
    rendering: Boolean,
    decoding: Boolean,
    renderErr: String?,
    modifier: Modifier = Modifier,
    showActivity: Boolean = true,
    endInset: Dp = 0.dp,
    /** Null keeps the wide layout. A zero aspect means there is no known safe margin. */
    phoneAspect: Float? = null,
) {
    if (histogram == null) {
        StatusPill(
            exporting, rendering, decoding, renderErr,
            Modifier.align(Alignment.TopStart).then(modifier).padding(start = 12.dp, end = 12.dp + endInset, top = 6.dp, bottom = 6.dp),
            showActivity = showActivity,
        )
        return
    }
    Layout(
        modifier = Modifier.matchParentSize().then(modifier),
        content = {
            // Always emit two layout nodes, including while a fresh sample is pending.
            Box(propagateMinConstraints = true) { PreviewHistogramOverlay(histogram) }
            Box {
                StatusPill(exporting, rendering, decoding, renderErr, showActivity = showActivity)
            }
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val compact = width < 360.dp.roundToPx()
        val edge = (if (compact) 6.dp else 8.dp).roundToPx()
        val start = (if (compact) 8.dp else 12.dp).roundToPx()
        val top = 4.dp.roundToPx()
        val gap = 6.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val track = (width - endInset.roundToPx()).coerceAtLeast(0)
        // In a shallow phone canvas, put a smaller plot entirely in the unused
        // letterbox. Never guess those margins during zoom, compare or a swipe.
        val shallow = phoneAspect != null && height < 160.dp.roundToPx()
        val sideWidth = if (shallow && phoneAspect > 0f) {
            val side = ((width - height * phoneAspect) / 2).toInt() - edge - gap
            minOf(side, track - 2 * edge, (width * 0.6f).toInt()).coerceAtLeast(0)
        } else 0
        val fits = !shallow || (sideWidth >= 84.dp.roundToPx() && height >= 60.dp.roundToPx())
        val plot = children[0].measure(loose.copy(
            minWidth = sideWidth,
            maxWidth = if (shallow) sideWidth else track,
            maxHeight = (height - top).coerceAtLeast(0),
        ))
        val pill = children[1].measure(loose.copy(
            maxWidth = (track - start * 2).coerceAtLeast(0),
            maxHeight = (height - gap).coerceAtLeast(0),
        ))
        val free = track - plot.width
        val plotX = when {
            !shallow -> maxOf(free / 2, minOf(136.dp.roundToPx(), free - edge))
            track < width -> edge // keep the trailing margin for the folder button
            else -> free - edge
        }
        val busy = pill.width > 0 && pill.height > 0
        val collides = busy && plot.width > 0 && start + pill.width + gap > plotX
        val nextRow = top + plot.height + gap
        val stack = collides && nextRow + pill.height + edge <= height && height >= 160.dp.roundToPx()
        layout(width, height) {
            if (fits && (!collides || stack)) plot.placeRelative(plotX, top)
            if (busy) pill.placeRelative(start, if (stack) nextRow else gap)
        }
    }
}

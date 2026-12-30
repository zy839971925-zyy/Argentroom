/*
 * Argentroom for Android — the edit history list (hold Undo). GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.spListEntrance
import com.argentroom.app.silverphase.spMotionless
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Every state in the session's history, newest at the top, each named by what changed to
 * reach it. The live state is marked; states above it are the redo branch and are shown
 * hollow, because a new edit would discard them. Selecting a row restores only its destination.
 *
 * [timeline] and [current] are taken once when the sheet opens ([historyTimeline]); the
 * editor revalidates them on a pick in case the underlying session changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditHistorySheet(
    timeline: List<EditSnapshot>,
    current: Int,
    onPick: (index: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        EditHistoryContent(timeline, current, onPick)
    }
}

@Composable
internal fun EditHistoryContent(timeline: List<EditSnapshot>, current: Int, onPick: (Int) -> Unit) {
    val newestFirst = remember(timeline.size) { timeline.indices.reversed().toList() }
    Column(
        Modifier.widthIn(max = 640.dp)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(top = 8.dp, bottom = 16.dp),
    ) {
        Text(
            stringResource(R.string.editor_history_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .padding(bottom = 8.dp)
                .semantics { heading() },
        )
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
            // Keep the cursor on screen even in landscape or with large type.
            val neighbours = if (maxHeight >= 400.dp && LocalDensity.current.fontScale <= 1.3f) 2 else 0
            val first = (newestFirst.indexOf(current) - neighbours).coerceAtLeast(0)
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = first)
            // The rows around the cursor cascade in once; rows scrolled to are simply there.
            val still = spMotionless()
            val openedAt = remember { SystemClock.uptimeMillis() }
            LazyColumn(state = listState) {
                itemsIndexed(newestFirst, key = { _, i -> i }) { row, i ->
                    // Decoding the entire (up to 8 MiB) history before the sheet
                    // opens costs more than the visible rows and fills the heap.
                    val label = remember(timeline, i) {
                        if (i == 0) null else describeStep(timeline[i - 1], timeline[i])
                    }
                    val active = i == current
                    val future = i > current
                    val action = stringResource(if (future) R.string.editor_action_redo else R.string.editor_action_undo)
                    val colors = MaterialTheme.colorScheme
                    val text = when {
                        active -> colors.onSecondaryContainer
                        future -> colors.onSurfaceVariant
                        else -> colors.onSurface
                    }
                    val rail = if (active) colors.onSecondaryContainer else colors.outlineVariant
                    val marker = if (active) text else colors.onSurfaceVariant
                    ListItem(
                        headlineContent = {
                            Text(
                                historyLabelText(label),
                                modifier = Modifier.padding(start = 18.dp),
                                fontWeight = if (active) FontWeight.SemiBold else null,
                                color = text,
                            )
                        },
                        supportingContent = if (active) {
                            {
                                Text(
                                    stringResource(R.string.editor_history_current),
                                    modifier = Modifier.padding(start = 18.dp),
                                    color = text,
                                )
                            }
                        } else null,
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .spListEntrance((row - first).coerceAtLeast(0), openedAt, still)
                            .drawBehind {
                                drawRect(if (active) colors.secondaryContainer else colors.surfaceContainerLow)
                                val pad = 19.dp.toPx()
                                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - pad else pad
                                val dot = Offset(x, size.height / 2f)
                                val gap = if (active) 8.dp.toPx() else 4.dp.toPx()
                                if (i < timeline.lastIndex) {
                                    drawLine(rail, Offset(x, 0f), Offset(x, dot.y - gap), 1.dp.toPx())
                                }
                                if (i > 0) {
                                    drawLine(rail, Offset(x, dot.y + gap), Offset(x, size.height), 1.dp.toPx())
                                }
                                if (!future) drawCircle(marker, 3.5.dp.toPx(), dot)
                                if (active || future) {
                                    val radius = if (active) 7.dp.toPx() else 3.5.dp.toPx()
                                    drawCircle(marker, radius, dot, style = Stroke(1.5.dp.toPx()))
                                }
                            }
                            .semantics(mergeDescendants = true) { selected = active }
                            .then(
                                if (active) Modifier
                                else Modifier.clickable(onClickLabel = action) { onPick(i) },
                            ),
                    )
                }
            }
        }
    }
}

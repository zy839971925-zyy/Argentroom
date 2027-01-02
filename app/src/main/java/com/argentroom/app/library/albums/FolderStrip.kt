/*
 * Argentroom for Android — the folder strip under the photo, in the photo's film look. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * A row of the Library folder the photo was opened from (PhotoBrowse), shown on demand from
 * the frame counter at the top of the canvas. Tap a frame to open it; the strip follows the
 * swipe. Each frame is drawn with the CURRENT photo's settings (stock, paper, exposure,
 * colour), so the whole roll can be judged in this look before opening anything.
 *
 * Layout follows the M3 multi-browse carousel (fixed-height items, a large item for the open
 * frame, small items around it, 8dp gaps, rounded corners). A LazyRow rather than the
 * Carousel composable, for the same reason as FilmStockStrip: the strip must keep the open
 * frame in view, which LazyListState does with a stable API.
 *
 * Looks render one at a time, only while the interactive preview is idle and no control is
 * held ([FolderStripModel.paused]), from the small grid thumbnails, so a strip never competes
 * with the render the user is waiting for.
 */
package com.argentroom.app.library

import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.look.*
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.SpLoadedFor
import com.argentroom.app.silverphase.valueFor
import com.argentroom.engine.SpektraEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max

/** Long edge a strip frame's look is rendered at, in pixels. */
internal const val FOLDER_STRIP_LOOK_EDGE = 160

/**
 * Everything the strip shows and does. [lookKey] changes whenever the photo's settings do,
 * so a frame re-renders in the new look; [paused] holds new renders back while the
 * interactive preview is busy or a control is held.
 */
internal class FolderStripModel(
    val frames: List<BrowseFrame>,
    val currentIndex: Int,
    val looks: FolderStripLooks?,
    val lookKey: Int,
    val paused: Boolean,
    /** Where grid thumbnails are read from disk. */
    val io: CoroutineDispatcher,
    val onOpen: (index: Int) -> Unit,
)

/** Which strip item to scroll to so the open frame sits second from the left. Pure. */
internal fun folderStripScrollTarget(currentIndex: Int): Int = max(0, currentIndex - 1)

/**
 * Renders strip frames in the open photo's look, one at a time, and keeps the results. Keyed
 * by frame and [FolderStripModel.lookKey], so a settings change re-renders and an unchanged
 * look is reused.
 */
internal class FolderStripLooks(
    private val context: Context,
    private val engine: SpektraEngine,
    private val state: ParamsState,
    private val default: CoroutineDispatcher,
) {
    private val lock = Mutex()
    private data class Key(val frame: BrowseFrame, val lookKey: Int)
    private val cache = object : LruCache<Key, Bitmap>(LOOK_CACHE_BYTES) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.allocationByteCount
    }

    fun cached(frame: BrowseFrame, lookKey: Int): Bitmap? = cache.get(Key(frame, lookKey))

    /** Reuse a look only when both the source pixels and settings still match.
     * Publish inside the ownership scope: unknown revisions cannot claim a
     * cache owner, and a cancelled strip must never get a private late bitmap. */
    suspend fun render(
        frame: BrowseFrame,
        thumbnail: Bitmap,
        lookKey: Int,
        publish: (Bitmap) -> Unit,
    ): Unit = lock.withLock {
        cached(frame, lookKey)?.let {
            if (currentCoroutineContext().isActive) publish(it)
            return@withLock
        }
        val look = PlaceholderLook.render(
            context, engine, thumbnail, state, default, maxEdge = FOLDER_STRIP_LOOK_EDGE,
        ) ?: return@withLock
        val owner = currentCoroutineContext()
        PlaceholderLook.publishIfCurrent(look, active = { owner.isActive },
            cache = if (frame.revision?.known == true) {
                { bitmap -> cache.put(Key(frame, lookKey), bitmap); Unit }
            } else null,
            publish = { bitmap -> publish(bitmap); true })
    }

    private companion object {
        const val LOOK_CACHE_BYTES = 8 * 1024 * 1024
    }
}

/** The chip and the adjacent plot must reserve the same width, including on the first frame. */
internal data class PhoneFolderLabel(
    val text: String,
    val width: Dp,
    val height: Dp,
    val style: TextStyle,
)

@Composable
internal fun rememberPhoneFolderLabel(position: Int, count: Int, stripShown: Boolean): PhoneFolderLabel {
    val label = stringResource(R.string.editor_folder_strip_counter, position, count)
    // Only this symbolic ratio is directional; keep localized digits and mirror the control itself.
    val style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Ltr)
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val density = LocalDensity.current
    return remember(label, density, measurer, style, stripShown) {
        with(density) {
            fun measure(s: TextStyle) = measurer.measure(label, s, softWrap = false, maxLines = 1).size
            val natural = measure(style)
            // Leave room for the status on the other side. Ordinary counts keep the user's
            // full text scale; only exceptionally long numbers need a smaller single line.
            val textLimit = if (stripShown) 128.dp else 202.dp
            val factor = minOf(1f, textLimit.toPx() / natural.width, 44.dp.toPx() / natural.height)
            val fitted = if (factor == 1f) style else style.copy(
                fontSize = style.fontSize * factor, lineHeight = style.lineHeight * factor,
            )
            val size = if (factor == 1f) natural else measure(fitted)
            PhoneFolderLabel(
                label,
                (size.width.toDp() + 16.dp).coerceIn(72.dp, 224.dp),
                (size.height.toDp() + 2.dp).coerceIn(32.dp, 48.dp),
                fitted,
            )
        }
    }
}

/** The "7 / 24" counter at the top of the canvas; a tap shows or hides the strip. */
@Composable
internal fun FolderStripToggle(
    position: Int,
    count: Int,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    phoneLabel: PhoneFolderLabel? = null,
) {
    val desc = stringResource(
        if (open) R.string.editor_folder_strip_hide else R.string.editor_folder_strip_show,
    )
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(50),
        color = if (open) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
        },
        contentColor = if (open) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = modifier
            // 48dp touch target around a compact pill.
            .size(width = phoneLabel?.width ?: 72.dp, height = 48.dp)
            .padding(vertical = (48.dp - (phoneLabel?.height ?: 32.dp)) / 2)
            .semantics { contentDescription = desc },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = phoneLabel?.text ?: stringResource(R.string.editor_folder_strip_counter, position, count),
                style = phoneLabel?.style ?: MaterialTheme.typography.labelLarge,
                maxLines = if (phoneLabel == null) Int.MAX_VALUE else 1,
            )
        }
    }
}

/** The strip itself: the folder in grid order, the open frame large and outlined. */
@Composable
internal fun FolderStrip(model: FolderStripModel, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = folderStripScrollTarget(model.currentIndex),
    )
    val reduce = LocalSpReduceMotion.current
    LaunchedEffect(model.currentIndex) {
        val target = folderStripScrollTarget(model.currentIndex)
        if (reduce) listState.scrollToItem(target) else listState.animateScrollToItem(target)
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(STRIP_HEIGHT)
            .selectableGroup(),
    ) {
        itemsIndexed(model.frames, key = { _, f -> f.uri }) { index, frame ->
            FolderStripFrame(
                frame = frame,
                index = index,
                count = model.frames.size,
                selected = index == model.currentIndex,
                looks = model.looks,
                lookKey = model.lookKey,
                paused = model.paused,
                io = model.io,
                onOpen = { model.onOpen(index) },
            )
        }
    }
}

@Composable
private fun FolderStripFrame(
    frame: BrowseFrame,
    index: Int,
    count: Int,
    selected: Boolean,
    looks: FolderStripLooks?,
    lookKey: Int,
    paused: Boolean,
    io: CoroutineDispatcher,
    onOpen: () -> Unit,
) {
    val thumb = rememberLibraryThumbnail(frame, dispatcher = io)
    // Keeps the last look while a newer one renders, so a settings change never flashes the
    // plain thumbnail.
    val look by produceState<SpLoadedFor<BrowseFrame, Bitmap>?>(null, frame, lookKey, paused, thumb, looks) {
        looks?.cached(frame, lookKey)?.let { value = SpLoadedFor(frame, it); return@produceState }
        val t = thumb ?: return@produceState
        if (paused || looks == null) return@produceState
        looks.render(frame, t, lookKey) { value = SpLoadedFor(frame, it) }
    }
    val shown = (looks?.cached(frame, lookKey) ?: look.valueFor(frame) ?: thumb)?.takeIf { !it.isRecycled }
    val shape = RoundedCornerShape(if (selected) 16.dp else 12.dp)
    val desc = stringResource(R.string.editor_folder_strip_frame, index + 1, count)
    Box(
        Modifier
            .size(width = if (selected) LARGE_ITEM_WIDTH else SMALL_ITEM_WIDTH, height = STRIP_HEIGHT)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .then(
                if (selected) {
                    Modifier.border(
                        BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                        shape,
                    )
                } else {
                    Modifier
                },
            )
            .selectable(selected = selected, role = Role.Tab, onClick = onOpen)
            .semantics { contentDescription = desc },
    ) {
        if (shown != null) {
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val STRIP_HEIGHT = 64.dp
private val LARGE_ITEM_WIDTH = 96.dp
private val SMALL_ITEM_WIDTH = 44.dp

/**
 * Keep an open film strip from intercepting its own close button or painting over
 * the live status. On a short phone these three controls share a row; otherwise
 * the strip has the same full-width scroll area at the bottom. Only the controls
 * are measured here: the photo and its gestures always keep their original bounds.
 */
internal class PhoneStripSpace(private val endInset: Dp, private val status: Boolean) {
    fun row(): Modifier = lane(forStrip = true)
    fun readouts(): Modifier = lane(forStrip = false)

    private fun lane(forStrip: Boolean) = Modifier.layout { measurable, c ->
        val gap = minOf(8.dp.roundToPx(), (c.maxHeight - 48.dp.roundToPx()).coerceAtLeast(0))
        val band = STRIP_HEIGHT.roundToPx() + gap
        // The ordinary 48dp control also fits a single caption at standard scale.
        // Leave room for a scaled Material line plus its insets, not a fixed second row.
        val top = if (status) maxOf(48.dp, 24.sp.toDp() + 20.dp) else 48.dp
        val compact = c.maxHeight - band < top.roundToPx()
        val track = (c.maxWidth - endInset.roundToPx()).coerceAtLeast(0)
        val start = when {
            !compact || !status -> 0
            else -> minOf(144.dp.roundToPx(), (track - 72.dp.roundToPx()).coerceAtLeast(0))
        }
        val rowWidth = if (compact) track - start else c.maxWidth
        val width = when {
            forStrip -> rowWidth
            compact && status -> c.maxWidth - rowWidth
            else -> c.maxWidth
        }
        val height = when {
            forStrip -> (c.maxHeight - gap).coerceAtLeast(0)
            compact -> c.maxHeight
            else -> c.maxHeight - band
        }
        val child = measurable.measure(c.copy(
            minWidth = minOf(c.minWidth, width), maxWidth = width,
            minHeight = minOf(c.minHeight, height), maxHeight = height,
        ))
        if (forStrip) {
            layout(c.maxWidth, child.height + gap) { child.placeRelative(start, 0) }
        } else {
            layout(maxOf(c.minWidth, child.width), maxOf(c.minHeight, child.height)) {
                child.placeRelative(0, 0)
            }
        }
    }
}

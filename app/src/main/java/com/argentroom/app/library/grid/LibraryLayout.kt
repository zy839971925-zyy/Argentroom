/*
 * Argentroom for Android -- how the Library lays its frames out: date sections, justified
 * rows and the square grid. GPLv3. Film modeling powered by spektrafilm.
 *
 * Pure functions with no Android types, so the packing is tested on the plain JVM. The screen
 * turns their output into one LazyColumn of sticky date headers and rows of frames.
 */
package com.argentroom.app.library

import com.argentroom.app.*
import java.util.TimeZone

/** How the Library draws its frames. */
internal enum class LibraryView { JUSTIFIED, SQUARE }

/**
 * A run of frames under one header. [epochDay] is the local calendar day of the frames'
 * dates (days since 1970-01-01 in the device's zone), or null when the grid is not sorted by
 * date (one section, no header) or the provider reported no date ([undated]).
 */
internal data class LibrarySection(
    val epochDay: Long?,
    val entries: List<LibraryEntry>,
    val undated: Boolean = false,
)

private const val DAY_MS = 86_400_000L

/** The local calendar day of [epochMs] in [zone], as days since 1970-01-01. */
internal fun localEpochDay(epochMs: Long, zone: TimeZone): Long =
    Math.floorDiv(epochMs + zone.getOffset(epochMs), DAY_MS)

/**
 * Splits [entries] (already in grid order) into date sections when sorted by date: each run of
 * frames from the same local day gets one header. Frames with no date (0 or less) share one
 * "no date" section wherever they fall in the order. Any other sort is a single headerless
 * section, since a day header over an alphabetical run would mean nothing.
 */
internal fun librarySections(
    entries: List<LibraryEntry>,
    sort: LibrarySort,
    zone: TimeZone,
    checkActive: () -> Unit = {},
): List<LibrarySection> {
    if (entries.isEmpty()) return emptyList()
    if (sort != LibrarySort.DATE) return listOf(LibrarySection(null, entries))
    val out = ArrayList<LibrarySection>()
    var day: Long? = null
    var undated = false
    var run = ArrayList<LibraryEntry>()
    fun close() {
        if (run.isNotEmpty()) out += LibrarySection(day, run, undated)
        run = ArrayList()
    }
    var processed = 0
    for (entry in entries) {
        if ((processed++ and 127) == 0) checkActive()
        val isUndated = entry.modifiedMs <= 0L
        val entryDay = if (isUndated) null else localEpochDay(entry.modifiedMs, zone)
        if (run.isNotEmpty() && (entryDay != day || isUndated != undated)) close()
        day = entryDay
        undated = isUndated
        run += entry
    }
    close()
    return out
}

/** One row of frames: each frame's width, and the row's shared height, in the caller's unit. */
internal data class LibraryRow(
    val entries: List<LibraryEntry>,
    val widths: List<Float>,
    val height: Float,
) {
    /** Stable LazyColumn key: a row is named by its first frame. */
    val key: String = "row:" + entries.first().documentUri
}

/** Aspect ratios outside this range are clamped, so a panorama or a sliver cannot take a row. */
internal const val MIN_ROW_ASPECT = 0.5f
internal const val MAX_ROW_ASPECT = 2.5f

/** Used until a frame's real shape is known: the 3:2 of most camera sensors. */
internal const val DEFAULT_FRAME_ASPECT = 1.5f

/**
 * Packs frames into rows of equal height that fill [width], like a photo book: frames are
 * added to a row until its height would drop to [targetHeight] or below, then the row is
 * scaled to fill the width exactly. The last row keeps [targetHeight] instead of stretching
 * a few frames across the screen. [aspectOf] is width / height of each frame as shown.
 */
internal fun justifyRows(
    entries: List<LibraryEntry>,
    aspectOf: (LibraryEntry) -> Float,
    width: Float,
    targetHeight: Float,
    gap: Float,
    checkActive: () -> Unit = {},
): List<LibraryRow> {
    if (entries.isEmpty() || width <= 0f || targetHeight <= 0f) return emptyList()
    val rows = ArrayList<LibraryRow>()
    var row = ArrayList<LibraryEntry>()
    var aspects = ArrayList<Float>()
    var aspectSum = 0f
    var processed = 0
    for (entry in entries) {
        if ((processed++ and 127) == 0) checkActive()
        val raw = aspectOf(entry)
        val aspect = if (raw.isFinite() && raw > 0f) raw.coerceIn(MIN_ROW_ASPECT, MAX_ROW_ASPECT) else DEFAULT_FRAME_ASPECT
        row += entry
        aspects += aspect
        aspectSum += aspect
        val height = (width - gap * (row.size - 1)) / aspectSum
        if (height <= targetHeight) {
            rows += LibraryRow(row, aspects.map { it * height }, height)
            row = ArrayList()
            aspects = ArrayList()
            aspectSum = 0f
        }
    }
    if (row.isNotEmpty()) {
        val fill = (width - gap * (row.size - 1)) / aspectSum
        val height = minOf(targetHeight, fill)
        rows += LibraryRow(row, aspects.map { it * height }, height)
    }
    return rows
}

/** Square cells, [columns] to a row, filling [width]. A short last row stays left-aligned. */
internal fun squareRows(entries: List<LibraryEntry>, columns: Int, width: Float, gap: Float,
    checkActive: () -> Unit = {},
): List<LibraryRow> {
    if (entries.isEmpty() || width <= 0f) return emptyList()
    val n = columns.coerceAtLeast(1)
    val side = (width - gap * (n - 1)) / n
    // Emit the rows directly rather than first allocating a list of all chunks.
    val rows = ArrayList<LibraryRow>(1 + (entries.size - 1) / n)
    var start = 0
    while (start < entries.size) {
        checkActive()
        val end = start + minOf(n, entries.size - start)
        val chunk = ArrayList(entries.subList(start, end))
        rows += LibraryRow(chunk, List(chunk.size) { side }, side)
        start = end
    }
    return rows
}

/** How many square columns fit [width] with cells at least [minCell] wide. */
internal fun squareColumns(width: Float, minCell: Float, gap: Float): Int =
    if (minCell <= 0f) 1 else ((width + gap) / (minCell + gap)).toInt().coerceAtLeast(1)

/** One line of the lazy grid. Its stable key is created once, not in every drag hit. */
internal sealed interface LibraryLine {
    val key: String
    data class Header(val section: LibrarySection) : LibraryLine {
        override val key: String = "day:" + (section.epochDay ?: "none") + ":" + section.entries.first().documentUri
    }
    data class Frames(val row: LibraryRow) : LibraryLine {
        override val key: String = row.key
    }
}

/** Square layout has no dependency on aspect measurements. */
internal fun gridAspects(view: LibraryView, measured: Map<String, Float>): Map<String, Float> =
    if (view == LibraryView.JUSTIFIED) measured else emptyMap()

internal fun libraryLines(
    entries: List<LibraryEntry>, sort: LibrarySort, view: LibraryView,
    aspects: Map<String, Float>, zone: TimeZone,
    width: Float, gap: Float, rowHeight: Float, minCell: Float,
    checkActive: () -> Unit = {},
): List<LibraryLine> = buildList {
    val columns = squareColumns(width, minCell, gap)
    for (section in librarySections(entries, sort, zone, checkActive)) {
        checkActive()
        if (sort == LibrarySort.DATE) add(LibraryLine.Header(section))
        val rows = when (view) {
            LibraryView.JUSTIFIED -> justifyRows(section.entries,
                { aspects[it.documentUri] ?: DEFAULT_FRAME_ASPECT }, width, rowHeight, gap, checkActive)
            LibraryView.SQUARE -> squareRows(section.entries, columns, width, gap, checkActive)
        }
        rows.forEachIndexed { index, row ->
            if ((index and 127) == 0) checkActive()
            add(LibraryLine.Frames(row))
        }
    }
}

/** A lazy item interval can hold thousands of rows without allocating a distinct
 * Compose DSL interval for every row. Header and frame indices remain the same
 * as [LibraryLayoutSnapshot.lines] for scroll restoration and pointer hit tests. */
internal sealed interface LibraryInterval {
    data class Header(val line: LibraryLine.Header) : LibraryInterval
    data class Frames(val start: Int, val count: Int) : LibraryInterval
}

internal data class LibraryLayoutSnapshot(val lines: List<LibraryLine>, val intervals: List<LibraryInterval>)

internal class LibraryLayoutRequest(
    private val entries: List<LibraryEntry>, private val sort: LibrarySort, private val view: LibraryView,
    private val aspects: Map<String, Float>, private val zone: TimeZone,
    private val width: Float, private val gap: Float, private val rowHeight: Float, private val minCell: Float,
) {
    // During aspect-only refinement, the last completed layout is still valid
    // for opening and selection. Never reuse rows from a changed source listing,
    // query, screen geometry, or mode (even equal-looking names can be new URIs).
    fun canShowPrevious(previous: LibraryLayoutRequest): Boolean =
        entries === previous.entries && sort == previous.sort && view == previous.view &&
            zone == previous.zone && width == previous.width && gap == previous.gap &&
            rowHeight == previous.rowHeight && minCell == previous.minCell

    fun pack(checkActive: () -> Unit = {}): LibraryLayoutSnapshot {
        val lines = libraryLines(entries, sort, view, aspects, zone, width, gap, rowHeight, minCell, checkActive)
        val intervals = buildList {
            var start = 0
            lines.forEachIndexed { index, line ->
                if ((index and 127) == 0) checkActive()
                if (line is LibraryLine.Header) {
                    if (index > start) add(LibraryInterval.Frames(start, index - start))
                    add(LibraryInterval.Header(line))
                    start = index + 1
                }
            }
            if (lines.size > start) add(LibraryInterval.Frames(start, lines.size - start))
        }
        return LibraryLayoutSnapshot(lines, intervals)
    }
}

internal data class CompletedLibraryLayout(val request: LibraryLayoutRequest, val snapshot: LibraryLayoutSnapshot)


/** A visible LazyListItemInfo supplies the item index and key: verify both so a
 * stale layout snapshot while rows are re-justifying cannot select another photo.
 * The grid's lazy content has exactly one item per line, including sticky headers.
 */
internal fun visibleLibraryRow(lines: List<LibraryLine>, index: Int, key: Any): LibraryRow? =
    (lines.getOrNull(index) as? LibraryLine.Frames)?.takeIf { it.key == key }?.row

/**
 * Publish quick initial results, then geometrically spaced snapshots while bulk
 * reading a large SAF listing. A slow provider still yields visible progress at
 * most once per bounded elapsed interval; final data are never omitted. This
 * reduces full-map copying and full-row reflows, not the amount of EXIF data read.
 */
internal class AspectPublicationSchedule(totalCount: Int, nowMillis: Long, private val first: Int = 24,
    private val maxWaitMillis: Long = 400L) {
    private val total = totalCount.coerceAtLeast(0)
    private var nextCount = minOf(first, total)
    private var lastTime = nowMillis
    fun shouldPublish(processed: Int, nowMillis: Long, changed: Boolean): Boolean {
        if (!changed) return false
        if (processed >= total || processed >= nextCount || nowMillis < lastTime || nowMillis - lastTime >= maxWaitMillis) {
            // Saturate without overflow. When time rather than count triggered a
            // snapshot, preserve the upcoming count milestone.
            if (processed >= nextCount) nextCount = minOf(total.toLong(), maxOf(processed.toLong() + first, processed.toLong() * 2L)).toInt()
            lastTime = nowMillis
            return true
        }
        return false
    }
}

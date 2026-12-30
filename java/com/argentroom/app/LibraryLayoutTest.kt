/*
 * Argentroom for Android -- Library date sections and row packing. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app

import com.argentroom.app.library.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class LibraryLayoutTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val day = 86_400_000L

    private fun e(name: String, modified: Long = 1L) = LibraryEntry("content://t/$name", name, null, modified, 1L)

    @Test fun dateSortGroupsRunsOfTheSameLocalDay() {
        val list = listOf(e("a", 3 * day + 10), e("b", 3 * day + 5), e("c", 2 * day + 1), e("d", 0), e("f", 1 * day))
        val sections = librarySections(list, LibrarySort.DATE, utc)
        assertEquals(listOf(3L, 2L, null, 1L), sections.map { it.epochDay })
        assertEquals(listOf("a", "b"), sections[0].entries.map { it.name })
        assertTrue(sections[2].undated)
    }

    @Test fun dayFollowsTheZoneNotUtc() {
        // 23:30 UTC on day 10 is already day 11 in UTC+2.
        val late = 10 * day + 23 * 3_600_000L + 30 * 60_000L
        assertEquals(10L, localEpochDay(late, utc))
        assertEquals(11L, localEpochDay(late, TimeZone.getTimeZone("GMT+02:00")))
        assertEquals(-1L, localEpochDay(-1L, utc))
    }

    @Test fun otherSortsAreOneHeaderlessSection() {
        val sections = librarySections(listOf(e("a", day), e("b", 5 * day)), LibrarySort.NAME, utc)
        assertEquals(1, sections.size)
        assertNull(sections[0].epochDay)
        assertTrue(librarySections(emptyList(), LibrarySort.DATE, utc).isEmpty())
    }

    @Test fun justifiedRowsFillTheWidthExactlyExceptTheLast() {
        val frames = (0 until 7).map { e("f$it") }
        val aspects = listOf(1.5f, 0.67f, 1.5f, 1f, 1.78f, 0.75f, 1.5f)
        val rows = justifyRows(frames, { aspects[frames.indexOf(it)] }, width = 360f, targetHeight = 120f, gap = 3f)
        assertEquals(7, rows.sumOf { it.entries.size })
        rows.dropLast(1).forEach { row ->
            assertEquals(360f, row.widths.sum() + 3f * (row.entries.size - 1), 0.01f)
            assertTrue(row.height <= 120f)
        }
        assertTrue(rows.last().height <= 120f)
        rows.forEach { row -> row.entries.forEachIndexed { i, f -> assertEquals(aspects[frames.indexOf(f)] * row.height, row.widths[i], 0.01f) } }
    }

    @Test fun extremeAndUnknownAspectsAreTamed() {
        val frames = listOf(e("pano"), e("sliver"), e("nan"))
        val rows = justifyRows(frames, { mapOf("pano" to 9f, "sliver" to 0.1f, "nan" to Float.NaN)[it.name]!! }, 1000f, 100f, 0f)
        val all = rows.flatMap { r -> r.widths.map { it / r.height } }
        assertEquals(listOf(MAX_ROW_ASPECT, MIN_ROW_ASPECT, DEFAULT_FRAME_ASPECT), all.map { (it * 100).toInt() / 100f })
    }

    @Test fun squareRowsUseColumnsThatFit() {
        assertEquals(3, squareColumns(width = 360f, minCell = 104f, gap = 3f))
        assertEquals(1, squareColumns(width = 50f, minCell = 104f, gap = 3f))
        val rows = squareRows((0 until 7).map { e("s$it") }, 3, 360f, 3f)
        assertEquals(listOf(3, 3, 1), rows.map { it.entries.size })
        assertEquals(118f, rows[0].height, 0.01f)
        assertTrue(justifyRows(emptyList(), { 1f }, 100f, 10f, 0f).isEmpty())
    }
    @Test fun squareLayoutIgnoresAspectUpdatesAndVisibleLookupValidatesIndexAndKey() {
        val entries = List(10) { e("f$it", 3*day+it) }
        val before = gridAspects(LibraryView.SQUARE, mapOf(entries.first().documentUri to 1.5f))
        val after = gridAspects(LibraryView.SQUARE, mapOf(entries.first().documentUri to .5f))
        assertTrue(before === after)
        val square = libraryLines(entries, LibrarySort.DATE, LibraryView.SQUARE, before, utc, 360f, 3f, 120f, 104f)
        assertEquals(square, libraryLines(entries, LibrarySort.DATE, LibraryView.SQUARE, after, utc, 360f, 3f, 120f, 104f))
        val row = (square[1] as LibraryLine.Frames).row
        assertEquals(row, visibleLibraryRow(square, 1, square[1].key))
        assertNull(visibleLibraryRow(square, 1, square[2].key)) // layout snapshot stale after reflow
        assertNull(visibleLibraryRow(square, 0, square[0].key)) // sticky header is not a photo
        assertNull(visibleLibraryRow(square, 99, "invalid"))
    }

    @Test fun cumulativeAspectSumPreservesHistoricalLayoutExactly() {
        val rng = java.util.Random(147L)
        val entries = List(1000) { e("f$it") }
        val aspects = entries.associateWith { rng.nextFloat()*3f }
        // Original implementation re-summed all row aspects after adding each frame.
        fun historical(width: Float, target: Float, gap: Float): List<LibraryRow> {
            val result = ArrayList<LibraryRow>()
            var run = ArrayList<LibraryEntry>()
            var widths = ArrayList<Float>()
            for (entry in entries) {
                run.add(entry)
                widths.add(aspects.getValue(entry).coerceIn(MIN_ROW_ASPECT,MAX_ROW_ASPECT))
                val height=(width-gap*(run.size-1))/widths.sum()
                if(height<=target) {
                    result+=LibraryRow(run,widths.map{it*height},height)
                    run=ArrayList();widths=ArrayList()
                }
            }
            if(run.isNotEmpty()){
                val height=minOf(target,(width-gap*(run.size-1))/widths.sum())
                result+=LibraryRow(run,widths.map{it*height},height)
            }
            return result
        }
        for (width in listOf(320f, 360f, 800f, 2500f))
            for(target in listOf(72f,128f,200f))
                assertEquals(historical(width,target,2f),justifyRows(entries,aspects::getValue,width,target,2f))
    }

    @Test fun aspectSnapshotsAreResponsiveAndBoundedEvenForHugeFolders() {
        val total = 10000
        val schedule = AspectPublicationSchedule(total,0)
        val increments = (24..total step 24).toList() + total
        val published = increments.filter { schedule.shouldPublish(it,0,true) }
        assertEquals(24,published.first())
        assertEquals(total,published.last())
        assertTrue("geometric checkpoints replace hundreds of full-map copies", published.size<=12)
        val slow=AspectPublicationSchedule(1000,0)
        assertTrue(slow.shouldPublish(24,10,true))
        assertTrue(!slow.shouldPublish(25,200,true))
        assertTrue(slow.shouldPublish(25,411,true)) // elapsed bound, even before next count milestone
        assertTrue(!slow.shouldPublish(48,412,false))
        assertTrue(slow.shouldPublish(1000,420,true)) // final pending update
    }

    @Test fun bulkIntervalsPreserveEveryLazyIndexAndFrameKey() {
        val entries = List(5000) { e("frame$it", (10_000L - it / 70) * day + it) }
        val aspects = entries.associate { it.documentUri to (0.5f + (it.name.length % 3) * 0.4f) }
        for (sort in LibrarySort.entries) for (view in LibraryView.entries) {
            val request = LibraryLayoutRequest(entries, sort, view, aspects, utc, 720f, 3f, 120f, 104f)
            val snapshot = request.pack()
            val flattened = snapshot.intervals.flatMap { interval ->
                when (interval) {
                    is LibraryInterval.Header -> listOf(interval.line)
                    is LibraryInterval.Frames -> {
                        val rows = snapshot.lines.subList(interval.start, interval.start + interval.count)
                        assertTrue(rows.all { it is LibraryLine.Frames })
                        rows
                    }
                }
            }
            assertEquals(libraryLines(entries,sort,view,aspects,utc,720f,3f,120f,104f),flattened)
            assertEquals(entries.map { it.documentUri }, flattened.filterIsInstance<LibraryLine.Frames>()
                .flatMap { it.row.entries }.map { it.documentUri })
            assertTrue(snapshot.intervals.size < 150)
            for (i in flattened.indices) if (flattened[i] is LibraryLine.Frames)
                assertEquals((flattened[i] as LibraryLine.Frames).row,
                    visibleLibraryRow(snapshot.lines, i, flattened[i].key))
        }
    }

    @Test fun previousPackIsUsableOnlyForSameListingAndGeometry() {
        val entries = List(3000) { e("frame$it") }
        fun request(rows: List<LibraryEntry> = entries, view: LibraryView = LibraryView.JUSTIFIED,
            width: Float = 360f, aspects: Map<String, Float> = emptyMap()) =
            LibraryLayoutRequest(rows, LibrarySort.DATE, view, aspects, utc,width,3f,120f,104f)
        val before=request()
        assertTrue(request(aspects=mapOf(entries.first().documentUri to 0.5f)).canShowPrevious(before))
        assertTrue(!request(rows=entries.toList()).canShowPrevious(before))
        assertTrue(!request(view=LibraryView.SQUARE).canShowPrevious(before))
        assertTrue(!request(width=720f).canShowPrevious(before))
    }

    @Test fun packCanBeCancelledWhileScanningLargeFolders() {
        val entries=List(25_000) { e("frame$it") }
        for (sort in LibrarySort.entries) for (view in LibraryView.entries) {
            val request=LibraryLayoutRequest(entries,sort,view,emptyMap(),utc,360f,3f,120f,104f)
            var checks=0
            try {
                request.pack { if (++checks==6) throw java.util.concurrent.CancellationException() }
                org.junit.Assert.fail("cancelled pack must not publish partial rows")
            } catch (_: java.util.concurrent.CancellationException) {
                assertEquals(6, checks)
            }
        }
    }

}

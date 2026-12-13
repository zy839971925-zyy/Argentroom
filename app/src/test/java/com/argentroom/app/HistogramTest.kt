/*
 * Argentroom for Android — bitmap-independent histogram regressions. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.editor.*
import com.argentroom.app.render.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistogramTest {
    @Test
    fun sampledPixelsAreBinnedWithoutRetainingABitmap() {
        val samples = HistogramSamples(
            intArrayOf(
                0x00FF0000,
                0x0000FF00,
                0x000000FF,
                0x00FFFFFF,
            ),
        )

        val histogram = computeHistogram(samples)

        assertEquals(2, histogram.r[255])
        assertEquals(2, histogram.g[255])
        assertEquals(2, histogram.b[255])
        assertEquals(4, histogram.luma.sum())
        assertEquals(2, histogram.peak)
    }

    @Test
    fun samplesDefensivelyCopyPixelsBeforeBackgroundBinning() {
        val pixels = intArrayOf(0x00FF0000)
        val samples = HistogramSamples(pixels)
        pixels[0] = 0x000000FF

        val histogram = computeHistogram(samples)

        assertEquals(1, histogram.r[255])
        assertEquals(0, histogram.b[255])
    }

    private fun sampledCoordinates(w: Int, h: Int): IntArray =
        HistogramSamples.capture(w, h) { y, row ->
            for (x in row.indices) row[x] = y * w + x
        }.pixels

    @Test
    fun stratifiedSamplesAreUniqueBoundedAndStableAcrossAspectRatios() {
        for ((w, h) in listOf(
            1 to 1, 500 to 400, 1 to 200_001, 200_001 to 1,
            101 to 5007, 2049 to 1365, 6000 to 4000,
        )) {
            val a = sampledCoordinates(w, h)
            assertTrue("sampling changed $w × $h", a.contentEquals(sampledCoordinates(w, h)))
            assertTrue(a.first() >= 0 && a.last() < w * h)
            assertTrue((1 until a.size).all { a[it] > a[it - 1] })
            if (w * h <= 200_000) {
                assertEquals(w * h, a.size)
            } else {
                assertTrue("unexpected sample count ${a.size}", a.size in 190_000..200_000)
            }
        }
    }

    @Test
    fun repeatedPatternsDoNotLockTheHistogramOntoTheFirstPixel() {
        for ((w, h) in listOf(1920 to 1080, 6000 to 4000)) {
            // The old 10- or 120-pixel grid reported all three as 100%.
            val a = sampledCoordinates(w, h)
            val everyTenthColumn = a.count { it % w % 10 == 0 }.toDouble() / a.size
            val everyTenthRow = a.count { it / w % 10 == 0 }.toDouble() / a.size
            val checkerboard = a.count { (it / w + it % w) % 2 == 0 }.toDouble() / a.size
            assertEquals(0.1, everyTenthColumn, 0.01)
            // Samples share a row: vertical estimates have wider error bars.
            assertEquals(0.1, everyTenthRow, 0.02)
            assertEquals(0.5, checkerboard, 0.01)
        }
    }

    @Test
    fun retirementRejectsNewReadersAndWaitsForExistingLease() {
        data class Resource(var physicallyRetired: Boolean = false)
        val resource = Resource()
        var retireCalls = 0
        val registry = RetirableReadLeaseRegistry<Resource>(
            isPhysicallyRetired = { it.physicallyRetired },
            physicallyRetire = {
                it.physicallyRetired = true
                retireCalls++
            },
        )
        val lease = registry.acquire(resource)!!

        registry.retire(resource)

        assertFalse("active reader must keep storage alive", resource.physicallyRetired)
        assertNull("retired frame must reject new readers", registry.acquire(resource))
        lease.close()
        assertTrue(resource.physicallyRetired)
        assertEquals(1, retireCalls)

        lease.close()
        registry.retire(resource)
        assertEquals("close/retire must be idempotent", 1, retireCalls)
    }

    @Test
    fun leaseConstructionOomRollsBackReaderBeforeRetirement() {
        data class Resource(var physicallyRetired: Boolean = false)
        val resource = Resource()
        var failLease = true
        var retireCalls = 0
        val registry = RetirableReadLeaseRegistry<Resource>(
            isPhysicallyRetired = { it.physicallyRetired },
            physicallyRetire = {
                it.physicallyRetired = true
                retireCalls++
            },
            beforeLeaseConstruction = {
                if (failLease) throw OutOfMemoryError("lease construction")
            },
        )

        assertTrue(registry.runCatching { acquire(resource) }.exceptionOrNull() is OutOfMemoryError)
        failLease = false
        registry.retire(resource)

        assertTrue(resource.physicallyRetired)
        assertEquals("phantom reader must not retain the frame", 1, retireCalls)
    }
}

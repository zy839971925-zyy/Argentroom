/* Argentroom for Android — pure JVM geometry verification for ExportPrintLayout. GPLv3. */
package com.argentroom.app

import com.argentroom.app.export.computeExportPrintGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPrintGeometryMathTest {
    @Test fun portraitAnchorsControlsDirectlyBelowActualPhotoAcrossViewportsAndAspects() {
        val viewports = listOf(360 to 800, 390 to 800, 412 to 915)
        val aspects = listOf(3f / 4f, 4f / 3f, 1f, 16f / 9f, 3f)
        for ((w, h) in viewports) {
            for (aspect in aspects) {
                val g = computeExportPrintGeometry(
                    containerW = w, containerH = h, density = 1f, fontScale = 1f,
                    photoAspect = aspect, controlsWidth = 280, controlsHeight = 160,
                )
                assertFalse(g.landscape)
                val photo = requireNotNull(g.photoRect)
                val gap = g.controlsRect.top - photo.bottom
                assertEquals("w=$w h=$h aspect=$aspect", 16, gap)
                assertEquals(aspect, photo.width.toFloat() / photo.height.toFloat(), 0.04f)
                assertTrue(photo.top >= 16)
                assertTrue(g.controlsRect.bottom <= h - 16)
                // Whole photo + gap + controls composition stays balanced vertically.
                val topMargin = photo.top
                val bottomMargin = h - g.controlsRect.bottom
                assertTrue("unbalanced margins top=$topMargin bottom=$bottomMargin", kotlin.math.abs(topMargin - bottomMargin) <= 2)
            }
        }
    }

    @Test fun compactAndTinySplitScreensDropUnreadablePhotoAndKeepControlsInsideViewport() {
        // 320x640 compact portrait keeps photo with 12 dp gap.
        val compact = computeExportPrintGeometry(
            containerW = 320, containerH = 640, density = 1f, fontScale = 1.5f,
            photoAspect = 4f / 3f, controlsWidth = 280, controlsHeight = 190,
        )
        val compactPhoto = requireNotNull(compact.photoRect)
        assertEquals(12, compact.controlsRect.top - compactPhoto.bottom)
        assertTrue(compact.controlsRect.bottom <= 640)

        // Tiny split-screen (320x240) with tall controls drops photo cleanly instead of overlapping.
        val tiny = computeExportPrintGeometry(
            containerW = 320, containerH = 240, density = 1f, fontScale = 1.5f,
            photoAspect = 4f / 3f, controlsWidth = 280, controlsHeight = 190,
        )
        assertNull(tiny.photoRect)
        assertTrue(tiny.controlsRect.top >= 0 && tiny.controlsRect.bottom <= 240)
    }

    @Test fun landscapePlacesPhotoBesideControlsWithBalancedMargins() {
        val g = computeExportPrintGeometry(
            containerW = 844, containerH = 390, density = 1f, fontScale = 1f,
            photoAspect = 4f / 3f, controlsWidth = 300, controlsHeight = 160,
        )
        assertTrue(g.landscape)
        val photo = requireNotNull(g.photoRect)
        assertTrue(photo.right < g.controlsRect.left)
        assertEquals(14, g.controlsRect.left - photo.right) // height 390 < 480 => compact horizontal gap 14 dp
        assertTrue(photo.top >= 0 && photo.bottom <= 390)
        assertTrue(g.controlsRect.top >= 0 && g.controlsRect.bottom <= 390)
    }

    @Test fun noPhotoCentersControlsCleanly() {
        val g = computeExportPrintGeometry(
            containerW = 390, containerH = 800, density = 1f, fontScale = 1f,
            photoAspect = null, controlsWidth = 280, controlsHeight = 160,
        )
        assertNull(g.photoRect)
        assertEquals(320, g.controlsRect.top)
        assertEquals(480, g.controlsRect.bottom)
    }
}

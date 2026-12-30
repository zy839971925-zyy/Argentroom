// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class CameraMeterSamplesTest {
    @Test fun respectsPositionPaddingCropRotationAndMirror() {
        val bytes = ByteBuffer.allocate(103).apply { position(3) }
        for (row in 0..1) for (col in 0..2) {
            bytes.put(3 + (row + 1) * 24 + (col + 1) * 5, (row * 3 + col + 1).toByte())
        }
        fun check(angle: Int, flip: Boolean, vararg expected: Int) {
            val frame = sampleCameraRgba(bytes, 24, 5, 1, 1, 3, 2, angle, flip)
            assertEquals(if (angle % 180 == 0) 3 else 2, frame.width)
            assertArrayEquals(expected, frame.display(false).map { it ushr 16 and 255 }.toIntArray())
            assertEquals(6, frame.bins.sum())
            assertEquals(3, bytes.position())
        }
        check(0, false, 1, 2, 3, 4, 5, 6)
        check(90, false, 4, 1, 5, 2, 6, 3)
        check(180, false, 6, 5, 4, 3, 2, 1)
        check(270, false, 3, 6, 2, 5, 1, 4)
        check(90, true, 1, 4, 2, 5, 3, 6)
    }

    @Test fun rgbaApiContractKeepsAllThreeColorChannelsIndependentOfAlpha() {
        // AndroidX ImageAnalysis API and its ABGR native conversion use RGBA
        // byte order; the Android guide's alpha-first illustration conflicts.
        val bytes = ByteBuffer.wrap(byteArrayOf(12, 34, 56, 99, 12, 34, 56, 127))
        val frame = sampleCameraRgba(bytes,8,4,0,0,2,1,0,false)
        assertArrayEquals(intArrayOf(0xff0c2238.toInt(),0xff0c2238.toInt()),frame.display(false))
        val bin = ((54*12+183*34+19*56) shr 8)*48/256
        assertEquals(2,frame.bins[bin]);assertEquals(2,frame.bins.sum())
    }

    @Test fun marksAreDisplayOnly() {
        val data = ByteBuffer.allocate(36)
        for (i in listOf(0, 5)) for (c in 0..2) data.put(i * 4 + c, (-1).toByte())
        val frame = sampleCameraRgba(data, 12, 4, 0, 0, 3, 3, 0, false)
        assertEquals(2, frame.bins.last())
        assertEquals(7, frame.bins.first())
        assertEquals(0xffff8e26.toInt(), frame.display(true)[0])
        assertEquals(0xff4ce9ce.toInt(), frame.display(true)[4])
        assertEquals(-1, frame.display(false)[0])
        assertEquals(0xff000000.toInt(), frame.display(false)[4])
    }

    @Test fun retainedSampleIsBounded() {
        val frame = sampleCameraRgba(ByteBuffer.allocate(640 * 480 * 4), 2560, 4, 0, 0, 640, 480, 90, true)
        assertEquals(120, frame.width)
        assertEquals(160, frame.height)
        assertEquals(19200, frame.bins.first())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonRgba() {
        sampleCameraRgba(ByteBuffer.allocate(16), 4, 1, 0, 0, 4, 4, 0, false)
    }
}

/*
 * Argentroom for Android — packed export vs preview-grade reference. GPLv3.
 */
package com.argentroom.app

import android.graphics.Bitmap
import com.argentroom.app.export.simResultToBitmapGradedForExport
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.TierADelta
import com.argentroom.app.render.simResultToBitmapGraded
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportGradeBitmapTest {
    private val w = 203
    private val h = 157

    private fun image(cs: ColorSpace): SimResult {
        val data = ByteBuffer.allocateDirect(w * h * 12).order(ByteOrder.nativeOrder())
        val f = data.asFloatBuffer()
        for (i in 0 until w * h * 3) f.put(((i * 871 + 19) and 1023) / 977f)
        return SimResult.fromExternalBuffer(data, w, h, cs) {
            val src = it.asFloatBuffer()
            while (src.hasRemaining()) src.put(Float.NaN)
        }
    }

    private fun pixels(b: Bitmap) =
        ByteBuffer.allocate(b.byteCount).also { b.copyPixelsToBuffer(it) }.array()

    @Test fun releaseBenchmarkDescriptorKeepsTheUnstyledGrade() {
        val cs = ColorSpace.SRGB
        val legacy = image(cs).use { simResultToBitmapGraded(it, true, 11f, -7f, 5f, emptyList(), null) }
        val explicit = image(cs).use {
            simResultToBitmapGraded(it, true, 11f, -7f, 5f, emptyList(), null, filmicLc = false)
        }
        try {
            org.junit.Assert.assertArrayEquals(pixels(legacy), pixels(explicit))
        } finally {
            legacy.recycle()
            explicit.recycle()
        }
    }

    @Test fun communityLookReachesTheSamePackedPhotoOnBothPaths() = runBlocking {
        val cs = ColorSpace.SRGB
        val masks = listOf(LocalAdjustment(Mask(invert = true), TierADelta(shadows = 21f, texture = 9f)))
        val plain = image(cs).use { simResultToBitmapGraded(it, true, 11f, -7f, 5f, masks) }
        val styled = image(cs).use {
            simResultToBitmapGraded(it, true, 11f, -7f, 5f, masks, filmicLc = true)
        }
        val export = image(cs).use {
            simResultToBitmapGradedForExport(
                it, true, 11f, -7f, 5f, masks, ProcessDispatchers.default, filmicLc = true,
            )
        }
        try {
            assertFalse(pixels(plain).contentEquals(pixels(styled)))
            assertArrayEquals(pixels(styled), pixels(export))
        } finally {
            plain.recycle()
            styled.recycle()
            export.recycle()
        }
    }

    @Test fun samePackedPixelsAndTagsAsPreviewAfterBothFloatOwnersClose() = runBlocking {
        val masks = listOf(LocalAdjustment(Mask(invert = true), TierADelta(shadows = 21f, texture = 9f)))
        for (cs in ColorSpace.entries) {
            val encoded = cs != ColorSpace.LINEAR_SRGB
            val preview = image(cs).use { simResultToBitmapGraded(it, encoded, 21f, -19f, 5f, masks) }
            try {
                val export = image(cs).use {
                    simResultToBitmapGradedForExport(
                        it, encoded, 21f, -19f, 5f, masks, ProcessDispatchers.default,
                    )
                }
                try {
                    assertEquals(preview.colorSpace, export.colorSpace)
                    assertEquals(preview.config, export.config)
                    assertArrayEquals("$cs", pixels(preview), pixels(export))
                } finally {
                    export.recycle()
                }
            } finally {
                preview.recycle()
            }
        }
    }
}

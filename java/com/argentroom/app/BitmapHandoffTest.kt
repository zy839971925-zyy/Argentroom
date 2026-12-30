/*
 * Argentroom for Android — lifetime of export pixels across the Android encoders. GPLv3.
 */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.ColorSpace as AndroidColorSpace
import com.argentroom.app.export.*
import com.argentroom.app.look.FilmBorder
import com.argentroom.app.look.FilmBorderGeometry
import com.argentroom.app.look.FilmBorderRenderer
import com.argentroom.app.render.OwnedPayload
import com.argentroom.app.render.RenderPayloadCache
import com.argentroom.app.render.SceneLuma
import com.argentroom.app.render.simResultToBitmapGraded
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitmapHandoffTest {
    @get:Rule val tmp = TemporaryFolder()

    private val w = 120
    private val h = 84
    private val sdr = listOf(ExportFormat.PNG, ExportFormat.JPEG)

    private fun descriptor(format: ExportFormat, space: ColorSpace = ColorSpace.SRGB) =
        OutputDescriptor.rendered(
            format, space, space != ColorSpace.LINEAR_SRGB, OutputDescriptor.fixedBitDepth(format),
        )

    /** A close poisons every input float. Any bitmap alias would read a different image. */
    private inner class Frame(space: ColorSpace = ColorSpace.SRGB) {
        var releases = 0
        private val store = ByteBuffer.allocateDirect(w * h * 12).order(ByteOrder.nativeOrder())
        init {
            val samples = store.asFloatBuffer()
            for (i in 0 until w * h * 3) {
                val value = if ((i / 3 % w) >= 80) 2.3f - .4f * (i % 3)
                    else ((i * 137 + 3) and 255) / 255f
                samples.put(i, value)
            }
        }

        val result = SimResult.fromExternalBuffer(store, w, h, space) { released ->
            releases++
            val samples = released.asFloatBuffer()
            for (i in 0 until samples.capacity()) samples.put(i, Float.NaN)
        }
    }

    private fun copy(source: SimResult): Bitmap = simResultToBitmapGraded(
        source, source.colorSpace != ColorSpace.LINEAR_SRGB, 0f, 0f, 0f,
    )

    private fun packed(b: Bitmap): ByteArray {
        val bytes = ByteBuffer.allocate(b.byteCount)
        b.copyPixelsToBuffer(bytes)
        val stride = b.width * 4
        return ByteArray(stride * b.height).also {
            for (y in 0 until b.height) {
                bytes.array().copyInto(it, y * stride, y * b.rowBytes, y * b.rowBytes + stride)
            }
        }
    }

    private fun encoded(b: Bitmap, format: ExportFormat): ByteArray {
        val codec = if (format == ExportFormat.JPEG) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
        val out = ByteArrayOutputStream()
        assertTrue(b.compress(codec, 95, out))
        return out.toByteArray()
    }

    @Test fun ordinaryExportsCanFreeTheFloatsBeforeResizeSharpenAndBorder() {
        for (space in listOf(
            ColorSpace.SRGB, ColorSpace.ADOBE_RGB, ColorSpace.PROPHOTO,
            ColorSpace.REC2020, ColorSpace.LINEAR_SRGB,
        )) for (format in sdr) {
            val policy = descriptor(format, space)
            val tag = AndroidColorSpace.get(AndroidColorSpace.Named.valueOf(
                checkNotNull(policy.metadata.bitmapColorSpaceName),
            )).id
            val owner = Frame(space)
            owner.result.use { source ->
                val bitmap = copy(source)
                try {
                    val original = packed(bitmap)
                    val compressed = encoded(bitmap, format)
                    source.finishPackedBitmap(policy) { gainSource ->
                        assertNull(gainSource)
                        assertEquals(1, owner.releases)
                        assertThrows(IllegalStateException::class.java) { source.acquireDataLease() }
                        assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
                        assertTrue(bitmap.isMutable)
                        assertEquals(tag, bitmap.colorSpace?.id)
                        assertArrayEquals(original, packed(bitmap))
                        assertArrayEquals(compressed, encoded(bitmap, format))
                        val sized = scaleBitmapToLongEdge(bitmap, 64)
                        try {
                            assertNotSame(bitmap, sized)
                            sharpenBitmapInPlace(sized, OutputSharpen.HIGH)
                            val layout = checkNotNull(FilmBorderGeometry.layout(
                                FilmBorder.PRINT_WHITE, sized.width, sized.height,
                            ))
                            val border = FilmBorderRenderer.render(sized, layout)
                            try {
                                assertEquals(tag, border.colorSpace?.id)
                                assertEquals(255, border.getPixel(border.width / 2, border.height / 2) ushr 24)
                                assertTrue(encoded(border, format).isNotEmpty())
                            } finally {
                                border.recycle()
                            }
                        } finally {
                            sized.recycle()
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            assertEquals(1, owner.releases)
        }
    }

    @Test fun ultraHdrAlwaysRebuildsTheContainerButOtherBitmapContractsRemainCacheable() {
        assertFalse(descriptor(ExportFormat.ULTRA_HDR).canReuseEncodedArtifact)
        for (format in sdr) assertTrue(descriptor(format).canReuseEncodedArtifact)
    }

    @Test fun missingOrFailedGainMapReleasesTheOwnerWithoutHidingCancellationOrMemoryFailure() {
        val policy = descriptor(ExportFormat.ULTRA_HDR)
        val missing = runCatching { requireGainmapAttachment { null } }.exceptionOrNull()
        assertTrue(missing is UltraHdrAttachmentException)
        for (failure in listOf(
            IllegalArgumentException("map"), CancellationException("stop"), OutOfMemoryError("gain map"),
        )) {
            val owner = Frame()
            val thrown = runCatching {
                owner.result.use { result ->
                    result.finishPackedBitmap(policy) {
                        requireGainmapAttachment { throw failure }
                    }
                }
            }.exceptionOrNull()
            assertEquals(1, owner.releases)
            if (failure is IllegalArgumentException) {
                assertTrue(thrown is UltraHdrAttachmentException)
                assertSame(failure, thrown?.cause)
            } else {
                assertSame(failure, thrown)
            }
        }
    }

    @Test fun neutralGainIsAValidAttachmentAndDoesNotInventBrightness() {
        val policy = descriptor(ExportFormat.ULTRA_HDR)
        val buffer = ByteBuffer.allocateDirect(w * h * 12).order(ByteOrder.nativeOrder())
        val floats = buffer.asFloatBuffer()
        while (floats.hasRemaining()) floats.put(.44f)
        var releases = 0
        SimResult.fromExternalBuffer(buffer, w, h, ColorSpace.SRGB) { releases++ }.use { result ->
            val bitmap = copy(result)
            try {
                val pixels = packed(bitmap)
                val map = result.finishPackedBitmap(policy) { source ->
                    requireGainmapAttachment {
                        attachRenderedGainmap(checkNotNull(source), bitmap, policy)
                    }
                }
                assertEquals(1, releases)
                assertTrue(bitmap.hasGainmap())
                assertFalse(map.hasHeadroom)
                assertEquals(0, map.gainedPixels)
                assertArrayEquals(pixels, packed(bitmap))
            } finally {
                bitmap.recycle()
            }
        }
        assertEquals(1, releases)
    }

    @Test fun ultraHdrKeepsItsRealFloatSourceOnlyThroughGainMapAttachment() {
        val policy = descriptor(ExportFormat.ULTRA_HDR)
        val owner = Frame()
        val scene = SceneLuma(w / 4, h / 4, FloatArray(w * h / 16) {
            if (it % (w / 4) >= 20) 4f else .2f
        })
        owner.result.use { source ->
            val base = copy(source)
            try {
                val before = packed(base)
                val retained = source.finishPackedBitmap(policy) { gainSource ->
                    assertSame(source, gainSource)
                    assertEquals(0, owner.releases)
                    val map = requireGainmapAttachment {
                        attachRenderedGainmap(checkNotNull(gainSource), base, policy, scene = scene)
                    }
                    assertTrue(map.hasHeadroom)
                    assertEquals(3, map.channels)
                    assertTrue(base.hasGainmap())
                    assertEquals(0, owner.releases)
                    val attachment = checkNotNull(base.gainmap)
                    packed(attachment.gainmapContents) to attachment.ratioMax.copyOf()
                }
                assertEquals(1, owner.releases)
                assertArrayEquals(before, packed(base))
                val attached = checkNotNull(base.gainmap)
                assertArrayEquals(retained.first, packed(attached.gainmapContents))
                assertArrayEquals(retained.second, attached.ratioMax, 0f)
            } finally {
                base.recycle()
            }
        }
        assertEquals(1, owner.releases)
    }

    @Test fun aLateReaderStillOwnsALeaseButNoNewReadCanStart() {
        val owner = Frame()
        val source = owner.result
        source.acquireDataLease().use { lease ->
            val first = lease.data.getFloat(0)
            source.finishPackedBitmap(descriptor(ExportFormat.PNG)) {
                assertNull(it)
                assertEquals(0, owner.releases)
                assertEquals(first, lease.data.getFloat(0), 0f)
                assertThrows(IllegalStateException::class.java) { source.acquireDataLease() }
            }
        }
        source.close()
        assertEquals(1, owner.releases)
    }

    @Test fun preRenderedCacheStillSuppliesPristinePixelsAfterReleasingAPrivateCopy() {
        var freed = 0
        val cache = RenderPayloadCache(
            tmp.newFolder(), "bitmap-lifetime", log = { _, _ -> },
            allocate = {
                val data = ByteBuffer.allocateDirect(it.toInt()).order(ByteOrder.nativeOrder())
                OwnedPayload(data) { freed++ }
            },
        )
        Frame().result.use { assertTrue(cache.put("frame", it)) }
        checkNotNull(cache.get("frame")).use { source ->
            source.acquireDataLease().use { it.data.putFloat(0, .9f) }
            val bitmap = copy(source)
            try {
                source.finishPackedBitmap(descriptor(ExportFormat.JPEG)) {
                    assertEquals(1, freed)
                    assertTrue(encoded(bitmap, ExportFormat.JPEG).isNotEmpty())
                }
            } finally {
                bitmap.recycle()
            }
        }
        checkNotNull(cache.get("frame")).use { second ->
            second.acquireDataLease().use { assertEquals(3f / 255f, it.data.getFloat(0), 0f) }
        }
        assertEquals(2, freed)
    }

    @Test fun nativeWritersCannotLoseTheirFloatInputToTheBitmapPath() {
        val formats = listOf(ExportFormat.PNG16, ExportFormat.TIFF, ExportFormat.TIFF32F)
        val policies = formats.map { descriptor(it) } + OutputDescriptor.sceneLinearTiff(OutputBitDepth.FLOAT32)
        for (policy in policies) {
            val owner = Frame()
            owner.result.use { source ->
                assertThrows(IllegalArgumentException::class.java) {
                    source.finishPackedBitmap<Unit>(policy) { fail("writer entered bitmap path") }
                }
                assertEquals(0, owner.releases)
                source.acquireDataLease().close()
            }
            assertEquals(1, owner.releases)
        }
    }

    @Test fun failedOrCancelledFinishingAlwaysReleasesExactlyOnceAndKeepsTheFailure() {
        for (format in sdr + ExportFormat.ULTRA_HDR) {
            for (failure in listOf(IllegalArgumentException("bad border"), CancellationException("stop"))) {
                val owner = Frame()
                val caught = runCatching {
                    owner.result.use { source ->
                        source.finishPackedBitmap<Unit>(descriptor(format)) { throw failure }
                    }
                }.exceptionOrNull()
                assertSame(failure, caught)
                assertEquals(1, owner.releases)
            }
        }
    }
}

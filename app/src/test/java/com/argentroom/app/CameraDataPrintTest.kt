// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface as Exif
import com.argentroom.app.camera.SpCameraStorage
import com.argentroom.app.editor.framedThumbnail
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportOptions
import com.argentroom.app.export.ExportSize
import com.argentroom.app.export.readExportSourceExif
import com.argentroom.app.export.readSourceExif
import com.argentroom.app.export.usesExternalShotExif
import com.argentroom.app.library.PhotoInfoField
import com.argentroom.app.library.readPhotoInfo
import com.argentroom.app.look.*
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.engine.ColorSpace
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log2

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraDataPrintTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val spec = FrameSpec(FilmBorder.CAMERA_PROOF)

    private val shooting = mapOf(
        Exif.TAG_MAKE to "Xiaomi", Exif.TAG_MODEL to "Xiaomi 14 Ultra",
        Exif.TAG_FOCAL_LENGTH to "0/1",
        Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM to "23",
        Exif.TAG_APERTURE_VALUE to "2/1", // f/2.0, no direct FNumber
        Exif.TAG_SHUTTER_SPEED_VALUE to "8/1", // 1/256 s, no ExposureTime
        Exif.TAG_ISO_SPEED to "250",
    )
    private val expected = "Xiaomi 14 Ultra · 23 mm eq. · f/2.0 · 1/256 s · ISO 250"
    private fun caption(tags: Map<String, String>): String? = FrameCaptions.text(spec.captionLook, tags, null)

    private fun image(file: File, tags: Map<String, String>) {
        val p = Bitmap.createBitmap(180, 120, Bitmap.Config.ARGB_8888)
        p.eraseColor(0xFF20476B.toInt())
        try { file.outputStream().use { check(p.compress(Bitmap.CompressFormat.JPEG, 100, it)) } }
        finally { p.recycle() }
        Exif(file.absolutePath).apply {
            for ((tag, value) in tags) setAttribute(tag, value)
            saveAttributes()
        }
    }

    /** Minimal little-endian uncompressed CFA DNG, with a real EXIF IFD for the fallback
     * route. This tests ExifInterface's TIFF/DNG path, not graphic RAW development. */
    private fun rawDng(file: File) {
        val tags = 14
        val exifOffset = 8 + 2 + 12 * tags + 4
        val time = exifOffset + 2 + 2 * 12 + 4
        val aperture = time + 8
        val mosaic = aperture + 8
        val b = ByteBuffer.allocate(mosaic + 16 * 16 * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0x49.toByte()).put(0x49.toByte()).putShort(42.toShort()).putInt(8).putShort(tags.toShort())
        fun tag(id: Int, type: Int, count: Int, value: Int) {
            b.putShort(id.toShort()).putShort(type.toShort()).putInt(count).putInt(value)
        }
        tag(256, 4, 1, 16) // ImageWidth
        tag(257, 4, 1, 16)
        tag(258, 3, 1, 16) // BitsPerSample
        tag(259, 3, 1, 1) // Compression: none
        tag(262, 3, 1, 32803) // CFA
        tag(273, 4, 1, mosaic)
        tag(277, 3, 1, 1) // SamplesPerPixel
        tag(278, 4, 1, 16)
        tag(279, 4, 1, 512)
        tag(284, 3, 1, 1) // PlanarConfiguration
        tag(33421, 3, 2, 0x00020002) // 2 x 2 CFA
        tag(33422, 1, 4, 0x02010100) // RGGB
        tag(34665, 4, 1, exifOffset)
        tag(50706, 1, 4, 0x00000401) // DNG 1.4
        b.putInt(0).putShort(2.toShort())
        tag(33434, 5, 1, time)
        tag(33437, 5, 1, aperture)
        b.putInt(0).putInt(1).putInt(100).putInt(8).putInt(1)
        repeat(256) { b.putShort((it * 100).toShort()) }
        file.writeBytes(b.array())
    }

    @Test fun alternateStandardTagsAreResolvedAndMalformedValuesAreOmitted() {
        assertEquals(expected, caption(shooting))
        assertEquals("f/2.0 · 1/256 s · ISO 250", caption(shooting - Exif.TAG_MAKE - Exif.TAG_MODEL - Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM))
        assertNull(caption(mapOf(Exif.TAG_F_NUMBER to "3/0", Exif.TAG_SHUTTER_SPEED_VALUE to "Infinity",
            Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM to "0", Exif.TAG_MODEL to "unknown", Exif.TAG_PHOTOGRAPHIC_SENSITIVITY to "65535",
            Exif.TAG_BODY_SERIAL_NUMBER to "private", Exif.TAG_DATETIME_ORIGINAL to "2026:12:18 01:02:03")))
        assertEquals("100 mm · f/8.0 · 1/125 s · ISO 160", caption(shooting - Exif.TAG_MAKE - Exif.TAG_MODEL + mapOf(
            Exif.TAG_FOCAL_LENGTH to "100/1", Exif.TAG_EXPOSURE_TIME to "1/125", Exif.TAG_F_NUMBER to "8/1",
            Exif.TAG_PHOTOGRAPHIC_SENSITIVITY to "160")))
        assertEquals("0.5 s", caption(mapOf(Exif.TAG_SHUTTER_SPEED_VALUE to log2(2.0).toString())))
        assertEquals("2 s", caption(mapOf(Exif.TAG_SHUTTER_SPEED_VALUE to "-1/1")))
    }

    @Test fun sameAlbumContentUriFeedsPreviewAndPngExportButNotSceneLinear() {
        val good = tmp.newFile("album.jpg")
        image(good, shooting + (Exif.TAG_BODY_SERIAL_NUMBER to "private-serial"))
        val uri = Uri.parse("content://camera-data-print.photos/picked/24")
        val bytes = good.readBytes()
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
        val preview = readSourceExif(app, uri)
        val png = ExportOptions(ExportFormat.PNG, 95, ExportSize.FULL, 0, "", border = spec.style)
        val export = readExportSourceExif(app, uri, png.outputDescriptor(ColorSpace.SRGB, true, 35),
            png.effectiveFrame(), false)
        assertEquals(expected, caption(preview.tags))
        assertEquals(caption(preview.tags), caption(export.tags))
        assertEquals("Xiaomi 14 Ultra", readPhotoInfo(app, uri, "", null, null).values[PhotoInfoField.CAMERA])
        assertEquals("1/256 s", readPhotoInfo(app, uri, "", null, null).values[PhotoInfoField.SHUTTER])
        val linear = png.copy(format = ExportFormat.SCENE_LINEAR_TIFF)
        assertTrue(readExportSourceExif(app, uri, linear.outputDescriptor(ColorSpace.SRGB, false, 35),
            linear.effectiveFrame(), false).isEmpty)
        assertArrayEquals(bytes, good.readBytes())
    }

    @Test fun workingCopyUsesOnlyItsLiveSameSourceAndHandlesRevokedPermissions() {
        val origin = Uri.parse("content://camera-data-print.photos/shared/image2")
        val good = tmp.newFile("full.jpg")
        val sanitized = tmp.newFile("transcoded.jpg")
        image(good, shooting + (Exif.TAG_BODY_SERIAL_NUMBER to "private-serial"))
        image(sanitized, emptyMap())
        var offer = sanitized.readBytes()
        var revoked = false
        shadowOf(app.contentResolver).registerInputStreamSupplier(origin) {
            if (revoked) throw IOException("grant revoked")
            offer.inputStream()
        }
        val adopted = requireNotNull(SharedSourceCopies.copy(app, origin, "full.jpg", "image/jpeg"))
        offer = good.readBytes()
        try {
            val read = readSourceExif(app, adopted)
            assertEquals(expected, caption(read.tags))
            assertNull(read.tags[Exif.TAG_BODY_SERIAL_NUMBER])
            assertEquals("Xiaomi 14 Ultra", readPhotoInfo(app, adopted, "", null, null).values[PhotoInfoField.CAMERA])
            revoked = true
            assertNull(caption(readSourceExif(app, adopted).tags))
        } finally { SharedSourceCopies.delete(app, adopted) }
    }

    @Test fun rawSiblingFieldsSurviveRelaunchAndDoNotLeakOtherShotsOrPrivateData() {
        val files = SpCameraStorage.newCapture(app, 1797576711712)
        val adjacent = SpCameraStorage.newCapture(app, 1797576711713)
        rawDng(files.dng)
        assertEquals("f/8.0 · 1/100 s", caption(readSourceExif(app, SpCameraStorage.uriFor(app, files.dng)).tags))
        image(files.jpeg, shooting + (Exif.TAG_BODY_SERIAL_NUMBER to "serial-not-for-sidecar"))
        image(adjacent.dng, mapOf(Exif.TAG_MODEL to "Other capture"))
        val rawBytes = files.dng.readBytes()
        val live = readSourceExif(app, SpCameraStorage.uriFor(app, files.jpeg))
        val retained = files.keepOriginal(true)
        val reopened = readSourceExif(app, SpCameraStorage.uriFor(app, retained))
        assertEquals(expected, caption(live.tags))
        assertEquals(caption(live.tags), caption(reopened.tags))
        assertArrayEquals(rawBytes, retained.readBytes())
        assertFalse(files.jpeg.exists())
        assertFalse(reopened.tags.values.contains("serial-not-for-sidecar"))
        assertEquals("Other capture", caption(readSourceExif(app, SpCameraStorage.uriFor(app, adjacent.dng)).tags))
        assertEquals("Xiaomi 14 Ultra", readPhotoInfo(app, SpCameraStorage.uriFor(app, retained), "", null, null)
            .values[PhotoInfoField.CAMERA])
        assertTrue(FilmEdgeCapture.read(app, SpCameraStorage.uriFor(app, retained)).data.contains("1/256"))
    }

    @Test fun mutableMetadataSourceCannotReplayAStaleFinishedFileButEmbeddedExifCan() {
        val format = ExportOptions(ExportFormat.PNG, 95, ExportSize.FULL, 0, "")
            .outputDescriptor(ColorSpace.SRGB, true, 35)
        val shared = Uri.parse("content://${SharedSourceCopies.authority(app)}/shared/copy.jpg")
        val raw = Uri.parse("content://${SpCameraStorage.authority(app)}/captures/Argentroom_20261218_141112_789.dng")
        val embedded = Uri.parse("content://camera-data-print.photos/picked/2")
        assertTrue(usesExternalShotExif(app, shared, format, spec))
        assertTrue(usesExternalShotExif(app, raw, format, spec))
        assertFalse(usesExternalShotExif(app, embedded, format, spec))
        assertFalse(usesExternalShotExif(app, shared, format, FrameSpec.NONE))
    }

    @Test fun nativePreviewAndOutputKeepSourcePixelsAndFooterGeometryStable() {
        val photo = Bitmap.createBitmap(720, 1080, Bitmap.Config.ARGB_8888)
        photo.eraseColor(0xFF20476B.toInt())
        val state = ParamsState().apply { filmProfile = "cinestill_800t" }
        val old = state.snapshot()
        val caption = caption(shooting)
        val layout = requireNotNull(FilmBorderGeometry.layout(spec, photo.width, photo.height, caption = caption))
        val without = requireNotNull(FilmBorderGeometry.layout(spec, photo.width, photo.height))
        assertEquals(without.image, layout.image)
        assertEquals(without.outHeight, layout.outHeight)
        assertEquals(2, layout.texts.size)
        assertTrue(layout.texts[0].bold)
        assertTrue(layout.texts[1].text.startsWith("23 mm eq."))
        assertTrue(without.texts.isEmpty())
        assertTrue(without.rules.isEmpty())
        val preview = requireNotNull(framedThumbnail(photo, spec, 1080, caption))
        val output = FilmBorderRenderer.render(photo, layout)
        try {
            assertTrue(output.sameAs(preview)) // same size -> pixel-exact post-engine draw
            assertEquals(Color.WHITE, output.getPixel(0, output.height - 1))
            assertEquals(photo.getPixel(0, 0), output.getPixel(layout.image.left, layout.image.top))
            val proof = File("build/reports/desk-proofs/camera-data-print.png")
            proof.parentFile.mkdirs()
            proof.outputStream().use { check(output.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { preview.recycle(); output.recycle(); photo.recycle() }
        assertEquals(old, state.snapshot())
        assertEquals(FilmBorder.CAMERA_PROOF, FilmBorder.parse(spec.style.name))
        val custom = spec.copy(look = FrameLook(color = FrameColor.BLACK, caption = CaptionKind.CUSTOM, captionText = "Draft"))
        assertEquals(CaptionKind.SHOT_INFO, custom.captionLook.caption)
        assertEquals("Draft", custom.copy(style = FilmBorder.PRINT_WHITE).captionLook.captionText)
    }
}

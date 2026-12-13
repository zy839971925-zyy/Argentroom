/*
 * Argentroom for Android — optional output metadata reads. GPLv3.
 */
package com.argentroom.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.camera.SpCameraStorage
import com.argentroom.app.editor.ExifOrientation
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.readExifOrientation
import com.argentroom.engine.ColorSpace
import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportSourceExifTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val source = Uri.parse("content://org.example.photos/documents/Case%2FMixed.JPG")
    private lateinit var jpeg: ByteArray
    private var opens = 0
    private var closes = 0

    private fun offer(uri: Uri) {
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            opens++
            object : ByteArrayInputStream(jpeg) {
                private var done = false
                override fun close() {
                    if (!done) closes++
                    done = true
                    super.close()
                }
            }
        }
    }

    @Before fun photo() {
        val file = tmp.newFile("source.jpg")
        val frame = Bitmap.createBitmap(18, 13, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { check(frame.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        } finally {
            frame.recycle()
        }
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_MODEL, "Demo 7")
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:07:12 15:16:17")
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setLatLong(1.0, 2.0)
            saveAttributes()
        }
        jpeg = file.readBytes()
        offer(source)
    }

    private fun options(format: ExportFormat, caption: CaptionKind = CaptionKind.NONE) =
        ExportOptions(
            format, 95, ExportSize.FULL, 0, "",
            border = FilmBorder.NONE,
            frame = FrameLook(caption = caption, captionText = "Sample"),
        )

    private fun tags(
        options: ExportOptions,
        uri: Uri = source,
        engineEdge: Boolean = false,
        gps: Boolean = false,
    ) = readExportSourceExif(
        app, uri, options.outputDescriptor(ColorSpace.SRGB, true, 35),
        options.effectiveFrame(engineEdge), gps,
    ).tags

    @Test fun readExactlyOnceWhereTheOutputUsesTagsAndNeverOtherwise() {
        for (format in ExportFormat.entries) for (caption in CaptionKind.entries) {
            val request = options(format, caption)
            for (engineEdge in listOf(false, true)) for (gps in listOf(false, true)) {
                val before = opens
                val result = tags(request, engineEdge = engineEdge, gps = gps)
                val need = format == ExportFormat.JPEG || format == ExportFormat.ULTRA_HDR ||
                    (format == ExportFormat.PNG && !engineEdge &&
                        (caption == CaptionKind.DATE || caption == CaptionKind.SHOT_INFO))
                val label = "$format, $caption, engineEdge=$engineEdge, gps=$gps"
                assertEquals(label, if (need) 1 else 0, opens - before)
                assertEquals(label, opens, closes)
                assertEquals(label, if (need) "Demo 7" else null, result[ExifInterface.TAG_MODEL])
                assertEquals(label, need && gps, ExifInterface.TAG_GPS_LATITUDE in result)
            }
        }
        assertEquals(44, opens)
    }

    @Test fun orientationIsInputWorkAndAPlainPngDoesNotReadThatStreamAgainForOutputTags() {
        assertEquals(
            ExifOrientation.fromExif(ExifInterface.ORIENTATION_ROTATE_90),
            readExifOrientation(app, source),
        )
        assertEquals(1, opens)
        assertTrue(tags(options(ExportFormat.PNG)).isEmpty())
        assertEquals(1, opens)
        assertEquals(1, closes)
    }

    @Test fun aCaptionCanConsumeExifEvenOnAPhotoWithoutAPaintedBorder() {
        fun caption(kind: CaptionKind): String? {
            val opt = options(ExportFormat.PNG, kind)
            return FrameCaptions.text(opt.effectiveFrame().look, tags(opt), "C200")
        }
        assertEquals("C200", caption(CaptionKind.FILM_STOCK))
        assertEquals("Sample", caption(CaptionKind.CUSTOM))
        assertEquals(0, opens)
        assertEquals("2025-07-12", caption(CaptionKind.DATE))
        assertTrue(checkNotNull(caption(CaptionKind.SHOT_INFO)).contains("Demo 7"))
        assertEquals(2, opens)
    }

    @Test fun cameraDateRepairAndTheSuppliedMetadataUriStillWin() {
        val capture = Uri.parse("content://" + SpCameraStorage.authority(app) +
            "/captures/Argentroom_20261111_125130_123.dng")
        offer(capture)
        val request = options(ExportFormat.PNG, CaptionKind.DATE)
        assertEquals("2026-11-11", FrameCaptions.date(tags(request, capture)))
        assertEquals("2025-07-12", FrameCaptions.date(tags(request, source)))
        assertEquals(2, opens)
        assertEquals(opens, closes)
    }
}

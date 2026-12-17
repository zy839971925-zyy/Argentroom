// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.content.FileProvider
import com.argentroom.app.export.ExportCache
import com.argentroom.app.source.SharedSourceCopies
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraPrintSampleTest {
    @get:org.junit.Rule val closeGuard = org.robolectric.junit.rules.CloseGuardRule()
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun originalJpegTilesKeepTheirCoordinatesAndChangedBytesCannotBeReplayed() {
        val print = File(File(app.filesDir, SharedSourceCopies.DIR), "detail.jpg")
        var missingOpens = 0
        bindCameraTestProviders(app, object : FileProvider() {
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
                // Robolectric 4.17 opens a CloseGuard *before* opening a missing
                // file in ShadowParcelFileDescriptor.open(), even with no app
                // reader. Report the actual deletion at the provider boundary;
                // every existing-file case still uses a real descriptor.
                if (!print.exists()) {
                    missingOpens++
                    throw FileNotFoundException("Deleted test image")
                }
                return super.openFile(uri, mode)
            }
        })
        print.parentFile!!.mkdirs()
        try {
            val pixels = IntArray(960 * 640) {
                val x = it % 960
                val y = it / 960
                Color.rgb((x / 11) * 3 % 256, 255 - y / 3, if (x % 4 < 2) 190 else 70)
            }
            val image = Bitmap.createBitmap(pixels, 960, 640, Bitmap.Config.ARGB_8888)
            try {
                print.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            } finally {
                image.recycle()
            }
            val data = print.readBytes()
            val sha = ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(data))
            val source = CameraPrintIdentity(data.size.toLong(), sha)
            val uri = FileProvider.getUriForFile(app, SharedSourceCopies.authority(app), print)
            val view = IntSize(196, 124)
            val tile = checkNotNull(source.sample(app, uri, Offset(1f, 1f), view) { true })
            assertEquals(IntSize(960, 640), tile.source)
            assertEquals(IntRect(764, 516, 960, 640), tile.region)
            assertEquals(196, tile.image.width)
            assertEquals(124, tile.image.height)
            // The small fixture can afford a full decode in the test, never in the loupe.
            val whole = checkNotNull(BitmapFactory.decodeFile(print.absolutePath))
            try {
                for (y in 8..115 step 9) for (x in 8..187 step 7) {
                    val expected = whole.getPixel(x + tile.region.left, y + tile.region.top)
                    assertEquals(expected, tile.image.asAndroidBitmap().getPixel(x, y))
                }
            } finally {
                whole.recycle()
            }
            assertArrayEquals(data, print.readBytes())
            assertNull(source.sample(app, uri, Offset.Zero, view) { false })
            // Keep size and URI identical. A valid JPEG can have a different comment or body.
            data[90] = (data[90].toInt() xor 1).toByte()
            print.writeBytes(data)
            assertNull(source.sample(app, uri, Offset.Zero, view) { true })
            assertEquals(0, missingOpens)
            assertTrue(print.delete())
            assertNull(source.sample(app, uri, Offset.Zero, view) { true })
            assertEquals(1, missingOpens)
        } finally {
            print.delete()
        }
    }
}

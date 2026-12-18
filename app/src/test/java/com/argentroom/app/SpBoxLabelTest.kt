/* Argentroom · contact sheets rendered with production art on Android's native Skia. GPL-3.0-only. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w920dp-h1150dp-port-mdpi")
class SpBoxLabelTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun everyShippedMaterialHasExplicitArtworkAndLegacyCoversStillDecode() {
        val all = SpCatalog.all(app)
        val films = all.filter { it.isFilm }
        val prints = all.filter { it.isPaper }
        assertEquals(125, films.size)
        assertEquals(13, prints.size)
        assertEquals(138, all.distinctBy { it.id }.size)
        assertEquals(92, films.count { it.coverAsset == BOX_ART + it.id })
        assertEquals(8, films.count { it.coverAsset == LAB_ART + it.id })
        assertEquals(4, prints.count { it.coverAsset == LAB_ART + it.id })
        assertFalse(prints.any { it.coverAsset.startsWith(BOX_ART) })
        val bundled = all.map { it.coverAsset }.filter { it.startsWith("silverphase/covers/") }
        assertEquals(34, bundled.size)
        assertEquals(32, bundled.distinct().size) // two Portra pushes intentionally share one
        val packageAssets = all.map { it.coverAsset }.filterNot { it in bundled }.map(::spCoverBitmapAsset)
        val independentLook = spCoverBitmapAsset(LC_ART)
        val actual = app.assets.list("silverphase/package-studies").orEmpty().toSet()
        assertEquals(104, packageAssets.distinct().size)
        assertEquals(105, actual.size)
        assertEquals((packageAssets + independentLook).map { it.substringAfterLast('/') }.toSet(), actual)
        assertNotEquals(spCoverBitmapAsset("silverphase/covers/fujifilm_provia_100f.webp"), independentLook)
        for (file in (bundled + packageAssets + independentLook).distinct()) {
            val image = app.assets.open(file).use { BitmapFactory.decodeStream(it) }
            assertNotNull(file, image)
            assertEquals(file, 384, image?.width)
            if (file in packageAssets || file == independentLook) assertEquals(file, 216, image?.height)
            image?.recycle()
        }
    }

    @Test fun distinctAtTheEditorSize() = sheet(96, 54, "box-editor")
    @Test fun distinctAtTheCameraSize() = sheet(92, 42, "box-camera")

    private fun sheet(w: Int, h: Int, name: String) {
        val cards = SpCatalog.all(app).filterNot { it.coverAsset.startsWith("silverphase/covers/") }
        assertEquals(104, cards.size)
        // Fill the same constrained runtime decode cache used by both screen entry points.
        // The two proof chip sizes exercise native clipping and sampling, not fallback glyphs.
        runBlocking {
            cards.forEach { s ->
                val path = spCoverBitmapAsset(s.coverAsset)
                assertNotNull(path, SpCovers.load(app, path, w))
            }
        }
        val pitch = w + 4
        val stride = h + 4
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    Column(Modifier.testTag("proof")) {
                        for (row in cards.chunked(8)) {
                            Row {
                                for (s in row) {
                                    SpCover(
                                        s.coverAsset, if (s.isPaper) SpGlyph.PHOTO else SpGlyph.FILM,
                                        Modifier.padding(2.dp).size(w.dp, h.dp),
                                        reqWidth = w.dp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        val bitmap = compose.onNodeWithTag("proof").captureToImage().asAndroidBitmap()
        assertEquals(8 * pitch, bitmap.width)
        assertEquals(13 * stride, bitmap.height)
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            dir.resolve("$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        val hashes = mutableMapOf<Int, String>()
        val pixels = IntArray(w * h)
        for ((index, s) in cards.withIndex()) {
            bitmap.getPixels(pixels, 0, w, index % 8 * pitch + 2, index / 8 * stride + 2, w, h)
            val hash = pixels.contentHashCode()
            assertNull("shared label: " + s.id + " vs " + hashes[hash], hashes.put(hash, s.id))
            fun grey(colour: Int) = (3 * Color.red(colour) + 6 * Color.green(colour) + Color.blue(colour)) / 10
            assertTrue("empty or very low contrast: " + s.id,
                pixels.maxOf { grey(it) } - pixels.minOf { grey(it) } >= 100)
        }
    }
}

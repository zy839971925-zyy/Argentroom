// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.EditHistoryContent
import com.argentroom.app.editor.EditorSession
import java.io.File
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
@Config(sdk = [35], qualifiers = "de-rDE-w320dp-h320dp-port-mdpi")
class HistoryJumpUiTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun aLongRedoBranchStartsAtTheLiveCursorEvenInACompactLargeTextSheet() {
        val session = EditorSession(null, 0)
        val timeline = List(51) { i ->
            session.params.exposureCompensationEv = (i - 25) / 10f
            session.snapshot()
        }
        var picked = -1
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.7f)) {
                    Box(Modifier.size(320.dp, 294.dp)) {
                        EditHistoryContent(timeline, 22) { picked = it }
                    }
                }
            }
        }
        compose.onNode(isSelected()).assertIsDisplayed().assertHasNoClickAction()
        val bounds = compose.onNode(isSelected()).getUnclippedBoundsInRoot()
        assertTrue(bounds.top >= 0.dp && bounds.bottom <= 294.dp)
        assertEquals(-1, picked)
        // The same content can sit in a desktop sheet or directly over
        // the dark phone canvas. Its heading must own a contrasting backing.
        val title = RuntimeEnvironment.getApplication().getString(R.string.editor_history_title)
        val bitmap = compose.onNodeWithText(title).captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        assertTrue(pixels.count { Color.red(it) > 200 } > pixels.size / 2)
        assertTrue(pixels.count { Color.red(it) < 70 } > 10)
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            val img = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("history-current.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onAllNodes(hasClickAction())[0].assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(50, picked) }
    }
}

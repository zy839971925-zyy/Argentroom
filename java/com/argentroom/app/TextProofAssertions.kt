// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.*

/** Check that the shaped ink can fit the actual Text node. Some native
 * Robolectric/Compose combinations lay a paragraph out to maxWidth but
 * report its intrinsic width as node size, so didOverflowWidth alone
 * flags visible, fully fitted short labels. Height and true line/glyph
 * extent still must fit. Keep the real screenshot in the proof artifact. */
internal fun assertSingleLineInkFits(layout: TextLayoutResult, label: String) {
    assertEquals("$label line count",1,layout.lineCount)
    assertFalse("$label height overflow",layout.didOverflowHeight)
    assertFalse("$label ellipsized",layout.isLineEllipsized(0))
    val width=layout.size.width.toFloat()
    val height=layout.size.height.toFloat()
    val left=layout.getLineLeft(0)
    val right=layout.getLineRight(0)
    assertTrue("$label line [$left,$right] outside $width",left>=-1f && right<=width+1f)
    for (i in layout.layoutInput.text.text.indices) {
        val box=layout.getBoundingBox(i)
        assertTrue("$label glyph $i=$box outside ${layout.size}",
            box.left>=-1f && box.right<=width+1f && box.top>=-1f && box.bottom<=height+1f)
    }
}

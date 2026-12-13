/*
 * Argentroom for Android · paired detail from the existing comparison preview. GPLv3.
 * Pure pixel geometry; no image allocation and no dependence on display density.
 */
package com.argentroom.app.editor

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToInt

/** The slider fits the photo at the centre. Only an unused band below it can host details. */
internal fun comparisonSpace(
    canvas: IntSize,
    before: IntSize,
    after: IntSize,
    density: Float,
): IntRect? {
    if (canvas.width <= 0 || canvas.height <= 0 || before.width <= 0 || before.height <= 0 ||
        after.width <= 0 || after.height <= 0 || !density.isFinite() || density <= 0f
    ) return null
    fun px(dp: Int) = (dp * density).roundToInt()
    val width = minOf(canvas.width - 2 * px(12), px(520))
    if (width < px(264)) return null
    // With a height-constrained image there is no lower band. A slight, rounded
    // difference in the two preview sizes is OK, but not an unregistered crop.
    val photo = canvas.width.toDouble() * after.height / after.width
    val original = canvas.width.toDouble() * before.height / before.width
    if (photo >= canvas.height || abs(photo - original) > maxOf(1.0, photo * 0.005)) return null
    val fitted = photo.roundToInt()
    val gap = (canvas.height - fitted) / 2
    // Leave clear space above and below, reserve a 48 dp control row, and
    // never ask even the lowest 2× zoom for more rows than fit in the source.
    val height = minOf(px(152), gap - 2 * px(6), 2 * fitted + px(48))
    if (height < px(112) || fitted <= 0) return null
    val top = canvas.height - gap + (gap - height) / 2
    val left = (canvas.width - width) / 2
    return IntRect(left, top, left + width, top + height)
}

/**
 * Zoom is relative to the *visible preview*, not a promise of native pixel resolution.
 * The same normalized anchor works for two registered plates of different pixel sizes.
 * Clamp the window, not the anchor: at an edge the last real pixel remains inspectable.
 */
internal fun comparisonWindow(
    source: IntSize,
    displayWidth: Int,
    cell: IntSize,
    zoom: Float,
    x: Float,
    y: Float,
): IntRect? {
    if (source.width <= 0 || source.height <= 0 || displayWidth <= 0 ||
        cell.width <= 0 || cell.height <= 0 || !zoom.isFinite() || zoom <= 0f ||
        !x.isFinite() || !y.isFinite()
    ) return null
    val factor = source.width.toDouble() / displayWidth / zoom
    val width = (cell.width * factor).roundToInt().coerceIn(1, source.width)
    val height = (cell.height * factor).roundToInt().coerceIn(1, source.height)
    val left = (source.width * x.coerceIn(0f, 1f).toDouble() - width / 2.0)
        .roundToInt().coerceIn(0, source.width - width)
    val top = (source.height * y.coerceIn(0f, 1f).toDouble() - height / 2.0)
        .roundToInt().coerceIn(0, source.height - height)
    return IntRect(left, top, left + width, top + height)
}

/* Argentroom — a view-only shader may show only the proof it actually owns. GPL-3.0-or-later. */
package com.argentroom.app.editor

import com.argentroom.app.look.ParamsState
import com.argentroom.engine.ColorSpace

/** The experimental GLES shader samples one RGB display cube. It has no separate
 * Kotlin grade, local mask or tagged wide-gamut/scene-linear display conversion.
 * Keep the normal native+graded bitmap for those cases; export/Vulkan is unaffected. */
internal fun ParamsState.cubeCanShowActiveGrade(): Boolean =
    !crop && !filmEdge.spatial && !filmicLc && saturation == 0f && vibrance == 0f &&
        gamutCompress == 0f && localAdjustments.isEmpty() &&
        outputColorSpace == ColorSpace.SRGB && savingCctfEncoding

internal fun gpuProofMatches(expected: Long, baked: Long, interacting: Boolean): Boolean =
    !interacting && expected > 0 && baked == expected

internal data class ToneStops(val hi: Float, val sh: Float, val wh: Float, val bl: Float)
internal fun ParamsState.toneStops() = ToneStops(cameraToneHighlights, cameraToneShadows, cameraToneWhites, cameraToneBlacks)
internal fun toneSettleDelay(changed: Boolean, dragging: Boolean): Long = if (changed && !dragging) 120L else 500L

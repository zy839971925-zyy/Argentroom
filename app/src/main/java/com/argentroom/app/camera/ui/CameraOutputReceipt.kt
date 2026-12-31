// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.spSwapTransition

/**
 * A settings-only receipt, not a fake rendered preview. The schematic shows the
 * selected edge treatment; the independent estimate is a route upper bound.
 */
@Composable
internal fun CameraOutputReceipt(draft: CameraOutputPreset, limit: CameraPixelLimit, reportedPixels: Long,
    awaitingNativeCrop:Boolean=false, frameName:Int?=null) {
    val colors = MaterialTheme.colorScheme
    val reduce = LocalSpReduceMotion.current
    val edge by animateFloatAsState(if (draft.filmEdge) 1f else 0f,
        animationSpec = if (reduce) SpMotion.snap() else SpMotion.smooth028(.001f), label = "captureReceiptEdge")
    val cap = estimatedCapturePixelCeiling(reportedPixels, limit)
    val formatted = cap?.let { cameraPixelQuantity(it, CameraPixelPrecision.RECEIPT) }
    // The actual selected gate proportion, not a synthetic photography preview.
    // Landscape schematic of the same measured gate lengths in model/overscan.cpp,
    // not the actual orientation/crop of the photograph still to be taken.
    val gateAspect = if (!draft.filmEdge) 1.5f else when (draft.format) {
        "135" -> 36.25f / 24.3f
        "135_half" -> 24f / 18f
        "120_645" -> 56f / 41.5f
        "120_6x6" -> 1f
        "120_6x7" -> 69.5f / 56f
        "120_6x8" -> 76f / 56f
        "120_6x9" -> 84f / 56f
        "135_xpan" -> 65f / 24f
        "120_6x12" -> 112f / 56f
        "120_6x17" -> 168f / 56f
        else -> 1.5f
    }
    val perforated = draft.format in setOf("135", "135_half", "135_xpan")
    val aspect by animateFloatAsState(gateAspect,
        animationSpec = if (reduce) SpMotion.snap() else SpMotion.smooth028(.001f), label = "captureGate")
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHighest,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(Modifier.size(width = 64.dp, height = 56.dp)) {
                    // This is an abstract contact-frame symbol. The inner frame is
                    // simply inset when there is a physical film edge; no scene pixels.
                    val inset = 3.dp.toPx() + 4.dp.toPx() * edge.coerceIn(0f, 1f)
                    val radius = CornerRadius(5.dp.toPx())
                    drawRoundRect(colors.surface, size = size, cornerRadius = radius)
                    drawRoundRect(colors.outlineVariant, size = size, cornerRadius = radius,
                        style = Stroke(1.dp.toPx()))
                    val roomW = (size.width - inset*2).coerceAtLeast(0f)
                    val roomH = (size.height - inset*2).coerceAtLeast(0f)
                    val w = minOf(roomW, roomH * aspect)
                    val h = w / aspect
                    val at = Offset((size.width-w)/2, (size.height-h)/2)
                    drawRoundRect(colors.primaryContainer, topLeft = at, size = Size(w,h),
                        cornerRadius = CornerRadius(2.dp.toPx()))
                    drawRoundRect(colors.primary.copy(alpha=.65f), topLeft = at, size = Size(w,h),
                        cornerRadius = CornerRadius(2.dp.toPx()), style = Stroke(1.dp.toPx()))
                    if (edge > 0f && perforated) {
                        val r = 1.25.dp.toPx()
                        for (i in 1..5) {
                            val x = size.width * i / 6f
                            drawCircle(colors.primary.copy(alpha = edge.coerceIn(0f, 1f)), r, Offset(x, inset/2))
                            drawCircle(colors.primary.copy(alpha = edge.coerceIn(0f, 1f)), r, Offset(x, size.height-inset/2))
                        }
                    } else if (edge > 0f) {
                        val rail = colors.primary.copy(alpha = .45f * edge.coerceIn(0f, 1f))
                        drawLine(rail, Offset(inset, inset/2), Offset(size.width-inset, inset/2), strokeWidth = 1.dp.toPx())
                        drawLine(rail, Offset(inset, size.height-inset/2), Offset(size.width-inset, size.height-inset/2), strokeWidth = 1.dp.toPx())
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.camera_output_next_shot), fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall)
                    AnimatedContent(formatted, transitionSpec = spSwapTransition(reduce), label = "capturePixelCeiling") { value ->
                        Text(if (value != null) stringResource(R.string.camera_output_reported_ceiling, value)
                            else stringResource(if(awaitingNativeCrop)R.string.camera_raw_candidate_crop_pending
                                else R.string.camera_output_ceiling_unknown),
                            style = MaterialTheme.typography.bodyMedium, color = colors.primary)
                    }
                    if (draft.filmEdge && frameName != null) {
                        Text(stringResource(frameName), style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant)
                    }
                }
            }
            Text(stringResource(R.string.camera_output_description), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            Text(stringResource(R.string.camera_output_receipt_note), style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant)
        }
    }
}

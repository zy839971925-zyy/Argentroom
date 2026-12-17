/*
 * Argentroom for Android — draw-on-the-preview mask geometry editor. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * A full-screen modal (once mirroring the old crop overlay) to POSITION a mask on the photo instead of dialing
 * Position/Size sliders: drag the radial to move it, drag its exposed axis handles to resize; drag a
 * gradient's endpoints. Because the image fills a Box with the image's aspect ratio, normalized 0..1
 * geometry maps straight to box pixels — alignment is correct by construction (no zoom/pan to track).
 * All the coordinate/hit-test math is the JVM-tested MaskGesture; this file is only the rendering +
 * gesture wiring. Edits the mask's FIRST component (the panel convention), preserving the rest.
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.library.*
import com.argentroom.app.render.*
import com.argentroom.app.ui.*
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.argentroom.app.masks.BoundSemantic
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.MaskComponent
import com.argentroom.app.masks.MaskGesture
import com.argentroom.app.silverphase.rememberSpHaptics
import kotlin.math.roundToInt

/**
 * Position [mask] on [bitmap] (the live preview, used to draw + read aspect). [onConfirm] returns the
 * mask with its first component's geometry updated; [onCancel] discards.
 */
@Composable
fun MaskGeometryOverlay(
    bitmap: Bitmap,
    mask: Mask,
    onConfirm: (Mask) -> Unit,
    onCancel: () -> Unit,
) {
    val imageAspect = bitmap.width.toFloat().coerceAtLeast(1f) / bitmap.height.toFloat().coerceAtLeast(1f)
    val image: ImageBitmap = rememberLeasedImage(bitmap) ?: return

    // The geometry being edited: the first component's shape (defaulting to a centered radial).
    var shape by remember {
        mutableStateOf(mask.components.firstOrNull()?.shape ?: MaskComponent.Radial(0.5f, 0.5f, 0.3f, 0.3f, 0.5f))
    }
    val committedShape = mask.components.firstOrNull()?.shape
        ?: MaskComponent.Radial(0.5f, 0.5f, 0.3f, 0.3f, 0.5f)
    // Emitted only for an armed #139 oracle, after this real Composable owns its local draft.
    LaunchedEffect(Unit) {
        editorProbe.publishMaskDraftInitialized(
            bitmapWidth = bitmap.width,
            bitmapHeight = bitmap.height,
            committed = committedShape,
            actual = shape,
        )
    }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val pulse = rememberSpHaptics()
    val handleRef = remember { mutableStateOf(MaskGesture.Handle.NONE) }

    fun confirm() {
        onConfirm(mask.withPrimaryShape(shape))
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(SpektraBrand.scrim.copy(alpha = 0.92f))
            .windowInsetsPadding(topBarSafeInsets())
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val cancelLabel = stringResource(R.string.tool_cancel)
                TextTooltip(cancelLabel) {
                    IconButton(onClick = onCancel) {
                        Icon(SpectraIcons.Cancel, contentDescription = cancelLabel, tint = SpektraBrand.onCanvas)
                    }
                }
                Text(
                    stringResource(R.string.tool_mask_geometry_title), color = SpektraBrand.onCanvas,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val applyLabel = stringResource(R.string.tool_apply)
                // A filled "Done" button, as in Crop; its accessible name stays "Apply".
                TextTooltip(applyLabel) {
                    androidx.compose.material3.Button(
                        onClick = { confirm() },
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .semantics { contentDescription = applyLabel },
                    ) {
                        Text(stringResource(R.string.tool_done))
                    }
                }
            }

            val canvasDesc = stringResource(R.string.tool_mask_geometry_canvas_desc)
            val revertLabel = stringResource(R.string.tool_mask_geometry_revert)
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .aspectRatio(imageAspect)
                        .fillMaxWidth()
                        .onSizeChanged { canvasSize = it }
                        // Drag-only canvas: the Masks panel's position sliders are the accessible
                        // editor; here a screen reader can revert the draft to the saved shape.
                        .semantics {
                            contentDescription = canvasDesc
                            customActions = listOf(
                                CustomAccessibilityAction(revertLabel) { shape = committedShape; true },
                            )
                        }
                        .pointerInput(canvasSize) {
                            detectDragGestures(
                                orientationLock = null,
                                shouldAwaitTouchSlop = { true },
                                onDragStart = { down, _, _ ->
                                    val p = down.position
                                    handleRef.value = MaskGesture.pick(
                                        shape, p.x, p.y, canvasSize.width, canvasSize.height,
                                    )
                                    if (handleRef.value != MaskGesture.Handle.NONE) pulse.select()
                                },
                                onDragEnd = { _ -> handleRef.value = MaskGesture.Handle.NONE },
                                onDragCancel = { handleRef.value = MaskGesture.Handle.NONE },
                            ) { change, drag ->
                                change.consume()
                                val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                shape = MaskGesture.applyDrag(shape, handleRef.value, drag.x / w, drag.y / h)
                            }
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawImage(
                            image = image,
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            dstOffset = IntOffset(0, 0),
                        )
                        drawMaskChrome(shape)
                    }
                }
            }

            Text(
                stringResource(R.string.tool_mask_geometry_hint),
                color = SpektraBrand.onCanvas.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/** Draw the editable shape: a radial ellipse + its center/edge handles, or a gradient axis + endpoints. */
/**
 * Eight cubic arcs defined in the mask's own normalized axes, then mapped
 * to image pixels. A DrawScope.rotate around an oval would only agree with
 * Radial.alphaAt on a square photograph.
 */
private fun DrawScope.drawMaskChrome(shape: MaskComponent) {
    val w = size.width
    val h = size.height
    val line = SpektraBrand.onCanvas
    val edge = SpektraBrand.scrim.copy(alpha = .83f)
    fun grip(point: Offset, center: Boolean = false) {
        val radius = if (center) 3.dp.toPx() else 5.dp.toPx()
        drawCircle(edge, radius + 1.5.dp.toPx(), point)
        drawCircle(if (center) line else SpektraBrand.maskHandle, radius, point)
    }
    when (shape) {
        is MaskComponent.Radial -> with(MaskGesture.Axes(shape)) {
            fun map(u: Float, v: Float) = Offset(x(u, v) * w, y(u, v) * h)
            val oval = Path()
            var u = 1f
            var v = 0f
            val p = map(u, v)
            oval.moveTo(p.x, p.y)
            // Rotate the unit endpoint by eighth turns. k = 4/3 tan(pi/16).
            val k = .2652165f
            repeat(8) {
                val a = map(u - k * v, v + k * u)
                val nx = (u - v) * .70710677f
                val ny = (u + v) * .70710677f
                val b = map(nx + k * ny, ny - k * nx)
                val q = map(nx, ny)
                oval.cubicTo(a.x, a.y, b.x, b.y, q.x, q.y)
                u = nx
                v = ny
            }
            oval.close()
            drawPath(oval, edge, style = Stroke(width = 3.dp.toPx()))
            drawPath(oval, line, style = Stroke(width = 1.25.dp.toPx()))
            grip(map(0f, 0f), center = true)
            grip(map(xGrip, 0f))
            grip(map(0f, yGrip))
        }
        is MaskComponent.Linear -> {
            val p0 = Offset(shape.x0 * w, shape.y0 * h)
            val p1 = Offset(shape.x1 * w, shape.y1 * h)
            drawLine(edge, p0, p1, strokeWidth = 3.dp.toPx())
            drawLine(line, p0, p1, strokeWidth = 1.25.dp.toPx())
            grip(p0)
            grip(p1)
        }
        is MaskComponent.Semantic, is BoundSemantic -> Unit
    }
}

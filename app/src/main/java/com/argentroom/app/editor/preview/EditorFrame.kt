/*
 * Argentroom for Android — the editor's window frame. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * #582: moved out of EditorScreen. Stateless over the editor: it owns only its own window
 * state (drop hover, the window origin for the fold hinge) and decides, once, whether the
 * editor lays out as an expanded window. The top bar, the body under it and the full-screen
 * layers above them are slots built by EditorScreen.
 */
package com.argentroom.app.editor

import com.argentroom.app.*
import com.argentroom.app.source.*
import com.argentroom.app.ui.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature

@Composable
internal fun EditorFrame(
    /** A full-screen tool overlay is up: the chrome beneath is hidden from accessibility (#181). */
    modalOverlayShown: Boolean,
    /** Whether a photo dragged in from another app may be dropped now (ImageDrop.kt). */
    acceptDrop: Boolean,
    /** A photo was dropped; true when it was taken. */
    onDropImage: (DragAndDropEvent) -> Boolean,
    topBar: @Composable (wide: Boolean) -> Unit,
    body: @Composable ColumnScope.(wide: Boolean, foldingFeature: FoldingFeature?) -> Unit,
    workspace: EditorWorkspace? = null,
    overlays: @Composable BoxScope.() -> Unit,
) {
    var dropHover by remember { mutableStateOf(false) }
    val currentOnDropImage by rememberUpdatedState(onDropImage)
    val mayOpen by rememberUpdatedState(acceptDrop && !modalOverlayShown)
    val imageDropTarget = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHover = false
                return mayOpen && currentOnDropImage(event)
            }
            override fun onEntered(event: DragAndDropEvent) { dropHover = true }
            override fun onExited(event: DragAndDropEvent) { dropHover = false }
            override fun onEnded(event: DragAndDropEvent) { dropHover = false }
        }
    }
    val dropHighlight = MaterialTheme.colorScheme.primary
    // Editor window origin, for placing the fold hinge in this box's coordinates.
    var editorRootOrigin by remember { mutableStateOf(Offset.Zero) }
    val foldingFeature by rememberFoldingFeature()
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { editorRootOrigin = it.positionInWindow() }
            .background(MaterialTheme.colorScheme.surface)
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> mayOpen && isDroppableImage(event.mimeTypes()) },
                target = imageDropTarget,
            )
            .drawWithContent {
                drawContent()
                if (dropHover && mayOpen) {
                    val w = 2.dp.toPx()
                    drawRect(
                        dropHighlight,
                        topLeft = Offset(w / 2f, w / 2f),
                        size = Size(size.width - w, size.height - w),
                        style = Stroke(width = w),
                    )
                }
            },
    ) {
        // Whether the editor lays out as an expanded window (stage rail + side pane).
        // Decided ONCE, here, from the whole editor window (the M3 window size class
        // plus fold posture), and passed down to both the top bar (Export sits in the
        // bar only when the rail is not carrying it) and the layout below. It used to
        // be decided in the box under the top bar and written back up through a
        // SideEffect, which cost a recomposition and a one-frame mismatch, and let
        // hiding the chrome flip the layout on windows near the compact-height line.
        val wide = editorPaneMode(
            maxWidth.value,
            maxHeight.value,
            foldPosture(
                foldingFeature?.toHinge(editorRootOrigin.x, editorRootOrigin.y, LocalDensity.current.density),
                maxWidth.value,
                maxHeight.value,
            ),
        ) == EditorPaneMode.SIDE_PANE
        Column(
            Modifier
                .fillMaxSize()
                .then(if (modalOverlayShown) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalEditorWorkspace provides workspace) {
                topBar(wide)
                body(wide, foldingFeature)
            }
        }
        // A stale hover must not promise to replace the photo while another operation
        // owns the editor. Never expose the background hint through a modal tool.
        if (dropHover && !modalOverlayShown) {
            DropIntentHint(acceptDrop,
                Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp))
        }
        overlays()
    }
}

/** The drag has an event-bounded lifetime. It disappears immediately on exit/drop/cancel;
 * only a real entry gets a brief fade-in. Never takes focus or handles pointer input. */
@Composable
private fun DropIntentHint(available: Boolean, modifier: Modifier = Modifier) {
    val reduce = LocalSpReduceMotion.current
    val visibility = remember { Animatable(if (reduce) 1f else .60f) }
    LaunchedEffect(reduce) {
        if (reduce) visibility.snapTo(1f)
        else visibility.animateTo(1f, SpMotion.easeOut(110))
    }
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.widthIn(max = 360.dp).graphicsLayer { alpha = if (reduce) 1f else visibility.value }
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(8.dp),
        color = if (available) scheme.inverseSurface else scheme.surfaceContainerHighest,
        contentColor = if (available) scheme.inverseOnSurface else scheme.onSurface,
    ) {
        Text(stringResource(if (available) R.string.photo_drop_ready else R.string.photo_drop_busy),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

/* Argentroom for Android — phone contact sheet, ephemeral photo proofs. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.argentroom.app.look.CONTACT_FRAME_LIMIT
import com.argentroom.app.look.ContactFrames
import com.argentroom.app.look.LiveContact
import kotlin.math.abs

/** No subscription, grid observation or image work while the user is browsing boxes. */
@Composable
internal fun contactProofs(
    contact: LiveContact,
    current: String,
    eligible: Set<String>,
    grid: LazyGridState,
): ContactFrames {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val phase by lifecycle.currentStateFlow.collectAsState()
    if (contact.revision == null || phase != Lifecycle.State.RESUMED) return ContactFrames(unavailable = true)
    // A fresh holder, not just a new coroutine: the old photo cannot flash on a new binding.
    val frames = remember(lifecycle, contact.uri, contact.revision, current, grid) {
        mutableStateOf(ContactFrames())
    }
    val allowed by rememberUpdatedState(eligible)
    LaunchedEffect(frames) {
        val windows = snapshotFlow {
            if (grid.isScrollInProgress) emptyList() else {
                val layout = grid.layoutInfo
                val start = layout.viewportStartOffset
                val end = layout.viewportEndOffset
                layout.visibleItemsInfo.asSequence().filter {
                    val key = it.key
                    key is String && key in allowed && it.offset.y < end && it.offset.y + it.size.height > start
                }.sortedBy {
                    if (it.key == current) -1 else abs(2 * it.offset.y + it.size.height - start - end)
                }.mapNotNull { it.key as? String }.take(CONTACT_FRAME_LIMIT).toList()
            }
        }
        // Recomposition can itself pause when a window stops. Cancel the native job at
        // ON_PAUSE, even with a frozen frame clock, instead of waiting for a new frame.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            contact.watch(windows) {
                if (lifecycle.currentState == Lifecycle.State.RESUMED) frames.value = it
            }
        }
    }
    return frames.value
}

/** Preserve the complete crop; the dark matte fills the rest of the package footprint. */
@Composable
internal fun SpContactProof(image: ImageBitmap) {
    val reduced = LocalSpReduceMotion.current
    val reveal = remember(image) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(image, reduced) {
        if (reduced) reveal.snapTo(1f)
        else reveal.animateTo(1f, SpMotion.easeOut(180))
    }
    Image(
        image, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value }.background(SpStyle.canvas),
    )
}

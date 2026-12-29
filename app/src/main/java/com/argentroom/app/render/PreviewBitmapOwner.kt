// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.isActive

/** The UI owns only fresh private bitmaps. Older composed/drawing readers
 * retain their leases until their own lifetime ends, including crossfades. */
internal class PreviewBitmapOwner {
    var image by mutableStateOf<Bitmap?>(null)
        private set
    private var closed=false
    fun replace(next:Bitmap?){
        if(closed){next?.let(::retirePreviewBitmap);return}
        val previous=image
        if(previous===next)return
        image=next
        previous?.let(::retirePreviewBitmap)
    }
    fun close(){
        if(closed)return
        closed=true
        val previous=image
        image=null
        previous?.let(::retirePreviewBitmap)
    }
}

private class OwnedBitmapDelivery(val bitmap:Bitmap?)

/** A decode may complete just before the caller's cancellation is delivered.
 * Ownership stays in the handoff slot until the actual UI turn receives it. */
internal suspend fun produceOwnedPreviewBitmap(worker:CoroutineDispatcher,produce:suspend ()->Bitmap?):Bitmap? =
    withOwnedContext(worker,dispose={result:OwnedBitmapDelivery->
        result.bitmap?.let(::retirePreviewBitmap)
    }){OwnedBitmapDelivery(produce())}.bitmap

/** One private preview per complete source identity. Producers must return a
 * fresh bitmap, never an existing editor/camera cache value. */
@Composable
internal fun rememberOwnedPreviewBitmap(
    identity:Any?,worker:CoroutineDispatcher,produce:suspend ()->Bitmap?,
):Bitmap?{
    val owner=remember(identity,worker){PreviewBitmapOwner()}
    DisposableEffect(owner){onDispose{owner.close()}}
    LaunchedEffect(owner,worker){
        val next=produceOwnedPreviewBitmap(worker,produce)
        if(isActive)owner.replace(next)else next?.let(::retirePreviewBitmap)
    }
    return owner.image
}

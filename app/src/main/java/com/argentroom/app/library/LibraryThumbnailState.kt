/* Argentroom for Android — request-scoped Library thumbnails. GPLv3. */
package com.argentroom.app.library

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.argentroom.app.silverphase.rememberSpLoadedValue
import kotlinx.coroutines.CoroutineDispatcher

@Composable
internal fun rememberLibraryThumbnail(frame: BrowseFrame?, dispatcher: CoroutineDispatcher = thumbnailLane): Bitmap? {
    val context = LocalContext.current.applicationContext
    return rememberSpLoadedValue(
        frame,
        cached = LibraryThumbnails::cached,
        load = { LibraryThumbnails.load(context, it, dispatcher) },
    )
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.R
import com.argentroom.app.camera.CameraArchiveContactStore
import com.argentroom.app.export.ExportCaches
import com.argentroom.app.export.ExportRuntimeState
import com.argentroom.app.export.ExportWorkRuntime
import com.argentroom.app.render.ProxyDiskCache
import com.argentroom.app.render.RenderPayloads
import com.argentroom.app.storage.DisposableCacheArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Menu inventory is deliberately a positive list of cache owners. It has no route to
 * private originals, saved film recipes, the gallery, an installer APK or a provider URI. */
internal enum class StudioCache(val label: Int) {
    Proxy(R.string.cache_proxy), Render(R.string.cache_render),
    Encoded(R.string.cache_encoded), Contact(R.string.cache_contacts);

    fun maintain(ctx: Context, clear: Boolean): DisposableCacheArea.Result = when (this) {
        Proxy -> ProxyDiskCache.maintain(ctx, clear)
        Render -> RenderPayloads.of(ctx).maintain(clear)
        Encoded -> ExportCaches.of(ctx).maintain(clear)
        Contact -> CameraArchiveContactStore.maintain(ctx, clear)
    }
}

private data class CacheSnapshot(val values: Map<StudioCache, Long?>, val skipped: Boolean) {
    val knownBytes get() = values.values.filterNotNull().sum()
}

private suspend fun inventory(ctx: Context, clear: Boolean): CacheSnapshot = withContext(Dispatchers.IO) {
    var skipped = false
    val sizes = StudioCache.entries.associateWith { area ->
        if (clear && ExportWorkRuntime.state.value is ExportRuntimeState.Running) {
            skipped = true
            null
        } else try {
            val result = area.maintain(ctx, clear)
            skipped = skipped || result.skipped
            result.bytes
        } catch (_: IOException) {
            skipped = true
            null
        } catch (_: SecurityException) {
            skipped = true
            null
        }
    }
    CacheSnapshot(sizes, skipped)
}

@Composable
internal fun SettingsStorageDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<CacheSnapshot?>(null) }
    var cleaned by remember { mutableStateOf<CacheSnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    val runtime by ExportWorkRuntime.state.collectAsStateWithLifecycle()
    val exporting = runtime is ExportRuntimeState.Running
    LaunchedEffect(app, exporting) {
        if (!busy) snapshot = inventory(app, clear = false)
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.cache_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.cache_safe), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(14.dp))
                for (area in StudioCache.entries) {
                    val bytes = snapshot?.values?.get(area)
                    val size = when {
                        snapshot == null -> "…"
                        bytes == null -> stringResource(R.string.cache_unknown)
                        else -> Formatter.formatFileSize(ctx, bytes)
                    }
                    Text(stringResource(R.string.cache_entry, stringResource(area.label), size))
                }
                val notice = when {
                    exporting -> stringResource(R.string.cache_exporting)
                    busy -> stringResource(R.string.cache_clearing)
                    cleaned?.skipped == true -> stringResource(R.string.cache_partial, Formatter.formatFileSize(ctx, cleaned!!.knownBytes))
                    cleaned != null -> stringResource(R.string.cache_freed, Formatter.formatFileSize(ctx, cleaned!!.knownBytes))
                    else -> null
                }
                if (notice != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && !exporting && (snapshot?.knownBytes ?: 0L) > 0, onClick = {
                if (!busy && ExportWorkRuntime.state.value !is ExportRuntimeState.Running) {
                    busy = true
                    scope.launch {
                        try {
                            cleaned = inventory(app, clear = true)
                            snapshot = inventory(app, clear = false)
                        } finally { busy = false }
                    }
                }
            }) { Text(stringResource(R.string.cache_clear)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(android.R.string.ok)) } },
    )
}

/*
 * Argentroom for Android — the editor's inbound images: VIEW/SEND intents and the shortcut. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.library.*
import com.argentroom.app.camera.SpCameraStorage
import com.argentroom.app.source.*
import com.argentroom.app.ui.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/**
 * Consumes the Activity's pending VIEW/SEND intent and launcher shortcut, and adopts a shared
 * photo once its working copy lands. Effects only; split out of [EditorScreen] (#273).
 */
@Composable
internal fun EditorIncomingImageEffects(
    incomingImageIntent: MutableState<Intent?>,
    launcherShortcut: MutableState<LauncherShortcut?>,
    ctx: Context,
    dispatchers: AppDispatchers,
    sourceMutationGate: LatestSourceMutationGate,
    photoPicker: ManagedActivityResultLauncher<PickVisualMediaRequest, Uri?>,
    adoptIncomingImage: (uri: Uri, nameHint: String?, mimeHint: String?, ownedCopy: Uri?) -> Unit,
    setStatus: (String) -> Unit,
) {
    // #162 inbound import: consume the Activity's pending VIEW/SEND exactly once and
    // route it through the same dispatch as a picked document. A rejected shape
    // (non-content scheme, missing stream) surfaces a status instead of adopting.
    val pendingIncoming by incomingImageIntent
    LaunchedEffect(pendingIncoming) {
        val intent = pendingIncoming ?: return@LaunchedEffect
        incomingImageIntent.value = null
        val action = intent.action
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND) return@LaunchedEffect
        val incoming = incomingImageUri(intent)
        if (incoming == null) {
            setStatus(ctx.getString(R.string.editor_status_shared_image_unsupported))
            return@LaunchedEffect
        }
        enqueueIncomingImage(
            ctx, dispatchers, sourceMutationGate, incoming,
            preferOriginal = SharedSourceCopies.grantIsPersistable(intent),
        )
    }
    val pendingImport by SharedSourceCopies.pendingImport.collectAsStateWithLifecycle()
    LaunchedEffect(pendingImport) {
        val pending = pendingImport ?: return@LaunchedEffect
        val imported = pending.result.await()
        // Claim it exactly once, even if the effect restarts while adopting.
        if (!SharedSourceCopies.pendingImport.compareAndSet(pending, null)) return@LaunchedEffect
        if (!sourceMutationGate.isCurrent(pending.selection)) {
            // Hand the cleanup to the process scope BEFORE anything can cancel this effect:
            // clearing the slot above re-keys it.
            if (imported.copied) {
                val app = ctx.applicationContext
                app.appContainer.processScope.launch(dispatchers.io) { SharedSourceCopies.delete(app, imported.source) }
            }
            return@LaunchedEffect
        }
        if (imported.copyFailed) {
            Diag.w("shared source copy failed; opening it for this session only")
        }
        adoptIncomingImage(
            imported.source,
            imported.metadata.name,
            imported.metadata.mime,
            imported.source.takeIf { imported.copied },
        )
    }
    // #467: the launcher's "Open photo" shortcut opens the same picker as the Source panel.
    val pendingShortcut by launcherShortcut
    LaunchedEffect(pendingShortcut) {
        if (pendingShortcut != LauncherShortcut.OPEN_PHOTO) return@LaunchedEffect
        launcherShortcut.value = null
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

/**
 * Claim the selection before making any provider call. A slow metadata query or private copy
 * must neither block Compose nor steal the editor back from a newer pick. The process owns
 * the pending import across Activity recreation, including the existing #508 copy fallback.
 *
 * OpenDocument and explicitly persistable senders keep their original URI: the source
 * coordinator takes the actual grant in its serialized acquire/save/rollback transaction.
 */
internal fun enqueueIncomingImage(
    ctx: Context,
    dispatchers: AppDispatchers,
    gate: LatestSourceMutationGate,
    incoming: Uri,
    preferOriginal: Boolean,
) {
    val selection = gate.begin()
    val app = ctx.applicationContext
    val process = app.appContainer.processScope
    val result = process.async(dispatchers.io) {
        prepareIncomingImage(app, incoming, preferOriginal) { gate.isCurrent(selection) }
    }
    val superseded = SharedSourceCopies.pendingImport.getAndUpdate {
        SharedSourceCopies.PendingImport(selection, result)
    }
    // Only one effect may claim a result. If this job replaced it first, the process
    // is responsible for releasing the old copy and its pending-file ownership.
    if (superseded != null) {
        process.launch(dispatchers.io) {
            val stale = runCatching { superseded.result.await() }.getOrNull() ?: return@launch
            if (stale.copied) SharedSourceCopies.delete(app, stale.source)
        }
    }
}

/** Blocking I/O only. A refused document must never be copied or become the current source. */
internal fun prepareIncomingImage(
    app: Context,
    incoming: Uri,
    preferOriginal: Boolean,
    isCurrent: () -> Boolean,
): SharedSourceCopies.Imported {
    val metadata = readSourceMetadata(app.contentResolver, incoming)
    val needsCopy = isCurrent() && metadata.kind.isStill && !preferOriginal &&
        // Camera development saves the sidecar under the retained original's exact URI.
        // A byte-identical temporary copy would reopen under a different recipe key.
        !SpCameraStorage.isRetainedOriginal(app, incoming) &&
        !AlbumImports.isCopy(app, incoming.toString()) &&
        !SharedSourceCopies.isCopy(app, incoming.toString()) &&
        !PhoneGallery.isReadable(app, incoming.toString()) &&
        !runCatching {
            SharedSourceCopies.alreadyDurable(incoming.toString(), AndroidUriGrantBackend(app).readableGrants())
        }.getOrDefault(false)
    // The provider's display name is a routing hint, never a local path. Preserve the
    // original URI-derived copy name so existing recipe identities remain stable.
    val copy = if (needsCopy) {
        SharedSourceCopies.copy(app, incoming, incoming.lastPathSegment ?: "raw", metadata.mime) {
            !isCurrent()
        }
    } else null
    if (copy != null && isCurrent()) {
        PhotoBrowse.rememberOrigin(copy.toString(), incoming.toString())
    }
    return SharedSourceCopies.Imported(
        source = copy ?: incoming, metadata = metadata,
        copied = copy != null, copyFailed = needsCopy && copy == null,
    )
}

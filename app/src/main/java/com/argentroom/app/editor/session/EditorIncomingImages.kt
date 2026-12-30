/*
 * Argentroom for Android — the editor's inbound images: VIEW/SEND intents and the shortcut. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.library.*
import com.argentroom.app.camera.CameraPrintLedger
import com.argentroom.app.camera.CameraPrintIdentity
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Presentation only. Never grants access, identifies a file, or authorizes an edit. */
internal const val FROM_LIBRARY_GRID = "com.argentroom.app.category.FROM_LIBRARY_GRID"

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
    onCloseLibraryPrint: () -> Unit,
    openUnlabelledPhotoPick: (Uri, String) -> Unit,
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
            origin = if (intent.hasCategory(FROM_LIBRARY_GRID)) SharedSourceCopies.Origin.LIBRARY
            else SharedSourceCopies.Origin.INBOUND,
        )
    }
    val pendingImport by SharedSourceCopies.pendingImport.collectAsStateWithLifecycle()
    var question by remember(pendingImport) { mutableStateOf<CameraPrintQuestion?>(null) }
    question?.let { CameraPrintReview(it, dispatchers.io) }
    LaunchedEffect(pendingImport) {
        val pending = pendingImport ?: return@LaunchedEffect
        val imported = pending.result.await()
        val app = ctx.applicationContext
        // Keep ownership in the process until the user decides. Recreation may ask again
        // but must not lose a temporary grant/copy or silently accept a baked print.
        val cancelled = java.util.concurrent.atomic.AtomicBoolean()
        val selected = reviewCameraPrint(
            app, imported, dispatchers.io,
            isCurrent = { isActive && !cancelled.get() && sourceMutationGate.isCurrent(pending.selection) },
        ) { available ->
            val identity=imported.cameraPrint?.version?.let{CameraPrintIdentity(it.printBytes,it.printDigest)}
            val prompt=CameraPrintQuestion(imported.source,available,cancelled,identity)
            question = prompt
            prompt.awaitChoice()
        }
        question = null
        if (!SharedSourceCopies.pendingImport.compareAndSet(pending, null)) return@LaunchedEffect
        val current = sourceMutationGate.isCurrent(pending.selection) && !cancelled.get()
        if (imported.copied && (!current || selected !== imported)) {
            // The user closed review or chose the actual negative. A baked working copy
            // belongs neither to the new acquisition nor to the retained camera roll.
            app.appContainer.processScope.launch(dispatchers.io) { SharedSourceCopies.delete(app, imported.source) }
        }
        if (!current || selected == null) {
            if (cancelled.get() && sourceMutationGate.isCurrent(pending.selection) &&
                pending.origin == SharedSourceCopies.Origin.LIBRARY
            ) onCloseLibraryPrint()
            return@LaunchedEffect
        }
        if (pending.origin == SharedSourceCopies.Origin.PHOTO_PICKER && selected === imported &&
            selected.metadata.needsImageOnlyFallback()
        ) {
            openUnlabelledPhotoPick(selected.source, selected.metadata.name)
            return@LaunchedEffect
        }
        if (selected.copyFailed) Diag.w("shared source copy failed; opening it for this session only")
        adoptIncomingImage(
            selected.source, selected.metadata.name, selected.metadata.mime,
            selected.source.takeIf { selected.copied },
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

/** OpenDocument can also supply a camera print. Both pickers retain their existing
 * URI and go through byte verification, but only PickVisualMedia promises an image
 * if the provider supplies neither a useful MIME type nor a useful name. */
internal fun enqueuePickedImage(
    ctx: Context,
    dispatchers: AppDispatchers,
    gate: LatestSourceMutationGate,
    result: Uri?,
    imageOnly: Boolean,
) {
    if (result == null) return
    enqueueIncomingImage(
        ctx, dispatchers, gate, result, preferOriginal = true,
        origin = if (imageOnly) SharedSourceCopies.Origin.PHOTO_PICKER else SharedSourceCopies.Origin.INBOUND,
    )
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
    origin: SharedSourceCopies.Origin = SharedSourceCopies.Origin.INBOUND,
) {
    val selection = gate.begin()
    val app = ctx.applicationContext
    val process = app.appContainer.processScope
    val result = process.async(dispatchers.io) {
        prepareIncomingImage(app, incoming, preferOriginal) { gate.isCurrent(selection) }
    }
    val superseded = SharedSourceCopies.pendingImport.getAndUpdate {
        SharedSourceCopies.PendingImport(selection, result, origin)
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
    val source = copy ?: incoming
    if (isCurrent() && SpCameraStorage.isRetainedOriginal(app, source)) {
        // The private admission of a failed/incomplete develop is still a
        // real original. Restore only a missing, never-reset camera snapshot.
        runCatching {
            if(!com.argentroom.app.camera.CameraPortableProject.restoreMissing(app,source))
                com.argentroom.app.camera.SpCameraDevelop.restoreShutterVersion(app, source)
        }
    }
    val print = if (metadata.kind.isStill && isCurrent()) {
        // Every route, including a temporary picker copy, verifies the bytes that would
        // actually be adopted. No name-based guessing, directory scan or UI-thread IO.
        runCatching { CameraPrintLedger(app).lookupSelection(source, incoming, isCurrent) }.getOrNull()
    } else null
    return SharedSourceCopies.Imported(
        source = source, metadata = metadata,
        copied = copy != null, copyFailed = needsCopy && copy == null, cameraPrint = print,
    )
}

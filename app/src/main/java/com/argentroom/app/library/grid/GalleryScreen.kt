/*
 * Argentroom for Android -- the Library's Gallery tab: the phone's photos. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.library

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.ui.*
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The Gallery tab body: offers a single-photo picker before broader access, says so when the user
 * allowed only some photos (Android 14), else the phone's photos in the Library's grid with the
 * Library's sort, filter, search and view.
 */
@Composable
internal fun GalleryTab(
    vm: GalleryViewModel,
    query: LibraryQuery,
    onQueryChange: (LibraryQuery) -> Unit,
    currentUri: String?,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onAccessUnavailable: () -> Unit,
    onSlideshow: (List<LibraryEntry>) -> Unit,
    onOpenArchive: () -> Unit,
    onOpen: (uri: Uri, frames: List<LibraryEntry>) -> Unit,
    resumeTarget:LibraryResumeTarget?=null,
    onResumeEditing:(()->Unit)?=null,
    projection: LibraryQueryProjection? = null,
    viewport: LibraryGridViewport? = null,
) {
    val ctx = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val aspects by vm.aspects.collectAsStateWithLifecycle()
    val browsing = viewport ?: rememberLibraryGridViewport(query,galleryViewportScope(state.access,state.entries,query))
    // Access can change in system settings while the app is away: read it again on return.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    // After one refusal Android may stop showing the prompt; the button then opens settings.
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        refused = result.values.none { it }
        vm.refresh()
    }
    val request: () -> Unit = {
        try {
            if (refused && state.access == GalleryAccess.NONE) {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                )
            } else {
                ask.launch(PhoneGallery.permissions())
            }
        } catch (_: ActivityNotFoundException) {
            onAccessUnavailable()
        } catch (_: SecurityException) {
            onAccessUnavailable()
        }
    }
    // Gallery composes behind onboarding too. Never request a permission from composition or
    // onResume: the system picker grants just the selected item, and works after a denial.
    when {
        state.access == GalleryAccess.NONE -> StudioStart(
            onPickPhoto = onPickPhoto,
            onPickFile = onPickFile,
            onOpenArchive=onOpenArchive,resumeTarget=resumeTarget,onResumeEditing=onResumeEditing,
            secondaryAction = stringResource(
                if (refused) R.string.studio_gallery_settings else R.string.studio_gallery_request,
            ),
            onSecondaryAction = request,
            title = R.string.studio_pick_title,
            body = R.string.studio_pick_body,
        )
        state.failed -> StudioStart(
            onPickPhoto = onPickPhoto, onPickFile = onPickFile,
            onOpenArchive=onOpenArchive,resumeTarget=resumeTarget,onResumeEditing=onResumeEditing,
            secondaryAction = stringResource(R.string.library_refresh), onSecondaryAction = vm::refresh,
            title = R.string.gallery_failed_title, body = R.string.gallery_failed_body,
        )
        state.entries.isEmpty() && state.loading -> Column(Modifier.fillMaxSize()){
            if(resumeTarget!=null&&onResumeEditing!=null)
                LibraryResumeCard(resumeTarget,onResumeEditing,Modifier.padding(horizontal=12.dp,vertical=5.dp))
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val loading = stringResource(R.string.library_loading)
                SpectraLoadingIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { contentDescription = loading },
                )
            }
        }
        state.entries.isEmpty() -> {
            // A partial grant with no eligible rows says nothing about the rest of the device.
            // Keep the system picker usable without turning refresh into a permission prompt.
            val partial = state.access == GalleryAccess.PARTIAL
            StudioStart(
                onPickPhoto = onPickPhoto, onPickFile = onPickFile,
                onOpenArchive=onOpenArchive,resumeTarget=resumeTarget,onResumeEditing=onResumeEditing,
                secondaryAction = stringResource(
                    if (partial) R.string.gallery_partial_change else R.string.library_refresh,
                ),
                onSecondaryAction = if (partial) request else vm::refresh,
                title = if (partial) R.string.gallery_partial_empty else R.string.gallery_empty_title,
                body = if (state.catalogTruncated) R.string.gallery_catalog_incomplete
                    else if (partial) R.string.gallery_partial_empty_body else R.string.gallery_empty_body,
            )
        }
        else -> Column(Modifier.fillMaxSize()) {
            if (state.access == GalleryAccess.PARTIAL) GalleryPartialBanner(onChange = request)
            if (state.catalogTruncated) GalleryCatalogNotice(onPickPhoto)
            if(selection.isEmpty()&&resumeTarget!=null&&onResumeEditing!=null)
                LibraryResumeCard(resumeTarget,onResumeEditing,Modifier.padding(horizontal=12.dp,vertical=5.dp))
            val projected = projection ?: rememberLibraryQueryProjection(state.entries,query)
            val shown = projected.current(state.entries,query)
            LaunchedEffect(projected) { if (shown != null && projected.current(vm.state.value.entries,query) != null) vm.retainVisible(shown) }
            LibraryFindBar(query, onQueryChange,
                onSlideshow={projected.current(vm.state.value.entries,query)?.let(onSlideshow)},
                hasFrames=!shown.isNullOrEmpty(),visibleCount=shown?.size,onOpenArchive=onOpenArchive)
            if (shown == null) {
                LibraryQueryPending(Modifier.weight(1f))
            } else if (shown.isEmpty()) {
                LibraryMessage(
                    title = stringResource(R.string.library_no_match_title),
                    body = stringResource(R.string.library_no_match_body),
                    action = stringResource(R.string.library_clear_filters),
                    onAction = { onQueryChange(query.copy(filter = null, text = "")) },
                )
            } else {
                LibraryGrid(
                    shown,
                    query,
                    aspects,
                    currentUri,
                    selection,
                    onOpen = { uri -> projected.current(vm.state.value.entries,query)?.let{onOpen(uri,it)} },
                    onToggleSelected = { if(projected.current(vm.state.value.entries,query)!=null) vm.toggleSelected(it) },
                    onSelectRange = { anchor, to, base ->
                        projected.current(vm.state.value.entries,query)?.let{vm.selectRange(it,anchor,to,base)}
                    },
                    onToggleDay = { if(projected.current(vm.state.value.entries,query)!=null) vm.toggleDay(it) },
                    viewport = browsing,
                )
            }
        }
    }
}

/** Android 14's "Select photos": only the chosen photos are visible; Change picks again. */
@Composable
private fun GalleryPartialBanner(onChange: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // A single, full-width target. The old trailing button could squeeze the scope
    // warning down to one character per line on narrow phones with large type.
    TextButton(
        onClick = onChange,
        shape = MaterialTheme.shapes.large,
        colors = ButtonDefaults.textButtonColors(
            containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(min = 48.dp),
    ) {
        Text(
            stringResource(R.string.gallery_partial) + " · " + stringResource(R.string.gallery_partial_change),
            style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
        )
    }
}

/** A catalog limit is not the end of the library. Keep the explicit system
 * picker available instead of silently claiming all photos are on screen. */
@Composable
internal fun GalleryCatalogNotice(onPickPhoto: () -> Unit) {
    TextButton(
        onClick = onPickPhoto,
        shape = MaterialTheme.shapes.large,
        colors = ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .heightIn(min = 48.dp).testTag("ar_gallery_catalog_more"),
    ) {
        Text(stringResource(R.string.gallery_catalog_incomplete),
            style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

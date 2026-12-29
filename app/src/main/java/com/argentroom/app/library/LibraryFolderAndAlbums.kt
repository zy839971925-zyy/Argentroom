/*
 * Argentroom for Android -- the Library's folder and albums tabs (split from LibraryScreen.kt for #273). GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 */
package com.argentroom.app.library

import com.argentroom.app.silverphase.StudioDockStack
import com.argentroom.app.silverphase.spControlId
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.ui.*
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LibraryFolderAndAlbums(
    vm: LibraryViewModel,
    albumsVm: AlbumsViewModel,
    galleryVm: GalleryViewModel,
    albums: List<Album>,
    currentUri: String?,
    tab: LibraryTab,
    onTab: (LibraryTab) -> Unit,
    onOpenAlbum: (String) -> Unit,
    snackbar: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope,
    onBack: () -> Unit,
    onOpen: (uri: Uri, frames: List<LibraryEntry>) -> Unit,
    importInto: (uris: List<String>, keepGrants: Boolean) -> Unit,
    onSlideshow: (List<LibraryEntry>) -> Unit,
    /** Return to the photo open in the editor (C02 继续编辑); null when there is none. */
    onContinueEditing: (() -> Unit)? = null,
    /** C03: the film camera; null hides its button. */
    onOpenCamera: (() -> Unit)? = null,
    /** 1.0.1: Settings from the home screen (error log export lives there). */
    onOpenSettings: (() -> Unit)? = null,
    /** An album is open in the detail pane beside this one: Back and snackbars are its. */
    albumOpen: Boolean = false,
    /** Export these frames, each with its own edit; the callback runs once it has started. */
    onExport: (frames: List<LibraryEntry>, onStarted: () -> Unit) -> Unit = { _, _ -> },
    archiveResume:com.argentroom.app.camera.CameraArchiveBrowsePosition?=null,
    onArchiveResumeTaken:()->Unit={},
    onOpenArchiveRoll:((Uri,List<LibraryEntry>,com.argentroom.app.camera.CameraArchiveBrowsePosition)->Unit)?=null,
    resumeTarget:LibraryResumeTarget?=null,
    queryWorker:kotlinx.coroutines.CoroutineDispatcher=libraryQueryLane,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val paste by vm.paste.collectAsStateWithLifecycle()
    val sidecarSave by vm.sidecarSave.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val aspects by vm.aspects.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val res = LocalResources.current
    // Re-read on every visit, so frames shot since the last one appear.
    LaunchedEffect(Unit) { vm.refresh() }
    // A batch export that wrote files: list them now (the export folder is in the gallery,
    // and may be the chosen folder) instead of on the next visit.
    val exportWritten by remember {
        BatchExportTracker.state.map { p -> p?.takeIf { it.finished && it.done > 0 } }
    }.collectAsStateWithLifecycle(null)
    LaunchedEffect(exportWritten) {
        if (exportWritten == null) return@LaunchedEffect
        vm.refresh()
        galleryVm.refresh()
    }
    val outcome = (paste as? LibraryPasteState.Done)?.result
    LaunchedEffect(outcome) {
        if (outcome == null) return@LaunchedEffect
        val message = when {
            outcome.noSource -> res.getString(R.string.library_paste_no_source)
            outcome.skipped == 0 ->
                res.getQuantityString(R.plurals.library_paste_done, outcome.applied, outcome.applied)
            else -> res.getQuantityString(
                R.plurals.library_paste_partial,
                outcome.skipped,
                outcome.applied,
                outcome.skipped,
            )
        }
        // Cleared only after the snackbar, since clearing changes this effect's key.
        try {
            val undo = outcome.undo
            val display = if (undo != null && undo.count < outcome.applied) {
                message + " · " + res.getString(R.string.library_paste_undo_limited, undo.count)
            } else message
            val choice = snackbar.showSnackbar(
                display,
                actionLabel = undo?.let { res.getString(R.string.album_undo) },
                duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (undo != null && choice == SnackbarResult.ActionPerformed) vm.undoPaste(undo)
        } finally {
            vm.pasteShown()
        }
    }
    val undoOutcome = (paste as? LibraryPasteState.UndoDone)?.result
    LaunchedEffect(undoOutcome) {
        if (undoOutcome == null) return@LaunchedEffect
        try {
            snackbar.showSnackbar(res.getString(R.string.library_paste_undo_result, undoOutcome.restored, undoOutcome.skipped))
        } finally { vm.pasteUndoShown() }
    }
    val selecting = selection.isNotEmpty() && tab == LibraryTab.FOLDER
    val galleryState by galleryVm.state.collectAsStateWithLifecycle()
    val gallerySelection by galleryVm.selection.collectAsStateWithLifecycle()
    val gallerySelecting = gallerySelection.isNotEmpty() && tab == LibraryTab.GALLERY
    // One exact projection for both the visible grid and its actions. Do not
    // recalculate a possibly different/new filter on the UI thread during
    // a tap, or leave a stale batch action enabled while sorting.
    val folderProjection = if (tab == LibraryTab.FOLDER)
        rememberLibraryQueryProjection(state.entries,query,queryWorker) else null
    val galleryProjection = if (tab == LibraryTab.GALLERY)
        rememberLibraryQueryProjection(galleryState.entries,query,queryWorker) else null
    val folderReady = folderProjection?.current(state.entries,query) != null
    val galleryReady = galleryProjection?.current(galleryState.entries,query) != null
    val folderViewport = rememberLibraryGridViewport(query,state.treeUri)
    val galleryViewport = rememberLibraryGridViewport(query,
        galleryViewportScope(galleryState.access,galleryState.entries,query))
    fun currentFolderFrames(): List<LibraryEntry>? {
        val live=vm.state.value
        if(live.treeUri==null || live.treeUri!=state.treeUri || live.unreadable)return null
        return folderProjection?.current(live.entries,vm.query.value)
    }
    fun currentGalleryFrames(): List<LibraryEntry>? {
        val live=galleryVm.state.value
        if(live.access==GalleryAccess.NONE || live.access!=galleryState.access || live.failed)return null
        return galleryProjection?.current(live.entries,vm.query.value)
    }
    fun withFolderSelection(action:(List<LibraryEntry>)->Unit) {
        val selected=vm.selection.value
        currentFolderFrames()?.filter { it.documentUri in selected }
            ?.takeIf { it.isNotEmpty() }?.let(action)
    }
    fun withGallerySelection(action:(List<LibraryEntry>)->Unit) {
        val selected=galleryVm.selection.value
        currentGalleryFrames()?.filter { it.documentUri in selected }
            ?.takeIf { it.isNotEmpty() }?.let(action)
    }
    val openFrame = { uri: Uri ->
        currentFolderFrames()?.takeIf { frames -> frames.any { it.documentUri == uri.toString() } }
            ?.let { onOpen(uri,it) }; Unit
    }
    // Float inside the scaffold's already-safe content. Reserve the actual measured
    // footprint, not a second system-bar inset, so the last row can scroll clear.
    val homeDock = !selecting && !gallerySelecting
    val density = LocalDensity.current
    var homeDockHeight by remember { mutableStateOf(58.dp + LibraryDockBottomInset) }
    val requestOriginalShare = rememberOriginalShareRequest { frames ->
        onExport(frames) {
            vm.clearSelection()
            galleryVm.clearSelection()
        }
    }

    BackHandler(enabled = selecting) { vm.clearSelection() }
    BackHandler(enabled = gallerySelecting) { galleryVm.clearSelection() }
    // C03: the phone's photos are the home tab; Back from another tab returns there.
    BackHandler(enabled = !selecting && !gallerySelecting && tab != LibraryTab.GALLERY && !albumOpen) {
        onTab(LibraryTab.GALLERY)
    }
    var addToAlbum by remember { mutableStateOf<List<AlbumItem>?>(null) }
    val deleter = rememberPhotoDeleter { result ->
        vm.clearSelection()
        galleryVm.clearSelection()
        vm.refresh()
        galleryVm.refresh()
        scope.launch {
            snackbar.showSnackbar(
                if (result.failed == 0) {
                    res.getQuantityString(R.plurals.library_delete_done, result.deleted, result.deleted)
                } else {
                    res.getQuantityString(R.plurals.library_delete_partial, result.failed, result.deleted, result.failed)
                },
            )
        }
    }
    var newAlbumFor by remember { mutableStateOf<List<AlbumItem>?>(null) }
    fun unavailable() {
        scope.launch { snackbar.showSnackbar(res.getString(R.string.library_sources_unavailable)) }
    }
    // Some profiles have no DocumentsUI, or prohibit starting it. Do not request a
    // wider grant as a fallback. Cancellations are a normal result, not an error.
    fun launchPicker(launch: () -> Unit) {
        try {
            launch()
        } catch (_: android.content.ActivityNotFoundException) {
            unavailable()
        } catch (_: SecurityException) {
            unavailable()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            vm.chooseFolder(tree.toString())
            // The global add button also lives on Gallery and Albums. Show the new
            // selection (or its read error); on cancellation stay right where we were.
            onTab(LibraryTab.FOLDER)
        }
    }
    val choose = { launchPicker { picker.launch(state.treeUri?.let(Uri::parse)) } }
    // Single picks are not frames from a previously browsed folder. Send them through the
    // existing editor source-adoption path without attaching an unrelated swipe sequence.
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onOpen(uri, emptyList())
    }
    // Keep the document picker unrestricted: a RAW file may have a vendor-specific MIME.
    val rawPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onOpen(uri, emptyList())
    }
    val pickPhoto: () -> Unit = {
        launchPicker { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
    val pickFile: () -> Unit = { launchPicker { rawPicker.launch(arrayOf("*/*")) } }
    // Import: many at once, into the Imported album. Both pickers grant reads the app may keep.
    val importPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        importInto(uris.map(Uri::toString), true)
    }
    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        importInto(uris.map(Uri::toString), true)
    }
    val saved = (sidecarSave as? LibrarySidecarState.Done)?.result
    LaunchedEffect(saved) {
        if (saved == null) return@LaunchedEffect
        try {
            if (saved.needsWriteAccess) {
                // The folder was granted read-only (or before writing was offered): choosing
                // it again in the system picker grants write, and the save then finishes.
                val choice = snackbar.showSnackbar(
                    message = res.getString(R.string.library_sidecars_need_access),
                    actionLabel = res.getString(R.string.library_choose_folder),
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
                if (choice == SnackbarResult.ActionPerformed) choose()
            } else {
                val message = when {
                    saved.saved == 0 && saved.failed == 0 -> res.getString(R.string.library_sidecars_none)
                    saved.failed == 0 ->
                        res.getQuantityString(R.plurals.library_sidecars_saved, saved.saved, saved.saved)
                    else -> res.getQuantityString(
                        R.plurals.library_sidecars_partial,
                        saved.failed,
                        saved.saved,
                        saved.failed,
                    )
                }
                snackbar.showSnackbar(message)
            }
        } finally {
            vm.sidecarSaveShown()
        }
    }
    val running = paste is LibraryPasteState.Running
    // The parent consumes this once for an explicit same-archive return.
    // Manual reopening and ordinary pickers have no old private query.
    var archiveStart by remember{mutableStateOf(archiveResume)}
    var originalArchive by rememberSaveable { mutableStateOf(archiveStart!=null) }
    LaunchedEffect(Unit){if(archiveStart!=null)onArchiveResumeTaken()}
    fun closeArchive(){originalArchive=false;archiveStart=null}
    fun libraryFrames(entries:List<com.argentroom.app.camera.CameraOriginalEntry>)=entries.map { item ->
        LibraryEntry(item.uri.toString(),item.name,
            if(item.raw) "image/x-adobe-dng" else "image/jpeg",item.modifiedMs,item.bytes)
    }
    if (originalArchive) com.argentroom.app.camera.CameraOriginalArchiveDialog(
        onClose=::closeArchive,onOpenInEditor={uri->closeArchive();onOpen(uri,emptyList())},
        onOpenRoll={uri,entries->closeArchive();onOpen(uri,libraryFrames(entries))},
        initialBrowse=archiveStart,
        onOpenRollWithPosition=if(onOpenArchiveRoll!=null)({uri,entries,position->
            closeArchive();onOpenArchiveRoll(uri,libraryFrames(entries),position)
        })else null,
    )
    val add: @Composable () -> Unit = {
        if (!selecting && !gallerySelecting) {
            LibraryFabMenu(
                onOpenPhoto = pickPhoto,
                onOpenRaw = pickFile,
                onImportPhotos = {
                    launchPicker {
                        importPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                },
                onImportFiles = { launchPicker { importFiles.launch(arrayOf("*/*")) } },
                onChooseFolder = choose,
                changingFolder = state.treeUri != null,
                compact = true,
                onOpenArchive = { archiveStart=null;originalArchive=true },
            )
        }
    }
    val galleryResume=resumeTarget.takeIf{
        currentUri!=null&&onContinueEditing!=null&&tab==LibraryTab.GALLERY&&
            libraryShowsResumeCard(androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp,
                LocalDensity.current.fontScale)
    }
    LibraryStudioScaffold(
        home = !selecting && !gallerySelecting && (tab != LibraryTab.FOLDER || state.folderName == null),
        title = if (selecting) {
            pluralStringResource(R.plurals.library_selected_count, selection.size, selection.size)
        } else if (gallerySelecting) {
            pluralStringResource(R.plurals.library_selected_count, gallerySelection.size, gallerySelection.size)
        } else if (tab == LibraryTab.FOLDER) {
            state.folderName ?: stringResource(R.string.library_title)
        } else {
            stringResource(R.string.library_title)
        },
        onBack = when {
            selecting -> vm::clearSelection
            gallerySelecting -> galleryVm::clearSelection
            else -> onBack
        },
        closeNavigation = selecting || gallerySelecting,
        // One host per state: beside an open album, the album's pane shows them.
        snackbarHost = {
            if (!albumOpen) {
                SnackbarHost(snackbar, modifier = Modifier.padding(bottom = if (homeDock) homeDockHeight else 76.dp))
            }
        },
        floatingActionButton = {},
        actions = {
            val controls: @Composable () -> Unit = {
                if (homeDock) add()
                if (!selecting && !gallerySelecting && onOpenSettings != null) {
                    StudioIconAction(onClick = onOpenSettings) {
                        Icon(
                            com.argentroom.app.ui.MaterialSymbols.Settings,
                            contentDescription = stringResource(R.string.sp_settings),
                        )
                    }
                }
                if (!selecting && !gallerySelecting && onContinueEditing != null && galleryResume==null) {
                    StudioIconAction(onClick = onContinueEditing) {
                        Icon(
                            com.argentroom.app.ui.MaterialSymbols.Tune,
                            contentDescription = stringResource(R.string.library_continue_editing),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (selecting) {
                    var menuOpen by remember { mutableStateOf(false) }
                    StudioMenuAnchor {
                        StudioIconAction(onClick = { menuOpen = true }) {
                            Icon(SpectraIcons.More, contentDescription = stringResource(R.string.editor_action_more))
                        }
                        StudioDropdown(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_save_sidecars)) },
                                enabled = folderReady,
                                onClick = { menuOpen = false; if(currentFolderFrames()!=null) vm.saveEditsBesidePhotos() },
                            )
                        }
                    }
                } else if (state.treeUri != null && tab == LibraryTab.FOLDER) {
                    var menuOpen by remember { mutableStateOf(false) }
                    StudioMenuAnchor {
                        StudioIconAction(onClick = { menuOpen = true }) {
                            Icon(SpectraIcons.More, contentDescription = stringResource(R.string.editor_action_more))
                        }
                        StudioDropdown(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.slideshow)) },
                                leadingIcon = { Icon(SpectraIcons.Slideshow, contentDescription = null) },
                                enabled = folderReady && !folderProjection.entries.isNullOrEmpty(),
                                onClick = { menuOpen = false; currentFolderFrames()?.takeIf { it.isNotEmpty() }?.let(onSlideshow) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_refresh)) },
                                onClick = { menuOpen = false; vm.refresh() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_save_sidecars)) },
                                onClick = { menuOpen = false; vm.saveEditsBesidePhotos() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_change_folder)) },
                                onClick = { menuOpen = false; choose() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_forget_folder)) },
                                onClick = { menuOpen = false; vm.forgetFolder() },
                            )
                        }
                    }
                }
            }
            LiquidToolbarRow(alignment = Alignment.CenterVertically) { controls() }
        },
    ) {
        StudioDockStack(
            modifier = Modifier.fillMaxSize(),
            enabled = homeDock,
            frosted = true,
            scene = {
                CompositionLocalProvider(LocalLibraryHomeDockHeight provides homeDockHeight.takeIf { homeDock }) {
                    Column(Modifier.fillMaxSize()) {
                        // A running export (and then its result) stays near the top; beside an
                        // open album, that pane shows it.
                        if (!albumOpen) {
                            LibraryExportProgress(
                                Modifier
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .fillMaxWidth(),
                                onOpenArchiveResults={archiveStart=null;originalArchive=true},
                            )
                        }
                        // Animate only the incoming pane. A second live Gallery would
                        // retain its own permissions launcher, selection and grid work.
                        val reduce = LocalSpReduceMotion.current
                        val last = remember { androidx.compose.runtime.mutableStateOf(tab) }
                        val enter = remember(tab, reduce) {
                            Animatable(if (reduce || tab == last.value) 1f else 0f)
                        }
                        LaunchedEffect(enter) {
                            last.value = tab
                            if (enter.value < 1f) enter.animateTo(1f, SpMotion.easeOut(SpMotion.PANE_ENTER_MS))
                        }
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            alpha = .38f + .62f * enter.value
                            translationY = 5.dp.toPx() * (1f - enter.value)
                        }) {
                            when (tab) {
                                LibraryTab.FOLDER -> LibraryScreen(
                                    state,
                                    currentUri = currentUri,
                                    onPickPhoto = pickPhoto,
                                    onPickFile = pickFile,
                                    selection = selection,
                                    onChooseFolder = choose,
                                    onOpen = openFrame,
                                    onToggleSelected = { if(currentFolderFrames()!=null) vm.toggleSelected(it) },
                                    query = query,
                                    onQueryChange = vm::setQuery,
                                    aspects = aspects,
                                    onSelectRange = { _,anchor,to,base ->
                                        currentFolderFrames()?.let { vm.selectRange(it,anchor,to,base) }
                                    },
                                    onToggleDay = { if(currentFolderFrames()!=null) vm.toggleDay(it) },
                                    projection = folderProjection,
                                    viewport = folderViewport,
                                )
                                LibraryTab.GALLERY -> GalleryTab(
                                    vm = galleryVm,
                                    onPickPhoto = pickPhoto,
                                    onPickFile = pickFile,
                                    onAccessUnavailable = {
                                        scope.launch { snackbar.showSnackbar(res.getString(R.string.gallery_access_unavailable)) }
                                    },
                                    onSlideshow = { currentGalleryFrames()?.takeIf { it.isNotEmpty() }?.let(onSlideshow) },
                                    onOpenArchive={archiveStart=null;originalArchive=true},
                                    query = query,
                                    onQueryChange = vm::setQuery,
                                    currentUri = currentUri,
                                    onOpen = { uri,_ ->
                                        currentGalleryFrames()?.takeIf { frames -> frames.any { it.documentUri==uri.toString() } }
                                            ?.let { onOpen(uri,it) }
                                    },
                                    resumeTarget=galleryResume,onResumeEditing=onContinueEditing,
                                    projection=galleryProjection,
                                    viewport=galleryViewport,
                                )
                                LibraryTab.ALBUMS -> AlbumsTab(
                                    albums = albums,
                                    onOpenAlbum = onOpenAlbum,
                                    onNewAlbum = { newAlbumFor = emptyList() },
                                )
                            }
                        }
                    }
                }
            },
            overlay = {
                if (homeDock) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .onSizeChanged { size ->
                                homeDockHeight = with(density) { size.height.toDp() }
                            }
                            .padding(start = 12.dp, end = 12.dp, bottom = LibraryDockBottomInset),
                        contentAlignment = Alignment.Center,
                    ) {
                        LibraryHomeBar(tab, onTab, onOpenCamera)
                    }
                }
                if (selecting && folderReady) {
                    LibrarySelectionBar(
                        pasteEnabled = !running,
                        onPaste = { if(currentFolderFrames()!=null) vm.pasteLookFrom(currentUri) },
                        onShare = { withFolderSelection(requestOriginalShare) },
                        onExport = { withFolderSelection { onExport(it,vm::clearSelection) } },
                        onSelectAll = { currentFolderFrames()?.let(vm::selectAll) },
                        onDelete = { withFolderSelection { deleter.request(it) } },
                        onAddToAlbum = {
                            withFolderSelection { selected -> addToAlbum=selected.map { AlbumItem.of(it,state.treeUri) } }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(WindowInsets.navigationBars.asPaddingValues())
                            .padding(bottom = 16.dp),
                    )
                }
                if (gallerySelecting && galleryReady) {
                    // Add to album, Share and Select all; pasting a look stays a folder action for now.
                    LibraryActionPill(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(WindowInsets.navigationBars.asPaddingValues())
                            .padding(bottom = 16.dp),
                    ) {
                        LibraryBarAction(SpectraIcons.AddToAlbum, R.string.album_add_to, true) {
                            withGallerySelection { selected -> addToAlbum = selected.map { AlbumItem.of(it,treeUri=null) } }
                        }
                        LibraryBarAction(SpectraIcons.Export, R.string.tool_export_action, true) {
                            withGallerySelection { onExport(it,galleryVm::clearSelection) }
                        }
                        LibraryBarAction(SpectraIcons.Share, R.string.library_share, true) {
                            withGallerySelection(requestOriginalShare)
                        }
                        LibraryBarAction(SpectraIcons.Delete, R.string.library_delete, true) {
                            withGallerySelection { deleter.request(it) }
                        }
                        LibraryBarAction(SpectraIcons.Check, R.string.library_select_all, true) {
                            currentGalleryFrames()?.let { galleryVm.selectAll(it.map { row -> row.documentUri }) }
                        }
                    }
                }
            },
        )
    }
    val added = { name: String, count: Int? ->
        // Unsaved: the selection stays, so trying again needs no reselecting.
        if (count != null) {
            vm.clearSelection()
            galleryVm.clearSelection()
        }
        scope.launch {
            snackbar.showSnackbar(
                if (count == null) {
                    res.getString(R.string.album_save_failed)
                } else if (count == 0) {
                    res.getString(R.string.album_full)
                } else {
                    res.getQuantityString(R.plurals.album_added, count, count, name)
                },
            )
        }
        Unit
    }
    addToAlbum?.let { items ->
        AddToAlbumSheet(
            albums = albums,
            onDismiss = { addToAlbum = null },
            onPick = { album ->
                addToAlbum = null
                albumsVm.add(album.id, items) { count -> added(album.name, count) }
            },
            onNew = { addToAlbum = null; newAlbumFor = items },
        )
    }
    newAlbumFor?.let { items ->
        val word = stringResource(R.string.album_default_name)
        AlbumNameDialog(
            title = stringResource(R.string.album_new),
            initial = remember(albums) { AlbumOps.defaultName(albums, word) },
            confirm = stringResource(R.string.album_create),
            onDismiss = { newAlbumFor = null },
            onConfirm = { name ->
                newAlbumFor = null
                albumsVm.create(name, items) { id, count ->
                    when {
                        id == null -> scope.launch { snackbar.showSnackbar(res.getString(R.string.album_create_failed)) }
                        items.isEmpty() -> onOpenAlbum(id)
                        else -> added(AlbumOps.cleanName(name), count)
                    }
                }
            },
        )
    }
}

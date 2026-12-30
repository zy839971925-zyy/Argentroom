/*
 * Argentroom for Android — app root and top-level navigation. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Onboarding, startup restore and the Navigation 3 host around the editor, moved out of
 * MainActivity.kt (#273).
 */
package com.argentroom.app

import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.settings.*
import com.argentroom.app.source.*
import com.argentroom.app.ui.*
import com.argentroom.app.update.*
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.argentroom.app.silverphase.spChromeSurface
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.navigation3.runtime.NavKey
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.StudioFeedback
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.rememberSpReduceMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal enum class Screen { EDITOR, SETTINGS, ABOUT, HOWTO, CURVES_FILM, CURVES_PRINT, DIAGNOSTICS, LIBRARY, CAMERA }

private data class EditorStartupRead(
    val session: EditorSessionReadResult,
    val source: SourceRestoreResult,
)

// Recreate navigation inside the same process on rotation. A new process opens the gallery
// even when Android supplies a saved editor back stack. Edits have their own durable journal.
private val navigationProcessKey = java.util.UUID.randomUUID().toString()

/** Waits behind any process-owned grant mutation and returns only its newest durable identity. */
private suspend fun restoreLatestSourceAccess(context: Context): SourceRestoreResult {
    val runtime = context.appContainer.sources
    while (currentCoroutineContext().isActive) {
        val generation = runtime.mutations.snapshot()
        val restored = try {
            runtime.submit(generation) {
                runtime.coordinator.restore().also { source ->
                    if (source is SourceRestoreResult.Invalid) {
                        runCatching { runtime.coordinator.clear() }
                    }
                }
            }.await()?.takeIf { runtime.mutations.isCurrent(generation) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SourceRestoreResult.Invalid("source access unavailable")
        }
        if (restored != null) return restored
    }
    throw CancellationException("source restoration cancelled")
}

private val EditorSavedFallbackSaver = listSaver<EditorSavedFallback, Any>(
    save = { fallback ->
        val source = fallback.source
        if (source == null) {
            emptyList()
        } else {
            listOf(
                source.uri.orEmpty(),
                source.kind.name,
                source.displayName,
                source.authorizationRequired,
                fallback.rotationDegrees,
            )
        }
    },
    restore = { values ->
        if (values.size != 5) {
            EditorSavedFallback.Empty
        } else {
            try {
                val uri = (values[0] as String).ifEmpty { null }
                val kind = SourceKind.valueOf(values[1] as String)
                val displayName = values[2] as String
                val authorizationRequired = values[3] as Boolean
                val rotationDegrees = values[4] as Int
                require(uri == null || uri.length <= 16 * 1024)
                require(displayName.isNotBlank() && displayName.length <= 512)
                require(rotationDegrees in setOf(0, 90, 180, 270))
                if (kind == SourceKind.DEMO) {
                    require(uri == null && !authorizationRequired)
                } else {
                    val parsed = Uri.parse(requireNotNull(uri))
                    require(parsed.scheme.equals("content", ignoreCase = true))
                    require(!parsed.authority.isNullOrBlank())
                }
                EditorSavedFallback(
                    source = EditorSourceState(uri, kind, displayName, authorizationRequired),
                    rotationDegrees = rotationDegrees,
                )
            } catch (_: Exception) {
                EditorSavedFallback.Empty
            }
        }
    },
)

/** Adjustment categories shown in the bottom bar; each maps to an existing section. */

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppRoot(
    host: AppHost,
    settings: AppSettings,
    settingsUi: SettingsUiState,
    onSettingsAction: (SettingsAction) -> Unit,
    updateUi: UpdateUiState,
    onUpdateAction: (UpdateAction) -> Unit,
) {
    val dispatchers = host.dispatchers
    val editorVm = host.editorVm
    val exportVm = host.exportVm
    val exportPresetVm = host.exportPresetVm
    val viewerVm = host.viewerVm
    val toolVm = host.toolVm
    val presetVm = host.presetVm
    val filmPreviewVm = host.filmPreviewVm
    val printPreviewVm = host.printPreviewVm
    val presetPreviewVm = host.presetPreviewVm
    val versionsVm = host.versionsVm
    val incomingImageIntent = host.incomingImageIntent
    val launcherShortcut = host.launcherShortcut
    val incomingShareBatch = host.incomingShareBatch
    val heldDropPermissions = host.heldDropPermissions
    val ctx = LocalContext.current
    // Reads evaluated DURING composition go through LocalResources, not ctx: unlike
    // LocalContext.current.getString it recomposes on a configuration change (locale,
    // font scale). ctx stays for everything else it is used for.
    val res = LocalResources.current
    val appContext = ctx.applicationContext
    // Acquire before startup read: once this host exists, callbacks from an overlapping
    // outgoing Activity may no longer publish a logically older cursor after restoration.
    val sessionCheckpointOwner = remember(appContext) {
        EditorSessionCheckpointRuntime.acquireOwner()
    }
    var startupRead by remember { mutableStateOf<EditorStartupRead?>(null) }
    var savedFallback by rememberSaveable(stateSaver = EditorSavedFallbackSaver) {
        mutableStateOf(EditorSavedFallback.Empty)
    }
    LaunchedEffect(appContext) {
        val sessionRead = withContext(dispatchers.io) {
            EditorSessionCheckpointRuntime.read(appContext)
        }
        startupRead = EditorStartupRead(sessionRead, restoreLatestSourceAccess(appContext))
    }

    // Keep the navigation stack (and any shared photo) intact behind a modal first-use page.
    var firstRun by remember { mutableStateOf(!settings.seenOnboarding) }
    var reviewAccess by rememberSaveable { mutableStateOf(false) }
    var showGuide by rememberSaveable { mutableStateOf(false) }
    val showSetup = firstRun || reviewAccess
    val heldShortcut = remember { mutableStateOf<LauncherShortcut?>(null) }
    // The More menu offers help on demand. A first-use guide never opens
    // another modal on top of the first photograph.
    val quickHelp = remember { QuickHelpState() }
    val hasCamera = remember(ctx) { ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val initialRoutes = remember(navigationProcessKey) {
        val hasPendingEntry = incomingImageIntent.value != null ||
            incomingShareBatch.value != null ||
            launcherShortcut.value != null
        initialHomeRoutes(settings.startScreen, hasCamera, firstRun, hasPendingEntry)
    }
    val backStack = key(navigationProcessKey) { rememberNavBackStack(*initialRoutes) }
    // Own the platform bars from the route authority, before the first-camera early
    // return or editor restoration gate. Animated outgoing entries never change them.
    ImmersiveSystemBars(
        enabled = immersiveCameraRoute(
            backStack.lastOrNull(),
            coveredByModal = showSetup || showGuide || updateUi.offer != null,
            externalEntryPending = incomingImageIntent.value != null ||
                incomingShareBatch.value != null || launcherShortcut.value != null,
        ),
    )
    var cameraEditorUri by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraAdmissionIntent by remember { mutableStateOf<Intent?>(null) }
    // Only a direct return from the same camera-origin document may reuse
    // ephemeral composition controls. Never persist hardware or AF state.
    var cameraFinderBookmark by remember { mutableStateOf<com.argentroom.app.camera.CameraFinderBookmark?>(null) }
    var pendingFinderResume by remember { mutableStateOf<com.argentroom.app.camera.CameraFinderBookmark?>(null) }
    // Session-only, never a persisted private archive search. The ordinary
    // Library route is popped before opening the editor, so the root is
    // the one place able to retain an explicit archive return context.
    val archiveReturn=remember{com.argentroom.app.camera.CameraArchiveReturnMemory()}
    var archiveResume by remember{mutableStateOf<com.argentroom.app.camera.CameraArchiveBrowsePosition?>(null)}
    var archiveAdmissionIntent by remember{mutableStateOf<Intent?>(null)}
    fun clearArchiveReturn(){archiveReturn.clear();archiveResume=null;archiveAdmissionIntent=null}
    fun openCameraFrame(uri: Uri, originals: List<Uri>,archiveFrames:List<BrowseFrame>?,
        bookmark:com.argentroom.app.camera.CameraFinderBookmark?) {
        pendingFinderResume=null
        cameraFinderBookmark=bookmark
        clearArchiveReturn()
        val roll = if (uri in originals) originals else listOf(uri)
        fun frame(it:Uri)=BrowseFrame(it.toString(),com.argentroom.app.camera.SpCameraStorage.isDng(ctx,it))
        PhotoBrowse.frames=if(archiveFrames!=null)
            archiveFrames.takeIf{it.any{item->item.uri==uri.toString()}}?:listOf(frame(uri))
        else roll.map(::frame)
        cameraEditorUri = uri.toString()
        val admission=Intent(Intent.ACTION_VIEW,uri)
        cameraAdmissionIntent=admission
        incomingImageIntent.value = admission
    }
    // The camera owns no editor document. Mount it once on direct entry and
    // keep this host until departure, even if restoration finishes mid-shot.
    // External entries, setup and every editor render still pass the restore gate.
    val firstCamera = remember { mutableStateOf(backStack.lastOrNull() == CameraRoute && !showSetup) }
    if (firstCamera.value && backStack.lastOrNull() == CameraRoute && !showSetup && !showGuide &&
        incomingImageIntent.value == null && incomingShareBatch.value == null && launcherShortcut.value == null
    ) {
        StudioBarContrast(dark = true)
        Darkroom {
            val originals = com.argentroom.app.camera.rememberCameraRoll()
            com.argentroom.app.camera.SpCameraScreen(
                onClose = {
                    firstCamera.value = false
                    if (backStack.lastOrNull() == CameraRoute) backStack.removeAt(backStack.lastIndex)
                },
                previousOriginal = originals.firstOrNull(),
                onOpenInEditor = { uri,archiveFrames,bookmark ->
                    firstCamera.value = false
                    openCameraFrame(uri, originals,archiveFrames,bookmark)
                    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                },
            )
        }
        return
    }
    SideEffect { if (firstCamera.value) firstCamera.value = false }

    // A session document can contain several megabytes of bounded undo state. Read it from
    // no-backup storage off-main before constructing the editor; rendering defaults and then
    // replaying the restored cursor would publish a wrong-source/default frame in between.
    val startup = startupRead
    if (startup == null) {
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            SpectraLoadingIndicator(
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { contentDescription = res.getString(R.string.editor_loading) },
            )
        }
        return
    }
    val sessionReadResult = startup.session
    val loadedSession = (sessionReadResult as? EditorSessionReadResult.Loaded)?.document
    val initialRestoration = remember(loadedSession, startup.source, savedFallback) {
        reconcileEditorRestoration(
            session = loadedSession,
            sourceRestore = startup.source,
            savedFallback = savedFallback,
        )
    }
    // Unsupported is a durable downgrade guard. Unavailable starts read-only until a real
    // AtomicFile read proves that transient storage IO recovered.
    var sessionWriteAccess by remember(sessionReadResult) {
        mutableStateOf(editorSessionWriteAccess(sessionReadResult))
    }
    val sessionRestoreNotice = when {
        loadedSession != null && !initialRestoration.retainedSessionCursor ->
            stringResource(R.string.editor_session_source_changed)
        initialRestoration.source.authorizationRequired ->
            stringResource(R.string.editor_session_access_expired)
        sessionReadResult is EditorSessionReadResult.CorruptQuarantined ->
            stringResource(R.string.editor_session_quarantined)
        sessionReadResult is EditorSessionReadResult.Unsupported ->
            stringResource(R.string.editor_session_newer_version)
        sessionReadResult is EditorSessionReadResult.Unavailable ->
            stringResource(R.string.editor_session_unavailable)
        else -> null
    }
    var pendingSessionRestoreNotice by remember { mutableStateOf(sessionRestoreNotice) }
    var editorRestoration by remember { mutableStateOf(initialRestoration) }
    var latestEditorSession by remember { mutableStateOf(initialRestoration.document) }
    var liveSessionMutatedDuringRecovery by remember { mutableStateOf(false) }
    var editorAuthorityReady by remember { mutableStateOf(true) }
    var editorEntryGeneration by remember { mutableLongStateOf(0L) }
    var editorCompositionGeneration by remember { mutableLongStateOf(0L) }
    var editorCallbackGeneration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(appContext, sessionReadResult) {
        if (sessionWriteAccess != EditorSessionWriteAccess.RECOVERING) return@LaunchedEffect
        val recovered = awaitEditorSessionWriteRecovery(
            read = {
                withContext(dispatchers.io) {
                    EditorSessionCheckpointRuntime.read(appContext)
                }
            },
            onUnavailable = { delay(500) },
        )
        val recoveredAccess = editorSessionWriteAccess(recovered)
        when (recoveredAccess) {
            EditorSessionWriteAccess.WRITABLE -> {
                // Fence every callback owned by the outgoing composition before adopting the
                // recovery decision. Its lifecycle onDispose must not overwrite that decision.
                editorCallbackGeneration++
                editorAuthorityReady = false
                val source = restoreLatestSourceAccess(appContext)
                val resolution = (recovered as? EditorSessionReadResult.Loaded)?.let { loaded ->
                    resolveLoadedEditorSessionRecovery(
                        recovered = loaded.document,
                        sourceRestore = source,
                        savedFallback = savedFallback,
                        liveDocument = latestEditorSession,
                        liveMutated = liveSessionMutatedDuringRecovery,
                    )
                }
                val reconciled = resolution?.restoration ?: reconcileEditorRestoration(
                    session = latestEditorSession,
                    sourceRestore = source,
                    savedFallback = savedFallback,
                )
                editorRestoration = reconciled
                latestEditorSession = reconciled.document
                savedFallback = EditorSavedFallback(
                    source = reconciled.source,
                    rotationDegrees = reconciled.rotationDegrees,
                )
                // If the explicit live-mutation policy won (or recovery found no document),
                // enqueue that exact reconciled cursor before exposing WRITABLE to callbacks.
                if (
                    resolution?.policy == EditorRecoveryConflictPolicy.LIVE_MUTATION ||
                    recovered !is EditorSessionReadResult.Loaded
                ) reconciled.document?.let { document ->
                    EditorSessionCheckpointRuntime.checkpoint(
                        appContext,
                        document,
                        sessionCheckpointOwner,
                    )
                }
                editorCompositionGeneration++
                liveSessionMutatedDuringRecovery = false
                sessionWriteAccess = EditorSessionWriteAccess.WRITABLE
                editorAuthorityReady = true
                pendingSessionRestoreNotice = res.getString(R.string.editor_session_recovered)
            }
            EditorSessionWriteAccess.PROTECTED -> {
                sessionWriteAccess = EditorSessionWriteAccess.PROTECTED
                pendingSessionRestoreNotice = res.getString(R.string.editor_session_newer_version)
            }
            EditorSessionWriteAccess.RECOVERING -> error("recovery returned unavailable")
        }
    }
    val activeRestoration = latestEditorSession?.let { document ->
        EditorRestoration(
            document = document,
            source = document.source,
            rotationDegrees = document.current.rotationDegrees,
            retainedSessionCursor = true,
            usedSavedFallback = false,
        )
    } ?: editorRestoration
    SideEffect {
        if (editorAuthorityReady) {
            val fallback = EditorSavedFallback(
                source = activeRestoration.source,
                rotationDegrees = activeRestoration.rotationDegrees,
            )
            if (savedFallback != fallback) savedFallback = fallback
        }
    }
    val acceptEditorSession: (EditorSessionDocument, Boolean) -> Boolean = remember(
        appContext,
        sessionWriteAccess,
        sessionCheckpointOwner,
        editorCallbackGeneration,
    ) {
        val acceptedCallbackGeneration = editorCallbackGeneration
        checkpoint@{ document, liveMutation ->
            if (acceptedCallbackGeneration != editorCallbackGeneration) {
                return@checkpoint false
            }
            latestEditorSession = document
            if (
                sessionWriteAccess == EditorSessionWriteAccess.RECOVERING &&
                liveMutation
            ) liveSessionMutatedDuringRecovery = true
            editorProbe.publishCheckpoint()
            savedFallback = EditorSavedFallback(
                source = document.source,
                rotationDegrees = document.current.rotationDegrees,
            )
            if (sessionWriteAccess == EditorSessionWriteAccess.WRITABLE) {
                EditorSessionCheckpointRuntime.checkpoint(
                    appContext,
                    document,
                    sessionCheckpointOwner,
                )
            } else {
                false
            }
        }
    }
    val currentRoute = backStack.lastOrNull() ?: LibraryRoute
    val updatesHome = currentRoute == LibraryRoute
    var galleryLaunch by remember { mutableIntStateOf(0) }
    val screen = currentRoute.screen
    val inDarkroom = screen == Screen.EDITOR || screen == Screen.CAMERA
    StudioBarContrast(dark = inDarkroom || MaterialTheme.colorScheme.surface.luminance() < .5f)

    /**
     * Every stack change goes through here. Returning to the editor from a sub-screen
     * must not compose it with its last in-memory identity: a source acquire or clear may
     * have completed while it was off screen, so the FIFO restore below waits behind that
     * and reconciles the latest session first.
     */
    fun navigate(change: () -> Unit) {
        val wasEditor = backStack.lastOrNull() == EditorRoute
        change()
        if (!wasEditor && backStack.lastOrNull() == EditorRoute) {
            editorAuthorityReady = false
            editorEntryGeneration++
        }
    }
    // A photo opened from the Library grows into the editor instead of sliding back.
    var growIntoEditor by remember { mutableStateOf(false) }
    fun push(route: NavKey) = navigate { growIntoEditor = false; backStack.add(route) }
    fun pop() = navigate { growIntoEditor = false; if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
    fun popToEditor() = navigate {
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    // A photo shared or opened with the app while the Library is the home screen goes straight
    // to the editor, which consumes the intent once it is the top entry.
    val pendingIncomingImage by incomingImageIntent
    LaunchedEffect(pendingIncomingImage, firstRun) {
        // Only the actual internally emitted archive admission, not an
        // externally supplied same-category intent, owns this return token.
        if(pendingIncomingImage!=null&&pendingIncomingImage!==archiveAdmissionIntent)
            clearArchiveReturn()
        // Even reopening an identical URI through an external action is a
        // new entrance, not the original camera-owned edit transaction.
        if(pendingIncomingImage!=null&&pendingIncomingImage!==cameraAdmissionIntent){
            cameraEditorUri=null;cameraAdmissionIntent=null;cameraFinderBookmark=null;pendingFinderResume=null
        }
        if (firstRun) return@LaunchedEffect
        if (pendingIncomingImage != null && backStack.lastOrNull() != EditorRoute) {
            growIntoEditor = true
            popToEditor()
        }
    }

    // #467 launcher shortcuts. Library: the editor plus the Library on top, so Back returns
    // to the editor. Open photo: back to the editor, which consumes the request itself (it
    // owns the photo picker), so it is NOT cleared here.
    val pendingShortcut by launcherShortcut
    LaunchedEffect(pendingShortcut, showSetup, showGuide) {
        if(pendingShortcut!=null)clearArchiveReturn()
        if ((showSetup || showGuide) && pendingShortcut == LauncherShortcut.OPEN_PHOTO) return@LaunchedEffect
        when (pendingShortcut) {
            LauncherShortcut.LIBRARY -> {
                launcherShortcut.value = null
                galleryLaunch++
                navigate {
                    growIntoEditor = false
                    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                    backStack.add(LibraryRoute)
                }
            }
            LauncherShortcut.OPEN_PHOTO -> if (backStack.size > 1) popToEditor()
            null -> Unit
        }
    }
    var handledHomeLaunch by rememberSaveable { mutableIntStateOf(host.homeLaunch.value) }
    val pendingHomeLaunch by host.homeLaunch
    LaunchedEffect(pendingHomeLaunch, firstRun) {
        if (pendingHomeLaunch == handledHomeLaunch) return@LaunchedEffect
        handledHomeLaunch = pendingHomeLaunch
        clearArchiveReturn()
        if (firstRun) return@LaunchedEffect
        galleryLaunch++
        val target = resolveHomeScreen(settingsUi.startScreen, hasCamera)
        navigate {
            growIntoEditor = false
            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            backStack.add(LibraryRoute)
            if (target == StartScreen.CAMERA) backStack.add(CameraRoute)
        }
    }
    // Several photos shared in at once: the Library imports them into its Imported album.
    // Left set here; the Library clears it once it has started the import.
    val pendingShareBatch by incomingShareBatch
    LaunchedEffect(pendingShareBatch) {
        if(pendingShareBatch!=null)clearArchiveReturn()
        if (pendingShareBatch == null || backStack.lastOrNull() == LibraryRoute) return@LaunchedEffect
        navigate {
            growIntoEditor = false
            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            backStack.add(LibraryRoute)
        }
    }

    LaunchedEffect(editorEntryGeneration) {
        if (editorEntryGeneration == 0L) return@LaunchedEffect
        val source = restoreLatestSourceAccess(appContext)
        val reconciled = reconcileEditorRestoration(
            session = latestEditorSession,
            sourceRestore = source,
            savedFallback = savedFallback,
        )
        editorRestoration = reconciled
        latestEditorSession = reconciled.document
        pendingSessionRestoreNotice = when {
            !reconciled.retainedSessionCursor -> res.getString(R.string.editor_session_source_changed)
            reconciled.source.authorizationRequired -> res.getString(R.string.editor_session_access_expired)
            else -> pendingSessionRestoreNotice
        }
        editorAuthorityReady = true
    }
    DisposableEffect(Unit) {
        editorProbe.onHostCreated()
        onDispose { }
    }

    // Profile IDs and names last opened in the Curves screens, for the test probe, which
    // names a destination without arguments.
    var lastFilmCurves by remember { mutableStateOf(FilmCurvesRoute("", "")) }
    var lastPrintCurves by remember { mutableStateOf(PrintCurvesRoute("", "")) }

    LaunchedEffect(Unit) {
        if (!editorProbe.isArmed()) return@LaunchedEffect
        editorProbe.navigationRequests.collect { request ->
            if (request.destination.isEmpty()) return@collect
            val destination = try {
                Screen.valueOf(request.destination)
            } catch (_: IllegalArgumentException) {
                return@collect
            }
            val route: NavKey = when (destination) {
                Screen.EDITOR -> EditorRoute
                Screen.SETTINGS -> SettingsRoute
                Screen.DIAGNOSTICS -> DiagnosticsRoute
                Screen.ABOUT -> AboutRoute
                Screen.HOWTO -> HowToRoute
                Screen.LIBRARY -> LibraryRoute
                Screen.CAMERA -> CameraRoute
                Screen.CURVES_FILM -> lastFilmCurves
                Screen.CURVES_PRINT -> lastPrintCurves
            }
            // The probe jumps straight to a destination: the editor plus that one screen.
            navigate {
                while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                if (route != EditorRoute) backStack.add(route)
            }
        }
    }
    SideEffect {
        if (screen != Screen.EDITOR || editorAuthorityReady) {
            editorProbe.publishDestination(screen)
        }
    }
    // Hoisted here (not inside EditorScreen) so the open adjustment category survives a
    // round-trip to Settings/About and back — you return to where you were editing,
    // Lightroom-style, instead of a collapsed panel.
    val editorCategory = remember {
        mutableStateOf(activeRestoration.document?.tool?.category)
    }
    LaunchedEffect(editorEntryGeneration, editorAuthorityReady) {
        if (editorAuthorityReady) {
            editorCategory.value = activeRestoration.document?.tool?.category
        }
    }

    // Catalog-grouped profile options for the Settings default-profile pickers.
    var settingsFilmGroups by remember { mutableStateOf<List<DropdownGroup>>(emptyList()) }
    var settingsPrintGroups by remember { mutableStateOf<List<DropdownGroup>>(emptyList()) }
    // The editor publishes these once its engine is up, but a restored back stack can
    // open straight onto Settings without composing the editor. Load them here as well so
    // the pickers are never empty; a later editor publish replaces them.
    LaunchedEffect(Unit) {
        if (settingsFilmGroups.isNotEmpty()) return@LaunchedEffect
        val (film, print) = withContext(dispatchers.io) {
            val list = runCatching { EngineHolder.get(appContext).listProfiles() }
                .getOrDefault(emptyList())
            StockCatalog.optionsFor(appContext, list, forFilm = true).toGroups() to
                StockCatalog.optionsFor(appContext, list, forFilm = false).toGroups()
        }
        if (settingsFilmGroups.isEmpty()) {
            settingsFilmGroups = film
            settingsPrintGroups = print
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalQuickHelp provides quickHelp) {
    Box(
        Modifier
            .fillMaxSize()
            .background(if (inDarkroom) SpektraBrand.canvasNearBlack else MaterialTheme.colorScheme.surface),
    ) {
        // NavDisplay gives each entry its own rememberSaveable bucket, so EditorScreen's
        // source identity and rotation survive a trip to Settings and back (without that
        // the editor came back on the synthetic demo image). System and predictive back
        // pop one entry; the editor root has nothing below it, so back there stays with
        // the editor's own BackHandlers.
        val reduceMotion = LocalSpReduceMotion.current
        NavDisplay(
            backStack = backStack,
            // Argentroom C03: the Library is the home screen. A system back (or predictive
            // back) on it must leave the app like the top-bar Back, never pop down to the
            // editor root (which showed the synthetic demo image on a fresh launch).
            onBack = {
                Diag.i("studio navigation back: "+(backStack.lastOrNull()?.screen?.name ?: "none"))
                if (backStack.lastOrNull() == LibraryRoute) {
                    (ctx as? android.app.Activity)?.moveTaskToBack(true)
                } else {
                    pop()
                }
            },
            // Saveable state per entry (the default) plus a ViewModelStore per entry, so a
            // ViewModel created inside an entry lives exactly as long as that entry (#453).
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            transitionSpec = { SpMotion.routeTransition(reduceMotion) },
            popTransitionSpec = { SpMotion.routeTransition(reduceMotion, back = true, grow = growIntoEditor) },
            predictivePopTransitionSpec = { SpMotion.routeTransition(reduceMotion, back = true) },
            entryProvider = entryProvider {
                entry<EditorRoute> {
                    // Only the top entry may show the editor: a predictive-back preview
                    // composes it before the pop commits, while its identity is still
                    // unreconciled.
                    if (!editorAuthorityReady || backStack.lastOrNull() != EditorRoute) {
                        Box(Modifier.fillMaxSize().background(SpektraBrand.canvasNearBlack), contentAlignment = Alignment.Center) {
                            SpectraLoadingIndicator(
                                color = SpektraBrand.onCanvas,
                                modifier = Modifier.semantics {
                                    contentDescription = res.getString(R.string.editor_loading)
                                },
                            )
                        }
                    } else key(editorCompositionGeneration) {
                        Darkroom {
                            EditorScreen(
                                dispatchers = dispatchers,
                                editorVm = editorVm,
                                exportVm = exportVm,
                                exportPresetVm = exportPresetVm,
                                filmPreviewVm = filmPreviewVm,
                                printPreviewVm = printPreviewVm,
                                presetPreviewVm = presetPreviewVm,
                                presetVm = presetVm,
                                toolVm = toolVm,
                                versionsVm = versionsVm,
                                viewerVm = viewerVm,
                                incomingImageIntent = incomingImageIntent,
                                launcherShortcut = if (showSetup || showGuide) heldShortcut else launcherShortcut,
                                setEditorShortcutHandler = { host.editorShortcutHandler = it },
                                heldDropPermissions = heldDropPermissions,
                                requestDragAndDropPermissions = { host.requestDragAndDropPermissions(it) },
                                lifecycle = host.lifecycle,
                                onBackPressedDispatcher = host.onBackPressedDispatcher,
                                settings = settings,
                                restoration = activeRestoration,
                                sessionRestoreNotice = pendingSessionRestoreNotice,
                                onSessionRestoreNoticeConsumed = { pendingSessionRestoreNotice = null },
                                onSessionCheckpoint = acceptEditorSession,
                                activeCategoryState = editorCategory,
                                onOpenSettings = { push(SettingsRoute) },
                                onOpenAbout = { push(AboutRoute) },
                                cameraReturnSource=cameraEditorUri?.takeIf{hasCamera},
                                onOpenLibrary = { uri->
                                    val resume=archiveReturn.take(uri?.toString(),PhotoBrowse.frames)
                                    archiveAdmissionIntent=null;cameraEditorUri=null;cameraAdmissionIntent=null;cameraFinderBookmark=null;pendingFinderResume=null;archiveResume=resume;push(LibraryRoute)
                                },
                                onLeavePhoto = { uri ->
                                    val returnToCamera = hasCamera&&com.argentroom.app.editor.cameraEditorOriginMatches(cameraEditorUri,uri?.toString())
                                    Diag.i("studio editor return camera="+returnToCamera)
                                    archiveResume=if(returnToCamera){archiveReturn.clear();null}
                                        else archiveReturn.take(uri?.toString(),PhotoBrowse.frames)
                                    archiveAdmissionIntent=null
                                    pendingFinderResume = cameraFinderBookmark.takeIf{ returnToCamera }
                                    Diag.i("studio finder handoff available="+(pendingFinderResume!=null))
                                    cameraFinderBookmark=null
                                    cameraEditorUri = null;cameraAdmissionIntent=null
                                    push(LibraryRoute)
                                    if (returnToCamera) push(CameraRoute)
                                },
                                onProfileGroups = { f, p -> settingsFilmGroups = f; settingsPrintGroups = p },
                                onOpenFilmCurves = { id, name ->
                                    FilmCurvesRoute(id, name).let { lastFilmCurves = it; push(it) }
                                },
                                onOpenPrintCurves = { id, name ->
                                    PrintCurvesRoute(id, name).let { lastPrintCurves = it; push(it) }
                                },
                                onSettingsAction = onSettingsAction,
                            )
                        }
                    }
                }
                entry<SettingsRoute> {
                    SettingsDestination(
                        onBack = { pop() },
                        onOpenDetail = { detail ->
                            push(
                                when (detail) {
                                    SettingsDetail.ABOUT -> AboutRoute
                                    SettingsDetail.HOW_TO -> HowToRoute
                                    SettingsDetail.DIAGNOSTICS -> DiagnosticsRoute
                                },
                            )
                        },
                    ) { selected, open ->
                        SettingsScreen(
                            persistenceFailed = settings.persistenceFailed.collectAsStateWithLifecycle().value,
                            retryPersistence = settings::retryPersistence,
                            state = settingsUi,
                            onAction = onSettingsAction,
                            filmGroups = settingsFilmGroups,
                            printGroups = settingsPrintGroups,
                            onShowOnboarding = { showGuide = true },
                            onReviewAccess = { reviewAccess = true },
                            onOpenDiagnostics = { open(SettingsDetail.DIAGNOSTICS) },
                            onOpenAbout = { open(SettingsDetail.ABOUT) },
                            onOpenHowTo = { open(SettingsDetail.HOW_TO) },
                            updateUi = updateUi,
                            onUpdateAction = onUpdateAction,
                            selectedDetail = selected,
                            hasCamera = hasCamera,
                        )
                    }
                }
                entry<DiagnosticsRoute> {
                    NavScaffold(stringResource(R.string.editor_nav_diagnostics), onBack = { pop() }) {
                        DiagnosticsScreen()
                    }
                }
                entry<AboutRoute> {
                    NavScaffold(stringResource(R.string.editor_action_about), onBack = { pop() }) {
                        AboutScreen(onOpenHowTo = { push(HowToRoute) })
                    }
                }
                entry<HowToRoute> {
                    NavScaffold(stringResource(R.string.screen_howto_title), onBack = { pop() }) {
                        // Header supplied by the scaffold above, so the guide draws none.
                        HowToUseScreen(onBack = null)
                    }
                }
                entry<LibraryRoute> {
                    // Start the first listing only after First light. No hidden loading,
                    // duplicate access prompt or stale empty gallery beneath the setup page.
                    if (firstRun) return@entry
                    // Scoped to this entry (#453): cleared when the Library is popped. Its
                    // writes run on the app's process scope, so leaving never cuts one short.
                    val libraryVm: LibraryViewModel =
                        viewModel(factory = ctx.appContainer.viewModelFactory)
                    val albumsVm: AlbumsViewModel =
                        viewModel(factory = ctx.appContainer.viewModelFactory)
                    val galleryVm: GalleryViewModel =
                        viewModel(factory = ctx.appContainer.viewModelFactory)
                    fun openLibraryFrame(uri:Uri,frames:List<LibraryEntry>,
                        position:com.argentroom.app.camera.CameraArchiveBrowsePosition?=null){
                        clearArchiveReturn()
                        val frozen=frames.map{it.browseFrame()}
                        PhotoBrowse.frames=frozen
                        val admission=Intent(Intent.ACTION_VIEW,uri).addCategory(FROM_LIBRARY_GRID)
                        if(position!=null){
                            archiveReturn.record(uri.toString(),frozen,position)
                            archiveAdmissionIntent=admission
                        }
                        incomingImageIntent.value=admission
                        growIntoEditor=true
                        popToEditor()
                    }
                    LibraryDestination(
                        vm = libraryVm,
                        albumsVm = albumsVm,
                        galleryVm = galleryVm,
                        sharedIn = incomingShareBatch.value,
                        onSharedInTaken = { incomingShareBatch.value = null },
                        currentUri = activeRestoration.source.uri,
                        // The Library is the home screen: Back leaves the app (the task moves
                        // to the background, like a launcher's root activity), it never bounces
                        // into the editor.
                        onBack = { (ctx as? android.app.Activity)?.moveTaskToBack(true) },
                        onContinueEditing = activeRestoration.source.uri?.let { { growIntoEditor = true; popToEditor() } },
                        resumeTarget=activeRestoration.source.takeIf{it.uri!=null}?.let{
                            LibraryResumeTarget(it.displayName,it.authorizationRequired)
                        },
                        launchGeneration = galleryLaunch,
                        onOpenCamera = if (hasCamera) ({ clearArchiveReturn();pendingFinderResume=null;cameraFinderBookmark=null;push(CameraRoute) }) else null,
                        onOpenSettings = { push(SettingsRoute) },
                        archiveResume=archiveResume,onArchiveResumeTaken={archiveResume=null},
                        onOpen={uri,frames->openLibraryFrame(uri,frames)},
                        onOpenArchiveRoll={uri,frames,position->openLibraryFrame(uri,frames,position)},
                    )
                }
                entry<CameraRoute> {
                    Darkroom {
                        val originals = com.argentroom.app.camera.rememberCameraRoll()
                        com.argentroom.app.camera.SpCameraScreen(
                            onClose = { pendingFinderResume=null;pop() },
                            previousOriginal = originals.firstOrNull(),
                            finderResume=pendingFinderResume,
                            onResumeConsumed={pendingFinderResume=null},
                            onOpenInEditor = { uri,archiveFrames,bookmark ->
                                openCameraFrame(uri, originals,archiveFrames,bookmark)
                                growIntoEditor = true
                                popToEditor()
                            },
                        )
                    }
                }
                entry<FilmCurvesRoute> { route ->
                    ProfileCurvesScreen(
                        profileId = route.profileId,
                        displayName = route.displayName,
                        onBack = { pop() },
                    )
                }
                entry<PrintCurvesRoute> { route ->
                    ProfileCurvesScreen(
                        profileId = route.profileId,
                        displayName = route.displayName,
                        onBack = { pop() },
                    )
                }
            },
        )

        if (showSetup) {
            val finish = {
                if (firstRun) settings.seenOnboarding = true
                firstRun = false
                reviewAccess = false
            }
            // The guide is over the existing stack. Prefer a pending
            // Android share, VIEW or shortcut even if it arrived in
            // the same frame as a tap on the guide.
            fun fromHome() = firstRun && backStack.lastOrNull() == LibraryRoute &&
                incomingImageIntent.value == null && incomingShareBatch.value == null &&
                launcherShortcut.value == null
            val finishFromHome = {
                val openCamera = fromHome() && hasCamera && settingsUi.startScreen == StartScreen.CAMERA
                finish()
                if (openCamera) push(CameraRoute)
            }
            StudioModal(if (firstRun) finishFromHome else finish) {
                if (firstRun) {
                    fun begin(action: () -> Unit) {
                        val ready = fromHome()
                        finish()
                        if (ready) action()
                    }
                    val home = fromHome()
                    WelcomeFlow(
                        onFinish = finishFromHome,
                        onPick = if (home) ({
                            begin { launcherShortcut.value = LauncherShortcut.OPEN_PHOTO }
                        }) else null,
                        onCamera = if (home && hasCamera) ({
                            begin { push(CameraRoute) }
                        }) else null,
                        startScreen = if (home && hasCamera) settingsUi.startScreen else null,
                        onStartScreen = if (home && hasCamera) ({
                            onSettingsAction(SettingsAction.SetStartScreen(it))
                        }) else null,
                    )
                } else StudioSetup(
                    onRequested = { requested ->
                        // An explicit review in Settings is an answer too.
                        // Do not prompt again on entry to camera or export.
                        if (android.Manifest.permission.POST_NOTIFICATIONS in requested) {
                            settings.askedNotificationPermission = true
                        }
                        if (android.Manifest.permission.CAMERA in requested) {
                            com.argentroom.app.camera.SpCameraPrefs(appContext).askedPermission = true
                        }
                    },
                    onFinish = finish,
                )
            }
        } else if (showGuide) {
            StudioModal({ showGuide = false }) { WelcomeFlow(onFinish = { showGuide = false }) }
        }

        // Help is opened explicitly from More. Enter directly on the photograph.
        if (!showSetup && !showGuide && quickHelp.sheetOpen && screen == Screen.EDITOR) {
            QuickHelpSheet(quickHelp, onOpenGuide = { push(HowToRoute) })
        }
        if (screen == Screen.EDITOR) QuickHelpPulse(quickHelp)
        if (updatesHome && !showSetup && !showGuide && updateUi.notice != null && updateUi.offer == null) {
            UpdateLibraryNotice(updateUi.notice, onUpdateAction,
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp))
        }
    }
    }
}

/** A separate window prevents touches, keyboard focus and TalkBack reaching the covered editor. */
@Composable
private fun StudioModal(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        StudioBarContrast(dark = MaterialTheme.colorScheme.surface.luminance() < .5f)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
    }
}

/**
 * A sub-screen frame: M3 `Scaffold` with a medium top app bar (back, title, actions), the
 * same family as the editor's app bar. The title starts large under the bar and folds into
 * it as the content scrolls (exit-until-collapsed), as the kit's list and gallery screens
 * do. Content is inset for the system bars by the Scaffold.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NavScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    // A contextual (selection) app bar leads with Close, not Back: it ends the mode and stays
    // on the screen (m3-design-language, components-navigation "Contextual selection mode").
    closeNavigation: Boolean = false,
    /** False on a home screen (the Library): no Back arrow in the bar. */
    showNavigation: Boolean = true,
    floatingActionButton: @Composable () -> Unit = {},
    // In Scaffold's own slot a snackbar is laid out ABOVE the FAB; drawn inside [content] it
    // sat under it, and the FAB swallowed taps on the snackbar's action (Undo).
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val glass = LocalStudioChrome.current.glass
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    androidx.compose.material3.Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .then(if (glass) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = floatingActionButton,
        snackbarHost = snackbarHost,
        topBar = {
            if (glass) {
                TopAppBar(
                    title = {
                        Text(
                            title, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                    },
                    navigationIcon = {
                        if (showNavigation || closeNavigation) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.padding(horizontal = 6.dp).spChromeSurface(shape = CircleShape),
                            ) {
                                Icon(
                                    if (closeNavigation) SpectraIcons.Cancel else SpectraIcons.Back,
                                    contentDescription = stringResource(
                                        if (closeNavigation) R.string.screen_close else R.string.editor_nav_back,
                                    ),
                                )
                            }
                        }
                    },
                    actions = actions,
                )
            } else MediumFlexibleTopAppBar(
                title = {
                    Text(
                        title,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    if (showNavigation || closeNavigation) IconButton(onClick = onBack) {
                        Icon(
                            if (closeNavigation) SpectraIcons.Cancel else SpectraIcons.Back,
                            contentDescription = stringResource(
                                if (closeNavigation) R.string.screen_close else R.string.editor_nav_back,
                            ),
                        )
                    }
                },
                actions = actions,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        ) { content() }
    }
}

/** The app once settings are loaded: theme from the saved settings, then [AppRoot]. */
@Composable
internal fun AppContent(host: AppHost, settings: AppSettings) {
    val settingsVm = host.settingsVm
    val updateVm = host.updateVm
    // Theme follows the saved settings state, so a Settings edit re-themes at once.
    val settingsUi by settingsVm.uiState.collectAsStateWithLifecycle()
    val dark = when (settingsUi.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val updateUi by updateVm.uiState.collectAsStateWithLifecycle()
    if (updateUi.enabled) {
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
            updateVm.onAction(UpdateAction.AutoCheck)
        }
    }
    val reduceMotion by rememberSpReduceMotion()
    StudioFeedback(
        systemMotionOff = reduceMotion,
        reduceMotion = settingsUi.reduceMotion,
        hapticsEnabled = settingsUi.hapticsEnabled,
    ) {
        SpektraTheme(
            dark = dark,
            dynamicColor = settingsUi.dynamicColor,
            studioStyle = settingsUi.studioStyle,
            reduceTransparency = settingsUi.reduceTransparency,
        ) {
            AppRoot(
                host = host,
                settings = settings,
                settingsUi = settingsUi,
                onSettingsAction = settingsVm::onAction,
                updateUi = updateUi,
                onUpdateAction = updateVm::onAction,
            )
            updateUi.offer?.let { offer -> UpdateDialog(offer, updateVm::onAction) }
        }
    }
}

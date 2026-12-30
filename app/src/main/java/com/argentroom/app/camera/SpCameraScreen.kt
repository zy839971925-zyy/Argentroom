/*
 * Argentroom camera ("拍摄直出") — the full-screen camera. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Modelled on Silverphase iOS MobileCameraView (MobileCamera.swift): a back chip and a glass
 * pill of finder menus on top (flash, metering, composition aids), the viewfinder with the
 * golden/thirds grid, the level and the focus square, then the finder row (flip, lens/zoom
 * chips) and the capture dock (last shot, shutter, film). Silverphase's look tokens
 * (silverphase/SpDesign.kt: #181818 canvas, #FF9F0A accent, ChromeSurface glass) are reused so
 * the camera reads as part of the same app.
 *
 * The finder defaults to a live unfiltered preview. An explicitly enabled SDR
 * display-only approximate look is optional. A separate analysis
 * inset shows display luma and edge cues, or an approximate engine proof per
 * film selection. Only the saved source goes through full development.
 *
 * Capture: CameraX ImageCapture writes the JPEG straight into app storage with its EXIF
 * orientation set from the device orientation (OrientationEventListener -> targetRotation);
 * the export decode applies that orientation, so the print is upright whichever way the phone
 * was held, even with the Activity itself not rotating.
 *
 * RAW (C05, Silverphase "Prefer RAW capture", on by default): when the back camera reports
 * OUTPUT_FORMAT_RAW_JPEG, ImageCapture is bound in that format and every shot writes a DNG
 * beside its JPEG. A confirmed, fixed RAW field of view may develop a digital zoom
 * from a scene-linear crop of the full DNG. Logical-camera lens switching is not inferred
 * from zoom alone; an ambiguous framing uses the already-framed JPEG, retaining the DNG.
 */
package com.argentroom.app.camera

import com.argentroom.app.silverphase.rememberSpHaptics
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.camera.maxraw.MaxRawCapture
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.NormalRawCamera
import com.argentroom.app.camera.maxraw.NormalRawLens
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.look.LcPreset
import com.argentroom.app.library.BrowseFrame
import kotlin.math.roundToInt
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.SpText
import com.argentroom.app.silverphase.LocalSpReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withContext

/**
 * The camera. Full screen; draws its own dark canvas and pads itself for the system bars.
 *
 * @param onClose leave the camera (the back chip, system back).
 * @param onOpenInEditor open a shot's ORIGINAL (a content:// URI of this app's camera
 *   FileProvider) in the editor; its recipe already carries the film it was developed with.
 */
@Composable
internal fun SpCameraScreen(
    onClose: () -> Unit,
    onOpenInEditor: (Uri,List<BrowseFrame>?,CameraFinderBookmark) -> Unit,
    modifier: Modifier = Modifier,
    previousOriginal: Uri? = null,
    finderResume:CameraFinderBookmark?=null,
    onResumeConsumed:()->Unit={},
) {
    // Navigation3 can pre-compose a destination at CREATED/STARTED before
    // its transition commits. Never consume the parent handoff in that
    // disposable preview; the actual destination will own it at RESUMED.
    val entryBookmark=remember{finderResume}
    var initialResume by remember{mutableStateOf(entryBookmark)}
    var nativeOptic by remember{mutableStateOf(entryBookmark?.nativeOptic)}
    var systemCamera by androidx.compose.runtime.saveable.rememberSaveable{mutableStateOf(false)}
    val entryLifecycle=LocalLifecycleOwner.current
    LaunchedEffect(entryLifecycle,entryBookmark){
        if(entryBookmark!=null){
            entryLifecycle.lifecycle.currentStateFlow.first{it.isAtLeast(Lifecycle.State.RESUMED)}
            onResumeConsumed()
        }
    }
    val ctx = LocalContext.current
    SpText.bind(ctx.resources)
    val prefs = remember(ctx) { SpCameraPrefs(ctx.applicationContext) }
    val hasHardware = remember(ctx) {
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    BackHandler(onBack = onClose)

    // The preview needs CAMERA only. Legacy public storage is optional, reviewed at the shutter.
    val permissions = remember { arrayOf(Manifest.permission.CAMERA) }
    fun cameraGranted() =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(cameraGranted()) }
    var asked by remember { mutableStateOf(prefs.askedPermission) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        prefs.askedPermission = true
        asked = true
        granted = cameraGranted()
    }
    // Back from system Settings (or a revoke while away): re-read the grant.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = cameraGranted() }
    // Opening the camera IS the context for the request: ask once, straight away. After that
    // the rationale card asks, or sends the user to Settings once Android stops showing it.
    LaunchedEffect(hasHardware) {
        if (hasHardware && !granted && !asked) runCatching { launcher.launch(permissions) }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(SpStyle.canvas),
    ) {
        when {
            systemCamera -> SystemCameraReturn(close={systemCamera=false}){uri,raw->
                onOpenInEditor(uri,listOf(BrowseFrame(uri.toString(),raw)),
                    CameraFinderBookmark(null,null,null,0f,false,false,nativeOptic))
            }
            !hasHardware -> SpCameraNotice(
                title = stringResource(R.string.spcam_title),
                body = stringResource(R.string.spcam_unavailable),
            )
            !granted -> {
                val activity = remember(ctx) { ctx.findActivity() }
                val blocked = asked && activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
                SpCameraNotice(
                    title = stringResource(R.string.spcam_permission_title),
                    body = stringResource(if (blocked) R.string.spcam_permission_denied else R.string.spcam_permission_body),
                    action = stringResource(if (blocked) R.string.spcam_open_settings else R.string.spcam_permission_allow),
                    onAction = {
                        if (blocked) {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        } else {
                            runCatching { launcher.launch(permissions) }
                        }
                    },
                )
            }
            nativeOptic != null && android.os.Build.VERSION.SDK_INT >= 28 -> NativeOpticContent(
                prefs=prefs, entry=requireNotNull(nativeOptic), previousOriginal=previousOriginal,
                onReturn={nativeOptic=null;initialResume=null},onOpenInEditor=onOpenInEditor,
                onResumeConsumed={initialResume=null},
                onSystemCamera={nativeOptic=it;systemCamera=true},
            )
            else -> SpCameraContent(
                prefs = prefs, onClose = onClose, onOpenInEditor = onOpenInEditor,
                previousOriginal = previousOriginal, initialFinderResume=initialResume,
                onFinderResumeConsumed={initialResume=null},
                onNativeOptic={nativeOptic=it},
                onSystemCamera={systemCamera=true},
            )
        }
        if (!granted || !hasHardware) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)) {
                SpRoundGlass {
                    SpChromeButton(stringResource(R.string.spcam_back), SpGlyph.BACK, onClick = onClose)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Camera
// ---------------------------------------------------------------------------------------------

internal enum class GridMode { OFF, THIRDS, GOLDEN }

@Composable
private fun SpCameraContent(
    prefs: SpCameraPrefs,
    onClose: () -> Unit,
    onOpenInEditor: (Uri,List<BrowseFrame>?,CameraFinderBookmark) -> Unit,
    previousOriginal: Uri?,
    initialFinderResume:CameraFinderBookmark?,
    onFinderResumeConsumed:()->Unit,
    onNativeOptic:(NativeOpticBookmark)->Unit,
    onSystemCamera:()->Unit,
) {
    val finderResume=remember{initialFinderResume}
    LaunchedEffect(Unit){onFinderResumeConsumed()}
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val view = LocalView.current
    val studioTouch = rememberSpHaptics()
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val attached = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { attached.set(false); MaxRawRuntime.cancel() } }
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false; MaxRawRuntime.cancel() }
    val reduceMotion = LocalSpReduceMotion.current
    val maxBusy by MaxRawRuntime.busy.collectAsStateWithLifecycle()
    val nativeOwned by NativeOpticOwnership.nativeHeld.collectAsStateWithLifecycle()
    val normalNotice by MaxRawRuntime.normalNotice.collectAsStateWithLifecycle()
    val maxNotice by MaxRawRuntime.notice.collectAsStateWithLifecycle()

    // --- persisted choices -------------------------------------------------------------------
    // A direct camera open can be the first catalog access of the process.
    // Start the finder without waiting for the asset read + JSON parse. A
    // blank bank cannot enable the shutter or overwrite the preferred film.
    val book by produceState(CameraRollBook(), app) {
        value = withContext(ProcessDispatchers.io) { CameraRollBook.load(app) }
    }
    val films = book.films
    var filmId by remember(films) {
        mutableStateOf(if (films.isEmpty()) "" else if(finderResume?.filmicLc==true&&films.any{it.id==LcPreset.BASE})
            LcPreset.BASE else initialFilm(prefs, AppSettings.from(app).defaultFilmProfile, films))
    }
    var flashMode by remember { mutableIntStateOf(prefs.flash) }
    var grid by remember { mutableStateOf(prefs.grid) }
    var showLevel by remember { mutableStateOf(prefs.level) }
    var square by remember { mutableStateOf(prefs.square) }
    // Deliberately not a global or saved preference. New sessions start clean.
    var filmicLc by remember { mutableStateOf(finderResume?.filmicLc==true) }
    LaunchedEffect(films){if(films.isNotEmpty()&&filmId!=LcPreset.BASE)filmicLc=false}
    var metering by remember { mutableStateOf(prefs.metering) }
    var wantFront by remember { mutableStateOf(prefs.front) }
    var prefersRaw by remember { mutableStateOf(prefs.prefersRaw) }
    // Session-only. Preserve the photographer's normal format across restarts.
    var quick by remember { mutableStateOf(finderResume?.quick==true) }
    var exposureEv by remember { mutableFloatStateOf(finderResume?.creativeEv?:0f) }
    var resumePending by remember { mutableStateOf(finderResume?.takeIf{it.session!=null}) }
    val resumeSerial=remember{SpCameraIntake.state.value.serial}
    var resumeOpticRequested by remember{mutableStateOf(false)}
    fun cancelFinderBookmark(){resumePending=null}
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE){cancelFinderBookmark()}
    LaunchedEffect(resumePending,resumed){
        if(resumePending!=null&&resumed){delay(6000);cancelFinderBookmark()}
    }
    var outputPreset by remember { mutableStateOf(prefs.outputPreset) }
    var presetOpen by remember { mutableStateOf(false) }
    var outputPixels by remember { mutableStateOf(prefs.pixelLimit) }
    // This is an explicit real stream-negotiation revision, NOT the print
    // ceiling. RAW and fixed compatible streams must retain their session,
    // focus, preview and zoom while only their future develop recipe changes.
    var captureSizeRevision by remember { mutableIntStateOf(0) }
    var lensChoice by remember { mutableStateOf<CameraHardwareLens?>(null) }
    var nativeRawMode by remember{mutableStateOf(false)}
    var nightRawMode by remember{mutableStateOf(false)}
    var freshRawMode by remember{mutableStateOf(false)}
    val freshProof=remember(app){com.argentroom.app.camera.freshraw.FreshCameraXRawProof{id->
        runCatching{app.getSystemService(android.hardware.camera2.CameraManager::class.java)?.getCameraCharacteristics(id)}.getOrNull()
    }}
    val nativePreview=remember{java.util.concurrent.atomic.AtomicReference<Pair<Long,NativePreviewEvidence>?>()}
    val finderFrameFacts=remember { FinderFrameFacts() }
    val nativePreviewEpoch=remember{java.util.concurrent.atomic.AtomicLong()}
    val opticsOwner=remember{java.util.concurrent.atomic.AtomicReference<FinderOpticsHandoff?>()}
    fun actualOpticsWitness():FinderOpticsWitness?{
        val owner=opticsOwner.get()?:return null
        return owner.latest()?.takeIf{it.generation==nativePreviewEpoch.get()&&opticsOwner.get()===owner}
    }
    val previewUseCase=remember{java.util.concurrent.atomic.AtomicReference<Preview?>()}

    // --- camera runtime ----------------------------------------------------------------------
    val previewView = remember(ctx) {
        PreviewView(ctx).apply {
            // TextureView keeps the clipped finder behind Compose. Never read it back.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            // Prefer the same 4:3 crop as capture. Devices can return a
            // different fallback size or sensor crop; the postview uses the saved JPEG.
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setBackgroundColor(SpStyle.canvas.toArgb())
        }
    }
    var liveLookWanted by remember { mutableStateOf(false) }
    // Consent is local to the current observed surface, never a saved
    // preference or permission for the next lens / camera session.
    var unknownSdrGrant by remember { mutableStateOf<Long?>(null) }
    fun toggleLiveLook(){liveLookWanted=!liveLookWanted;if(!liveLookWanted)unknownSdrGrant=null}
    var lookSurface by remember { mutableStateOf<CameraLookSurface?>(null) }
    var lookSurfaceSerial by remember { mutableLongStateOf(0L) }
    var retry by remember { mutableIntStateOf(0) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cameraIssue by remember { mutableStateOf(false) }
    var streamConfigRejected by remember { mutableStateOf(false) }
    var dismissedFailureSerial by remember { mutableLongStateOf(0L) }
    LaunchedEffect(retry) {
        // Only report a failure here; the bind below owns clearing the issue.
        val result = runCatching { awaitCameraProvider(app) }
        result.onSuccess { provider = it }.onFailure { cameraIssue = true }
    }
    val hasBack = remember(provider) { provider?.let { p -> runCatching { p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false) } ?: false }
    val hasFront = remember(provider) { provider?.let { p -> runCatching { p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false) } ?: false }
    val noLens = provider != null && !hasBack && !hasFront
    val useFront = (wantFront && hasFront) || (!hasBack && hasFront)

    // Query only public metadata together, off the UI thread. A manual lens
    // row and its native RAW candidate belong to one inventory; a late
    // probe must never replace an already selected/in-flight CameraX lens.
    val hardwareInventory by produceState<Pair<List<CameraHardwareLens>,List<NativeOpticModule>>?>(null, provider) {
        value = null
        val p = provider ?: return@produceState
        value = withContext(ProcessDispatchers.io) {
            val cameraX=runCatching { cameraHardwareCatalog(app, p) }.getOrDefault(emptyList())
            val native=if(android.os.Build.VERSION.SDK_INT>=28)runCatching {
                app.getSystemService(android.hardware.camera2.CameraManager::class.java)?.let(::nativeOpticCatalog).orEmpty()
            }.getOrDefault(emptyList())else emptyList()
            cameraX to native
        }
    }
    val hardwareLenses=hardwareInventory?.first
    val nativeModules=hardwareInventory?.second.orEmpty()
    val facingCatalog=rememberFacingCameraCatalog(provider,hardwareLenses,useFront)
    val lensChoices=facingCatalog.routes
    val separateCameras=facingCatalog.selectable
    // Retain the user preference, not a failed stream combination. A basic
    // compatibility retry uses the public logical selector and no optional
    // stream or output-pinning metadata; it genuinely captures JPEG only.
    var basicPreviewRequested by remember(provider,useFront,prefersRaw,quick,captureSizeRevision){mutableStateOf(false)}
    val basicPreview = basicPreviewRequested&&!nativeRawMode&&!nightRawMode&&!freshRawMode
    var observedMainId by remember(useFront) { mutableStateOf<String?>(null) }
    val opticalReference=rememberFinderOpticalReference(facingCatalog,observedMainId)
    val mainHardware=opticalReference.main
    val opticAnchors=opticalReference.anchors
    val dial = remember(facingCatalog,opticAnchors,basicPreview,lensChoice,captureSizeRevision,prefersRaw,quick) {
        FinderAutoZoom(uniqueOpticMarks(opticAnchors))
    }
    val manualLens = lensChoice?.takeIf { !basicPreview && it.front == useFront && it in separateCameras }
    val menuLens = manualLens ?: dial.module?.route
    // Ordinary failures may be rejected synchronously during binding or later by the HAL.
    // Keep explicit physical intent across both. No retries after an issued shutter.
    var monitor by remember { mutableStateOf(false) }
    val routeAttempts = remember(menuLens,lensChoices) { menuLens?.let { opticBindAttempts(it,lensChoices) }.orEmpty() }
    var opticAttemptIndex by remember(menuLens,provider,prefersRaw,quick,captureSizeRevision,monitor,nativeRawMode,nightRawMode,freshRawMode) { mutableIntStateOf(0) }
    var opticExhausted by remember(menuLens,provider,prefersRaw,quick,captureSizeRevision,monitor,nativeRawMode,nightRawMode,freshRawMode) { mutableStateOf(false) }
    val opticAttempt = routeAttempts.getOrNull(opticAttemptIndex)
    val selectedHardware = opticAttempt?.route
    val compatibleOptic = opticAttempt?.compatible == true
    fun advanceOpticAfterRejection():Boolean {
        if(selectedHardware==null) return false
        val verdict=opticRetry(routeAttempts,opticAttemptIndex,opticAttempt,
            (lensChoice ?: dial.module?.route)==menuLens&&!basicPreviewRequested,
            MaxRawRuntime.busy.value||SpCameraIntake.state.value.busy,
            // A failed preview negotiation has not issued an exposure.
            // Try the other public route for the same sensor even in Labs.
            experiment = false)
        Diag.i("optic retry index=$opticAttemptIndex result=$verdict child=${diagnosticOpticId(selectedHardware.physicalId)}")
        when(verdict){
            OpticRetry.NEXT -> opticAttemptIndex++
            OpticRetry.EXHAUSTED -> { opticExhausted=true; cameraIssue=true }
            OpticRetry.KEEP -> Unit
        }
        return true
    }
    fun opticBindingFailed() {
        if(!advanceOpticAfterRejection()) cameraIssue=true
    }
    val pinnedPhysicalRaw=selectedHardware?.physicalId!=null && prefersRaw && !quick && !useFront
    val useNativeOrdinary=(nativeRawMode||nightRawMode)&&!useFront&&prefersRaw&&!quick
    val useFreshAuto=freshRawMode&&!useNativeOrdinary&&!useFront&&selectedHardware==null&&prefersRaw&&!quick&&android.os.Build.VERSION.SDK_INT>=26
    // Probe public characteristics in the existing background catalog pass,
    // not by opening cameras or switching to the separate native workbench.
    val probeNativeRaw = android.os.Build.VERSION.SDK_INT >= 28 && prefersRaw && !quick && !useFront
    var rejectedSameFinderRaw by remember(provider) { mutableStateOf(emptySet<SameFinderRawRoute>()) }
    var sameFinderAttempt by remember(provider) { mutableStateOf<SameFinderRawAttempt?>(null) }
    val nativeCandidates by produceState<List<NormalRawLens>>(emptyList(),lensChoices,probeNativeRaw,presetOpen) {
        if((probeNativeRaw||presetOpen)&&!useFront&&android.os.Build.VERSION.SDK_INT>=28) {
            value=withContext(ProcessDispatchers.io){
                val manager=app.getSystemService(android.hardware.camera2.CameraManager::class.java)
                lensChoices.flatMap{lens->manager?.let{NormalRawCamera.probe(it,lens.logicalId,lens.physicalId)}.orEmpty()}
            }
        }else value=emptyList()
    }
    var boundRawGeometry by remember { mutableStateOf<Pair<List<Pair<Int, Int>>, Float?>?>(null) }
    var opticalState by remember { mutableStateOf<CameraOpticsObservation?>(null) }
    var opticalPhysicalTransitions by remember { mutableLongStateOf(0L) }
    // Immutable observations used together by this presentation pass.
    // The real shutter still obtains its own actual witness at admission.
    val opticsObservation=opticalState
    val activeHardware = resolveActiveCameraOptics(lensChoices, opticsObservation)
    // Do not present the previous optic's catalog during a change of provider identity.
    val maxCatalog by androidx.compose.runtime.key(mainHardware?.logicalId, mainHardware?.physicalId, useFront) {
        produceState<MaxRawCapture.Catalog?>(null) {
            value = null
            if (!useFront) mainHardware?.logicalId?.let { id ->
                value = withContext(ProcessDispatchers.io) {
                    app.getSystemService(android.hardware.camera2.CameraManager::class.java)
                        ?.let { MaxRawCapture.probeForLens(it, id, mainHardware?.physicalId) }
                }
            }
        }
    }
    // Output ceiling and sensor readout are independent. A saved Highest
    // output preference must never silently start an experimental session.
    // Only an explicitly chosen public maximum stream tries native RAW.
    var selectedMaxRaw by remember(mainHardware?.logicalId, mainHardware?.physicalId, useFront) { mutableStateOf<RawSize?>(null) }
    val rawRequested = cameraRawRequested(useFront,prefersRaw,quick)
    fun leaveSensorExperiments(){nativeRawMode=false;freshRawMode=false;nightRawMode=false;selectedMaxRaw=null}
    LaunchedEffect(rawRequested){if(!rawRequested)leaveSensorExperiments()}
    val observedMaximumOptic=activeHardware?.takeIf{
        opticalState?.logicalCameraId==it.logicalId &&
            (it.physicalId==null||opticalState?.physicalId==it.physicalId)
    }
    val offerMaximum = mainMaximumReadoutAllowed(!useFront, selectedHardware?.id,
        selectedHardware?.physicalId, mainHardware?.id, observedMaximumOptic?.id) ||
        (!useFront && mainHardware != null && observedMaximumOptic == null &&
            (selectedHardware == null || selectedHardware.id == mainHardware.id && selectedHardware.physicalId == null))
    val maximumForRoute = rawRequested && offerMaximum
    val effectiveMaxRaw = if(nightRawMode || !maximumForRoute)null else selectedMaxRaw
    // Never display a stale requested child as the lens actually supplying pixels.


    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var streaming by remember { mutableStateOf(false) }
    var cameraOpen by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf<ZoomState?>(null) }
    /** Device capability: the selected back camera advertises RAW+JPEG. */
    var rawSupported by remember { mutableStateOf(false) }
    /** Session result: RAW+JPEG bind was refused for this combination. */
    var rawBindRefused by remember { mutableStateOf(false) }
    /** Preserve user zoom across a format toggle rebind (e.g. RAW+JPEG <-> JPEG). */
    var pendingExposure by remember { mutableStateOf<Float?>(null) }
    var pendingZoomAfterRebind by remember { mutableStateOf<Float?>(null) }
    var boundRoute by remember { mutableStateOf<CameraHardwareLens?>(null) }
    var boundFinderSession by remember{mutableStateOf<FinderSession?>(null)}
    val displayRotation = view.display?.rotation ?: Surface.ROTATION_0
    var deviceRotation by remember(view) { mutableIntStateOf(displayRotation) }

    var meterRefused by remember { mutableStateOf(false) }
    var meterDelivery by remember { mutableStateOf<MeterSampleHandoff<MeterSample>?>(null) }
    val samples = remember(provider, useFront, selectedHardware, captureSizeRevision, lifecycleOwner, retry, prefersRaw, quick, monitor, maxBusy,useNativeOrdinary,useFreshAuto,basicPreview,compatibleOptic) {
        mutableStateOf<MeterSample?>(null)
    }
    DisposableEffect(provider, useFront, selectedHardware, captureSizeRevision, lifecycleOwner, retry, prefersRaw, quick, monitor, maxBusy,useNativeOrdinary,useFreshAuto,basicPreview,compatibleOptic,opticExhausted,nativeOwned) {
        if(opticExhausted) return@DisposableEffect onDispose { }
        if (maxBusy || nativeOwned || NativeOpticOwnership.nativeHeld.value) return@DisposableEffect onDispose { }
        val prov = provider
        if (prov == null || noLens) return@DisposableEffect onDispose { }
        val explicitSelector = runCatching { selectedHardware?.selector() }.getOrNull()
        if (selectedHardware != null && explicitSelector == null) {
            opticBindingFailed()
            return@DisposableEffect onDispose { }
        }
        val selector = explicitSelector
            ?: if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        streamConfigRejected=false
        boundRawGeometry = if(basicPreview)null else cameraFixedRawGeometry(app, prov, selector, selectedHardware)
        opticalState = null
        opticalPhysicalTransitions=0L
        val previewEpoch=nativePreviewEpoch.incrementAndGet()
        finderFrameFacts.reset(previewEpoch)
        nativePreview.set(null)
        previewUseCase.set(null)
        val observationsActive = java.util.concurrent.atomic.AtomicBoolean(true)
        val observationsUi = android.os.Handler(android.os.Looper.getMainLooper())
        val opticsHandoff=FinderOpticsHandoff(previewEpoch,selectedHardware?.physicalId,
            schedule={observationsUi.post(it)}){witness->
            if(observationsActive.get()&&nativePreviewEpoch.get()==witness.generation){
                opticalState=witness.observation
                opticalPhysicalTransitions=witness.physicalTransitions
            }
        }
        opticsOwner.set(opticsHandoff)
        fun closeOptics(){
            observationsActive.set(false)
            opticsHandoff.close()
            opticsOwner.compareAndSet(opticsHandoff,null)
        }
        val fourThree = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val child=selectedHardware?.takeIf { it.physicalId!=null }
        val routeTag="generation=$previewEpoch parent=${diagnosticOpticId(selectedHardware?.logicalId)} "+
            "child=${diagnosticOpticId(child?.physicalId)} attempt=$opticAttemptIndex compatible=$compatibleOptic"
        val previewBuilder = Preview.Builder().apply {
            if(child!=null || compatibleOptic)setResolutionSelector(opticStreamSelector(selectedHardware?.previewSizes.orEmpty()))
            else if(!basicPreview)setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(fourThree).build())
        }
        // Read actual physical metadata without submitting Camera2 requests or
        // replacing CameraX's own session. Coalesce frame-identical reports.
        // A requested physical route must really be configured, but its
        // auxiliary observation callback must never gate an ordinary camera.
        val pinConfigured=runCatching { pinPhysicalOutput(previewBuilder,selectedHardware?.physicalId) }.isSuccess
        if(!pinConfigured){
            opticBindingFailed()
            return@DisposableEffect onDispose{closeOptics()}
        }
        if(!basicPreview)runCatching {
            if(useNativeOrdinary)runCatching{prepareNativeRawPreview(app,prov,selector,previewBuilder)}
            observeCameraOptics(previewBuilder,onNativePreview=if(useNativeOrdinary||useFreshAuto||probeNativeRaw) { evidence->
                if(observationsActive.get()&&nativePreviewEpoch.get()==previewEpoch) nativePreview.set(previewEpoch to evidence)
            }else null,requestedPhysicalId=selectedHardware?.physicalId,
                onSessionClosed=if(useFreshAuto)freshProof::sessionClosed else null,
                onFinderFrame={frame->if(observationsActive.get())runCatching{finderFrameFacts.record(previewEpoch,frame)};Unit}) { next ->
                if(observationsActive.get())opticsHandoff.offer(next)
            }
        }.onFailure { Diag.w("optional camera optics observation unavailable: ${it.javaClass.simpleName}") }
        val preview = runCatching { previewBuilder.build() }.getOrElse {
            opticBindingFailed()
            return@DisposableEffect onDispose { closeOptics() }
        }
        previewUseCase.set(preview)
        // Observe precisely the negotiated preview range; forward the very
        // same SurfaceRequest to CameraX PreviewView. Look toggles do not
        // rebind the camera, change capture, or add a stream.
        val cameraXSurfaceProvider=previewView.surfaceProvider
        preview.setSurfaceProvider { request ->
            if(observationsActive.get()){
                // Fence a previous display effect before a replacement
                // surface can deliver an unobserved color model.
                if(android.os.Build.VERSION.SDK_INT>=33)
                    runCatching{previewView.setRenderEffect(null)}
                unknownSdrGrant=null
                lookSurface=CameraLookSurface(++lookSurfaceSerial,
                    request.dynamicRange==androidx.camera.core.DynamicRange.SDR)
            }
            cameraXSurfaceProvider.onSurfaceRequested(request)
        }
        // RAW uses the largest *normal* stream the CameraX session can bind. High-res
        // normal-map selection is NOT Camera2 maximum-resolution sensor pixel mode.
        // JPEG uses quality mode with a real resolution request (Quick is latency-first).
        val targetSize = when (outputPixels) {
            CameraPixelLimit.MP12 -> Size(4000, 3000)
            CameraPixelLimit.MP24 -> Size(5656, 4242)
            CameraPixelLimit.MP48 -> Size(8000, 6000)
            CameraPixelLimit.MAX -> null
        }
        Diag.i("optic bind $routeTag limit=$outputPixels target=$targetSize "+
            "childJpegMax=${child?.jpegSizes?.maxByOrNull{it.width.toLong()*it.height}} "+
            "childRawMax=${child?.rawSizes?.maxByOrNull{it.width.toLong()*it.height}}")
        fun buildCapture(raw: Boolean): ImageCapture {
            if(compatibleOptic) return ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(flashMode).setTargetRotation(deviceRotation)
                .setResolutionSelector(opticStreamSelector(selectedHardware?.jpegSizes.orEmpty()))
                .apply { pinPhysicalOutput(this, selectedHardware?.physicalId) }.build()
            if(basicPreview)return ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(flashMode).setTargetRotation(deviceRotation).build()
            return ImageCapture.Builder()
            .setCaptureMode(
                if (quick && !raw) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
            )
            .setFlashMode(flashMode)
            .setTargetRotation(deviceRotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(fourThree)
                    .apply {
                        val sizes=child?.jpegSizes.orEmpty()
                        if(!raw && sizes.isNotEmpty()){
                            val allowed=sizes.toSet()
                            setResolutionFilter { offered,_ -> opticStreamSizes(offered,allowed) }
                        }
                    }
                    .setAllowedResolutionMode(if (raw || !quick)
                        ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                        else ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION)
                    .setResolutionStrategy(
                        if (raw || targetSize == null) ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
                        else ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .apply {
                pinPhysicalOutput(this,selectedHardware?.physicalId)
                if(raw){
                    setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
                    if(useFreshAuto)freshProof.installStillObserver(this)
                }
            }
            .build()
        }
        // RAW+JPEG only on the back camera (Silverphase: no RAW for the front/portrait capture).
        // Restore v1.x's direct CameraX capability admission for auto and
        // independently openable camera IDs. A missing vendor RAW map or
        // contradictory *optional catalogue* must not veto an actual bound
        // logical RAW+JPEG session. A physical child is still a different
        // DngCreator calibration contract.
        val cameraXRaw=runCatching {
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG in
                ImageCapture.getImageCaptureCapabilities(prov.getCameraInfo(selector)).supportedOutputFormats
        }.getOrDefault(false)
        val rawCapable=ordinaryRawCandidate(useFront,selectedHardware?.physicalId!=null,cameraXRaw)
        rawSupported = rawCapable
        var bindRefused = (basicPreview||compatibleOptic)&&rawCapable&&prefersRaw&&!quick
        var analysis: androidx.camera.core.ImageAnalysis? = null
        var boundMeter: MeterSampleHandoff<MeterSample>? = null
        meterRefused = (basicPreview||compatibleOptic)&&monitor
        fun bind(c: ImageCapture): Result<Camera> {
            // Optional analysis must never downgrade RAW or prevent capture.
            if (monitor && !meterRefused) {
                val result = runCatching {
                    val delivery = MeterSampleHandoff<MeterSample>(
                        schedule = { work -> observationsUi.post { work() } },
                        publish = { sample -> if (!SpCameraIntake.state.value.busy) samples.value = sample },
                    )
                    boundMeter = delivery
                    meterDelivery = delivery
                    val meter = meterStream(useFront, delivery,selectedHardware?.physicalId,child?.analysisSizes.orEmpty())
                    analysis = meter
                    prov.bindToLifecycle(lifecycleOwner, selector, preview, c, meter)
                }
                if (result.isSuccess) return result
                boundMeter?.close()
                if (meterDelivery === boundMeter) meterDelivery = null
                boundMeter = null
                analysis?.let { it.clearAnalyzer(); runCatching { prov.unbind(it) } }
                analysis = null
                meterRefused = true
                runCatching { prov.unbind(preview, c) }
                Diag.w("camera meter stream refused; preserving capture format")
            }
            return runCatching { prov.bindToLifecycle(lifecycleOwner, selector, preview, c) }
        }
        val primary = runCatching { buildCapture(!basicPreview&&!compatibleOptic&&rawCapable && prefersRaw && !quick) }.getOrNull()
        val fallback = if (primary == null && !basicPreview&&!compatibleOptic&&rawCapable && prefersRaw && !quick) {
            bindRefused = true
            runCatching { buildCapture(false) }.getOrNull()
        } else null
        var capture = primary ?: fallback ?: run {
            cameraIssue = true
            opticBindingFailed()
            return@DisposableEffect onDispose { closeOptics() }
        }
        var bound = bind(capture)
        if (bound.isFailure && capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) {
            // Advertised but refused with this preview/resolution: shoot JPEG rather than nothing,
            // while keeping `rawSupported` intact so the format entry isn't lost for the session.
            Diag.w("camera: RAW+JPEG bind refused (${bound.exceptionOrNull()?.javaClass?.simpleName}); JPEG only")
            bindRefused = true
            runCatching { prov.unbind(preview, capture) }
            capture = runCatching { buildCapture(false) }.getOrNull() ?: run {
                cameraIssue = true
                opticBindingFailed()
                return@DisposableEffect onDispose { closeOptics() }
            }
            bound = bind(capture)
        }
        rawBindRefused = bindRefused
        val cam = bound.getOrNull()
        if (cam != null) {
            val prevRes = preview.resolutionInfo?.resolution
            val capRes = capture.resolutionInfo?.resolution
            Diag.i(
                "camera bound generation=$previewEpoch front=$useFront format=${if (capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) "RAW_JPEG" else "JPEG"} " +
                    "preview=${prevRes?.width}x${prevRes?.height} capture=${capRes?.width}x${capRes?.height} " +
                    "requested=${diagnosticOpticId(menuLens?.physicalId?:menuLens?.logicalId)?:"auto"} compatible=$compatibleOptic",

            )
        }
        val cameraXOwner=Any()
        if(cam!=null)NativeOpticOwnership.cameraXBound(cameraXOwner,cam)
        camera = cam
        boundRoute = selectedHardware
        boundFinderSession=cam?.let{actualCameraFinderSession(it,useFront,selectedHardware)}
        imageCapture = if (cam != null) capture else null
        cameraIssue = cam == null
        if(cam==null){
            Diag.w("optic bind failed $routeTag reason=${bound.exceptionOrNull()?.javaClass?.simpleName}")
            opticBindingFailed()
        }
        val stateObserver = Observer<CameraState> { st ->
            if(observationsActive.get()) {
                st.error?.let { Diag.w("optic state $routeTag code=${it.code} type=${it.type}") }
                cameraOpen = st.type == CameraState.Type.OPEN
                cameraIssue = st.error?.type == CameraState.ErrorType.CRITICAL
                streamConfigRejected = st.error?.code == CameraState.ERROR_STREAM_CONFIG
            }
        }
        var rangeLogged=false
        val zoomObserver = Observer<ZoomState> { state ->
            if(observationsActive.get()){
                zoom=state
                if(!rangeLogged){
                    Diag.i("optic range $routeTag min=${state.minZoomRatio} max=${state.maxZoomRatio} initial=${state.zoomRatio}")
                    rangeLogged=true
                }
            }
        }
        val streamObserver = Observer<PreviewView.StreamState> { if(observationsActive.get())streaming = it == PreviewView.StreamState.STREAMING }
        cam?.cameraInfo?.cameraState?.observe(lifecycleOwner, stateObserver)
        cam?.cameraInfo?.zoomState?.observe(lifecycleOwner, zoomObserver)
        previewView.previewStreamState.observe(lifecycleOwner, streamObserver)
        onDispose {
            closeOptics()
            if(android.os.Build.VERSION.SDK_INT>=33)
                runCatching{previewView.setRenderEffect(null)}
            unknownSdrGrant=null
            lookSurface=null
            nativePreviewEpoch.incrementAndGet()
            nativePreview.set(null)
            previewUseCase.compareAndSet(preview,null)
            boundMeter?.close()
            if (meterDelivery === boundMeter) meterDelivery = null
            samples.value = null
            cam?.cameraInfo?.cameraState?.removeObserver(stateObserver)
            cam?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
            previewView.previewStreamState.removeObserver(streamObserver)
            analysis?.let { it.clearAnalyzer(); runCatching { prov.unbind(it) } }
            NativeOpticOwnership.expectCameraXClose(cam)
            runCatching { prov.unbind(preview, capture) }
            NativeOpticOwnership.cameraXUnbound(cameraXOwner)
            streamConfigRejected=false
            camera = null
            boundRoute=null
            boundFinderSession=null
            streaming = false
            cameraOpen = false
            imageCapture = null
            zoom = null
        }
    }
    val hasFlash = remember(camera) { camera?.cameraInfo?.hasFlashUnit() == true }
    LaunchedEffect(imageCapture, flashMode, hasFlash) {
        imageCapture?.flashMode = if (hasFlash) flashMode else ImageCapture.FLASH_MODE_OFF
    }
    LaunchedEffect(imageCapture, deviceRotation) { imageCapture?.targetRotation = deviceRotation }

    // Device orientation: the capture's EXIF turn and the control glyph rotation (iOS
    // CameraControlOrientation), independent of whether the Activity rotates.
    DisposableEffect(ctx, resumed) {
        if (!resumed) return@DisposableEffect onDispose { }
        val listener = object : OrientationEventListener(ctx) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                deviceRotation = rotationForOrientation(orientation, deviceRotation)
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        else deviceRotation = displayRotation
        onDispose { listener.disable() }
    }
    // --- shots -------------------------------------------------------------------------------
    val shots by SpCameraDevelop.shots.collectAsStateWithLifecycle()
    val latest = shots.lastOrNull()
    val reviewAttempt by CameraReviewAttempts.current.collectAsStateWithLifecycle()
    val editorTarget=resolveCameraEditorTarget(reviewAttempt,shots,previousOriginal)
    val reviewShot=editorTarget?.shot
    val developing = shots.count { it.phase.inProgress }
    val drive by SpCameraIntake.state.collectAsStateWithLifecycle()
    val feedback = remember { CameraFeedback() }
    var informedFallback by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(latest?.id, latest?.phase, latest?.captureReport, latest?.meterUnavailable, drive.shotId) {
        val shot = latest ?: return@LaunchedEffect
        val report = shot.captureReport
        val jpegFallback=report?.input==CaptureActualInput.JPEG&&report.fallback!=CaptureFallback.NONE
        if(shot.id==drive.shotId&&informedFallback!=shot.id&&shot.phase==SpShotPhase.DONE&&(jpegFallback||shot.meterUnavailable)){
            informedFallback=shot.id
            feedback.say(when {
                jpegFallback&&shot.meterUnavailable->R.string.camera_compat_both_saved
                jpegFallback->R.string.camera_compat_jpeg_saved
                else->R.string.camera_compat_meter_saved
            })
        }
    }

    var observedMaxNotice by remember { mutableStateOf(maxNotice?.first) }
    LaunchedEffect(maxNotice) {
        val notice = maxNotice ?: return@LaunchedEffect
        if (notice.first == observedMaxNotice) return@LaunchedEffect
        observedMaxNotice = notice.first
        feedback.say(when (notice.second) {
            "saved" -> R.string.camera_max_raw_saved
            "retained" -> R.string.camera_max_raw_retained
            "exposure_unconfirmed_retained" -> R.string.camera_native_raw_ev_retained
            "exposure_unavailable" -> R.string.camera_native_raw_ev_unavailable
            "waiting_close" -> R.string.camera_max_raw_waiting
            else -> R.string.camera_max_raw_failed
        })
        if (notice.second != "saved" && notice.second != "waiting_close") {
            selectedMaxRaw=null
        }
    }
    var observedNormalNotice by remember{mutableStateOf(normalNotice?.first)}
    LaunchedEffect(normalNotice){
        val notice=normalNotice?:return@LaunchedEffect
        if(notice.first==observedNormalNotice)return@LaunchedEffect
        observedNormalNotice=notice.first
        feedback.say(when(notice.second){
            "night_saved"->R.string.camera_night_raw_saved
            "night_no_frame"->R.string.camera_night_no_frame
            "night_originals_retained"->R.string.camera_night_raw_retained
            "saved"->R.string.camera_native_raw_saved
            "retained"->R.string.camera_max_raw_retained
            "exposure_unconfirmed_retained" -> R.string.camera_native_raw_ev_retained
            "exposure_unavailable" -> R.string.camera_native_raw_ev_unavailable
            "waiting_close"->R.string.camera_max_raw_waiting
            "memory","storage"->R.string.camera_native_raw_resource
            else->R.string.camera_native_raw_failed
        })
    }
    LaunchedEffect(maxBusy, normalNotice, sameFinderAttempt) {
        val attempt = sameFinderAttempt ?: return@LaunchedEffect
        if (MaxRawRuntime.busy.value) return@LaunchedEffect
        val completed = MaxRawRuntime.normalNotice.value
        if (blockSameFinderRawAttempt(attempt.previousNotice, completed)) {
            rejectedSameFinderRaw = rejectedSameFinderRaw + attempt.route
            Diag.i("same finder native RAW tuple rejected by HAL: reason=${completed?.second ?: "no_receipt"}; ordinary shutter remains")
        }
        sameFinderAttempt = null
    }
    val chooseSave = rememberCameraSaveChoice()
    val navigation = rememberCoroutineScope()
    val onEditorRoute by rememberUpdatedState(onOpenInEditor)
    var checking by remember { mutableStateOf(false) }
    var latestEditorOwner by remember{mutableStateOf<Any?>(null)}
    var latestEditorJob by remember{mutableStateOf<Job?>(null)}
    var waitingLatestEditor by remember{mutableStateOf(false)}
    fun cancelLatestEditor(){
        if(latestEditorOwner==null)return
        latestEditorOwner=null
        waitingLatestEditor=false
        checking=false
        latestEditorJob?.cancel()
        latestEditorJob=null
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE){cancelLatestEditor()}
    var galleryReview by remember { mutableStateOf<CameraGalleryReview?>(null) }
    var archiveOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val preview = remember(previewView) {
        movableContentOf { AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize()) }
    }
    val session = camera
    val lens = remember(session, imageCapture, streaming, resumed) {
        if (session != null && streaming && resumed) CameraLens(session, previewView) else null
    }
    androidx.compose.runtime.SideEffect { lens?.reducedMotion=reduceMotion }
    val focusMount=focusOpticEvidence(lensChoices,boundFinderSession,selectedHardware,opticalState)
    fun applyActualFocus(witness:FinderOpticsWitness?){
        val actual=focusOpticEvidence(lensChoices,boundFinderSession,selectedHardware,witness?.observation)
        lens?.setFocusCapability(actual?.fixedFocus,actual?.focusTrigger?:FocusTriggerKind.UNKNOWN,
            actual?.id,witness?.physicalTransitions)
    }
    LaunchedEffect(lens,focusMount?.id,focusMount?.fixedFocus,focusMount?.focusTrigger,opticalPhysicalTransitions){
        applyActualFocus(actualOpticsWitness())
    }
    DisposableEffect(lens) { onDispose { lens?.close() } }
    val currentOpen by rememberUpdatedState<(Uri,List<BrowseFrame>?)->Unit> { source,frames ->
        // Freeze the actually acknowledged ordinary camera, not a moving
        // zoom request or an experimental sensor session. New AF/AE spots
        // and experimental mode selection always start clean.
        val physicalProof=physicalLensProof(selectedHardware,actualOpticsWitness()?.observation)
        val controlsProven=physicalProof==PhysicalLensProof.NOT_PINNED||physicalProof==PhysicalLensProof.CONFIRMED
        val actualRoute=boundFinderSession.takeIf{dial.module==null && !dial.pending && controlsProven&&cameraOpen&&streaming&&!nativeRawMode&&!freshRawMode&&!nightRawMode&&
            effectiveMaxRaw==null&&it?.optic==selectedHardware?.let(FinderOptic::from)}
        val acknowledged=lens?.takeUnless{it.adjusting}?.takeIf{controlsProven&&actualRoute!=null}
        val savedZoom=acknowledged?.confirmedRatio()
        val savedEv=acknowledged?.acknowledgedExposureEv()
        Diag.i("camera editor handoff: session="+(actualRoute!=null)+", acknowledged zoom="+savedZoom)
        onEditorRoute(source,frames,CameraFinderBookmark(actualRoute,savedZoom,savedEv,exposureEv,quick,filmicLc))
    }
    fun explicitEditOriginal(original: Uri,roll:List<CameraOriginalEntry>?=null) {
        cancelLatestEditor()
        if (checking) return
        checking = true
        navigation.launch {
            try {
                val readable = withContext(ProcessDispatchers.io){
                    SpCameraStorage.isRetainedOriginal(app,original)&&SpCameraStorage.canOpenOriginal(app,original)
                }
                if (resumed && attached.get()) {
                    if (readable) {
                        galleryReview = null; archiveOpen = false
                        currentOpen(original,roll?.let{cameraArchiveBrowseFrames(original,it).orEmpty()})
                    } else feedback.say(R.string.camera_drive_temp_unavailable)
                }
            } finally { checking = false }
        }
    }
    // Native photo viewers may stop this Activity; CameraX deliberately resets
    // controls when its camera closes. Freeze the last admitted composition,
    // not a stale request on the resumed/recreated control object. Do not force
    // a new file or carry AF locks across a different photographed scene.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (lens != null && !maxBusy) {
            val wanted = lens.desiredZoom.takeIf { it.isFinite() && it > 0f }
            if (pendingZoomAfterRebind == null && wanted != null) {
                pendingZoomAfterRebind = wanted
                pendingExposure = lens.exposure?.ev
            }
        }
    }
    LaunchedEffect(lens,deviceRotation){lens?.clearFilmSpot()}
    LaunchedEffect(lens, zoom?.zoomRatio) {
        lens?.observeZoom(zoom?.zoomRatio)
    }
    // Restore preserved zoom ratio after a format rebind (e.g. toggling RAW+JPEG <-> JPEG)
    // once the new camera session is open and reports its real zoom bounds.
    val restorationZoom=zoom?.let { z->finderZoomRange(selectedHardware,z.minZoomRatio,z.maxZoomRatio)
        ?.let { Triple(it.start,it.endInclusive,z.zoomRatio) } }
    val restoreOwner=imageCapture
    LaunchedEffect(lens, restoreOwner, cameraOpen, resumed, streaming, restorationZoom, pendingZoomAfterRebind) {
        val wanted = pendingZoomAfterRebind ?: return@LaunchedEffect
        val activeLens = lens ?: return@LaunchedEffect
        if(restoreOwner==null||restoreOwner!==imageCapture||!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)||
            !resumed || !streaming || !cameraOpen || session?.cameraInfo?.cameraState?.value?.type != CameraState.Type.OPEN) return@LaunchedEffect
        val range=restorationZoom
        val clamped=cameraRestoreZoom(wanted,range?.first,range?.second,range?.third)
        if(clamped==null){
            // The finder is already usable. Allow a short metadata settling
            // interval, then abandon only this optional restoration. A
            // later rebind/generation cancels this effect; no stale optic.
            delay(1200)
            if(restoreOwner===imageCapture&&pendingZoomAfterRebind==wanted && attached.get()){
                pendingZoomAfterRebind=null
                pendingExposure=null
                feedback.say(R.string.camera_compat_restore)
            }
            return@LaunchedEffect
        }
        pendingZoomAfterRebind = null
        val wantedEv = pendingExposure
        pendingExposure = null
        val sensor = activeLens.exposure
        if (sensor != null && wantedEv != null) {
            activeLens.setExposure((wantedEv / sensor.step).roundToInt().coerceIn(sensor.first, sensor.last))
        }
        if (clamped != range?.third) activeLens.zoom(clamped)
    }
    val actualZoom = zoom?.zoomRatio
    val finderRange = zoom?.let { finderZoomRange(selectedHardware,it.minZoomRatio,it.maxZoomRatio) }
    // The main optical baseline is known either by unique physical metadata,
    // or by observing the system camera's true 1x at a settled, unpinned view.
    LaunchedEffect(activeHardware, actualZoom, lens?.zoomConfirmed, selectedHardware) {
        val actual=actualOpticsWitness()?.observation
        val actualHardware=resolveActiveCameraOptics(lensChoices,actual)
        if (observedMainId == null && selectedHardware == null && actualHardware != null && actualZoom == 1f &&
            lens?.zoomConfirmed == true &&
            (actual?.zoomRatio?.let { kotlin.math.abs(it - 1f) <= .025f } != false))
            observedMainId = actualHardware.id
    }
    val selectedPhysicalProof=physicalLensProof(selectedHardware,opticsObservation)
    // One record after input settles. No per-frame string formatting or I/O.
    LaunchedEffect(lens, lens?.adjusting, dial.pending, selectedHardware) {
        if (lens == null || lens.adjusting || dial.pending) return@LaunchedEffect
        delay(240)
        val seen = actualOpticsWitness()?.observation
        Diag.i("optic settled generation=${nativePreviewEpoch.get()} global=${lens.desiredZoom*dial.scale} " +
            "local=${lens.confirmedRatio()} resultZoom=${seen?.zoomRatio} requested=${diagnosticOpticId(selectedHardware?.physicalId ?: selectedHardware?.logicalId)} " +
            "reported=${diagnosticOpticId(seen?.physicalId)} receipt=${diagnosticOpticId(seen?.physicalOutputResultId)} focalMm=${seen?.focalMm}")
    }
    LaunchedEffect(lens?.issue) {
        lens?.issue?.let {
            feedback.say(it)
            lens.consumeIssue()
        }
    }
    var delayedPreview by remember { mutableStateOf(false) }
    LaunchedEffect(streaming, resumed, session, retry, maxBusy) {
        delayedPreview = false
        if (resumed && !streaming && !maxBusy) {
            delay(8500)
            delayedPreview = true
        }
    }
    val issue = cameraIssue || delayedPreview || streamConfigRejected || opticExhausted
    var timer by remember { mutableStateOf(ShotDelay.NOW) }
    var countdown by remember { mutableIntStateOf(0) }
    var scheduled by remember { mutableStateOf<CameraSaveChoice?>(null) }
    var filmsOpen by remember { mutableStateOf(false) }
    var draggingEv by remember { mutableStateOf(false) }
    var finder by remember { mutableStateOf(Rect.Zero) }
    var thumb by remember { mutableStateOf(Rect.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val film = films.firstOrNull { it.id == filmId }
    val busy = drive.busy || maxBusy
    val armed = scheduled != null
    val ordinarySession=(!nativeRawMode&&!freshRawMode&&!nightRawMode&&effectiveMaxRaw==null)||!rawRequested
    fun enterBasicFinder(){
        if(!ordinarySession||!resumed||busy||armed||SpCameraIntake.state.value.busy||MaxRawRuntime.busy.value)return
        // A different optic/configuration cannot inherit old zoom/EV.
        cancelFinderBookmark()
        pendingZoomAfterRebind=null;pendingExposure=null
        if(menuLens!=null){ opticBindingFailed();return }
        basicPreviewRequested=true
        dismissedFailureSerial=drive.serial
        feedback.say(R.string.camera_compat_basic_label)
    }
    fun recoverFinder(manual:Boolean){
        if(manual)cancelFinderBookmark()
        if(manual && opticExhausted && !busy && !armed && resumed){
            opticAttemptIndex=0;opticExhausted=false;retry++;return
        }
        if(manual && (cameraIssue||delayedPreview||streamConfigRejected) && ordinarySession &&
            resumed && !busy && !armed && advanceOpticAfterRejection()) return
        when(cameraSessionRecovery(ordinarySession,basicPreview,streamConfigRejected,cameraIssue||delayedPreview,
            manual,busy||armed,resumed)){
            CameraSessionRecovery.BASIC_JPEG -> enterBasicFinder()
            CameraSessionRecovery.RETRY -> if(!SpCameraIntake.state.value.busy&&!MaxRawRuntime.busy.value)retry++
            CameraSessionRecovery.WAIT -> Unit
        }
    }
    // Only an actual stream-configuration error triggers this *once*; a
    // timeout without error waits for an explicit retry, since the camera
    // may simply be occupied. A shutter already issued is never retried.
    LaunchedEffect(streamConfigRejected,basicPreview,ordinarySession,busy,armed,resumed){
        if(streamConfigRejected && ordinarySession && !busy && !armed && resumed){
            if(!advanceOpticAfterRejection())recoverFinder(false)
        }
    }
    // The review lives on one shot in this resumed camera session only.
    // Never carry stale pixels into a new shot, lens or resumed screen.
    val proof = reviewShot?.takeIf {
        resumed && !busy && !armed && it.phase != SpShotPhase.RETAIN_FAILED &&
            (it.latent != null || it.captureProof != null || it.developed != null)
    }
    var inspecting by remember(proof?.id, session, resumed) { mutableStateOf(false) }
    val reviewing = (inspecting && proof != null) || galleryReview != null || archiveOpen
    // Meter support is optional. While the real monitor is hidden do not
    // sample camera buffers, construct histograms, or publish a delayed picture.
    // Leaving a binding also revokes its independent handoff.
    SideEffect {
        val visible = monitor && streaming && resumed && !busy && !reviewing && !armed
        meterDelivery?.setVisible(visible)
        if (!visible && samples.value != null) samples.value = null
    }
    val adjustable = !busy && !armed && !reviewing && !presetOpen && !checking

    // The look is a display-referred aid. No automatic film-metering guess
    // or shutter-time framing is baked into it, and the user never waits for
    // it to become ready before capture.
    val liveLookRecipe=remember(app,liveLookWanted,filmId,filmicLc,exposureEv) {
        if(!liveLookWanted)null else cameraSelection(filmId,SpCameraMetering.OFF,exposureEv,false,filmicLc)
            .copy(shotSettings=AppSettings.from(app).cameraShotSettings())
    }
    val liveLook=rememberCameraLiveLook(app,previewView,liveLookWanted,liveLookRecipe,
        lookSurface,streaming,resumed&&!reviewing&&!issue,
        busy||armed||developing>0||draggingEv,unknownGrantSerial=unknownSdrGrant)
    val liveLookStatus=liveLook.status

    // A returning finder may settle on its original logic/physical route.
    // Missing catalog/zoom data is not a shutter gate. Never automatically
    // jump lenses after a usable Auto preview or after a new user action.
    LaunchedEffect(resumePending,hardwareLenses,selectedHardware,boundFinderSession,lens,cameraOpen,streaming,
        adjustable,resumed,provider,useFront,basicPreview,drive.serial,resumeOpticRequested,zoom,
        lens?.zoomConfirmed,lens?.adjusting,selectedPhysicalProof) {
        val wanted=resumePending?:return@LaunchedEffect
        val savedRoute=wanted.session?:return@LaunchedEffect
        when(finderResumeAdmission(resumed,SpCameraIntake.state.value.serial==resumeSerial,adjustable,basicPreview)){
            FinderResumeAdmission.WAIT -> return@LaunchedEffect
            FinderResumeAdmission.ABANDON -> {cancelFinderBookmark();return@LaunchedEffect}
            FinderResumeAdmission.READY -> Unit
        }
        if(provider==null)return@LaunchedEffect
        if(useFront!=savedRoute.front){cancelFinderBookmark();return@LaunchedEffect}
        val ready=cameraOpen&&streaming&&lens!=null
        val savedLens=savedRoute.optic?.find(lensChoices)
        val match=savedLens?.let { route->separateCameras.firstOrNull {
            it.front==route.front && (it.physicalId?:it.logicalId)==(route.physicalId?:route.logicalId)
        } }
        when(finderRestoreLens(savedRoute.optic,selectedHardware?.let(FinderOptic::from),
            hardwareLenses!=null,match!=null,ready,resumeOpticRequested)){
            FinderRestoreLens.WAIT -> return@LaunchedEffect
            FinderRestoreLens.ABANDON -> {cancelFinderBookmark();return@LaunchedEffect}
            FinderRestoreLens.REQUEST -> {
                resumeOpticRequested=true;lensChoice=match;return@LaunchedEffect
            }
            FinderRestoreLens.USE_SESSION -> Unit
        }
        if(!ready||boundFinderSession==null)return@LaunchedEffect
        if(savedRoute.optic!=null&&boundFinderSession?.optic!=savedRoute.optic)return@LaunchedEffect
        // A ready texture can precede initial zoom/physical metadata. Wait
        // only for the real controls, bounded by the resumed timeout above;
        // the ordinary shutter remains independent of this optional wait.
        val confirmed=physicalLensProof(selectedHardware,opticalState)
        if(confirmed==PhysicalLensProof.AWAITING)return@LaunchedEffect
        val controls=wanted.controlsFor(boundFinderSession,confirmed==PhysicalLensProof.CONFIRMED)
        if(controls==null){cancelFinderBookmark();return@LaunchedEffect}
        val actualLens=lens?:return@LaunchedEffect
        if(actualLens.adjusting||SpCameraIntake.state.value.busy||MaxRawRuntime.busy.value)return@LaunchedEffect
        val z=zoom
        val clamped=controls.zoom?.let{cameraRestoreZoom(it,finderRange?.start,finderRange?.endInclusive,z?.zoomRatio)}
        if(controls.zoom!=null&&(clamped==null||actualLens.confirmedRatio()==null))return@LaunchedEffect
        cancelFinderBookmark()
        Diag.i("camera finder resume: matched ordinary session, requested zoom="+controls.zoom+
            ", sensor EV="+controls.sensorEv)
        clamped?.takeIf{it!=z?.zoomRatio}?.let(actualLens::zoom)
        val sensor=actualLens.exposure
        if(sensor!=null)controls.sensorEv?.let{actualLens.setExposure((it/sensor.step).roundToInt().coerceIn(sensor.first,sensor.last))}
    }

    // Short tap goes straight to the same original's editor. While the
    // existing developer still owns a staging file, wait for that exact
    // private source/recipe to finish; never copy the developed print.
    val latestCanNavigate by rememberUpdatedState(
        resumed&&!armed&&!busy&&!reviewing,
    )
    fun editorNavigationAllowed()=latestCanNavigate&&!presetOpen&&!filmsOpen&&attached.get()&&
        !SpCameraIntake.state.value.busy&&!MaxRawRuntime.busy.value&&
        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    fun openLatestEditor() {
        if(checking||latestEditorOwner!=null||!resumed||!attached.get()||armed||busy||reviewing)return
        val target=editorTarget?:return
        filmsOpen=false // the explicit latest-photo action owns navigation
        val token=reviewAttempt?.token
        val owner=Any()
        latestEditorOwner=owner
        fun current():CameraEditorTarget?{
            val attempt=CameraReviewAttempts.current.value
            if(attempt?.token!=token)return null
            return resolveCameraEditorTarget(attempt,SpCameraDevelop.shots.value,previousOriginal)
        }
        // While the original is still in the developer's staging path, a
        // persistent, cancellable open request leaves camera controls and
        // the shutter usable. Verification alone briefly excludes navigation.
        val job=navigation.launch(start=CoroutineStart.LAZY){
            try{
                val initial=current()
                if(!target.sameShot(initial))return@launch
                waitingLatestEditor=initial?.waitingForEditor()==true
                val ready=awaitCameraEditorTarget(target,token,CameraReviewAttempts.current,
                    SpCameraDevelop.shots,previousOriginal)
                if(latestEditorOwner!==owner)return@launch
                waitingLatestEditor=false
                if(ready==null){
                    // Supersession is deliberate, not a missing original.
                    if(target.sameShot(current())&&resumed&&attached.get())
                        feedback.say(R.string.camera_drive_temp_unavailable)
                    return@launch
                }
                // Another camera action may have arrived while waiting.
                if(!editorNavigationAllowed())return@launch
                checking=true
                val source=ready.original
                val readable=withContext(ProcessDispatchers.io){
                    SpCameraStorage.isRetainedOriginal(app,source)&&SpCameraStorage.canOpenOriginal(app,source)
                }
                val actual=current()
                if(latestEditorOwner!==owner||!editorNavigationAllowed()||
                    !target.sameShot(actual)||actual?.original!=source||actual?.readyForEditor()!=true)return@launch
                if(readable){
                    inspecting=false;galleryReview=null;archiveOpen=false
                    currentOpen(source,null)
                }else feedback.say(R.string.camera_drive_temp_unavailable)
            } finally {
                if(latestEditorOwner===owner){
                    waitingLatestEditor=false
                    checking=false
                    latestEditorOwner=null
                    latestEditorJob=null
                }
            }
        }
        latestEditorJob=job
        job.start()
    }
    // Long press is still deliberate original/print comparison. A failed
    // attempt with no original never inherits an older archive image.
    fun reviewLatestOriginal() {
        if (busy || armed || checking || !resumed || reviewing) return
        cancelLatestEditor()
        if (proof != null) { inspecting = true; return }
        val target=editorTarget?:return
        val shot=target.shot
        val source=target.original
        val token=reviewAttempt?.token
        checking = true
        navigation.launch {
            try {
                val available = withContext(ProcessDispatchers.io){
                    SpCameraStorage.isRetainedOriginal(app,source)&&SpCameraStorage.canOpenOriginal(app,source)
                }
                val current=resolveCameraEditorTarget(CameraReviewAttempts.current.value,SpCameraDevelop.shots.value,previousOriginal)
                if (!resumed || !attached.get() || CameraReviewAttempts.current.value?.token!=token||
                    !target.sameShot(current)||current?.original!=source) return@launch
                galleryReview = CameraGalleryReview(source, shot?.name ?: source.lastPathSegment.orEmpty(),
                    shot?.developed ?: shot?.captureProof ?: shot?.latent,
                    shot.retainedReviewMessage(available),
                    allowEdit = available)
            } finally { checking = false }
        }
    }
    val automatic = (ordinarySession || useNativeOrdinary || dial.module != null || dial.switching) && manualLens == null && !useFront && !basicPreview &&
        dial.marks.isNotEmpty() && (dial.marks.any { it.ratio != 1f })
    val routeReady = boundRoute == selectedHardware && imageCapture != null &&
        streaming && cameraOpen && !issue && resumed
    if (automatic && routeReady && finderRange != null) {
        SideEffect { dial.recordRange(dial.module, finderRange) }
    }
    val globalRange = if (automatic) dial.range else null
    // The first launch may take time. A warm rebind stays in the same finder.
    var presented by remember(provider) { mutableStateOf(false) }
    if (streaming && !presented) SideEffect { presented = true }
    val canContinue = automatic && dial.dragging && dial.switching && resumed && !issue
    val gestureOwner = if (globalRange != null) dial else null
    LaunchedEffect(dial, dial.switching, cameraIssue, delayedPreview, resumed) {
        if (resumed && dial.switching && (cameraIssue || delayedPreview)) {
            delay(350)
            if (dial.switching && !SpCameraIntake.state.value.busy && !MaxRawRuntime.busy.value) dial.reset()
        }
    }
    if (automatic) DriveFinderZoom(dial, lens, finderRange, routeReady, adjustable && resumed, reduceMotion,
        observe = { actualOpticsWitness()?.observation },
        maySwitch = { !SpCameraIntake.state.value.busy && !MaxRawRuntime.busy.value && !issue })
    fun endZoom(cancel: Boolean) {
        if (cancel) lens?.cancelPinchFrame()
        lens?.setZoomDragging(false)
        dial.end(cancel)
    }
    fun enterNativeOptic(requestRaw:Boolean,sensor:String?=menuLens?.physicalId?:menuLens?.logicalId):Boolean {
        if(android.os.Build.VERSION.SDK_INT<28||useFront||!adjustable||!resumed||
            SpCameraIntake.state.value.busy||MaxRawRuntime.busy.value)return false
        cancelFinderBookmark()
        // Drop the actual display effect and per-surface assumption before
        // handing the camera to the native owner. A later regular finder is
        // a fresh session, including after native editor navigation.
        if (android.os.Build.VERSION.SDK_INT >= 33) runCatching { previewView.setRenderEffect(null) }
        unknownSdrGrant=null
        liveLookWanted=false
        lookSurface=null
        NativeOpticOwnership.expectCameraXClose(camera)
        onNativeOptic(NativeOpticBookmark(sensor,
            if(requestRaw)NativeOpticFormat.RAW else NativeOpticFormat.JPEG,
            exposureEv,filmicLc))
        return true
    }
    // The separate native workbench currently doesn't offer all regular
    // controls (flash, spot meter, square finder, hardware EV, timer, live
    // film look). Do not silently drop those settings through a shortcut.
    // Their existing explicit native/compatible choice remains available.
    fun nativeShortcut(choice:CameraHardwareLens?):String? = preferredPinnedNativeRaw(choice,nativeModules,
        rawRequested,ordinarySession && !square && (!hasFlash || flashMode==ImageCapture.FLASH_MODE_OFF) &&
            timer==ShotDelay.NOW && metering!=SpCameraMetering.SPOT_POINT &&
            (lens?.exposure?.index?:0)==0 && !liveLookWanted)
    fun selectHardware(choice: CameraHardwareLens?, fromMenu: Boolean = true) {
        if (!adjustable || !resumed || SpCameraIntake.state.value.busy || MaxRawRuntime.busy.value) return
        if (fromMenu) nativeShortcut(choice)?.let { sensor ->
            // The explicit optic already requests RAW. Don't bind a known
            // JPEG-only CameraX child first and ask to choose RAW again.
            Diag.i("optic preferred native RAW sensor=${diagnosticOpticId(sensor)}")
            if(enterNativeOptic(true,sensor)){studioTouch.select();return}
        }
        if(choice == manualLens && dial.module == null && !basicPreview && !opticExhausted)return
        dial.reset()
        Diag.i("optic select requested=${diagnosticOpticId(choice?.physicalId?:choice?.logicalId)?:"auto"} "+
            "focalMm=${choice?.actualFocalMm} equivMm=${choice?.equivalentMm}")
        opticAttemptIndex=0
        opticExhausted=false
        cancelFinderBookmark()
        basicPreviewRequested=false
        dismissedFailureSerial=drive.serial
        pendingZoomAfterRebind = null
        pendingExposure = null
        lensChoice = choice
        studioTouch.select()
    }
    fun selectStop(choice:CameraHardwareLens) {
        val stop = dial.marks.singleOrNull { it.route == choice }
        if (globalRange != null && stop != null && adjustable && resumed && routeReady) {
            cancelFinderBookmark()
            dial.select(stop.ratio)
        } else if (manualLens != null || !automatic) selectHardware(choice, fromMenu=false)
    }
    // An automatic RAW fallback requires the same explicit consent as a manual lens.
    // An Auto grant applies to one shutter, never to another optical crossover.
    val formatConsent=remember(menuLens?.id,if (manualLens==null) opticsObservation?.physicalId else null,session,imageCapture,resumed,rawRequested,useNativeOrdinary,effectiveMaxRaw) { ManualOpticFormatConsent() }
    // Do not rely on a successful CameraX bind to establish physical identity.
    // Missing metadata alone stays unknown. Offer the exact same sensor via
    // Camera2 for a conflicting report, invalid size or failed negotiation.
    val pinned=selectedHardware?.takeIf { it.physicalId!=null && !it.front }
    val actualSize=imageCapture?.resolutionInfo?.resolution
    val wrongSize=pinned!=null && actualSize!=null && pinned.jpegSizes.isNotEmpty() && actualSize !in pinned.jpegSizes
    val mismatch=selectedPhysicalProof==PhysicalLensProof.CONTRADICTED || wrongSize
    val suspect=pinned!=null && selectedPhysicalProof==PhysicalLensProof.AWAITING &&
        opticalState?.physicalId?.let{it!=pinned.physicalId}==true
    var fallbackPrompt by remember(menuLens,imageCapture,opticExhausted){mutableStateOf(false)}
    var fallbackDismissed by remember(menuLens,imageCapture,opticExhausted){mutableStateOf(false)}
    LaunchedEffect(dial, opticExhausted, mismatch, delayedPreview, imageCapture, resumed, adjustable, boundRoute) {
        if (dial.module == null || !resumed || !adjustable) return@LaunchedEffect
        if ((opticExhausted || delayedPreview || (mismatch && boundRoute == selectedHardware)) &&
            !SpCameraIntake.state.value.busy && !MaxRawRuntime.busy.value) {
            Diag.w("optic auto return to default after rejected or conflicting output")
            dial.reset()
            feedback.say(R.string.camera_drive_zoom_failed)
        }
    }
    val checkOptic=manualLens!=null && pinned!=null && ordinarySession && (opticExhausted || delayedPreview || mismatch || suspect)
    LaunchedEffect(imageCapture,streaming,resumed,selectedPhysicalProof,opticalState?.physicalId,opticExhausted){
        if(!resumed || (!streaming&&!opticExhausted))return@LaunchedEffect
        delay(320)
        val seen=actualOpticsWitness()?.observation
        Diag.i("optic observed generation=${nativePreviewEpoch.get()} wanted=${diagnosticOpticId(selectedHardware?.physicalId)} "+
            "reported=${diagnosticOpticId(seen?.physicalId)} receipt=${diagnosticOpticId(seen?.physicalOutputResultId)} "+
            "focalMm=${seen?.focalMm} proof=${physicalLensProof(selectedHardware,seen)} wrongSize=$wrongSize exhausted=$opticExhausted")
    }
    LaunchedEffect(checkOptic,adjustable,resumed,imageCapture,opticExhausted,fallbackDismissed){
        if(checkOptic && adjustable && resumed && !fallbackDismissed){
            delay(if(opticExhausted) 50L else 850L)
            fallbackPrompt=true
        }else fallbackPrompt=false
    }
    fun sameFinderCandidate(seen: CameraOpticsObservation?, ratio: Float?, capture: ImageCapture?, wantsRaw: Boolean): NormalRawLens? {
        val eligible = ordinarySession && !useNativeOrdinary && !basicPreview && effectiveMaxRaw == null &&
            wantsRaw && !useFront && !quick && capture?.outputFormat == ImageCapture.OUTPUT_FORMAT_JPEG &&
            flashMode == ImageCapture.FLASH_MODE_OFF && (lens?.exposure?.index ?: 0) == 0 && developing == 0 &&
            probeNativeRaw && opticsMatchesConfirmedZoom(seen?.zoomRatio, ratio)
        if (!eligible || ratio == null) return null
        val candidate = sameFinderNativeCandidate(nativeCandidates, selectedHardware, seen) ?: return null
        if (sameFinderRawRoute(candidate, selectedHardware, seen, rejectedSameFinderRaw, true) == null) return null
        val info = previewUseCase.get()?.resolutionInfo
        // Known conflicting framing is substantive; missing preview metadata alone is not.
        if (info != null && previewView.width > 0 && previewView.height > 0 &&
            !nativePreviewViewport(info.resolution.width, info.resolution.height,
                info.cropRect.left, info.cropRect.top, info.cropRect.width(), info.cropRect.height(),
                previewView.width, previewView.height, candidate.pre.width, candidate.pre.height, square)) return null
        if (trialReadout(listOf(candidate), candidate.cameraId, selectedHardware, seen,
                mainHardware, ratio, dial.marks, 0, false) == null) return null
        return candidate
    }
    val finderNativeOffer = sameFinderCandidate(opticsObservation, actualZoom, imageCapture, rawRequested && !formatConsent.accepted)
    val manualJpegOnly=finderNativeOffer==null && manualLens!=null && !mismatch && (!checkOptic || fallbackDismissed) && rawRequested && !useNativeOrdinary && effectiveMaxRaw==null &&
        imageCapture?.let{it.outputFormat!=ImageCapture.OUTPUT_FORMAT_RAW_JPEG}==true
    LaunchedEffect(formatConsent,manualJpegOnly,streaming,resumed,reviewing,presetOpen) {
        if(manualJpegOnly && streaming && resumed && !reviewing && !presetOpen)formatConsent.onKnownJpeg()
    }
    val canShoot = cameraCanExpose(
        streaming, resumed, cameraOpen && imageCapture != null && session != null,
        reviewing || checking || presetOpen || issue || dial.pending || mismatch || (automatic && !routeReady) || fallbackPrompt || pendingZoomAfterRebind != null || lens == null || lens.adjusting, busy, film != null, developing,
    )
    fun cancelTimer() {
        scheduled = null
        countdown = 0
    }
    fun take(destination: CameraSaveChoice, singleJpeg: Boolean = false) {
        val capture = imageCapture ?: return
        // Accepted JPEG is scoped to the real, currently selected session; RAW preference
        // remains intact on returning to Auto or choosing another optic.
        val rawRequested = cameraRawRequested(useFront,prefersRaw,quick) && !formatConsent.accepted && !singleJpeg
        if (formatConsent.open) return
        if (MaxRawRuntime.busy.value || inspecting || !canShoot || lens == null || lens.adjusting || destination == CameraSaveChoice.REVIEW) return
        cancelFinderBookmark()
        // A confirmed zoom callback can arrive before the next Compose frame.
        // Recompute optical evidence and the crop from the same shutter-time
        // confirmed control value. Never re-use the displayed session plan's
        // previous digital factor.
        val shutterOptics=actualOpticsWitness()
        val observed=shutterOptics?.observation
        val lensProof=physicalLensProof(selectedHardware,observed)
        // The existing pinned-route contradiction gate must also hold
        // if a camera worker has just disproved it before Compose updates.
        // Unknown metadata and ordinary Auto remain shutter-capable.
        if(lensProof==PhysicalLensProof.CONTRADICTED){
            feedback.say(R.string.camera_compat_optics);return
        }
        // A queued UI frame must not retain a film-spot/AF ticket belonging
        // to another physical module at shutter time.
        applyActualFocus(shutterOptics)
        val filmSpot=if(metering==SpCameraMetering.SPOT_POINT)runCatching{
            val info=requireNotNull(session).cameraInfo
            // PreviewView follows the display, while the capture follows
            // actual device orientation. Both front images are mirrored.
            val turn=info.getSensorRotationDegrees(deviceRotation)-info.getSensorRotationDegrees(displayRotation)
            lens.currentFilmSpot()?.rotated(((if(useFront)-turn else turn)%360+360)%360)
        }.getOrNull()else null
        val shutterMetering=if(metering==SpCameraMetering.SPOT_POINT&&filmSpot==null){
            feedback.say(R.string.camera_compat_meter)
            SpCameraMetering.CENTER_WEIGHTED
        } else metering
        if(nightRawMode&&(!prefersRaw||quick||useFront||flashMode!=ImageCapture.FLASH_MODE_OFF||developing!=0)){
            feedback.say(R.string.camera_night_raw_unavailable);return
        }
        val confirmed = lens.confirmedRatio()
        val physicalUnproven=lensProof==PhysicalLensProof.AWAITING
        // Missing OEM preview metadata is not a reason to refuse a valid
        // ordinary CameraX shutter. Never call the requested optic proven.
        if(physicalUnproven) feedback.say(R.string.camera_compat_optics)
        val automaticNative = sameFinderCandidate(observed, confirmed, capture, rawRequested)
        val nativeExposure = lens.confirmedNativeExposure(observed?.sensorExposureIndex)
            ?: if ((useNativeOrdinary || effectiveMaxRaw != null || automaticNative != null) && (lens.exposure?.index ?: 0) == 0)
                com.argentroom.app.camera.maxraw.NativeExposureIntent.Neutral else null
        val shotOptics=resolveActiveCameraOptics(lensChoices,observed)?.takeIf{
            opticsMatchesConfirmedZoom(observed?.zoomRatio,confirmed)
        }
        val shotObservedRatio=if(boundRawGeometry==null&&shotOptics?.actualFocalMm!=null)
            opticalDigitalCropRatio(confirmed,selectedHardware?.equivalentMm?:mainHardware?.equivalentMm,shotOptics.equivalentMm)else null
        val geometry=boundRawGeometry?:shotOptics?.takeIf{shotObservedRatio!=null}?.rawGeometry()
        val shotPlan = planCameraSession(
            useFront, rawSupported, rawRequested,
            rawBindRefused || capture.outputFormat != ImageCapture.OUTPUT_FORMAT_RAW_JPEG,
            lens.desiredZoom, confirmed, confirmed != null, lens.adjusting, geometry != null,
            observedRawCropRatio = shotObservedRatio,
            opticalRawSupport = shotOptics?.opticalRawSupport,
            automaticLogicalCamera = selectedHardware?.physicalId == null,
        )
        val shutterEvidence=runCatching{
            CameraShutterEvidence(requireNotNull(CapturePlanRoute.read(shotPlan.reason)),rawRequested,quick,
                lens.desiredZoom.takeIf{it.isFinite()&&it in .01f..1000f},confirmed?.takeIf{it.isFinite()&&it in .01f..1000f},
                selectedHardware?.equivalentMm?.takeIf{it in 1..1200},shotOptics?.equivalentMm?.takeIf{it in 1..1200},observed?.focalMm?.takeIf{
                    shotOptics!=null&&it.isFinite()&&it in .01f..10000f
                },effectiveMaxRaw?.let{CaptureExtent.of(it.width,it.height)},
                nativeExposure?.takeIf { it.index != 0 }, strictRaw = false,
                requestedOptic=RequestedOpticReceipt.from(selectedHardware,observed))
        }.getOrNull() // Optional diagnostics must never block ordinary capture.
        val shutterRawOrientation = if(useFront)null else runCatching {
            when(session?.cameraInfo?.getSensorRotationDegrees(deviceRotation)){
                0 -> 1; 90 -> 6; 180 -> 3; 270 -> 8; else -> null
            }
        }.getOrNull()
        // OEM metadata is not trusted to satisfy every geometry constructor.
        // A failed crop proof cannot prevent the bound ordinary shutter, nor
        // can it authorize applying an unknown zoom to a RAW.
        val frozenFraming = runCatching {
            geometry?.takeIf { shotPlan.usesRawDevelop && shotPlan.rawCropRatio != null }?.let {
                CameraRawFraming(requireNotNull(shotPlan.rawCropRatio), it.first, it.second,
                    strictFocalMatch = boundRawGeometry == null || selectedHardware?.physicalId!=null,
                    expectedOrientation = shutterRawOrientation)
            } ?: CameraRawFraming(expectedFocalMm=shotOptics?.actualFocalMm
                ?: observed?.focalMm?.takeIf{lensProof==PhysicalLensProof.CONFIRMED},
                strictFocalMatch=selectedHardware?.physicalId!=null,
                expectedOrientation=shutterRawOrientation)
        }.getOrNull()
        val recipe = cameraSelection(filmId, shutterMetering, exposureEv, square, preset = filmicLc).copy(
            shotSettings = AppSettings.from(app).cameraShotSettings().withOutputPreset(outputPreset).copy(
                shutterEvidence=shutterEvidence,
                filmSpot=filmSpot,
                pixelLimit = outputPixels,
                rawFraming = frozenFraming ?: CameraRawFraming(),
            ),
            checkRawMeter = OnePlusRawMeter.eligible(
                android.os.Build.BRAND, android.os.Build.MODEL, lens.exposure?.index,
                exposureEv, shutterMetering.method, square,
            ),
        )
        // The opt-in Camera2 session captures only its true, independently
        // advertised native RAW size. At digital zoom, a verified main lens
        // is photographed at 1x and the frozen desired field is cropped in
        // scene-linear pixels. Never use this path for another physical lens.
        effectiveMaxRaw?.takeUnless{formatConsent.accepted}?.let { requested ->
            val main = mainHardware
            val focal = main?.actualFocalMm
            val manager = app.getSystemService(android.hardware.camera2.CameraManager::class.java)
            val orientation = if (main != null && manager != null)
                maximumRawExifOrientation(manager, main.physicalId ?: main.logicalId, deviceRotation) else null
            val ratio = confirmed?.takeIf { it.isFinite() && it in 1f..100f }
            val sameMain = main != null && (shotOptics?.id == main.id ||
                (shotOptics == null && observed?.physicalId?.let { it == main.physicalId } != false))
            val eligible = main != null && focal != null && orientation != null && session != null &&
                sameMain && !pinnedPhysicalRaw && ratio != null && !useFront && prefersRaw && !quick &&
                requested in maxCatalog?.choices.orEmpty() &&
                requested.width in 1..32768 && requested.height in 1..32768 && developing == 0 &&
                flashMode == ImageCapture.FLASH_MODE_OFF && nativeExposure != null && shutterEvidence != null
            if (eligible && main != null && focal != null && ratio != null && orientation != null && session != null && shutterEvidence != null) {
                val frozen = recipe.copy(
                    shotSettings = recipe.shotSettings?.copy(
                        rawFraming = CameraRawFraming(ratio,listOf(requested.width to requested.height),focal,
                            strictFocalMatch=true,expectedOrientation=orientation),
                        shutterEvidence=shutterEvidence.copy(plan=CapturePlanRoute.MAX_NATIVE,
                            requestedMaximum=CaptureExtent.of(requested.width,requested.height), strictRaw=true),
                    ),
                    checkRawMeter = false,
                )
                if (MaxRawRuntime.start(app, session, main.logicalId, main.physicalId,
                        focal, requested, orientation, frozen, destination == CameraSaveChoice.APP_ONLY, nativeExposure)) {
                    pendingZoomAfterRebind = ratio
                    pendingExposure = lens.exposure?.ev
                    filmsOpen = false
                    studioTouch.select()
                    return
                }
            }
            feedback.say(R.string.camera_compat_experiment)
        }
        // Prefer a measured crop, then try an addressable native stream.
        // The still is checked independently in the new session.
        if((useNativeOrdinary||automaticNative!=null)&&rawRequested&&session!=null&&confirmed!=null&&shutterEvidence!=null){
            val latestPreview=nativePreview.get()?.takeIf{it.first==nativePreviewEpoch.get()}?.second
            val previewInfo=previewUseCase.get()?.resolutionInfo
            val candidate=automaticNative?:nativeReadoutCandidate(nativeCandidates,shotOptics?.logicalId,
                shotOptics?.physicalId,observed?.focalMm,observed?.logicalCameraId,observed?.physicalId)
            val manager=app.getSystemService(android.hardware.camera2.CameraManager::class.java)
            val source=if(manager!=null&&candidate!=null)runCatching{
                NormalRawCamera.source(manager,manager.getCameraCharacteristics(candidate.cameraId),candidate.physicalId)
            }.getOrNull() else null
            val viewport=if(previewInfo!=null&&candidate!=null)
                nativePreviewViewport(previewInfo.resolution.width,previewInfo.resolution.height,
                    previewInfo.cropRect.left,previewInfo.cropRect.top,previewInfo.cropRect.width(),previewInfo.cropRect.height(),
                    previewView.width,previewView.height,candidate.pre.width,candidate.pre.height,square)
            else false
            val measured=if(viewport&&candidate!=null&&source!=null&&latestPreview!=null)
                runCatching{NormalRawCamera.freeze(candidate,source,latestPreview.session,latestPreview.result,
                    latestPreview.receivedNs,when(deviceRotation){Surface.ROTATION_90->90;Surface.ROTATION_180->180;Surface.ROTATION_270->270;else->0},
                    lens.desiredZoom,confirmed,requirePinnedResult=pinnedPhysicalRaw)}.getOrNull()else null
            val trialCandidates = automaticNative?.let { listOf(it) } ?: nativeCandidates
            val mode = measured ?: trialReadout(trialCandidates, boundFinderSession?.logicalId,
                selectedHardware, observed, mainHardware, confirmed, dial.marks,
                when(deviceRotation){Surface.ROTATION_90->90;Surface.ROTATION_180->180;Surface.ROTATION_270->270;else->0},
                nightRawMode)
            Diag.i("sensor trial night=$nightRawMode measured=${measured!=null} candidate=${mode!=null} " +
                "choices=${nativeCandidates.size} viewport=$viewport zoom=$confirmed ev=${nativeExposure?.index}")
            val automaticRoute = automaticNative?.let {
                sameFinderRawRoute(it, selectedHardware, observed, rejectedSameFinderRaw, true)
            }
            val beforeNotice = MaxRawRuntime.normalNotice.value?.first
            if(mode!=null&&MaxRawRuntime.startNormal(app,session,mode,recipe,destination==CameraSaveChoice.APP_ONLY,
                    flashMode==ImageCapture.FLASH_MODE_OFF,nativeExposure,developing,nightFrames=if(nightRawMode)3 else 0)){
                if(automaticRoute!=null) {
                    sameFinderAttempt=SameFinderRawAttempt(automaticRoute,beforeNotice)
                    Diag.i("same finder native RAW admitted; exact physical route; measured=${measured!=null}")
                }
                pendingZoomAfterRebind=confirmed
                pendingExposure=lens.exposure?.ev
                filmsOpen=false
                studioTouch.select()
                return
            }
            if(nightRawMode){
                // Never take an unrequested single frame or JPEG after a
                // failed night admission; preserve the visibly chosen mode.
                feedback.say(R.string.camera_night_raw_unavailable);return
            }
            if(useNativeOrdinary)feedback.say(R.string.camera_compat_experiment)
            else Diag.i("same finder native RAW unavailable before admission; ordinary JPEG remains")
        }
        // Experimental night is an explicit different capture transaction;
        // never replace it with an unrequested single exposure. For ordinary
        // CameraX, availability and truthful develop-source choice are separate.
        if(nightRawMode){feedback.say(R.string.camera_night_raw_unavailable);return}
        val ordinary=ordinaryCameraShutter(shotPlan, capture.outputFormat==ImageCapture.OUTPUT_FORMAT_RAW_JPEG && frozenFraming!=null,
            rawRequested, selectedHardware?.physicalId!=null)
        if(ordinary.jpegInsteadOfPreferredRaw && !formatConsent.beforeShutter(destination))return

        // Check an explicitly selected same-frame experiment before issuing
        // any shutter. If preflight fails, the still-unstarted ordinary route
        // can be used; a started experimental shutter is never repeated.
        val freshRequest=if(useFreshAuto&&shutterEvidence!=null&&capture.outputFormat==ImageCapture.OUTPUT_FORMAT_RAW_JPEG){
            val live=nativePreview.get()?.takeIf{it.first==nativePreviewEpoch.get()}?.second
            val now=android.os.SystemClock.elapsedRealtimeNanos()
            val reserve=com.argentroom.app.camera.freshraw.freshAutoReserveBytes(
                live?.let{freshProof.ordinaryBudgetSizes(it.session.device.id)}.orEmpty(),
                capture.resolutionInfo?.resolution?.let{it.width to it.height})
            if(reserve==null||live==null||now<live.receivedNs||
                live.result.frameNumber<0L||capture.outputFormat!=ImageCapture.OUTPUT_FORMAT_RAW_JPEG){
                feedback.say(R.string.camera_compat_experiment)
                null
            } else SpCameraIntake.FreshRequest(freshProof,live.session,live.result.frameNumber,reserve)
        }else null
        if (freshRequest == null && ordinary.jpegInsteadOfPreferredRaw) feedback.say(R.string.camera_compat_jpeg)
        val actualRecipe=if(freshRequest!=null)recipe.copy(shotSettings=recipe.shotSettings?.copy(
            shutterEvidence=requireNotNull(shutterEvidence).copy(plan=CapturePlanRoute.FRESH_CAMERA_X,strictRaw=true)))else recipe
        val accepted = SpCameraIntake.take(
            app, capture, actualRecipe, useFront, ordinary.useRawDevelop || freshRequest!=null,
            appOnly = destination == CameraSaveChoice.APP_ONLY,
            shutterRotation = deviceRotation,
            freshRequest=freshRequest,
            finderTrace="generation=${nativePreviewEpoch.get()} requested=${diagnosticOpticId(menuLens?.physicalId?:menuLens?.logicalId)?:"auto"} " +
                "previewDevice=${diagnosticOpticId(observed?.logicalCameraId)} previewChild=${diagnosticOpticId(observed?.physicalId)} " +
                "previewChildResult=${diagnosticOpticId(observed?.physicalOutputResultId)} " +
                finderFrameFacts.summary(nativePreviewEpoch.get(),android.os.SystemClock.elapsedRealtimeNanos()),
        ) {
            attached.get() && !inspecting && resumed && streaming && cameraOpen && !cameraIssue && !lens.adjusting && imageCapture === capture &&
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        if(!accepted&&freshRequest!=null)feedback.say(R.string.camera_fresh_raw_refused)
        if (accepted) {
            filmsOpen = false
            // Press confirmation only. The shutter sound and contact frame
            // use independent exposure and accepted-file signals below.
            studioTouch.select()
        }
    }
    fun shoot() {
        if(formatConsent.open)return
        if (scheduled != null) {
            cancelTimer()
            return
        }
        if (inspecting || !canShoot || lens == null || lens.adjusting || SpCameraIntake.state.value.busy) return
        cancelFinderBookmark()
        val destination = chooseSave()
        if (destination == CameraSaveChoice.REVIEW) return
        if (timer == ShotDelay.NOW) take(destination) else {
            filmsOpen = false
            studioTouch.select()
            scheduled = destination
            countdown = timer.seconds
        }
    }
    val currentTake by rememberUpdatedState<(CameraSaveChoice)->Unit>({ take(it) })
    LaunchedEffect(scheduled, canShoot, lens) {
        val destination = scheduled ?: return@LaunchedEffect
        if (!canShoot || lens == null) {
            cancelTimer()
            return@LaunchedEffect
        }
        // An elapsed-time deadline, not ten delays accumulating UI jank.
        val end = SystemClock.elapsedRealtime() + timer.seconds * 1000L
        while (true) {
            val left = end - SystemClock.elapsedRealtime()
            if (left <= 0L) break
            countdown = ((left + 999L) / 1000).toInt()
            delay((left - (countdown - 1) * 1000L).coerceIn(1L, 1000L))
        }
        if (scheduled == destination) {
            cancelTimer()
            currentTake(destination)
        }
    }
    BackHandler(enabled = latestEditorOwner!=null || presetOpen || reviewing || armed || filmsOpen) {
        if(latestEditorOwner!=null)cancelLatestEditor()
        else if (presetOpen) presetOpen = false
        else if (archiveOpen) archiveOpen = false
        else if (galleryReview != null) galleryReview = null
        else if (reviewing) inspecting = false else if (armed) cancelTimer() else filmsOpen = false
    }

    val sound = remember { runCatching { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }.getOrNull() }
    DisposableEffect(sound) { onDispose { runCatching { sound?.release() } } }
    var since by remember { mutableLongStateOf(drive.serial) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        since = SpCameraIntake.state.value.serial
        cancelTimer()
    }
    val currentEvent = resumed && drive.serial > since
    LaunchedEffect(currentEvent, drive.serial, drive.started) {
        if (currentEvent && drive.started) runCatching { sound?.play(MediaActionSound.SHUTTER_CLICK) }
    }
    LaunchedEffect(currentEvent, drive.serial, drive.phase) {
        if (currentEvent) {
            when (drive.phase) {
                SpDrivePhase.FAILED -> feedback.say(cameraFailureLabel(drive.failure))
                SpDrivePhase.RETAINED -> if(drive.rawUnavailable) feedback.say(R.string.camera_raw_companion_kept)
                SpDrivePhase.QUEUED -> when{
                    drive.rawUnavailable->feedback.say(R.string.camera_raw_fallback_print)
                    reduceMotion&&latest?.phase?.inProgress==true->feedback.say(R.string.camera_drive_contact)
                    else->Unit
                }
                else -> Unit
            }
        }
    }
    val keyFocus = remember { FocusRequester() }
    val keyLatch = remember(session, resumed, streaming, issue, canShoot || armed) { CameraKeyLatch() }
    val accessibility = remember(app) {
        app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    }
    LaunchedEffect(resumed, reviewing) { if (resumed && !reviewing) runCatching { keyFocus.requestFocus() } }
    CameraChromeBoundary(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
            .cameraReleaseKeys(
                keyFocus, keyLatch, (canShoot || armed) && resumed && streaming && !issue,
                accessibilityVolume = { accessibility?.isTouchExplorationEnabled == true },
                onRelease = ::shoot,
            ),
    ) {
        // Presentation-only state lives with the chrome. Actual optical
        // proof, resource ownership, timer cleanup and the shutter's frozen
        // recipe continue to be owned above (the readout below is an estimate).
        val normalActive by MaxRawRuntime.normalActive.collectAsStateWithLifecycle()
        val nightActive by MaxRawRuntime.nightActive.collectAsStateWithLifecycle()
        val nightFusing by MaxRawRuntime.nightFusing.collectAsStateWithLifecycle()
        val unwrapped = remember { FloatArray(1) }
        val wantedRotation = (quarterDegrees(deviceRotation) - quarterDegrees(displayRotation)).toFloat()
        val controlTarget = remember(wantedRotation) {
            val current = unwrapped[0]
            val delta = Math.IEEEremainder((wantedRotation - current).toDouble(), 360.0).toFloat()
            (current + delta).also { unwrapped[0] = it }
        }
        val controlRotation by animateFloatAsState(
            controlTarget,
            animationSpec = if (reduceMotion) tween(0) else SpMotion.easeOut(220),
            label = "controlRotation",
        )

        val active = shots.firstOrNull { it.phase == SpShotPhase.DEVELOPING }
        val currentOptics = activeHardware?.takeIf {
            val metadataZoom = opticsObservation?.zoomRatio
            metadataZoom == null || (actualZoom != null &&
                kotlin.math.abs(metadataZoom - actualZoom) <= maxOf(.025f, actualZoom * .025f))
        }
        val observedRatio = if (boundRawGeometry == null && currentOptics?.actualFocalMm != null)
            opticalDigitalCropRatio(actualZoom, selectedHardware?.equivalentMm?:mainHardware?.equivalentMm, currentOptics.equivalentMm)
        else null
        val observedGeometry = currentOptics?.takeIf { observedRatio != null }?.rawGeometry()
        val fixedRawGeometry = boundRawGeometry ?: observedGeometry
        val sessionPlan = planCameraSession(
            frontCamera = useFront,
            rawSupported = rawSupported,
            prefersRaw = rawRequested,
            rawBindRefused = rawBindRefused,
            requestedRatio = lens?.desiredZoom ?: actualZoom ?: 1f,
            confirmedRatio = actualZoom,
            zoomConfirmed = lens?.zoomConfirmed == true,
            zoomAdjusting = pendingZoomAfterRebind != null || lens?.settingZoom == true || lens?.zoomingGesture == true,
            fixedRawFieldOfView = fixedRawGeometry != null,
            observedRawCropRatio = observedRatio,
            opticalRawSupport = currentOptics?.opticalRawSupport,
            automaticLogicalCamera = selectedHardware?.physicalId == null,
        )
        val rawCandidate = currentOptics?.let {
            nativeReadoutCandidate(nativeCandidates,it.logicalId,it.physicalId,opticsObservation?.focalMm,
                opticsObservation?.logicalCameraId,opticsObservation?.physicalId)
        }?.takeIf {
            selectedPhysicalProof == PhysicalLensProof.NOT_PINNED || selectedPhysicalProof == PhysicalLensProof.CONFIRMED
        } ?: trialReadout(nativeCandidates, boundFinderSession?.logicalId, selectedHardware,
            opticsObservation, mainHardware, actualZoom ?: 1f, dial.marks, 0, nightRawMode)?.lens
        val boundJpeg = imageCapture?.takeIf { it.outputFormat == ImageCapture.OUTPUT_FORMAT_JPEG }
            ?.resolutionInfo?.resolution?.let{RawSize(it.width,it.height)}
        val ordinaryReadout = cameraReadoutOffer(rawRequested,false,false,null,
            sessionPlan.usesRawDevelop,fixedRawGeometry?.first.orEmpty(),sessionPlan.rawCropRatio?:1f,boundJpeg,square)
        val currentReadout = cameraReadoutOffer(rawRequested,useNativeOrdinary||finderNativeOffer!=null,nightRawMode,finderNativeOffer?:rawCandidate,
            sessionPlan.usesRawDevelop,fixedRawGeometry?.first.orEmpty(),sessionPlan.rawCropRatio?:1f,boundJpeg,square)
        var recentRolls by remember { mutableStateOf(emptyList<String>()) }
        // An actual failed ordinary dual-output request can be followed by an
        // explicitly chosen simpler connection, never an automatic second shot.
        val currentFailure=currentEvent&&drive.serial!=dismissedFailureSerial&&drive.phase==SpDrivePhase.FAILED
        val rawPairFallback=currentEvent&&drive.serial!=dismissedFailureSerial&&drive.phase==SpDrivePhase.QUEUED&&drive.rawUnavailable
        val retrySameSession=adjustable&&resumed&&ordinarySession&&
            (rawPairFallback||currentFailure&&drive.failure.retrySameCameraSession())
        val tryBasicNext=adjustable&&resumed&&ordinarySession&&rawRequested&&!basicPreview&&currentFailure&&
            drive.failure.canTryBasicConnection()&&
            imageCapture?.outputFormat==ImageCapture.OUTPUT_FORMAT_RAW_JPEG
        val retryPreference=adjustable&&resumed&&ordinarySession&&rawRequested&&basicPreview
        var reviewTaught by remember { mutableStateOf(false) }
        var reviewHint by remember { mutableStateOf(false) }
        LaunchedEffect(proof?.id, proof?.phase, reviewing) {
            reviewHint = false
            if (reviewing) reviewTaught = true
            if (proof?.phase == SpShotPhase.DONE && !reviewTaught) {
                delay(850)
                reviewHint = true
                delay(3600)
                reviewHint = false
                reviewTaught = true
            }
        }
        var hints by remember { mutableStateOf(false) }
        LaunchedEffect(resumed, streaming) {
            hints = resumed && streaming
            if (hints) { delay(4200); hints = false }
        }
        var acceptedIndex by remember {
            androidx.compose.runtime.mutableLongStateOf(latest?.takeUnless { it.phase == SpShotPhase.RETAIN_FAILED }?.id ?: 0L)
        }
        LaunchedEffect(drive.phase, drive.shotId) {
            if (drive.phase == SpDrivePhase.QUEUED) drive.shotId?.let { acceptedIndex = it }
        }
        CameraBench(
            index = acceptedIndex, square = square, reduce = reduceMotion,
            filmEv = exposureEv.takeIf { resumed && streaming && !issue && !noLens },
            dragging = draggingEv,
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .then(if (reviewing) Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { } else Modifier),
            back = {
                SpRoundGlass {
                    SpChromeButton(
                        stringResource(R.string.spcam_back), SpGlyph.BACK, modifier = Modifier.rotate(controlRotation),
                        onClick = { if(latestEditorOwner!=null)cancelLatestEditor() else if (archiveOpen) archiveOpen = false else if (galleryReview != null) galleryReview = null else if (reviewing) inspecting = false
                            else if (armed) cancelTimer() else if (filmsOpen) filmsOpen = false else onClose() },
                    )
                }
            },
            tools = {
                FlashButton(flashMode, enabled = hasFlash && adjustable, rotation = controlRotation) {
                    flashMode = nextFlash(flashMode)
                    prefs.flash = flashMode
                    studioTouch.select()
                }
                MeteringMenu(
                    metering, enabled = adjustable && pendingZoomAfterRebind == null, rotation = controlRotation,
                    sensor = lens?.exposure, changing = lens?.settingExposure == true,
                    onSensor = { cancelFinderBookmark();lens?.setExposure(it) },
                ) {
                    cancelFinderBookmark()
                    metering = it
                    prefs.metering = it
                }
                CompositionMenu(
                    grid = grid, level = showLevel, enabled = adjustable && lens?.adjusting == false && pendingZoomAfterRebind == null, rotation = controlRotation,
                    onGrid = { cancelFinderBookmark();grid = it; prefs.grid = it; studioTouch.select() },
                    onLevel = { cancelFinderBookmark();showLevel = it; prefs.level = it; studioTouch.select() },
                    raw = if(useFront)null else prefersRaw,
                    frontJpegOnly = useFront,
                    onRaw = {
                        cancelFinderBookmark()
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        quick = false
                        prefersRaw = it
                        prefs.prefersRaw = it
                        if(!it)leaveSensorExperiments()
                        studioTouch.select()
                    },
                    nativeFraming = sessionPlan.usesRawDevelop,
                    nativeRawCandidate = currentReadout.nativeRawSource != null,
                    quick = quick,
                    onQuick = {
                        cancelFinderBookmark()
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        quick = !quick
                        if(quick)leaveSensorExperiments()
                        studioTouch.select()
                    },
                    // A single zoom control switches the logical camera's lenses.
                    monitor = monitor,
                    onMonitor = {
                        cancelFinderBookmark()
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        monitor = !monitor
                        studioTouch.select()
                    },
                    onArchive = { cancelLatestEditor(); archiveOpen = true },
                    liveLook=liveLookWanted,
                    onLiveLook={toggleLiveLook();studioTouch.select()},
                    unknownSdrAssumed=liveLook.unknownSurfaceSerial!=null&&unknownSdrGrant==liveLook.unknownSurfaceSerial,
                    onAssumeUnknownSdr=liveLook.unknownSurfaceSerial?.let{witnessed->
                        {
                            if(liveLookWanted&&lookSurface?.sdr==true&&lookSurface?.serial==witnessed){
                                unknownSdrGrant=if(unknownSdrGrant==witnessed)null else witnessed
                                studioTouch.select()
                            }
                        }
                    },
                )
                SpCamButton(
                    title = stringResource(R.string.finder_settings), glyph = SpCamGlyph.SETTINGS,
                    enabled = adjustable, rotation = controlRotation, selected = outputPreset != null,
                ) {
                    cancelLatestEditor()
                    filmsOpen = false
                    presetOpen = true
                    studioTouch.select()
                }
                CameraTimerButton(timer, adjustable, controlRotation) {
                    timer = timer.next()
                    studioTouch.select()
                }
            },
            status = {
                CameraStatus(
                    drive, developing, active, cameraProgress(active), lens?.exposure, exposureEv, draggingEv, hints,
                    reviewHint = reviewHint,
                    failureLabel = when {
                        opticExhausted -> stringResource(R.string.camera_manual_unavailable)
                        currentFailure&&!basicPreview -> stringResource(cameraFailureLabel(drive.failure))
                        rawPairFallback&&developing==0->stringResource(R.string.camera_raw_fallback_print)
                        else -> null
                    },
                    connectionAction = when{
                        mismatch && !opticExhausted -> R.string.camera_native_optics_failure_details
                        opticExhausted -> R.string.camera_manual_use_auto
                        retrySameSession->R.string.camera_session_reopen
                        tryBasicNext->R.string.camera_compat_try_jpeg
                        retryPreference->R.string.camera_compat_retry_raw
                        else->null
                    },
                    onConnectionAction = when {
                        mismatch && !opticExhausted -> ({formatConsent.dismiss();fallbackDismissed=false;fallbackPrompt=true})
                        opticExhausted -> ({selectHardware(null)})
                        retrySameSession -> ({
                            if(dismissedFailureSerial!=drive.serial && !SpCameraIntake.state.value.busy && !MaxRawRuntime.busy.value){
                                // Same selected hardware, compatibility level and RAW preference. This reopens the finder only.
                                pendingZoomAfterRebind=lens?.confirmedRatio();pendingExposure=lens?.exposure?.ev
                                dismissedFailureSerial=drive.serial;retry++;studioTouch.select()
                            }
                        })
                        tryBasicNext -> ({enterBasicFinder();studioTouch.select()})
                        retryPreference -> ({
                            if(!SpCameraIntake.state.value.busy&&!MaxRawRuntime.busy.value){
                                pendingZoomAfterRebind=zoom?.zoomRatio;pendingExposure=lens?.exposure?.ev
                                basicPreviewRequested=false;dismissedFailureSerial=drive.serial;studioTouch.select()
                            }
                        })
                        else -> null
                    },
                    lensControl = {
                        if (separateCameras.isNotEmpty() || android.os.Build.VERSION.SDK_INT>=28) CameraLensDial(
                            separateCameras, manualLens, adjustable,
                            finder=finderOpticLabel(streaming && !opticExhausted,selectedHardware,opticsObservation,lensChoices),
                            openNative=if(android.os.Build.VERSION.SDK_INT>=28&&!useFront) {{enterNativeOptic(prefersRaw&&!quick);Unit}} else null,
                            openSystem=onSystemCamera, select={ selectHardware(it) },
                        ) else {
                            val note=finderOpticLabel(streaming && !opticExhausted,null,opticsObservation,lensChoices)
                            androidx.compose.material3.Text(liveFinderOpticText(note),
                                style=com.argentroom.app.silverphase.SpDesign.parameter,
                                color=com.argentroom.app.silverphase.SpStyle.primary)
                        }
                    },
                    sourceLabel = when {
                        nativeOwned -> stringResource(R.string.camera_native_optics_wait_owner)
                        maxBusy -> stringResource(if(nightActive){if(nightFusing)R.string.camera_night_raw_fusing else R.string.camera_night_raw_busy} else if(normalActive)R.string.camera_native_raw_busy else R.string.camera_max_raw_busy)
                        !streaming -> "…"
                        basicPreview -> stringResource(R.string.camera_compat_basic_label)
                        sessionPlan.reason == "zoom_unconfirmed" -> "…"
                        selectedPhysicalProof==PhysicalLensProof.AWAITING ||
                            selectedPhysicalProof==PhysicalLensProof.CONTRADICTED ->
                            stringResource(R.string.camera_lens_pending) + " · " + if(rawRequested) stringResource(R.string.camera_compat_jpeg_label) else "JPEG"
                        quick -> stringResource(R.string.cam_quick) + " · JPEG"
                        effectiveMaxRaw != null && effectiveMaxRaw in maxCatalog?.choices.orEmpty() &&
                            currentOptics != null && currentOptics.id == mainHardware?.id && !pinnedPhysicalRaw && prefersRaw && !useFront &&
                            (actualZoom ?: 0f) >= 1f && flashMode == ImageCapture.FLASH_MODE_OFF &&
                            ((lens?.exposure?.index ?: 0) == 0 || opticsObservation?.sensorExposureIndex == lens?.exposure?.index) ->
                                stringResource(R.string.camera_raw_candidate) + " MAX · " +
                                stringResource(R.string.camera_print_candidate_pixels,
                                    estimatedCapturePixelCeiling(maxCatalog?.developExtent(effectiveMaxRaw)?.let { extent ->
                                        cameraCropPixels(extent.width,extent.height,actualZoom ?: 1f,square)
                                    } ?: 0L,outputPixels)?.toDouble()?.div(1_000_000) ?: 0.0)
                        else -> {
                            val format = when {
                                currentReadout.nativeRawSource != null -> stringResource(R.string.camera_native_raw_candidate)
                                rawRequested && nightRawMode -> stringResource(R.string.camera_raw_unavailable)
                                sessionPlan.reason == "linear_raw_crop" -> stringResource(R.string.camera_raw_candidate) + " · " + stringResource(R.string.camera_linear_crop)
                                sessionPlan.usesRawDevelop -> stringResource(R.string.camera_raw_candidate)
                                rawRequested -> stringResource(R.string.camera_compat_jpeg_label)
                                else -> "JPEG"
                            }
                            val source = currentReadout.nativeRawSource
                            val ceiling = if(source!=null)stringResource(R.string.camera_raw_candidate_pre_crop,
                                source.pixels.toDouble()/1_000_000) else
                                estimatedCapturePixelCeiling(currentReadout.estimatedPrintPixels,outputPixels)
                                    ?.let { stringResource(R.string.camera_print_candidate_pixels,it.toDouble()/1_000_000) }
                            if(ceiling!=null)"$format  ·  $ceiling" else format
                        }
                    },
                    onResetSensor = if (adjustable && lens != null && !lens.settingExposure) {
                        { cancelFinderBookmark();lens.setExposure(0) }
                    } else null,
                    onResetFilm = if (adjustable) { { cancelFinderBookmark();exposureEv = 0f } } else null,
                    onReturnOrdinary = if(adjustable&&(nativeRawMode||freshRawMode||nightRawMode||selectedMaxRaw!=null)) ({
                        // The active native/fresh preview may rebind. Keep the
                        // current acknowledged finder controls, then return to
                        // the ordinary path without taking another exposure.
                        if(nativeRawMode||freshRawMode||nightRawMode){
                            pendingZoomAfterRebind=zoom?.zoomRatio
                            pendingExposure=lens?.exposure?.ev
                        }
                        leaveSensorExperiments()
                        studioTouch.select()
                    })else null,
                )
            },
            finder = { landscape ->
                CameraFinder(
                    landscape, noLens, issue, streaming, lens,
                    inputEnabled = adjustable && (lens != null || canContinue) && !issue,
                    grid, showLevel && resumed, controlRotation, reduceMotion, exposureEv,
                    onEv = { cancelFinderBookmark();exposureEv = it },
                    onInteraction = ::cancelFinderBookmark,
                    onDragging = { if(it)cancelFinderBookmark();draggingEv = it },
                    gestureOwner = gestureOwner, onPinchEnd = ::endZoom,
                    switching = dial.switching || (presented && !streaming),
                    onZoom = { factor, pinch ->
                        cancelFinderBookmark()
                        val z = zoom
                        if (globalRange != null) {
                            dial.begin()
                            val current = dial.target ?: ((z?.zoomRatio ?: 1f) * dial.scale)
                            dial.move(pinch.step(current, factor, globalRange.start, globalRange.endInclusive),
                                lens, finderRange)
                        } else if (z != null && finderRange != null && z.zoomRatio in finderRange && finderRange.endInclusive > finderRange.start)
                            lens?.previewPinch(pinch.step(z.zoomRatio, factor, finderRange.start, finderRange.endInclusive))
                    },
                    onBounds = { finder = it },
                    onRetry = { recoverFinder(true) },
                    countdown = countdown,
                    onCancel = { cancelTimer() },
                    curtain = if (currentEvent && drive.started) drive.serial else null,
                    square = square, spotMeter=metering==SpCameraMetering.SPOT_POINT,
                    approximateLook=liveLookStatus==CameraLiveLookStatus.ACTIVE,
                    assumedLook=liveLookStatus==CameraLiveLookStatus.ASSUMED_ACTIVE,preview = preview,
                    instruments = {
                        // The same labelled switch is visible in every
                        // state; requested/available/actually attached are
                        // distinct. This is an overlay on the live finder,
                        // never a condition that disables the shutter.
                        val lookLabel=stringResource(when(liveLookStatus){
                            CameraLiveLookStatus.OFF -> R.string.camera_live_look_off
                            CameraLiveLookStatus.ACTIVE -> R.string.camera_live_look_active
                            CameraLiveLookStatus.ASSUMED_ACTIVE -> R.string.camera_live_look_assumed_active
                            CameraLiveLookStatus.PREPARING -> R.string.camera_live_look_preparing
                            CameraLiveLookStatus.ORIGINAL -> R.string.camera_live_look_original
                        })
                        val lookAction=stringResource(R.string.camera_live_look_toggle)
                        Box(Modifier.align(Alignment.TopStart).padding(8.dp)
                            .widthIn(max=176.dp).sizeIn(minHeight=44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled=adjustable&&resumed,role=Role.Button){
                                toggleLiveLook();studioTouch.select()
                            }
                            .semantics{contentDescription=lookAction;stateDescription=lookLabel},
                            contentAlignment=Alignment.CenterStart){
                            androidx.compose.material3.Text(lookLabel,
                                modifier=Modifier.background(SpStyle.ink.copy(alpha=.82f),RoundedCornerShape(8.dp))
                                    .padding(horizontal=8.dp,vertical=5.dp),
                                color=SpStyle.primary,style=SpDesign.caption,maxLines=2)
                        }
                        if (monitor && streaming && resumed && !busy && !reviewing && !armed) {
                            CameraMonitor(
                                app, samples,
                                if (filmsOpen && developing == 0 && film != null && !draggingEv&&
                                    metering!=SpCameraMetering.SPOT_POINT)
                                    cameraSelection(filmId, metering, exposureEv, square, filmicLc) else null,
                                meterRefused,
                            )
                        }
                    },
                )
            },
            optics = {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpRoundGlass {
                        SpCamButton(
                            title = stringResource(if (useFront) R.string.spcam_flip_to_back else R.string.spcam_flip_to_front),
                            glyph = SpCamGlyph.FLIP,
                            enabled = hasFront && hasBack && adjustable && camera != null,
                            rotation = controlRotation,
                        ) {
                            cancelFinderBookmark()
                            pendingZoomAfterRebind = null
                            pendingExposure = null
                            lensChoice = null
                            wantFront = !useFront
                            leaveSensorExperiments()
                            prefs.front = wantFront
                            studioTouch.select()
                        }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val z = zoom
                        val bounds = globalRange ?: finderRange
                        val reported = if (dial.switching) dial.target else z?.zoomRatio?.times(dial.scale)
                        androidx.compose.runtime.key(gestureOwner ?: lens) {
                            if (reported != null && bounds != null) CameraZoomRing(
                                low = bounds.start, high = bounds.endInclusive,
                                ratio = reported.coerceIn(bounds.start, bounds.endInclusive),
                                enabled = adjustable && (routeReady || canContinue) && (!dial.switching || canContinue),
                                rotation = controlRotation, reduceMotion = reduceMotion,
                                onTick = { studioTouch.select() },
                                showLiveReadout = !filmsOpen,
                                pendingRatio = dial.target ?: lens?.takeIf { it.settingZoom }?.desiredZoom?.times(dial.scale),
                                physicalAnchors=opticAnchors,pinned=manualLens,
                                reportedModule=currentOptics?.takeIf{opticsObservation?.physicalId!=null},
                                onSelectOptic=::selectStop,
                                onDragCancel = { endZoom(true) },
                                onDraggingChange = {
                                    if (it) {
                                        cancelFinderBookmark()
                                        if (globalRange != null) dial.begin()
                                        lens?.setZoomDragging(true)
                                    } else endZoom(false)
                                },
                                onZoom = {
                                    cancelFinderBookmark()
                                    if (globalRange != null && dial.dragging) dial.move(it,lens,finderRange)
                                    else if (globalRange != null) dial.select(it)
                                    else lens?.gestureZoom(it)
                                },
                            )
                        }
                    }
                    FrameMask(square, adjustable, controlRotation, reduceMotion) {
                        square = !square
                        prefs.square = square
                        feedback.say(if (square) R.string.camera_drive_square_hint else R.string.camera_drive_full_hint)
                        studioTouch.select()
                    }
                }
            },
            strip = {
                AnimatedVisibility(
                    visible = filmsOpen,
                    enter = if (reduceMotion) fadeIn(tween(0)) else expandVertically(SpMotion.smooth028()) + fadeIn(SpMotion.smooth028()),
                    exit = if (reduceMotion) fadeOut(tween(0)) else shrinkVertically(SpMotion.smooth028()) + fadeOut(SpMotion.smooth028()),
                ) {
                    FilmStrip(
                        films, filmId, filmicLc = filmicLc, enabled = adjustable,
                        favorites = book.favorites, recent = recentRolls,
                        onLook = {
                            if (adjustable) {
                                filmicLc = true
                                filmId = LcPreset.BASE
                                prefs.loaded(LcPreset.CARD)
                                studioTouch.select()
                            }
                        },
                    ) { stock ->
                        if (adjustable) {
                            filmicLc = false
                            filmId = stock.id
                            prefs.loaded(stock.id)
                            studioTouch.select()
                        }
                    }
                }
            },
            latest = {
                LatestShot(
                    shot = reviewShot, hasPrevious = editorTarget!=null&&reviewShot==null,
                    waiting = developing, progress = cameraProgress(active?.takeIf { it.id == reviewShot?.id }),
                    awaitingEditor=waitingLatestEditor, rotation = controlRotation, reduceMotion = reduceMotion,
                    modifier = Modifier.onGloballyPositioned { thumb = it.boundsInRoot() },
                    onInspect = if (editorTarget!=null && !reviewing) {
                        { reviewLatestOriginal() }
                    } else null,
                    onClick = { if(waitingLatestEditor)cancelLatestEditor()else openLatestEditor() },
                )
            },
            shutter = { Shutter(canShoot || armed, busy, countdown, reduceMotion, ::shoot) },
            film = {
                FilmButton(
                    stock = film, filmicLc = filmicLc,
                    open = filmsOpen, enabled = films.isNotEmpty() && adjustable, rotation = controlRotation,
                ) {
                    // Do not reorder an open shelf out from under a finger.
                    if (!filmsOpen) {
                        cancelLatestEditor()
                        recentRolls = prefs.recentLoads
                    }
                    filmsOpen = !filmsOpen
                }
            },
        )

        if(fallbackPrompt && checkOptic && adjustable) OpticRecoveryDialog(
            native={fallbackDismissed=true;formatConsent.dismiss();enterNativeOptic(rawRequested);Unit},
            system={fallbackDismissed=true;onSystemCamera()},
            dismiss={fallbackDismissed=true},
        )
        if(formatConsent.open && !fallbackPrompt)ManualOpticFormatDialog(
            onJpeg={
                val single = manualLens == null
                val armedDestination = formatConsent.chooseJpeg(rememberForSession = !single)
                if (armedDestination != null) take(armedDestination, singleJpeg = single)
            },
            onKeepRaw=formatConsent::dismiss,
            onNative=if(android.os.Build.VERSION.SDK_INT>=28&&!useFront){{formatConsent.dismiss();enterNativeOptic(true);Unit}}else null)
        if (presetOpen) {
            var outputSetups by remember { mutableStateOf(prefs.outputSetups) }
            CameraOutputDialog(outputPreset, outputPixels, ordinaryReadout.estimatedPrintPixels,
                if(offerMaximum)maxCatalog?.maximum?.maxOfOrNull { it.pixels }?.takeIf {
                    it > (maxCatalog?.ordinary?.maxOfOrNull { size -> size.pixels } ?: 0L)
                }else null,
                maxRawChoices = if(offerMaximum)maxCatalog?.choices.orEmpty() else emptyList(),
                maxRawActiveExtents = if(offerMaximum)maxCatalog?.let { catalog ->
                    catalog.choices.mapNotNull { size -> catalog.developExtent(size)?.let { size to it } }.toMap()
                }.orEmpty() else emptyMap(),
                // Menu suggestions require a live same-module witness, not a focal-length guess,
                // a JPEG companion, or the weaker default that keeps experiments discoverable.
                confirmedReadoutShortcutZoom = sessionPlan.rawCropRatio?.takeIf {
                    rawRequested && offerMaximum && ordinarySession && finderNativeOffer == null &&
                        !formatConsent.accepted && !fallbackPrompt &&
                        imageCapture?.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG &&
                        mainHardware != null && focusMount?.id == mainHardware.id &&
                        currentOptics?.id == mainHardware.id && observedMaximumOptic?.id == mainHardware.id &&
                        actualZoom == it && opticsObservation?.focalMm?.let { live ->
                            mainHardware.actualFocalMm?.let { default -> kotlin.math.abs(live-default) < .05f }
                        } == true
                },
                maxRawUnavailableReason = if(offerMaximum)maxCatalog?.reason else null,
                maxRawMixedChoices = if(offerMaximum)maxCatalog?.mixed?.keys.orEmpty() else emptySet(),
                maxOffRoute=rawRequested&&!maximumForRoute&&maxCatalog?.choices?.isNotEmpty()==true,
                selectedMaxRaw = effectiveMaxRaw,
                rawCropFactor = if (currentOptics?.id == mainHardware?.id) (actualZoom ?: 1f).coerceIn(1f,100f) else 1f,
                squareCapture = square,
                onMaxRawChange = if(offerMaximum) { size -> selectedMaxRaw = size } else null,
                nativeRawMode=nativeRawMode,
                nativeReadout = rawCandidate,
                nativeReadoutForced = false,
                nativeReadoutEnabled = !useFront,
                freshRawMode=freshRawMode,
                nightRawMode=nightRawMode,
                suggestNight=remember(imageCapture){
                    flashMode==ImageCapture.FLASH_MODE_OFF &&
                        finderFrameFacts.suggestNight(nativePreviewEpoch.get(),android.os.SystemClock.elapsedRealtimeNanos())
                },
                onNightRawModeChange=if(!useFront&&android.os.Build.VERSION.SDK_INT>=28&&
                    (nightRawMode||nativeCandidates.any{it.size.pixels<=20_000_000L&&it.size.width%2==0&&it.size.height%2==0})){ enabled->
                    pendingZoomAfterRebind=zoom?.zoomRatio?:1f;pendingExposure=lens?.exposure?.ev
                    nightRawMode=enabled
                    if(enabled){nativeRawMode=false;freshRawMode=false;selectedMaxRaw=null}
                }else null,
                onFreshRawModeChange=if(!useFront&&selectedHardware==null&&android.os.Build.VERSION.SDK_INT>=26){enabled->
                    pendingZoomAfterRebind=zoom?.zoomRatio?:1f
                    pendingExposure=lens?.exposure?.ev
                    freshRawMode=enabled
                    if(enabled){nativeRawMode=false;nightRawMode=false}
                }else null,
                onNativeRawModeChange=if(!useFront&&android.os.Build.VERSION.SDK_INT>=28){ enabled->
                    pendingZoomAfterRebind=zoom?.zoomRatio?:1f
                    pendingExposure=lens?.exposure?.ev
                    nativeRawMode=enabled
                    if(enabled){freshRawMode=false;nightRawMode=false}
                    // An explicit physical lens remains selected whether or
                    // not the separate native RAW adapter is enabled.
                }else null,
                boundResolution = if(rawRequested)null else imageCapture?.takeIf{
                    it.outputFormat==ImageCapture.OUTPUT_FORMAT_JPEG}?.resolutionInfo?.resolution,
                finder = FinderPreferences(useFront, prefersRaw, quick, flashMode.takeIf { hasFlash },
                    timer, metering, grid, showLevel, square, monitor, liveLookWanted,
                    liveLook.unknownSurfaceSerial?.let { unknownSdrGrant == it }),
                onFinder = { next ->
                    if (next.raw != prefersRaw || next.quick != quick || next.monitor != monitor) {
                        cancelFinderBookmark()
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                    }
                    if (!useFront && prefersRaw != next.raw) { prefersRaw=next.raw; prefs.prefersRaw=next.raw }
                    quick=next.quick
                    next.flash?.takeIf { it!=flashMode }?.let { flashMode=it; prefs.flash=it }
                    timer=next.timer
                    if (metering != next.metering) { metering=next.metering; prefs.metering=next.metering }
                    if (grid != next.grid) { grid=next.grid; prefs.grid=next.grid }
                    if (showLevel != next.level) { showLevel=next.level; prefs.level=next.level }
                    if (square != next.square) { square=next.square; prefs.square=next.square }
                    monitor=next.monitor
                    if (next.preview != liveLookWanted) toggleLiveLook()
                    if (next.assumeSdr != true) unknownSdrGrant=null
                    else if (liveLookWanted && lookSurface?.sdr == true &&
                        lookSurface?.serial == liveLook.unknownSurfaceSerial) unknownSdrGrant=liveLook.unknownSurfaceSerial
                },
                savedSetups = outputSetups,
                onSavedSetupsChange = { next -> prefs.outputSetups = next; outputSetups = next; studioTouch.select() },
                onDismiss = { presetOpen = false }) { chosen, pixels ->
                prefs.outputPreset = chosen
                outputPreset = chosen
                if (outputPixels != pixels) {
                    val actual=when(imageCapture?.outputFormat){
                        ImageCapture.OUTPUT_FORMAT_RAW_JPEG->CameraCaptureFormat.RAW_JPEG
                        ImageCapture.OUTPUT_FORMAT_JPEG->CameraCaptureFormat.JPEG
                        else->null
                    }
                    val rebind=outputCapNeedsCameraRebind(actual,basicPreview,compatibleOptic)
                    Diag.i("camera output cap $outputPixels->$pixels actual=$actual rebind=$rebind")
                    prefs.pixelLimit = pixels
                    outputPixels = pixels
                    if(rebind){
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        captureSizeRevision++
                    }
                    // A later real format/optic/experiment change still
                    // builds from the current outputPixels; never cache an
                    // obsolete JPEG target or alter the frozen next recipe.
                }
                presetOpen = false
                studioTouch.select()
            }
        }
        val picture = latest?.latent
        val eligible = spShowContact(drive, since, latest?.id, resumed, reduceMotion) &&
            latest?.phase != SpShotPhase.RETAIN_FAILED
        CaptureContact(
            drive.serial, picture, finder.translate(-origin), thumb.translate(-origin), Modifier.fillMaxSize(),
            eligible = eligible, suppressed = reduceMotion || reviewing || filmsOpen,
        )
        if (inspecting && proof != null) {
            CameraLightbox(
                proof, reduceMotion, onClose = { inspecting = false },
                onEditOriginal = edit@{ reviewed ->
                    if (!inspecting || !resumed || !attached.get() || scheduled != null ||
                        SpCameraIntake.state.value.busy || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) return@edit
                    val current=resolveCameraEditorTarget(CameraReviewAttempts.current.value,SpCameraDevelop.shots.value,previousOriginal)?.shot
                    val original = reviewed.reviewOriginalIfCurrent(current)
                        ?: return@edit
                    inspecting = false
                    studioTouch.select()
                    explicitEditOriginal(original)
                },
            )
        }
        galleryReview?.let { review ->
            CameraGalleryReviewDialog(review, onClose = { galleryReview = null },
                onEdit = { explicitEditOriginal(it) },
                onArchive = { galleryReview = null; archiveOpen = true })
        }
        if (archiveOpen) {
            CameraOriginalArchiveDialog(onClose = { archiveOpen = false },
                onOpenInEditor = { explicitEditOriginal(it) },
                onOpenRoll={uri,entries->explicitEditOriginal(uri,entries)})
        }
        if(waitingLatestEditor&&!reviewing&&!presetOpen&&!filmsOpen){
            CameraEditorWaitNotice(modifier=Modifier.align(Alignment.Center).padding(12.dp).rotate(controlRotation),
                onCancel=::cancelLatestEditor)
        }
        CameraFeedbackLayer(
            feedback, shots, controlRotation, reduceMotion, Modifier.align(Alignment.Center),
            reviewedId = proof?.id?.takeIf { inspecting },
        )
    }
}

/** The key node has to precede the focus target. A TalkBack shortcut or
 * modifier chord must not steal the device's normal volume controls. */
internal fun Modifier.cameraReleaseKeys(
    focus: FocusRequester,
    latch: CameraKeyLatch,
    ready: Boolean,
    accessibilityVolume: () -> Boolean,
    onRelease: () -> Unit,
): Modifier = onPreviewKeyEvent { event ->
    val native = event.nativeKeyEvent
    val camera = native.keyCode == android.view.KeyEvent.KEYCODE_CAMERA
    when (native.keyCode) {
        android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
        android.view.KeyEvent.KEYCODE_VOLUME_UP,
        android.view.KeyEvent.KEYCODE_CAMERA,
        -> {
            val allowed = ready && (camera || !accessibilityVolume()) &&
                !native.isAltPressed && !native.isCtrlPressed && !native.isMetaPressed &&
                !native.isShiftPressed && !native.isSymPressed
            val result = latch.accept(
                native.keyCode, event.type == KeyEventType.KeyDown, native.repeatCount > 0,
                native.isCanceled || event.type != KeyEventType.KeyUp, allowed,
            )
            if (result == HardwareRelease.SHOOT) onRelease()
            result != HardwareRelease.SYSTEM
        }
        else -> false
    }
}.focusRequester(focus).focusable()

/** Resolve before the shutter hand-off. Queued captures made with earlier
 * releases still honour their original stock, rather than being rebased on load. */
internal fun cameraSelection(
    film: String, metering: SpCameraMetering, exposureEv: Float, square: Boolean, preset: Boolean,
) = SpCameraRecipe(if (preset) LcPreset.BASE else film, metering, exposureEv, square, preset)

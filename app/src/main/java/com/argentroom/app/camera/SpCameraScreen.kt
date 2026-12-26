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
 * The finder remains a live unfiltered preview. An optional separate analysis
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
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.look.LcPreset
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
import kotlinx.coroutines.launch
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
    onOpenInEditor: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    previousOriginal: Uri? = null,
) {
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
            else -> SpCameraContent(
                prefs = prefs, onClose = onClose, onOpenInEditor = onOpenInEditor,
                previousOriginal = previousOriginal,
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
    onOpenInEditor: (Uri) -> Unit,
    previousOriginal: Uri?,
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val view = LocalView.current
    val studioTouch = rememberSpHaptics()
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val attached = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { attached.set(false) } }
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }
    val reduceMotion = LocalSpReduceMotion.current

    // --- persisted choices -------------------------------------------------------------------
    // A direct camera open can be the first catalog access of the process.
    // Start the finder without waiting for the asset read + JSON parse. A
    // blank bank cannot enable the shutter or overwrite the preferred film.
    val book by produceState(CameraRollBook(), app) {
        value = withContext(ProcessDispatchers.io) { CameraRollBook.load(app) }
    }
    val films = book.films
    var filmId by remember(films) {
        mutableStateOf(if (films.isEmpty()) "" else initialFilm(prefs, AppSettings.from(app).defaultFilmProfile, films))
    }
    var flashMode by remember { mutableIntStateOf(prefs.flash) }
    var grid by remember { mutableStateOf(prefs.grid) }
    var showLevel by remember { mutableStateOf(prefs.level) }
    var square by remember { mutableStateOf(prefs.square) }
    // Deliberately not a global or saved preference. New sessions start clean.
    var filmicLc by remember { mutableStateOf(false) }
    var metering by remember { mutableStateOf(prefs.metering) }
    var wantFront by remember { mutableStateOf(prefs.front) }
    var prefersRaw by remember { mutableStateOf(prefs.prefersRaw) }
    // Session-only. Preserve the photographer's normal format across restarts.
    var quick by remember { mutableStateOf(false) }
    var exposureEv by remember { mutableFloatStateOf(0f) }
    var outputPreset by remember { mutableStateOf(prefs.outputPreset) }
    var presetOpen by remember { mutableStateOf(false) }
    var outputPixels by remember { mutableStateOf(prefs.pixelLimit) }
    var lensChoice by remember { mutableStateOf<CameraHardwareLens?>(null) }
    var lensExplicitlyChosen by remember { mutableStateOf(false) }
    var lensRefused by remember { mutableStateOf(false) }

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
    var retry by remember { mutableIntStateOf(0) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cameraIssue by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        // Only report a failure here; the bind below owns clearing the issue.
        val result = runCatching { awaitCameraProvider(app) }
        result.onSuccess { provider = it }.onFailure { cameraIssue = true }
    }
    val hasBack = remember(provider) { provider?.let { p -> runCatching { p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false) } ?: false }
    val hasFront = remember(provider) { provider?.let { p -> runCatching { p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false) } ?: false }
    val noLens = provider != null && !hasBack && !hasFront
    val useFront = (wantFront && hasFront) || (!hasBack && hasFront)

    val hardwareLenses by produceState<List<CameraHardwareLens>?>(null, provider) {
        value = null
        val p = provider ?: return@produceState
        value = withContext(ProcessDispatchers.io) {
            runCatching { cameraHardwareCatalog(app, p) }.getOrDefault(emptyList())
        }
    }
    val lensChoices = hardwareLenses.orEmpty().filter { it.front == useFront }
    val selectedHardware = lensChoice?.takeIf { it.front == useFront && it in lensChoices }
        ?: lensChoices.singleOrNull { it.mainMatch && prefersRaw && !useFront && !lensExplicitlyChosen && !quick }
    var fixedRawGeometry by remember { mutableStateOf<Pair<List<Pair<Int, Int>>, Float?>?>(null) }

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
    val displayRotation = view.display?.rotation ?: Surface.ROTATION_0
    var deviceRotation by remember(view) { mutableIntStateOf(displayRotation) }

    var monitor by remember { mutableStateOf(false) }
    var meterRefused by remember { mutableStateOf(false) }
    val samples = remember(provider, useFront, selectedHardware, outputPixels, lifecycleOwner, retry, prefersRaw, quick, monitor) {
        mutableStateOf<MeterSample?>(null)
    }
    DisposableEffect(provider, hardwareLenses, useFront, selectedHardware, outputPixels, lifecycleOwner, retry, prefersRaw, quick, monitor) {
        val prov = provider
        if (prov == null || noLens || hardwareLenses == null) return@DisposableEffect onDispose { }
        val explicitSelector = runCatching { selectedHardware?.selector() }.getOrNull()
        if (selectedHardware != null && explicitSelector == null) {
            lensRefused = true
            lensExplicitlyChosen = true
            lensChoice = null
            return@DisposableEffect onDispose { }
        }
        val selector = explicitSelector
            ?: if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        fixedRawGeometry = cameraFixedRawGeometry(app, prov, selector, selectedHardware)
        val fourThree = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(fourThree).build())
            .build()
        preview.setSurfaceProvider(previewView.surfaceProvider)
        // RAW uses the largest *normal* stream the CameraX session can bind. High-res
        // normal-map selection is NOT Camera2 maximum-resolution sensor pixel mode.
        // JPEG uses quality mode with a real resolution request (Quick is latency-first).
        val targetSize = when (outputPixels) {
            CameraPixelLimit.MP12 -> Size(4000, 3000)
            CameraPixelLimit.MP24 -> Size(5656, 4242)
            CameraPixelLimit.MP48 -> Size(8000, 6000)
            CameraPixelLimit.MAX -> null
        }
        fun buildCapture(raw: Boolean): ImageCapture = ImageCapture.Builder()
            .setCaptureMode(
                if (quick && !raw) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
            )
            .setFlashMode(flashMode)
            .setTargetRotation(deviceRotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(fourThree)
                    .setAllowedResolutionMode(if (raw || !quick)
                        ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                        else ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION)
                    .setResolutionStrategy(
                        if (raw || targetSize == null) ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
                        else ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .apply { if (raw) setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG) }
            .build()
        // RAW+JPEG only on the back camera (Silverphase: no RAW for the front/portrait capture).
        val rawCapable = !useFront && runCatching {
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG in
                ImageCapture.getImageCaptureCapabilities(prov.getCameraInfo(selector)).supportedOutputFormats
        }.getOrDefault(false)
        rawSupported = rawCapable
        var bindRefused = false
        var analysis: androidx.camera.core.ImageAnalysis? = null
        meterRefused = false
        fun bind(c: ImageCapture): Result<Camera> {
            // Optional analysis must never downgrade RAW or prevent capture.
            if (monitor && !meterRefused) {
                val result = runCatching {
                    val meter = meterStream(useFront) { samples.value = it }
                    analysis = meter
                    prov.bindToLifecycle(lifecycleOwner, selector, preview, c, meter)
                }
                if (result.isSuccess) return result
                analysis?.let { it.clearAnalyzer(); runCatching { prov.unbind(it) } }
                analysis = null
                meterRefused = true
                runCatching { prov.unbind(preview, c) }
                Diag.w("camera meter stream refused; preserving capture format")
            }
            return runCatching { prov.bindToLifecycle(lifecycleOwner, selector, preview, c) }
        }
        val primary = runCatching { buildCapture(rawCapable && prefersRaw && !quick) }.getOrNull()
        val fallback = if (primary == null && rawCapable && prefersRaw && !quick) {
            bindRefused = true
            runCatching { buildCapture(false) }.getOrNull()
        } else null
        var capture = primary ?: fallback ?: run {
            cameraIssue = true
            return@DisposableEffect onDispose { }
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
                return@DisposableEffect onDispose { }
            }
            bound = bind(capture)
        }
        rawBindRefused = bindRefused
        val cam = bound.getOrNull()
        if (cam != null) {
            val prevRes = preview.resolutionInfo?.resolution
            val capRes = capture.resolutionInfo?.resolution
            Diag.i(
                "camera bound front=$useFront format=${if (capture.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) "RAW_JPEG" else "JPEG"} " +
                    "preview=${prevRes?.width}x${prevRes?.height} capture=${capRes?.width}x${capRes?.height} " +
                    "lens=${selectedHardware?.id ?: "auto"} ordinaryRaw=${fixedRawGeometry?.first} " +
                    "maxModeRaw=${selectedHardware?.maximumModeRaw}",
            )
        }
        camera = cam
        imageCapture = if (cam != null) capture else null
        cameraIssue = cam == null
        if (cam == null && selectedHardware != null) {
            lensRefused = true
            lensExplicitlyChosen = true
            lensChoice = null
        }
        val stateObserver = Observer<CameraState> { st ->
            cameraOpen = st.type == CameraState.Type.OPEN
            cameraIssue = st.error?.type == CameraState.ErrorType.CRITICAL
        }
        val zoomObserver = Observer<ZoomState> { zoom = it }
        val streamObserver = Observer<PreviewView.StreamState> { streaming = it == PreviewView.StreamState.STREAMING }
        cam?.cameraInfo?.cameraState?.observe(lifecycleOwner, stateObserver)
        cam?.cameraInfo?.zoomState?.observe(lifecycleOwner, zoomObserver)
        previewView.previewStreamState.observe(lifecycleOwner, streamObserver)
        onDispose {
            cam?.cameraInfo?.cameraState?.removeObserver(stateObserver)
            cam?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
            previewView.previewStreamState.removeObserver(streamObserver)
            analysis?.let { it.clearAnalyzer(); runCatching { prov.unbind(it) } }
            runCatching { prov.unbind(preview, capture) }
            camera = null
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

    // --- shots -------------------------------------------------------------------------------
    val shots by SpCameraDevelop.shots.collectAsStateWithLifecycle()
    val latest = shots.lastOrNull()
    val active = shots.firstOrNull { it.phase == SpShotPhase.DEVELOPING }
    val developing = shots.count { it.phase.inProgress }
    val drive by SpCameraIntake.state.collectAsStateWithLifecycle()
    val feedback = remember { CameraFeedback() }
    val chooseSave = rememberCameraSaveChoice()
    val navigation = rememberCoroutineScope()
    val currentOpen by rememberUpdatedState(onOpenInEditor)
    var checking by remember { mutableStateOf(false) }
    fun openTemporary(shot: SpCameraShot) {
        if (checking) return
        checking = true
        navigation.launch {
            try {
                val readable = SpCameraStorage.canOpenOriginal(app, shot.original)
                if (resumed && attached.get() && SpCameraDevelop.shots.value.lastOrNull()?.id == shot.id) {
                    if (readable) currentOpen(shot.original)
                    else feedback.say(R.string.camera_drive_temp_unavailable)
                }
            } finally {
                checking = false
            }
        }
    }
    val preview = remember(previewView) {
        movableContentOf { AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize()) }
    }
    val session = camera
    val lens = remember(session, imageCapture, streaming, resumed) {
        if (session != null && streaming && resumed) CameraLens(session, previewView) else null
    }
    DisposableEffect(lens) { onDispose { lens?.close() } }
    LaunchedEffect(lens, zoom?.zoomRatio) {
        lens?.observeZoom(zoom?.zoomRatio)
    }
    // Restore preserved zoom ratio after a format rebind (e.g. toggling RAW+JPEG <-> JPEG)
    // once the new camera session is open and reports its real zoom bounds.
    LaunchedEffect(lens, cameraOpen, zoom?.minZoomRatio, zoom?.maxZoomRatio) {
        val wanted = pendingZoomAfterRebind ?: return@LaunchedEffect
        val activeLens = lens ?: return@LaunchedEffect
        val range = zoom ?: return@LaunchedEffect
        if (!cameraOpen) return@LaunchedEffect
        pendingZoomAfterRebind = null
        val wantedEv = pendingExposure
        pendingExposure = null
        val sensor = activeLens.exposure
        if (sensor != null && wantedEv != null) {
            activeLens.setExposure((wantedEv / sensor.step).roundToInt().coerceIn(sensor.first, sensor.last))
        }
        val clamped = wanted.coerceIn(range.minZoomRatio, range.maxZoomRatio)
        if (clamped != range.zoomRatio) activeLens.zoom(clamped)
    }
    val sessionPlan = planCameraSession(
        frontCamera = useFront,
        rawSupported = rawSupported,
        prefersRaw = prefersRaw && !quick,
        rawBindRefused = rawBindRefused,
        requestedRatio = lens?.desiredZoom ?: zoom?.zoomRatio ?: 1f,
        confirmedRatio = zoom?.zoomRatio,
        zoomConfirmed = lens?.zoomConfirmed == true,
        zoomAdjusting = pendingZoomAfterRebind != null || lens?.settingZoom == true || lens?.zoomingGesture == true,
        fixedRawFieldOfView = fixedRawGeometry != null,
    )
    LaunchedEffect(lensRefused) {
        if (lensRefused) { feedback.say(R.string.camera_lens_refused); lensRefused = false }
    }
    val advertisedPixels = remember(selectedHardware, sessionPlan.usesRawDevelop, fixedRawGeometry,
        imageCapture, zoom?.zoomRatio) {
        val boundSize = imageCapture?.resolutionInfo?.resolution
        // Auto logical lens may switch; don't advertise an unrelated lens's
        // maximum. This is a ceiling choice based on actual bound/advertised
        // route, not a guarantee of the DNG or JPEG's real detail.
        val sourcePixels = if (sessionPlan.usesRawDevelop)
            fixedRawGeometry?.first?.maxOfOrNull { it.first.toLong() * it.second }
                ?: boundSize?.let { it.width.toLong() * it.height } ?: 0L
        else selectedHardware?.largestJpeg ?: boundSize?.let { it.width.toLong() * it.height } ?: 0L
        val factor = if (sessionPlan.reason == "linear_raw_crop") (zoom?.zoomRatio ?: 1f).toDouble() else 1.0
        (sourcePixels / (factor * factor)).toLong()
    }
    LaunchedEffect(lens?.issue) {
        lens?.issue?.let {
            feedback.say(it)
            lens.consumeIssue()
        }
    }
    var delayedPreview by remember { mutableStateOf(false) }
    LaunchedEffect(streaming, resumed, session, retry) {
        delayedPreview = false
        if (resumed && !streaming) {
            delay(8500)
            delayedPreview = true
        }
    }
    val issue = cameraIssue || delayedPreview
    var timer by remember { mutableStateOf(ShotDelay.NOW) }
    var countdown by remember { mutableIntStateOf(0) }
    var scheduled by remember { mutableStateOf<CameraSaveChoice?>(null) }
    var filmsOpen by remember { mutableStateOf(false) }
    var recentRolls by remember { mutableStateOf(emptyList<String>()) }
    var draggingEv by remember { mutableStateOf(false) }
    var finder by remember { mutableStateOf(Rect.Zero) }
    var thumb by remember { mutableStateOf(Rect.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val film = films.firstOrNull { it.id == filmId }
    val busy = drive.busy
    val armed = scheduled != null
    // The review lives on one shot in this resumed camera session only.
    // Never carry stale pixels into a new shot, lens or resumed screen.
    val proof = latest?.takeIf {
        resumed && !busy && !armed && it.phase != SpShotPhase.RETAIN_FAILED &&
            (it.latent != null || it.developed != null)
    }
    var inspecting by remember(proof?.id, session, resumed) { mutableStateOf(false) }
    val reviewing = inspecting && proof != null
    val adjustable = !busy && !armed && !reviewing && !presetOpen
    val canShoot = cameraCanExpose(
        streaming, resumed, cameraOpen && imageCapture != null && session != null,
        reviewing || presetOpen || issue || pendingZoomAfterRebind != null || lens == null || lens.adjusting, busy, film != null, developing,
    )
    fun cancelTimer() {
        scheduled = null
        countdown = 0
    }
    fun take(destination: CameraSaveChoice) {
        val capture = imageCapture ?: return
        if (inspecting || !canShoot || lens == null || lens.adjusting || destination == CameraSaveChoice.REVIEW) return
        val geometry = fixedRawGeometry
        val confirmed = lens.confirmedRatio()
        val shotPlan = planCameraSession(
            useFront, rawSupported, prefersRaw && !quick,
            rawBindRefused || capture.outputFormat != ImageCapture.OUTPUT_FORMAT_RAW_JPEG,
            lens.desiredZoom, confirmed, confirmed != null, lens.adjusting, geometry != null,
        )
        val recipe = cameraSelection(filmId, metering, exposureEv, square, preset = filmicLc).copy(
            shotSettings = AppSettings.from(app).cameraShotSettings().withOutputPreset(outputPreset).copy(
                pixelLimit = outputPixels,
                rawFraming = geometry?.takeIf { shotPlan.reason == "linear_raw_crop" }?.let {
                    CameraRawFraming(requireNotNull(shotPlan.confirmedRatio), it.first, it.second)
                } ?: CameraRawFraming(),
            ),
            checkRawMeter = OnePlusRawMeter.eligible(
                android.os.Build.BRAND, android.os.Build.MODEL, lens.exposure?.index,
                exposureEv, metering.method, square,
            ),
        )
        val accepted = SpCameraIntake.take(
            app, capture, recipe, useFront, shotPlan.usesRawDevelop,
            appOnly = destination == CameraSaveChoice.APP_ONLY,
        ) {
            attached.get() && !inspecting && resumed && streaming && cameraOpen && !cameraIssue && !lens.adjusting && imageCapture === capture &&
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        if (accepted) {
            filmsOpen = false
            // Press confirmation only. The shutter sound and contact frame
            // use independent exposure and accepted-file signals below.
            studioTouch.select()
        }
    }
    fun shoot() {
        if (scheduled != null) {
            cancelTimer()
            return
        }
        if (inspecting || !canShoot || lens == null || lens.adjusting || SpCameraIntake.state.value.busy) return
        val destination = chooseSave()
        if (destination == CameraSaveChoice.REVIEW) return
        if (timer == ShotDelay.NOW) take(destination) else {
            filmsOpen = false
            studioTouch.select()
            scheduled = destination
            countdown = timer.seconds
        }
    }
    val currentTake by rememberUpdatedState(::take)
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
    BackHandler(enabled = presetOpen || reviewing || armed || filmsOpen) {
        if (presetOpen) presetOpen = false else if (reviewing) inspecting = false else if (armed) cancelTimer() else filmsOpen = false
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
                SpDrivePhase.FAILED -> feedback.say(R.string.spcam_capture_failed)
                SpDrivePhase.QUEUED -> if (reduceMotion && latest?.phase?.inProgress == true) {
                    feedback.say(R.string.camera_drive_contact)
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
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
            .cameraReleaseKeys(
                keyFocus, keyLatch, (canShoot || armed) && resumed && streaming && !issue,
                accessibilityVolume = { accessibility?.isTouchExplorationEnabled == true },
                onRelease = ::shoot,
            ),
    ) {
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
                        onClick = { if (reviewing) inspecting = false else if (armed) cancelTimer() else if (filmsOpen) filmsOpen = false else onClose() },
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
                    onSensor = { lens?.setExposure(it) },
                ) {
                    metering = it
                    prefs.metering = it
                }
                CompositionMenu(
                    grid = grid, level = showLevel, enabled = adjustable && lens?.adjusting == false && pendingZoomAfterRebind == null, rotation = controlRotation,
                    onGrid = { grid = it; prefs.grid = it; studioTouch.select() },
                    onLevel = { showLevel = it; prefs.level = it; studioTouch.select() },
                    raw = if (sessionPlan.rawSupported) prefersRaw else null,
                    onRaw = {
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        if (selectedHardware != null) {
                            lensChoice = selectedHardware
                            lensExplicitlyChosen = true
                        } else lensExplicitlyChosen = true
                        quick = false
                        prefersRaw = it
                        prefs.prefersRaw = it
                        studioTouch.select()
                    },
                    nativeFraming = sessionPlan.usesRawDevelop,
                    quick = quick,
                    onQuick = {
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        if (selectedHardware != null) lensChoice = selectedHardware
                        lensExplicitlyChosen = true
                        quick = !quick
                        studioTouch.select()
                    },
                    lenses = lensChoices, selectedLens = selectedHardware,
                    onLens = { choice ->
                        if (choice != selectedHardware) {
                            pendingZoomAfterRebind = null
                            pendingExposure = null
                            lensExplicitlyChosen = true
                            lensChoice = choice
                            studioTouch.select()
                        }
                    },
                    monitor = monitor,
                    onMonitor = {
                        pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                        pendingExposure = lens?.exposure?.ev
                        monitor = !monitor
                        studioTouch.select()
                    },
                )
                SpCamButton(
                    title = stringResource(R.string.camera_output_title), glyph = SpCamGlyph.OUTPUT,
                    enabled = adjustable, rotation = controlRotation, selected = outputPreset != null,
                ) {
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
                    sourceLabel = when {
                        !streaming -> null
                        quick -> stringResource(R.string.cam_quick)
                        !sessionPlan.rawSupported -> null
                        sessionPlan.reason == "zoom_unconfirmed" -> "…"
                        sessionPlan.usesRawDevelop -> formatZoom(sessionPlan.confirmedRatio ?: 1f) + "  ·  DNG" +
                            (if (sessionPlan.reason == "linear_raw_crop") " / " + stringResource(R.string.camera_linear_crop) else "")
                        !prefersRaw -> stringResource(R.string.camera_source_jpeg)
                        rawBindRefused -> stringResource(R.string.camera_source_fallback)
                        else -> formatZoom(sessionPlan.confirmedRatio ?: 1f) + "  ·  JPEG"
                    },
                    onResetSensor = if (adjustable && lens != null && !lens.settingExposure) {
                        { lens.setExposure(0) }
                    } else null,
                    onResetFilm = if (adjustable) { { exposureEv = 0f } } else null,
                )
            },
            finder = { landscape ->
                CameraFinder(
                    landscape, noLens, issue, streaming, lens,
                    inputEnabled = adjustable && lens != null && !issue,
                    grid, showLevel && resumed, controlRotation, reduceMotion, exposureEv,
                    onEv = { exposureEv = it },
                    onDragging = { draggingEv = it },
                    onZoom = { factor, pinch ->
                        zoom?.let { lens?.zoom(pinch.step(it.zoomRatio, factor, it.minZoomRatio, it.maxZoomRatio)) }
                    },
                    onBounds = { finder = it },
                    onRetry = { retry++ },
                    countdown = countdown,
                    onCancel = { cancelTimer() },
                    curtain = if (currentEvent && drive.started) drive.serial else null,
                    square = square, preview = preview,
                    instruments = {
                        if (monitor && streaming && resumed && !busy && !reviewing && !armed) {
                            CameraMonitor(
                                app, samples,
                                if (filmsOpen && developing == 0 && film != null && !draggingEv)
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
                            pendingZoomAfterRebind = null
                            pendingExposure = null
                            lensChoice = null
                            lensExplicitlyChosen = false
                            wantFront = !useFront
                            prefs.front = wantFront
                            studioTouch.select()
                        }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val z = zoom
                        androidx.compose.runtime.key(lens) {
                            if (z != null) CameraZoomRing(
                                low = z.minZoomRatio, high = z.maxZoomRatio, ratio = z.zoomRatio,
                                enabled = adjustable && lens != null && resumed && streaming && cameraOpen && !issue,
                                rotation = controlRotation, reduceMotion = reduceMotion,
                                onTick = { studioTouch.select() },
                                showLiveReadout = !filmsOpen,
                                onDraggingChange = { lens?.setZoomDragging(it) },
                                onZoom = { lens?.zoom(it) },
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
                    shot = latest, hasPrevious = previousOriginal != null,
                    waiting = developing, progress = cameraProgress(active?.takeIf { it.id == latest?.id }),
                    rotation = controlRotation, reduceMotion = reduceMotion,
                    modifier = Modifier.onGloballyPositioned { thumb = it.boundsInRoot() },
                    onInspect = if (proof != null && !reviewing) {
                        { if (!SpCameraIntake.state.value.busy && scheduled == null) inspecting = true }
                    } else null,
                ) {
                    val shot = latest ?: run {
                        previousOriginal?.let(onOpenInEditor)
                        return@LatestShot
                    }
                    when (shot.phase) {
                        SpShotPhase.DONE, SpShotPhase.FAILED, SpShotPhase.APP_ONLY -> onOpenInEditor(shot.original)
                        SpShotPhase.RETAIN_FAILED -> openTemporary(shot)
                        else -> feedback.say(R.string.spcam_latest_developing)
                    }
                }
            },
            shutter = { Shutter(canShoot || armed, busy, countdown, reduceMotion, ::shoot) },
            film = {
                FilmButton(
                    stock = film, filmicLc = filmicLc,
                    open = filmsOpen, enabled = films.isNotEmpty() && adjustable, rotation = controlRotation,
                ) {
                    // Do not reorder an open shelf out from under a finger.
                    if (!filmsOpen) recentRolls = prefs.recentLoads
                    filmsOpen = !filmsOpen
                }
            },
        )

        if (presetOpen) {
            CameraOutputDialog(outputPreset, outputPixels, advertisedPixels,
                selectedHardware?.maximumModeRaw?.let { it.width.toLong() * it.height }
                    ?.takeIf { it > (selectedHardware?.largestRaw ?: 0L) },
                onDismiss = { presetOpen = false }) { chosen, pixels ->
                prefs.outputPreset = chosen
                outputPreset = chosen
                if (outputPixels != pixels) {
                    pendingZoomAfterRebind = zoom?.zoomRatio ?: 1f
                    pendingExposure = lens?.exposure?.ev
                    prefs.pixelLimit = pixels
                    outputPixels = pixels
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
                    val original = reviewed.reviewOriginalIfCurrent(SpCameraDevelop.shots.value.lastOrNull())
                        ?: return@edit
                    inspecting = false
                    studioTouch.select()
                    currentOpen(original)
                },
            )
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

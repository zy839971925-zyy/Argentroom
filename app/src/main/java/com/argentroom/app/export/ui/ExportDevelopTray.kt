/*
 * Argentroom for Android — the export "developer tray" animation. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.export

import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.render.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.silverphase.LocalSpReduceMotion
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.isActive
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * While an export runs, the photo is shown as a print developing in the tray under a red
 * safelight: blank paper first, then the image coming up shadows first, with a slow liquid
 * motion. The classic variant opens with a 0.45 s iris blink.
 *
 * The meter comes from ExportWorkRuntime. Time lets a latent image
 * appear before the first engine tick. The meter gates fixing and drives
 * the narrow optical scan. Neither shader reports success or delays the job.
 *
 * API 33+ only (RuntimeShader + RenderEffect.createRuntimeShaderEffect). Below that,
 * with animations off, or if the shader fails to compile, the export mask presents
 * the same leased still photo at the same bounds (or a plain indicator if no photo).
 */

/** The develop level never passes this while exporting: the print finishes in the hero. */
internal const val DEVELOP_CAP = 0.9f

/** Time constant of the develop ease; a ~6 s release export reaches ~0.8 of the cap. */
internal const val DEVELOP_TAU_S = 2.5f

/** Length of the opening shutter blink. */
internal const val SHUTTER_S = 0.45f

/** Long edge of the tray's private copy of the preview. */
private const val TRAY_MAX_EDGE = 720

// 24 fps during the reveal, then let the render own the GPU as the bath settles.
internal fun trayFrameDelayMs(seconds: Float): Long = when {
    seconds < 5f -> 41L
    seconds < 15f -> 83L
    else -> 166L
}

/**
 * How far the print has developed after [elapsedSec], given the export's monotonic,
 * stage-weighted [stageFraction] (0 before the first stage report). Monotonic in both inputs.
 */
internal fun developLevel(elapsedSec: Float, stageFraction: Float): Float {
    val timed = DEVELOP_CAP * (1f - exp(-elapsedSec.coerceAtLeast(0f) / DEVELOP_TAU_S))
    val staged = DEVELOP_CAP * stageFraction.coerceIn(0f, 1f)
    return max(timed, staged).coerceIn(0f, DEVELOP_CAP)
}

// Let the shadows surface early. Retain the safelight tint until the
// corresponding engine progress arrives, even on a very long export.
internal fun wetPrintLevel(time: Float, progress: Float): Float =
    developLevel(time, progress) * (0.74f + 0.26f * progress.coerceIn(0f, 1f))

/** 0..1 through the opening shutter blink, then held at 1 (iris fully open, no flash). */
internal fun shutterPhase(elapsedSec: Float): Float = (elapsedSec / SHUTTER_S).coerceIn(0f, 1f)

private const val DEVELOP_TRAY_AGSL = """
uniform shader image;
uniform float2 size;
uniform float develop;
uniform float shutter;
uniform float time;

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
}

half4 main(float2 p) {
    float2 uv = p / size;
    // The classic shutter projection settles as the aperture opens.
    float2 q = size * 0.5 + (p - size * 0.5) * (0.965 + 0.035 * shutter);
    half4 c = image.eval(q);
    float a = float(c.a);
    float3 rgb = a > 0.0 ? float3(c.rgb) / a : float3(0.0);

    // Shadows come up first, like a real print in developer; a little grain breaks the edge.
    float lum = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    float g = hash(floor(p / 2.0)) - 0.5;
    float e = smoothstep(lum - 0.15, lum + 0.05, develop * 1.2 - 0.1 + g * 0.04);
    float3 col = mix(float3(0.96, 0.95, 0.92), rgb, e);
    col *= mix(float3(1.0, 0.42, 0.30), float3(1.0, 0.87, 0.76), smoothstep(0.38, 0.90, develop));
    float slit = uv.y + 0.04 * uv.x - 1.32 * develop;
    col += float3(0.12, 0.062, 0.021) * (1.0 - smoothstep(0.0, 0.043, abs(slit)));
    col *= 1.0 - 0.27 * smoothstep(0.16, 0.50, dot(uv - 0.5, uv - 0.5));

    // Shutter blink: a six-blade iris closes to a point and reopens, with a flash at the middle.
    float s = clamp(shutter, 0.0, 1.0);
    if (s < 1.0) {
        float2 d = (p - size * 0.5) / size.y;
        float seg = 1.04719755;
        float corner = length(float2(size.x / size.y, 1.0)) * 0.5;
        float aperture = (1.0 - sin(3.14159265 * s)) * corner / cos(seg * 0.5);
        float ang = atan(d.y, d.x) + s * 1.2;
        float poly = cos(seg * 0.5) / cos(mod(ang, seg) - seg * 0.5);
        float blade = length(d) - aperture * poly;
        float seam = abs(mod(ang + length(d) * 0.68, seg) - seg * 0.5);
        float metal = 0.036 + 0.055 * mod(ang, seg) + 0.086 * (1.0 - smoothstep(0.0, 0.022, seam));
        col = mix(col, float3(1.0, 0.77, 0.65) * metal, smoothstep(-0.002, 0.002, blade));
        col += float3(0.27, 0.16, 0.06) * (1.0 - smoothstep(0.0, 0.007, abs(blade)));
        col += float3(0.41, 0.24, 0.10) * exp(-(s - 0.5) * (s - 0.5) * 64.0);
    }
    col = clamp(col, 0.0, 1.0);
    return half4(half3(col * a), half(a));
}
"""

/** The tray's own copy of the photo and its compiled shader. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class DevelopTray(val photo: Bitmap, val shader: RuntimeShader, val wetPrint: Boolean)

private fun animationsOn(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

/**
 * A downscaled private copy of [source], taken under a preview read lease. The
 * private copy is retired on failure, aborted handoff, or disposal of the tray;
 * existing draw readers defer its physical recycle.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun trayCopyOf(source: Bitmap): Bitmap? = acquirePreviewLease(source)?.use { lease ->
    val src = lease.value
    if (src.isRecycled || src.width <= 0 || src.height <= 0) return@use null
    val soft = if (src.config == Bitmap.Config.HARDWARE) {
        src.copy(Bitmap.Config.ARGB_8888, false) ?: return@use null
    } else src
    var owned: Bitmap? = null
    try {
        val scale = minOf(1f, TRAY_MAX_EDGE.toFloat() / maxOf(soft.width, soft.height))
        val w = (soft.width * scale).roundToInt().coerceAtLeast(1)
        val h = (soft.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(soft, w, h, true)
        // The scaler can return its input. Never adopt the shared preview.
        owned = if (scaled === src) src.copy(Bitmap.Config.ARGB_8888, false) else scaled
        owned
    } finally {
        if (soft !== src && soft !== owned) retirePreviewBitmap(soft)
    }
}

/** Dispose all scratch on shader construction failure without touching the source. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun <T : Any> withTrayPhoto(source: Bitmap, build: (Bitmap) -> T): T? {
    val photo = trayCopyOf(source) ?: return null
    return try {
        build(photo)
    } catch (failure: Throwable) {
        retirePreviewBitmap(photo)
        throw failure
    }
}

private class TrayDelivery(val tray: DevelopTray?)

private class DevelopTrayOwner {
    var tray by mutableStateOf<DevelopTray?>(null)
        private set
    private var closed = false
    fun replace(next: DevelopTray?) {
        if (closed) { next?.photo?.let(::retirePreviewBitmap); return }
        val previous = tray
        if (previous === next) return
        tray = next
        previous?.photo?.let(::retirePreviewBitmap)
    }
    fun close() {
        closed = true
        val previous = tray
        tray = null
        previous?.photo?.let(::retirePreviewBitmap)
    }
}

/**
 * Build the optional shader off the main thread. Keep private bitmap ownership
 * through the dispatcher-return cancellation window and through active drawing.
 * The caller separately displays the same leased still during preparation or
 * on any unavailable/disabled animation path; the export never waits for this.
 */
@Composable
internal fun rememberDevelopTray(source: Bitmap?): DevelopTray? {
    val app = LocalContext.current.applicationContext
    val reduced = LocalSpReduceMotion.current
    val snapshot = remember(source) { source }
    val owner = remember(snapshot, reduced) { DevelopTrayOwner() }
    DisposableEffect(owner) { onDispose { owner.close() } }
    LaunchedEffect(owner) {
        if (reduced || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || snapshot == null) return@LaunchedEffect
        val built = withOwnedContext(ProcessDispatchers.default, dispose = { result: TrayDelivery ->
            result.tray?.photo?.let(::retirePreviewBitmap)
        }) {
            TrayDelivery(if (!animationsOn(app)) null else runCatching {
                withTrayPhoto(snapshot) { photo ->
                    val print = if (AppSettings.from(app).darkroomAnimation) {
                        runCatching { RuntimeShader(DARKROOM_PRINT_AGSL) }
                            .onFailure { Diag.w("wet print unavailable: $it") }.getOrNull()
                    } else null
                    DevelopTray(photo, print ?: RuntimeShader(DEVELOP_TRAY_AGSL), print != null)
                }
            }.onFailure { Diag.w("export develop tray unavailable: $it") }.getOrNull())
        }
        if (isActive) owner.replace(built.tray) else built.tray?.photo?.let(::retirePreviewBitmap)
    }
    return owner.tray
}

/** Draws [tray] fitted into [modifier]'s bounds, developing until it leaves composition. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun DevelopTrayImage(tray: DevelopTray, modifier: Modifier = Modifier) {
    // Sample ExportWorkRuntime.progress.value inside the frame loop instead of collecting
    // in composition, eliminating per-tick recomposition of the shader host.
    val elapsed = remember(tray) { mutableFloatStateOf(0f) }
    val meter = remember(tray) { mutableFloatStateOf(activeExportFraction(ExportWorkRuntime.progress.value)) }
    LaunchedEffect(tray) {
        val start = withFrameNanos { it }
        while (true) {
            // Await the next vsync only after the timer. No 120 Hz busy loop.
            delay(trayFrameDelayMs(elapsed.floatValue))
            withFrameNanos {
                val next = (it - start) / 1_000_000_000f
                // Smooth the slit at tray cadence. Engine ticks never request
                // extra shader frames, and the slit cannot lead the real meter.
                val response = 1f - exp(-12f * (next - elapsed.floatValue).coerceAtLeast(0f))
                val target = activeExportFraction(ExportWorkRuntime.progress.value)
                meter.floatValue += (target - meter.floatValue) * response
                elapsed.floatValue = next
            }
        }
    }
    val image = rememberLeasedImage(tray.photo) ?: return
    // Bound the offscreen shader layer itself, even on a high-DPI screen.
    // A second layer fits the already shaded result into the available space.
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val w = image.width.toFloat()
        val h = image.height.toFloat()
        val fit = minOf(constraints.maxWidth / w, constraints.maxHeight / h)
        val pixels = minOf(1f, fit)
        if (pixels <= 0f) return@BoxWithConstraints
        val density = LocalDensity.current
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .requiredSize(with(density) { (w * pixels).toDp() }, with(density) { (h * pixels).toDp() })
                .graphicsLayer { scaleX = fit / pixels; scaleY = fit / pixels }
                .graphicsLayer {
                    if (size.width < 1f || size.height < 1f) return@graphicsLayer
                    val t = elapsed.floatValue
                    val m = meter.floatValue
                    tray.shader.setFloatUniform("size", size.width, size.height)
                    val level = if (tray.wetPrint) wetPrintLevel(t, m) else developLevel(t, m)
                    tray.shader.setFloatUniform("develop", level)
                    if (tray.wetPrint) tray.shader.setFloatUniform("meter", m)
                    else tray.shader.setFloatUniform("shutter", shutterPhase(t))
                    tray.shader.setFloatUniform("time", t)
                    renderEffect = RenderEffect.createRuntimeShaderEffect(tray.shader, "image")
                        .asComposeRenderEffect()
                },
        )
    }
}

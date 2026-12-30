/*
 * Argentroom camera — preferences, orientation and formatting helpers. GPLv3.
 * Film modeling powered by spektrafilm.
 * Split out of SpCameraScreen.kt; see that file for the screen's design notes.
 */
package com.argentroom.app.camera

import com.argentroom.app.*
import com.argentroom.app.diagnostics.*
import com.argentroom.app.editor.*
import com.argentroom.app.export.*
import com.argentroom.app.settings.*
import com.argentroom.app.look.LcPreset
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.ImageCapture
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.argentroom.app.silverphase.SpStock
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

internal class SpCameraPrefs(context: Context) {
    private val p = context.getSharedPreferences("silverphase_camera", Context.MODE_PRIVATE)
    var film: String?
        get() = p.getString("film", null)
        set(v) = p.edit { putString("film", v) }

    // Only an accepted load reaches here, never a hover, cancelled tap, or a
    // blocked preset. This is a shelf of IDs, not a list of photographs.
    val recentLoads: List<String>
        get() = try {
            p.getString("recent_loads", "").orEmpty().split(',')
                .filter { it.isNotBlank() }.distinct().take(12)
        } catch (_: ClassCastException) {
            emptyList()
        }

    fun loaded(id: String) {
        if (id.isBlank() || ',' in id) return
        val next = (listOf(id) + recentLoads.filterNot { it == id }).take(12)
        p.edit {
            putString("recent_loads", next.joinToString(","))
            // The LC finish is opt-in for this session, never the startup film.
            if (id != LcPreset.CARD) putString("film", id)
        }
    }

    /** null keeps the app's existing export defaults for users who have not set up a camera preset. */
    var outputPreset: CameraOutputPreset?
        get() = runCatching {
            p.getString("output_preset_v1", null)?.takeIf { it.length <= 4096 }
                ?.let { CameraOutputPreset.decode(org.json.JSONObject(it)) }
        }.getOrNull()
        set(value) {
            require(value == null || value.valid())
            p.edit { putString("output_preset_v1", value?.encode()?.toString()) }
        }

    /** User-named, independent local recipes. Never changes the live shutter settings. */
    var outputSetups: List<CameraSavedSetup>
        get() = CameraOutputBank.decode(runCatching { p.getString("output_setups_v1", null) }.getOrNull())
        set(value) = p.edit { putString("output_setups_v1", CameraOutputBank.encode(value)) }

    var pixelLimit: CameraPixelLimit
        get() = CameraPixelLimit.entries.firstOrNull { it.name == p.getString("pixel_limit", null) }
            ?: CameraPixelLimit.MP12
        set(value) = p.edit { putString("pixel_limit", value.name) }

    var flash: Int
        get() = p.getInt("flash", ImageCapture.FLASH_MODE_OFF).takeIf {
            it == ImageCapture.FLASH_MODE_OFF || it == ImageCapture.FLASH_MODE_AUTO || it == ImageCapture.FLASH_MODE_ON
        } ?: ImageCapture.FLASH_MODE_OFF
        set(v) = p.edit { putInt("flash", v) }
    var grid: GridMode
        get() = GridMode.entries.firstOrNull { it.name == p.getString("grid", null) } ?: GridMode.OFF
        set(v) = p.edit { putString("grid", v.name) }
    var square: Boolean
        get() = p.getBoolean("square", false)
        set(v) = p.edit { putBoolean("square", v) }
    var level: Boolean
        get() = p.getBoolean("level", false)
        set(v) = p.edit { putBoolean("level", v) }
    var metering: SpCameraMetering
        get() = SpCameraMetering.parse(p.getString("metering", null))
        set(v) = p.edit { putString("metering", v.name) }
    var front: Boolean
        get() = p.getBoolean("front", false)
        set(v) = p.edit { putBoolean("front", v) }
    /** Silverphase "Prefer RAW capture" (MobileCameraRecipe.defaultPrefersRAW): on by default. */
    var prefersRaw: Boolean
        get() = p.getBoolean("prefers_raw", true)
        set(v) = p.edit { putBoolean("prefers_raw", v) }
    var askedPermission: Boolean
        get() = p.getBoolean("asked_permission", false)
        set(v) = p.edit { putBoolean("asked_permission", v) }
}

internal const val CAPTURE_CALLBACK_TIMEOUT_MS = 15_000L

/** Saved film, else the user's default film, else Fujifilm Velvia 100, else the first. */
internal fun initialFilm(prefs: SpCameraPrefs, defaultFilm: String, films: List<SpStock>): String {
    val ids = films.mapTo(HashSet()) { it.id }
    return prefs.film?.takeIf { it in ids }
        ?: defaultFilm.takeIf { it in ids }
        ?: com.argentroom.app.look.NEW_PHOTO_DEFAULT_FILM.takeIf { it in ids }
        ?: films.firstOrNull()?.id
        ?: ""
}

internal fun nextFlash(mode: Int): Int = when (mode) {
    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
    else -> ImageCapture.FLASH_MODE_OFF
}

internal fun quarterDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}

/**
 * OrientationEventListener degrees -> Surface rotation for the capture, with ~10 degrees of
 * hysteresis around each diagonal so the controls do not flicker when the phone is held at 45.
 */
internal fun rotationForOrientation(degrees: Int, current: Int): Int {
    val target = when (degrees) {
        in 45 until 135 -> Surface.ROTATION_270
        in 135 until 225 -> Surface.ROTATION_180
        in 225 until 315 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }
    if (target == current) return current
    val centre = when (target) {
        Surface.ROTATION_270 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_90 -> 270
        else -> 0
    }
    val distance = abs(Math.IEEEremainder((degrees - centre).toDouble(), 360.0))
    return if (distance <= 35.0) target else current
}

internal fun formatEv(ev: Float): String {
    val sign = if (ev > 0f) "+" else if (ev < 0f) "\u2212" else ""
    return sign + String.format(Locale.ROOT, "%.1f", abs(ev))
}

/**
 * Format a zoom ratio for display without misrepresenting non-1x framing as native 1x.
 * - While [dragging], show two decimal places so fine adjustments remain visible.
 * - At rest, show up to two decimal places with trailing zeros trimmed (e.g. 1×, 2×, 2.35×, .6×).
 * - If a non-1x value would round to "1×" (e.g. 1.003×), render "≈1×" so the user never
 *   mistakes a cropped JPEG shot for native 1× RAW. RAW eligibility never reads this string.
 */
internal fun formatZoom(ratio: Float, dragging: Boolean = false): String {
    if (!ratio.isFinite() || ratio <= 0f) return "1\u00D7"
    if (dragging) {
        val rounded = kotlin.math.round(ratio * 100f) / 100f
        if (ratio != 1f && rounded == 1f) return "\u22481.00\u00D7"
        val hundredths = kotlin.math.round(ratio * 100f).toInt()
        val whole = if (hundredths < 100) "" else (hundredths / 100).toString()
        return "$whole.${hundredths / 10 % 10}${hundredths % 10}\u00D7"
    }
    val rounded = kotlin.math.round(ratio * 100f) / 100f
    if (ratio != 1f && rounded == 1f) return "\u22481\u00D7"
    val whole = rounded.toInt()
    val text = when {
        rounded == whole.toFloat() -> whole.toString()
        kotlin.math.round(rounded * 10f) / 10f == rounded -> String.format(Locale.ROOT, "%.1f", rounded)
        else -> String.format(Locale.ROOT, "%.2f", rounded)
    }
    return text.removePrefix("0") + "\u00D7"
}

internal suspend fun awaitCameraProvider(context: Context): ProcessCameraProvider =
    suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                val result = runCatching { future.get() }
                result.onSuccess { cont.resume(it) }
                    .onFailure { cont.resumeWith(Result.failure(it)) }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/* Argentroom — one visual policy per composition. GPLv3. */
package com.argentroom.app.ui

import android.app.ActivityManager
import android.app.UiModeManager
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.opticalRailEnabled
import com.argentroom.app.silverphase.frostDockPolicy

/** Local, not process-global: previews, activities and editor destinations never share mutable chrome. */
@Immutable
internal data class StudioChrome(
    val style: StudioStyle = StudioStyle.MATERIAL,
    val opaque: Boolean = true,
    val refract: Boolean = false,
    // Independent frosted navigation material in MD3; never enables Liquid Glass.
    val translucentDock: Boolean = false,
    val blurDock: Boolean = false,
) {
    val glass get() = style == StudioStyle.GLASS
}

internal val LocalStudioResolvedDark = staticCompositionLocalOf { true }
internal val LocalStudioChrome = staticCompositionLocalOf { StudioChrome() }

@Composable
internal fun rememberStudioChrome(style: StudioStyle, reduceTransparency: Boolean): StudioChrome {
    val ctx = LocalContext.current
    val glass = style == StudioStyle.GLASS
    val inspected = LocalInspectionMode.current
    val highContrast = !inspected && Build.VERSION.SDK_INT >= 34 && raisedContrast()
    val opaque = !glass || reduceTransparency || highContrast
    val lowMemory = remember(ctx) {
        ctx.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    }
    val lens = opticalRailEnabled(
        sdk = Build.VERSION.SDK_INT,
        hardware = LocalView.current.isHardwareAccelerated,
        lowRam = lowMemory,
        opaque = opaque,
        reducedMotion = LocalSpReduceMotion.current,
        inspecting = inspected,
    )
    val frost = frostDockPolicy(
        Build.VERSION.SDK_INT, LocalView.current.isHardwareAccelerated, lowMemory,
        reduceTransparency, highContrast, inspected,
    )
    return remember(style, opaque, lens, frost) {
        StudioChrome(style, opaque, lens, frost.translucent, frost.blur)
    }
}

@RequiresApi(34)
@Composable
private fun raisedContrast(): Boolean {
    val ctx = LocalContext.current
    val manager = remember(ctx) { ctx.getSystemService(UiModeManager::class.java) }
    var raised by remember(manager) { mutableStateOf((manager?.contrast ?: 0f) > 0f) }
    DisposableEffect(manager) {
        val changed = UiModeManager.ContrastChangeListener { raised = it > 0f }
        runCatching { manager?.addContrastChangeListener(ctx.mainExecutor, changed) }
        onDispose { runCatching { manager?.removeContrastChangeListener(changed) } }
    }
    return raised || (Build.VERSION.SDK_INT >= 36 && highContrastText())
}

@RequiresApi(36)
@Composable
private fun highContrastText(): Boolean {
    val ctx = LocalContext.current
    val manager = remember(ctx) { ctx.getSystemService(AccessibilityManager::class.java) }
    var enabled by remember(manager) {
        mutableStateOf(runCatching { manager?.isHighContrastTextEnabled == true }.getOrDefault(false))
    }
    DisposableEffect(manager) {
        val changed = AccessibilityManager.HighContrastTextStateChangeListener { enabled = it }
        runCatching { manager?.addHighContrastTextStateChangeListener(ctx.mainExecutor, changed) }
        onDispose { runCatching { manager?.removeHighContrastTextStateChangeListener(changed) } }
    }
    return enabled
}

/** Status/navigation foreground follows the displayed surface, not the wallpaper or system night flag. */
@Composable
internal fun StudioBarContrast(dark: Boolean) {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window ?: return
    DisposableEffect(window, view, dark) {
        val bars = WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
        onDispose { }
    }
}

/** Photo workspaces own their entire palette, including floating navigation,
 * secondary tool rows, popup menus and camera controls. */
@Composable
internal fun Darkroom(content: @Composable () -> Unit) {
    val glass = LocalStudioChrome.current.glass
    val dark = remember(glass) { if (glass) silverphaseDarkScheme() else spektraDarkScheme() }
    MaterialTheme(colorScheme = dark, content = content)
}

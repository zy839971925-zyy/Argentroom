/* Argentroom — one visual policy per composition. GPLv3. */
package com.argentroom.app.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.argentroom.app.settings.StudioStyle

/** Local, not process-global: previews, activities and editor destinations never share mutable chrome. */
@Immutable
internal data class StudioChrome(
    val style: StudioStyle = StudioStyle.MATERIAL,
    val opaque: Boolean = false,
    val refract: Boolean = false,
) {
    val glass get() = style == StudioStyle.GLASS
}

internal val LocalStudioChrome = staticCompositionLocalOf { StudioChrome() }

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

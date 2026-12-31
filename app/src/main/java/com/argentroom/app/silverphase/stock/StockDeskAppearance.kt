// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.LocalStudioResolvedDark
import com.argentroom.app.ui.silverphaseDarkScheme
import com.argentroom.app.ui.silverphaseLightScheme
import com.argentroom.app.ui.spektraDarkScheme
import com.argentroom.app.ui.spektraLightScheme

/** Hardware around the printed label. These values must never enter a photo/cover renderer.
 * Shared camera controls outside a stock desk keep the optical darkroom appearance. */
@Immutable
internal data class StockDeskTones(
    val primary: Color, val secondary: Color, val accent: Color, val onAccent: Color,
    val well: Color, val menu: Color, val background: Color, val muted: Color,
)
private val DarkStockDesk = StockDeskTones(SpStyle.primary, SpStyle.secondary, SpStyle.accent,
    SpStyle.ink, SpStyle.well, SpStyle.menuSurface, Color(0xff181818), SpStyle.muted)
private val LightStockDesk = StockDeskTones(Color(0xff20201f), Color(0xff555450), Color(0xff79501c),
    Color.White, Color(0x13000000), Color(0xfff8f7f4), Color(0xfff2f1ee), Color(0x66000000))
internal val LocalStockDeskTones = staticCompositionLocalOf { DarkStockDesk }

/** Scope daylight to the film/paper inspector; no new navigation destination or keyed subtree:
 * search, selected foil, scroll position and recipe survive a theme change. */
@Composable
internal fun StockDeskAppearance(content: @Composable () -> Unit) {
    val dark = LocalStudioResolvedDark.current
    val glass = LocalStudioChrome.current.glass
    val scheme = remember(dark, glass) {
        if (glass) { if (dark) silverphaseDarkScheme() else silverphaseLightScheme() }
        else if (dark) spektraDarkScheme() else spektraLightScheme()
    }
    val tones = if (dark) DarkStockDesk else LightStockDesk
    CompositionLocalProvider(LocalStockDeskTones provides tones) {
        MaterialTheme(colorScheme = scheme) {
            Box(Modifier.fillMaxSize().background(tones.background).testTag("materials.viewing-desk"),
                propagateMinConstraints = true) { content() }
        }
    }
}

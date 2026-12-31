/*
 * Silverphase Android port — design tokens and shared chrome. GPLv3.
 * Ported from Silverphase v1.2.5 (akinal5765-byte/Silverphase @ 061fc495)
 * ios/Silverphase/Sources/EditorDesign.swift, MobileCameraChrome.swift, MobileChrome.swift.
 * Film modeling powered by spektrafilm (Andrea Volpato) via Argentroom for Android.
 *
 * Values are the iOS points re-expressed in dp. iOS pt and Android dp are both ~1/160 inch
 * logical units, so the numbers carry over 1:1 as a starting point; device calibration from
 * real screenshots is a later pass and is recorded in worklog/UI_SCREEN_MAP.md.
 */
package com.argentroom.app.silverphase

import com.argentroom.app.ui.glassPalette
import com.argentroom.app.ui.liquidControl
import com.argentroom.app.editor.*
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.SpectraIcons
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** EditorDesign.swift, one-for-one. No panel owns a private spacing scale. */
internal object SpDesign {
    val unit = 4.dp
    val gutter = 12.dp
    val contentInset = 16.dp
    val canvasInfoInset = 28.dp
    /** iOS hit size is 44pt; Android uses the 48dp minimum touch target (one-handed use, UI_SCREEN_MAP.md). */
    val hitSize = 48.dp
    val iosHitSize = 44.dp
    val glyphSize = 20.dp
    val filmstripGlyphSize = 18.dp
    val panelHeader = 44.dp
    val cardInset = 6.dp
    val cardRadius = 12.dp
    val artworkRadius = cardRadius - cardInset
    const val materialArtworkAspect = 16f / 9f
    val artworkHeight = 42.dp
    val cardHeight = 84.dp
    val browserGap = 4.dp
    val browserHeight = cardInset * 2 + panelHeader + browserGap + cardHeight
    val labelWidth = 92.dp
    val valueWidth = 48.dp
    // Capture, browsing and editing share the same optical baseline and inset.
    val dockGlyph = 26.dp
    val dockGap = 2.dp
    val dockInset = 4.dp
    val groupRadius = 20.dp
    val panelRadius = 24.dp
    val dockLabel = TextStyle(fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 0.sp,
        fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    val tabsHeight = 56.dp
    val panelMaxHeight = 520.dp
    const val panelMaxFraction = 0.72f
    val panelGrip = 14.dp

    // Inspector typography (DESIGN.md "工具面板文字层级").
    val panelTitle = TextStyle(fontSize = 16.sp, letterSpacing = (-.15).sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    val sectionTitle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    val parameter = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal)
    val selectedValue = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White)
    val numericValue = TextStyle(
        fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White,
        fontFeatureSettings = "tnum",
    )
    val primaryExposureValue = numericValue.copy(fontSize = 23.sp, letterSpacing = (-.5).sp)
    val panelSummary = TextStyle(fontSize = 12.sp)
    val help = TextStyle(fontSize = 12.sp, lineHeight = 17.sp)
    val label = TextStyle(fontSize = 12.sp)
    val caption = TextStyle(fontSize = 11.sp)
    val badge = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    val cardTitle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    val noticeTitle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    val instrument = TextStyle(fontSize = 10.sp, fontFeatureSettings = "tnum")
}

/** MobileStyle (MobileCameraChrome.swift). */
internal object SpStyle {
    /** Darkroom accent. The Material library can independently follow the system. */
    val accent = Color(0xFFFF9F0A)
    /** Neutral darkroom, independent of wallpaper. */
    val canvas = Color(0xFF181818)
    val radius = 16.dp
    val row = SpDesign.hitSize
    val well = Color.White.copy(alpha = 0.09f)
    val rule = Color.White.copy(alpha = 0.09f)
    /** Parameter labels on the neutral inspector surface. */
    val secondaryText = Color(0xB8EBEBF5)
    /** .secondary foreground (same token in dark). */
    val secondary = Color(0xAEEBEBF5)
    val muted = Color.White.copy(alpha = 0.38f)
    val primary = Color.White
    /** Pure black: scrims, edge fades, and ink on the white shutter / primary pill. */
    val ink = Color.Black
    /** UIColor.tertiarySystemBackground (dark), the pop-up menu surface: #2C2C2E. */
    val menuSurface = Color(0xFF2C2C2E)
    /** UIColor.systemRed in the dark appearance (#FF453A): badges and destructive dots. */
    val destructive = Color(0xFFFF453A)
    /** Liquid-glass morph fill (translucent) when Reduce Transparency is off. */
    val glassFill = Color(0xF5222224)
    /** Selected rail lens (StudioLens.kt): translucent cool-to-warm rim over dark metal. */
    val lensRimCool = Color(0x9AE8F1FF)
    val lensRimMid = Color(0x2EFFFFFF)
    val lensRimFade = Color(0x12FFFFFF)
    val lensRimWarm = Color(0x70FFE9C9)
    val lensFillTop = Color(0xFF414246)
    val lensFillMid = Color(0xFF38383B)
    val lensFillBottom = Color(0xFF404144)
    val lensBacking = Color(0xFF38393C)
    val lensSolid = Color(0xFF383838)
}

/**
 * Reflected light on the darkroom camera hardware, independent of the
 * wallpaper. Apply only to the two shutter leaves and film tab, never
 * to live finder pixels or to a saved print. The caller caches each brush
 * at the size of its own surface, not at the size of the animated crop.
 */
internal object SpFinderFinish {
    fun upperLeaf(end: Offset) = Brush.linearGradient(
        0f to Color(0xFF0B0D0F), .31f to Color(0xFF202327),
        .62f to Color(0xFF111416), 1f to Color(0xFF070809),
        start = Offset.Zero, end = end,
    )

    fun lowerLeaf(end: Offset) = Brush.linearGradient(
        0f to Color(0xFF101114), .46f to Color(0xFF080A0C),
        .74f to Color(0xFF171A1C), 1f to Color(0xFF101113),
        start = Offset.Zero, end = end,
    )

    fun leafEdge(width: Float) = Brush.horizontalGradient(
        0f to Color(0xFF333735), .23f to Color(0xFF83827B),
        .48f to Color(0xFF474742), 1f to Color(0xFF15181B), endX = width,
    )

    val leafBevel = Color(0xFF4B4D4F)
    val leafShadow = Color(0xFF020304)
    val tabWell = Color(0xFF090A0B)
    val tabBevel = listOf(Color(0xFF968F87), Color(0xFF464749), Color(0xFF1E1E1F), Color(0xFF666568))
    val tabGlint = listOf(SpStyle.ink.copy(alpha = .38f), Color.Transparent, SpStyle.primary.copy(alpha = .08f))
}

/** Resolve the chrome from the local surface. No blur/readback of the live image. */
@Composable
internal fun Modifier.spChromeSurface(
    radius: Dp = SpStyle.radius,
    shape: Shape = RoundedCornerShape(radius),
    reduceTransparency: Boolean = false,
): Modifier {
    val chrome = LocalStudioChrome.current
    if (!chrome.glass) return clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    val palette = glassPalette()
    if (reduceTransparency || chrome.opaque) return clip(shape)
        .background(palette.solid).border(1.dp, palette.outline, shape)
    return shadow(4.dp, shape, ambientColor = Color(0x42000000), spotColor = Color(0x52000000))
        .clip(shape)
        .background(palette.base.copy(alpha = .87f))
        .background(palette.sheen)
        .border(.65.dp, palette.edge, shape)
}

/** ChromeButton + ToolbarGlyph: 20dp glyph centred in a 48dp Android touch target. */
@Composable
internal fun SpChromeButton(
    title: String,
    glyph: SpGlyph,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    glyphSize: Dp = SpDesign.glyphSize,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    if (!LocalStudioChrome.current.glass) {
        val colors = MaterialTheme.colorScheme
        val ink = tint ?: when {
            !enabled -> colors.onSurface.copy(alpha = .38f)
            selected -> colors.primary
            else -> colors.onSurface
        }
        val icon = when (glyph) {
            SpGlyph.BACK -> SpectraIcons.Back
            SpGlyph.EXPORT -> SpectraIcons.Export
            SpGlyph.MENU -> SpectraIcons.MoreVert
            SpGlyph.CLOSE -> SpectraIcons.Cancel
            SpGlyph.SEARCH -> SpectraIcons.Search
            SpGlyph.CHECK -> SpectraIcons.Check
            SpGlyph.PLUS -> SpectraIcons.Add
            SpGlyph.GRID -> SpectraIcons.GridView
            SpGlyph.EYEDROPPER -> SpectraIcons.Eyedropper
            else -> null
        }
        val press = remember { MutableInteractionSource() }
        val shown=androidx.compose.animation.animateColorAsState(
            ink,if(LocalSpReduceMotion.current)SpMotion.snap() else SpMotion.easeOut(145),
            label="materialChromeTint",
        )
        IconButton(
            onClick = onClick, enabled = enabled, interactionSource = press,
            modifier = modifier.size(SpDesign.hitSize).liquidControl(press, enabled, selected).semantics { contentDescription = title },
        ) {
            // Only the glyph dips; the 48dp interaction and accessibility
            // rectangle remains fixed. Tint moves in draw, not composition.
            val size = Modifier.spPressFeedback(press,enabled,.91f)
                .size(if (glyphSize == SpDesign.glyphSize) 24.dp else glyphSize)
            if (icon != null) {
                val painter=rememberVectorPainter(icon)
                Canvas(size){val extent=this.size;with(painter){draw(extent,colorFilter=ColorFilter.tint(shown.value))}}
            } else SpGlyphIcon(glyph,size){shown.value}
        }
        return
    }
    val palette = glassPalette()
    val color = tint ?: when {
        !enabled -> palette.ink.copy(alpha = .38f)
        selected -> palette.accent
        else -> palette.ink.copy(alpha = .94f)
    }
    val press = remember { MutableInteractionSource() }
    // C05: the tint cross-fades between states and the glyph dips under the finger.
    val shown = androidx.compose.animation.animateColorAsState(
        color, if (LocalSpReduceMotion.current) SpMotion.snap() else SpMotion.easeOut(180), label = "chromeTint",
    )
    Box(
        modifier
            .size(SpDesign.hitSize)
            .liquidControl(press, enabled, selected)
            .studioPressLight(press)
            .clickable(
                interactionSource = press,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        SpGlyphIcon(glyph, Modifier.spPressFeedback(press, enabled, SpMotion.PRESS_SCALE_GLYPH).size(glyphSize)) {
            shown.value
        }
    }
}

/** BrowserSelection: orange 2dp inner stroke + 6% orange fill when selected; never inverted. */
internal fun Modifier.spBrowserSelection(selected: Boolean, radius: Dp = SpDesign.cardRadius): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .clip(shape)
        .background(if (selected) SpStyle.accent.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.035f))
        .border(if (selected) 2.dp else 1.dp, if (selected) SpStyle.accent else Color.White.copy(alpha = 0.09f), shape)
}

/** [spBrowserSelection] whose ring width, ring colour and fill cross-fade on a change (C05). */
@Composable
internal fun Modifier.spBrowserSelectionAnimated(selected: Boolean, radius: Dp = SpDesign.cardRadius,
    ink: Color = Color.White, accent: Color = SpStyle.accent): Modifier {
    // One timeline read only in draw. An animating stroke must not recompose
    // or re-measure an entire stock row on each frame.
    val reduce = LocalSpReduceMotion.current
    val progress = androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1f else 0f, if (reduce) SpMotion.snap() else SpMotion.easeOut(200), label = "stockRing",
    )
    return this.clip(RoundedCornerShape(radius)).drawWithContent {
        val t = progress.value
        drawRect(lerp(ink.copy(alpha = 0.035f), accent.copy(alpha = 0.06f), t))
        drawContent()
        val w = (1f + t).dp.toPx()
        if (size.minDimension > w) {
            drawRoundRect(
                color = lerp(ink.copy(alpha = 0.09f), accent, t),
                topLeft = Offset(w / 2f, w / 2f), size = Size(size.width - w, size.height - w),
                cornerRadius = CornerRadius((radius.toPx() - w / 2f).coerceAtLeast(0f)), style = Stroke(w),
            )
        }
    }
}

/** Single pointer owner: Material ripple plus bounded tactile settle; glass keeps its contact point. */
internal fun Modifier.spClickable(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier =
    composed {
        val press = remember { MutableInteractionSource() }
        val glass = LocalStudioChrome.current.glass
        liquidControl(press, enabled).clickable(
            interactionSource = press,
            indication = if (glass) null else LocalIndication.current,
            enabled = enabled, role = role, onClick = onClick,
        ).then(if (glass) Modifier else Modifier.spPressFeedback(press, enabled, .95f))
    }

/** Fixed inks for the original material covers. They represent packaging,
 * not simulated film colour, UI states, or the dynamic Material scheme. */
internal enum class LabPalette(val ink: Color, val paper: Color, val foil: Color) {
    ALTITUDE(Color(0xFF0B3938), Color(0xFFE5F4DF), Color(0xFFFF8953)),
    SILVER(Color(0xFF191E29), Color(0xFFE0E2E6), Color(0xFFA2CFFF)),
    BLUE(Color(0xFF0A235B), Color(0xFFCADDF8), Color(0xFF69EFE3)),
    NOCTURNE(Color(0xFF261B27), Color(0xFFFFD8A7), Color(0xFFFF754E)),
    UMBER(Color(0xFF442B1D), Color(0xFFFFE0AC), Color(0xFFFF934C)),
    CARBON(Color(0xFF19161B), Color(0xFFF8D6D6), Color(0xFFF54953)),
    DOUBLE(Color(0xFF14181C), Color(0xFFE4E2D9), Color(0xFFF6BD49)),
    REVERSAL(Color(0xFF2A2027), Color(0xFFFFEED1), Color(0xFFED736C)),
    PRINT(Color(0xFF152932), Color(0xFFE0ECD8), Color(0xFF60BDBF)),
    LUMEN(Color(0xFF402139), Color(0xFFFFF1CD), Color(0xFFFF9C64)),
    QUARTZ(Color(0xFF092E31), Color(0xFFFFF3DA), Color(0xFF8DDFC8)),
    PRISM(Color(0xFF1A1740), Color(0xFFF6F1FF), Color(0xFFAC98FF)),
}

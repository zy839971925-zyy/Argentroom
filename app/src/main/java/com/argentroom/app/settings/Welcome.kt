// Argentroom · First light. GPL-3.0-only.
// A rehearsal with the production controls. It has no editor, export queue,
// storage writer or permission launcher. Photo credits: docs/FIRST_LIGHT.md.
package com.argentroom.app.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.argentroom.app.R
import com.argentroom.app.editor.CompareSlider
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.render.rememberLeasedImage
import com.argentroom.app.render.retirePreviewBitmap
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.silverphase.SpOptionRail
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.ui.Darkroom
import com.argentroom.app.ui.Dropdown
import com.argentroom.app.ui.StudioBarContrast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Lesson(val label: Int, val title: Int, val body: Int) {
    FILM(R.string.sp_stage_film, R.string.screen_intro_look_title, R.string.screen_intro_look_body),
    COMPARE(R.string.lab_proof_show, R.string.screen_intro_tap_title, R.string.screen_intro_tap_body),
    EXPORT(R.string.sp_export, R.string.screen_intro_save_title, R.string.screen_intro_save_body),
}

private const val PLATE_RATIO = 542f / 509f

private data class LightTable(val original: Bitmap, val film: Bitmap)

/** No network or access to the personal gallery. Two registered, full-colour
 * teaching plates are enough, even when the user returns to this guide. */
@Composable
private fun rememberPlates(): LightTable? {
    val resources = LocalResources.current
    val plates by produceState<LightTable?>(null, resources) {
        var original: Bitmap? = null
        var film: Bitmap? = null
        try {
            withContext(Dispatchers.Default) {
                val options = BitmapFactory.Options().apply { inScaled = false }
                original = BitmapFactory.decodeResource(resources, R.drawable.guide_harbour, options)
                film = BitmapFactory.decodeResource(resources, R.drawable.guide_harbour_800t, options)
            }
            val a = original
            val b = film
            if (a != null && b != null && a.width == b.width && a.height == b.height) {
                value = LightTable(a, b)
                awaitDispose { }
            }
        } finally {
            original?.let(::retirePreviewBitmap)
            film?.let(::retirePreviewBitmap)
        }
    }
    return plates
}

/** Production split view, including its keyboard, magnifier and TalkBack
 * actions. When switching film, reveal the second exposure from the right:
 * the same physical orientation as the comparison divider. */
@Composable
private fun ProofWindow(plates: LightTable?, lesson: Lesson, selected: Boolean, modifier: Modifier) {
    val frame = RoundedCornerShape(18.dp)
    Box(
        modifier.aspectRatio(PLATE_RATIO)
            .clip(frame).background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f), frame)
            .testTag("first_light.frame"),
        contentAlignment = Alignment.Center,
    ) {
        if (plates == null) {
            SpGlyphIcon(SpGlyph.APERTURE, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(28.dp))
        } else if (lesson == Lesson.COMPARE) {
            CompareSlider(plates.original, plates.film)
        } else {
            val a = rememberLeasedImage(plates.original) ?: return@Box
            val b = rememberLeasedImage(plates.film) ?: return@Box
            val reveal = animateFloatAsState(
                targetValue = if (lesson == Lesson.EXPORT || selected) 1f else 0f,
                animationSpec = if (LocalSpReduceMotion.current) snap() else tween(320),
                label = "firstLightReveal",
            )
            val caption = stringResource(R.string.guide_neon)
            Box(Modifier.fillMaxSize().semantics { contentDescription = caption }) {
                Image(a, null, Modifier.fillMaxSize())
                Image(b, null, Modifier.fillMaxSize().drawWithContent {
                    val fraction = reveal.value
                    if (fraction >= 1f) drawContent()
                    else if (fraction > 0f) clipRect(left = size.width * (1f - fraction)) {
                        this@drawWithContent.drawContent()
                    }
                })
            }
        }
    }
}

@Composable
private fun FirstLightControls(
    lesson: Lesson, onLesson: (Lesson) -> Unit, selected: Boolean, onFilm: (Boolean) -> Unit,
    format: ExportFormat, onFormat: (ExportFormat) -> Unit,
    startScreen: StartScreen? = null, onStartScreen: ((StartScreen) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val page = stringResource(R.string.screen_welcome_page_indicator, lesson.ordinal + 1, Lesson.entries.size)
    val denseType = LocalDensity.current.fontScale >= 1.4f
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (denseType) 6.dp else 10.dp)) {
        SpOptionRail(
            options = Lesson.entries.map { it to stringResource(it.label) },
            current = lesson, pageNavigation = true,
            labelStyle = if (denseType) SpDesign.parameter.copy(fontSize = 12.5.sp) else SpDesign.parameter,
            modifier = Modifier.fillMaxWidth().testTag("first_light.pages").semantics { stateDescription = page },
            onSelect = onLesson,
        )
        Text(
            stringResource(lesson.title),
            style = if (denseType) MaterialTheme.typography.titleLarge.copy(lineHeight = 25.sp) else MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold, color = colors.onSurface,
            modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
        )
        val explanation = if (lesson == Lesson.EXPORT && format == ExportFormat.PNG) R.string.guide_png else lesson.body
        Text(
            stringResource(explanation), style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant, modifier = Modifier.testTag("first_light.explanation"),
        )
        when (lesson) {
            Lesson.FILM -> SpOptionRail(
                options = listOf(false to stringResource(R.string.sp_state_original), true to "Velvia 50"),
                current = selected, onSelect = onFilm,
                labelStyle = if (denseType) SpDesign.parameter.copy(fontSize = 12.5.sp) else SpDesign.parameter,
                modifier = Modifier.fillMaxWidth().testTag("first_light.stock"),
            )
            Lesson.COMPARE -> Unit
            Lesson.EXPORT -> {
                val resources = LocalResources.current
                Dropdown(
                    label = stringResource(R.string.tool_export_format),
                    selected = format,
                    options = listOf(ExportFormat.JPEG, ExportFormat.PNG),
                    display = { resources.getString(if (it == ExportFormat.PNG)
                        R.string.tool_export_format_png else R.string.tool_export_format_jpeg) },
                    onSelect = onFormat,
                    modifier = Modifier.fillMaxWidth().testTag("first_light.format"),
                )
            }
        }
        if (startScreen != null && onStartScreen != null) {
            Column(
                Modifier.fillMaxWidth().padding(top = if (denseType) 2.dp else 4.dp),
                verticalArrangement = Arrangement.spacedBy(if (denseType) 4.dp else 6.dp),
            ) {
                Text(
                    stringResource(R.string.screen_welcome_start_screen),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
                SpOptionRail(
                    options = listOf(
                        StartScreen.LIBRARY to stringResource(R.string.start_screen_library),
                        StartScreen.CAMERA to stringResource(R.string.start_screen_camera),
                    ),
                    current = startScreen,
                    onSelect = onStartScreen,
                    labelStyle = if (denseType) SpDesign.parameter.copy(fontSize = 12.5.sp) else SpDesign.parameter,
                    modifier = Modifier.fillMaxWidth().testTag("first_light.start_screen"),
                )
            }
        }
    }
}

/**
 * Shared by the cold start and Settings. Only the explicit finish actions
 * may leave this surface. A pending VIEW, SEND or shortcut always wins:
 * those calls pass no pick/camera actions and keep the incoming work intact.
 */
@Composable
internal fun WelcomeFlow(
    onFinish: () -> Unit,
    onPick: (() -> Unit)? = null,
    onCamera: (() -> Unit)? = null,
    startScreen: StartScreen? = null,
    onStartScreen: ((StartScreen) -> Unit)? = null,
) {
    var lesson by rememberSaveable { mutableStateOf(Lesson.FILM) }
    var selected by rememberSaveable { mutableStateOf(true) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.JPEG) }
    val plates = rememberPlates()
    BackHandler(enabled = lesson != Lesson.FILM) { lesson = Lesson.entries[lesson.ordinal - 1] }
    Darkroom {
        StudioBarContrast(dark = true)
        val colors = MaterialTheme.colorScheme
        Box(
            Modifier.fillMaxSize().background(colors.surface).safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val font = LocalDensity.current.fontScale.coerceIn(1f, 2f)
            val side = if (font >= 1.4f) 10.dp else 20.dp
            Column(Modifier.widthIn(max = 1024.dp).fillMaxSize().padding(horizontal = side)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SpGlyphIcon(SpGlyph.APERTURE, colors.primary, Modifier.size(24.dp))
                    Text(
                        stringResource(R.string.app_name), color = colors.onSurface,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onFinish,
                        modifier = Modifier.heightIn(min = 48.dp).spControlId("ar_welcome_dismiss"),
                    ) {
                        Text(stringResource(if (lesson == Lesson.EXPORT) R.string.sp_done else R.string.screen_welcome_skip))
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val wide = maxWidth >= 520.dp && maxWidth > maxHeight
                    // Reserve room for the actual instruction at large type
                    // before sizing the photo. The same cap applies on all pages.
                    val copyRoom = if (font >= 1.4f) 228.dp + 170.dp * (font - 1f) else 210.dp + 146.dp * (font - 1f)
                    val minPlateHeight = if (font >= 1.4f) 104.dp else 138.dp
                    val maxPlateHeight = maxOf(minPlateHeight, minOf(maxHeight * .58f, maxHeight - copyRoom))
                    val scroll = rememberScrollState()
                    val controls: @Composable () -> Unit = {
                        FirstLightControls(
                            lesson, { lesson = it }, selected, { selected = it }, format, { format = it },
                            startScreen = startScreen, onStartScreen = onStartScreen,
                        )
                    }
                    if (wide) {
                        val inset = ((maxHeight - 230.dp) / 2).coerceIn(8.dp, 68.dp)
                        Row(
                            Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                        ) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                ProofWindow(plates, lesson, selected, Modifier)
                            }
                            Column(
                                Modifier.weight(1f).fillMaxHeight().verticalScroll(scroll)
                                    .padding(top = inset, bottom = 8.dp),
                            ) { controls() }
                        }
                    } else {
                        // Register the frame AND the tabs. Centring each page by its own
                        // height moved the lamp when Compare replaced the stock selector.
                        // Keep a small top inset on short/large-type devices; no fixed text
                        // heights, and the whole panel still scrolls past the pinned actions.
                        val plateHeight = minOf(minOf(maxWidth, 486.dp) / PLATE_RATIO, maxPlateHeight)
                        val reserve = 260.dp * font
                        val inset = ((maxHeight - plateHeight - reserve) / 2).coerceIn(if (font >= 1.4f) 4.dp else 8.dp, 68.dp)
                        Column(
                            Modifier.widthIn(max = 486.dp).fillMaxSize().verticalScroll(scroll)
                                .padding(top = inset, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(if (font >= 1.4f) 8.dp else 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ProofWindow(plates, lesson, selected, Modifier.heightIn(max = maxPlateHeight))
                            controls()
                        }
                    }
                }
                val actionPadding = if (font >= 1.4f) {
                    PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                } else ButtonDefaults.ContentPadding
                Row(
                    Modifier.widthIn(max = 486.dp).align(Alignment.CenterHorizontally)
                        .fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onCamera != null) {
                        OutlinedButton(
                            onClick = onCamera, contentPadding = actionPadding, modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("first_light.camera"),
                        ) { Text(stringResource(R.string.spcam_entry)) }
                    }
                    Button(
                        onClick = onPick ?: {
                            if (lesson == Lesson.EXPORT) onFinish() else lesson = Lesson.entries[lesson.ordinal + 1]
                        },
                        contentPadding = actionPadding,
                        modifier = Modifier.weight(1.35f).heightIn(min = 52.dp).testTag("first_light.primary"),
                    ) {
                        Text(stringResource(when {
                            onPick != null -> R.string.editor_open_photo
                            lesson != Lesson.EXPORT -> R.string.screen_welcome_next
                            else -> R.string.screen_welcome_get_started
                        }))
                    }
                }
            }
        }
    }
}

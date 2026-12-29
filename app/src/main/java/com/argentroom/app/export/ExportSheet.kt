/*
 * Argentroom for Android — Lightroom-style export options sheet (§6a/§6b). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * A format-aware export bottom sheet modeled on Lightroom mobile's export UI (RE'd from lrmobile:
 * format → format-specific options → dimensions → colour → naming → metadata), replacing the old
 * "export with whatever's in Settings" flow. UI only — the chosen [ExportOptions] drive the
 * post-engine encode in MainActivity, so there is no engine param and no parity impact.
 */
package com.argentroom.app.export

import com.argentroom.app.settings.StudioSwitch
import com.argentroom.app.silverphase.SpOptionRail
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.silverphase.rememberSpHaptics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.look.*
import com.argentroom.app.ui.*
import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.argentroom.app.render.rememberLeasedImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argentroom.engine.ColorSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    options: ExportOptions,
    onOptionsChange: (ExportOptions) -> Unit,
    colorSpace: ColorSpace,
    onColorSpaceChange: (ColorSpace) -> Unit,
    cctf: Boolean,
    onCctfChange: (Boolean) -> Unit,
    keepGps: Boolean,
    onKeepGpsChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    // Saved export presets: their names, the one the sheet's state matches (null = custom), and
    // the three things you can do with them. Defaults keep the sheet usable without presets.
    presetNames: List<String> = emptyList(),
    selectedPreset: String? = null,
    onSelectPreset: (String) -> Unit = {},
    onSavePreset: (String) -> Unit = {},
    onDeletePreset: (String) -> Unit = {},
    /** Current editor preview, for the delivery summary. Read only, never recycled here. */
    previewBitmap: Bitmap? = null,
    /**
     * Apply this edit and these export settings to more photos (batch export), or null when
     * that is not possible right now. The sheet only offers it; the caller picks the photos.
     */
    onBatchExport: (() -> Unit)? = null,
    /**
     * The open photo's own film edge (camera.filmEdge.active) is on. It outranks the export
     * frame, so the sheet says so instead of offering a second frame (C05, one frame only).
     */
    engineFilmEdge: Boolean = false,
    /**
     * Export the open photo and one more as a half-frame pair (HalfFramePair.kt), or null when
     * that is not possible right now. The caller picks the second photo.
     */
    onHalfFramePair: (() -> Unit)? = null,
    /**
     * Non-null: the sheet exports this many photos from the Library, each with its own saved
     * edit (LibraryExport.kt). Their colour space is part of each edit, so the sheet hides the
     * Colour section, the scene-linear format (it exports the decode, not an edit) and the
     * split button's menu of single-photo variants.
     */
    photoCount: Int? = null,
    /** False draws the same body on a plain surface: for previews and screenshot tests (#456). */
    inSheet: Boolean = true,
    globalFrame: FrameSpec? = null,
    /** Grade request, not just the preset card: restored edits can use LC with other stocks. */
    filmicLc: Boolean = false,
    defaultFastRender: Boolean = true,
    /** The photo and settings remain inspectable before its engine can write. */
    confirmUnavailableText: String? = null,
    confirmNoticeText: String? = null,
    onCancelConfirmation: (() -> Unit)? = null,
    archiveOriginals: Boolean = false,
) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    var savingPreset by remember { mutableStateOf(false) }
    var managingPresets by remember { mutableStateOf(false) }
    // Dropdown's `display` is a plain (non-composable) lambda, so stringResource cannot go inside
    // it. LocalResources is the lint-approved read and, unlike LocalContext.current.getString,
    // recomposes when the configuration changes (locale, font scale).
    val resources = LocalResources.current
    // This is the delivery contract used by single photos, pairs and the
    // library. Do not estimate an engine size from this cap or the preview.
    val outputEdge = options.targetLongEdge()
    val customSize = options.size == ExportSize.CUSTOM
    val largeType = LocalDensity.current.fontScale >= 1.35f
    ExportSheetFrame(inSheet, onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // The app runs edge-to-edge, and `adjustResize` alone does not lift Compose
                // content above the keyboard: without this the IME covers the file-name field
                // -- the one control in the app a user must type into to name an export.
                // Order matters: imePadding has to come BEFORE verticalScroll, or the scroll
                // viewport is sized without the inset and the field stays underneath.
                // ModalBottomSheet already handles the navigation-bar inset itself.
                .imePadding()
                .spControlId("ar_export_options_scroll")
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (largeType) 12.dp else 16.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val isSceneLinear = options.format == ExportFormat.SCENE_LINEAR_TIFF
            val manyPhotos = photoCount != null
            // Header: what is being saved (the photo) and how (one summary line), so the
            // choices below read as optional changes rather than a form to fill in.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (largeType) 8.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val headerPreview=previewBitmap?.let{rememberLeasedImage(it)}
                if (headerPreview != null) {
                    Image(
                        bitmap = headerPreview,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(if (largeType) 44.dp else 56.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (archiveOriginals) {
                            stringResource(R.string.archive_develop_title)
                        } else if (photoCount != null) {
                            pluralStringResource(R.plurals.library_export_title, photoCount, photoCount)
                        } else {
                            stringResource(R.string.tool_export_title)
                        },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.spControlId("ar_export_sheet").semantics { heading() },
                    )
                    val summary = buildList {
                        if (archiveOriginals && photoCount != null)
                            add(resources.getQuantityString(R.plurals.library_export_title, photoCount, photoCount))
                        add(resources.getString(options.format.labelRes()))
                        if (!options.format.isHighBitDepth()) {
                            add(when {
                                !customSize -> resources.getString(options.size.labelRes)
                                outputEdge == null -> resources.getString(R.string.tool_export_size_full)
                                else -> resources.getString(R.string.export_edge_cap, outputEdge)
                            })
                        }
                        if (!isSceneLinear && !manyPhotos) add(resources.getString(colorSpace.labelRes()))
                        if (!isSceneLinear && !manyPhotos) {
                            val chosen = globalFrame?.let(options::resolveFrameDefault) ?: options
                            if (engineFilmEdge) add(resources.getString(R.string.studio_edge))
                            else if (!chosen.effectiveFrame().isNone) add(resources.getString(chosen.frameSpec.style.labelRes))
                        }
                    }.joinToString(" · ")
                    Text(
                        summary,
                        modifier = Modifier.fillMaxWidth().spControlId("ar_export_size_summary"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!isSceneLinear && !archiveOriginals) {
                ExportRouteControl(
                    mode = options.renderMode,
                    defaultFast = defaultFastRender,
                    onChange = { onOptionsChange(options.copy(renderMode = it)) },
                )
            }
            if (confirmUnavailableText != null) Text(
                confirmUnavailableText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onCancelConfirmation != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.editor_export_waiting_preview),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = onCancelConfirmation) {
                        Text(stringResource(R.string.editor_cancel))
                    }
                }
            } else if (confirmNoticeText != null && confirmNoticeText != confirmUnavailableText) {
                Text(confirmNoticeText, style = MaterialTheme.typography.bodyMedium)
            }
            // The first viewport owns the route and action. The remaining file
            // settings scroll together, including on narrow or large-text displays.
            if (archiveOriginals) {
                Text(stringResource(R.string.archive_develop_brief), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (manyPhotos) {
                StudioButton(
                    onClick = onExport,
                    enabled = !isSceneLinear && confirmUnavailableText == null &&
                        (!archiveOriginals || com.argentroom.app.camera.archiveDevelopSupports(options.format)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).spControlId("ar_export_confirm"),
                ) {
                    Icon(SpectraIcons.Export, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (archiveOriginals) R.string.archive_develop_start_action else R.string.tool_export_action))
                }
            } else {
                // The actions do not move or share a hit handler when their glass skins fuse.
                val split: @Composable RowScope.() -> Unit = {
                    StudioButton(
                        onClick = onExport,
                        enabled = confirmUnavailableText == null && onCancelConfirmation == null,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp).spControlId("ar_export_confirm"),
                        shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 4.dp, bottomEnd = 4.dp),
                    ) {
                        Icon(SpectraIcons.Export, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.tool_export_action))
                    }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        StudioButton(
                            onClick = { menu = true },
                            glassAccent = false,
                            shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 20.dp, bottomEnd = 20.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.heightIn(min = 56.dp).semantics {
                                contentDescription = resources.getString(R.string.tool_export_more_options)
                            },
                        ) {
                            Icon(SpectraIcons.ChevronDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.tool_export_preset_save)) },
                                onClick = { menu = false; savingPreset = true },
                            )
                            if (presetNames.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.tool_export_preset_manage)) },
                                    onClick = { menu = false; managingPresets = true },
                                )
                            }
                            // Shown disabled rather than hidden when this photo or format
                            // cannot use them, so the menu does not change shape under the
                            // user (m3-design-language, menus: disabled, not removed).
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.tool_export_batch)) },
                                enabled = onBatchExport != null && !isSceneLinear,
                                onClick = { menu = false; onBatchExport?.invoke() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.tool_export_half_frame_pair)) },
                                enabled = onHalfFramePair != null,
                                onClick = { menu = false; onHalfFramePair?.invoke() },
                            )
                        }
                    }
                }
                val gap = Arrangement.spacedBy(2.dp)
                if (LocalStudioChrome.current.glass) {
                    LiquidToolbarRow(rowModifier = Modifier.fillMaxWidth(), arrangement = gap, content = split)
                } else Row(Modifier.fillMaxWidth()) {
                    Row(Modifier.weight(1f), horizontalArrangement = gap, content = split)
                }
            }

            if (archiveOriginals) {
                ExportRouteControl(mode=options.renderMode,defaultFast=defaultFastRender,
                    onChange={onOptionsChange(options.copy(renderMode=it))})
                Text(stringResource(R.string.archive_develop_contract), style=MaterialTheme.typography.bodyMedium,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (manyPhotos) {
                Text(
                    stringResource(R.string.library_export_own_edits),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (filmicLc) {
                // Scene-linear exports bypass the entire grade. Encoded sRGB still runs it
                // in a 16/32-bit container; do not infer the grade from the file depth.
                val usesLc = !isSceneLinear && FilmicLcStandard.supports(colorSpace, cctf)
                Text(
                    stringResource(if (usesLc) R.string.export_lc_applied else R.string.export_lc_skipped),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (usesLc) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            HorizontalDivider()

            // --- Saved presets: one tap sets every choice below ---
            if (presetNames.isNotEmpty()) {
                val customLabel = stringResource(R.string.tool_export_preset_custom)
                Dropdown(
                    label = stringResource(R.string.tool_export_preset),
                    selected = selectedPreset,
                    options = listOf<String?>(null) + presetNames,
                    display = { it ?: customLabel },
                    onSelect = { name -> if (name != null) onSelectPreset(name) },
                )
            }

            // --- Format (+ format-specific quality) ---
            Dropdown(
                label = stringResource(R.string.tool_export_format),
                selected = options.format,
                options = ExportFormat.entries.filter {
                    (!manyPhotos || it != ExportFormat.SCENE_LINEAR_TIFF) &&
                        (!archiveOriginals || com.argentroom.app.camera.archiveDevelopSupports(it))
                },
                display = { resources.getString(it.labelRes()) },
                onSelect = { onOptionsChange(options.copy(format = it)) },
                anchorModifier = Modifier.spControlId("ar_export_format"),
                itemModifier = {
                    if (it == ExportFormat.JPEG) Modifier.spControlId("ar_export_format_jpeg")
                    else Modifier
                },
            )
            if (options.format == ExportFormat.JPEG || options.format == ExportFormat.ULTRA_HDR) {
                IntSlider(
                    label = stringResource(R.string.tool_export_quality),
                    value = options.jpegQuality,
                    range = 10..100,
                    default = 90,
                    onValueChange = { onOptionsChange(options.copy(jpegQuality = it)) },
                )
            }
            if (isSceneLinear) {
                Text(
                    stringResource(R.string.tool_export_scene_linear_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            // --- Dimensions (post-render downscale, like Lightroom) ---
            Text(
                stringResource(R.string.tool_export_size_heading),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            if (options.format.isHighBitDepth()) {
                Text(
                    stringResource(R.string.tool_export_high_bit_depth_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Dropdown(
                    label = stringResource(R.string.tool_export_dimensions),
                    selected = options.size,
                    options = ExportSize.entries.toList(),
                    display = { resources.getString(it.labelRes) },
                    onSelect = { onOptionsChange(options.copy(size = it)) },
                )
                if (customSize) {
                    OutlinedTextField(
                        value = if (options.customLongEdge <= 0) "" else options.customLongEdge.toString(),
                        onValueChange = { v ->
                            onOptionsChange(options.copy(customLongEdge = v.filter(Char::isDigit).take(5).toIntOrNull() ?: 0))
                        },
                        label = { Text(stringResource(R.string.tool_export_long_edge)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().spControlId("ar_export_long_edge"),
                    )
                    Text(
                        stringResource(
                            if (outputEdge == null) R.string.export_edge_empty else R.string.tool_export_custom_clamp,
                            ExportOptions.MIN_CUSTOM_EDGE,
                            ExportOptions.MAX_CUSTOM_EDGE,
                        ),
                        modifier = Modifier.fillMaxWidth().spControlId("ar_export_custom_rule").semantics {
                            if (outputEdge == null) liveRegion = LiveRegionMode.Polite
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (outputEdge == null) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (outputEdge != null) {
                    val clamped = customSize && outputEdge != options.customLongEdge
                    // A preset can carry an out-of-range value, too. Tell the user
                    // what the writer will use without rewriting a half-typed value.
                    Text(
                        stringResource(R.string.export_edge_after_render, outputEdge),
                        modifier = Modifier.fillMaxWidth().spControlId("ar_export_output_cap").semantics {
                            if (clamped) liveRegion = LiveRegionMode.Polite
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (clamped) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider()

            // One control surface per photo. A batch has no editor rail of its own.
            val batchCanFrame = manyPhotos && !archiveOriginals && !options.format.isHighBitDepth() && !isSceneLinear
            if (manyPhotos && !archiveOriginals && !batchCanFrame) {
                Text(
                    stringResource(R.string.tool_export_border_high_bit_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ExportDisclosure(
                label = stringResource(if (advanced) R.string.widget_advanced_hide else R.string.widget_advanced_show),
                summary = if (advanced) null else stringResource(R.string.export_details_note),
                expanded = advanced,
                controlId = "ar_export_advanced",
                onToggle = { advanced = !advanced },
            ) {
                if (batchCanFrame) {
                    Text(stringResource(R.string.studio_edge), style = MaterialTheme.typography.titleSmall)
                    FilmBorderSection(options, onOptionsChange, null, null, librarySelection = true, globalFrame)
                    HorizontalDivider()
                }
                if (!options.format.isHighBitDepth()) {
                    // Output sharpening is applied after resize and unavailable for full-depth
                    // output. Four options:
                    // a single-select connected row, not a dropdown (M3: menus are for long lists).
                    Text(
                        stringResource(R.string.tool_export_sharpen),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    // At large text sizes four segments cannot hold "Standard" on a phone (#456: cut
                    // to "Stan" at 2x), so the group becomes two connected rows of two.
                    val choices = OutputSharpen.entries
                    val perRow = if (LocalDensity.current.fontScale >= 1.5f) 2 else choices.size
                    Column(
                        Modifier.fillMaxWidth().semantics { selectableGroup() },
                        verticalArrangement = Arrangement.spacedBy(CONNECTED_GAP),
                    ) {
                        choices.chunked(perRow).forEach { row ->
                            SpOptionRail(
                                options = row.map { it to stringResource(it.labelRes) },
                                current = options.sharpen, role = Role.RadioButton,
                                labelStyle = MaterialTheme.typography.labelLarge,
                                onSelect = { onOptionsChange(options.copy(sharpen = it)) },
                            )
                        }
                    }
                }
                // These edits live in the photo recipe, which is still being
                // initialized until the renderer is ready. File/route choices
                // already belong to the export form and stay editable.
                if (!isSceneLinear && !manyPhotos && confirmUnavailableText == null) {
                    HorizontalDivider()

                    // --- Colour ---
                    Dropdown(
                        label = stringResource(R.string.tool_export_color_space),
                        selected = colorSpace,
                        options = ColorSpace.entries.toList(),
                        display = { resources.getString(it.labelRes()) },
                        onSelect = onColorSpaceChange,
                    )
                    SwitchRow(
                        label = stringResource(R.string.tool_export_cctf),
                        checked = cctf,
                        onCheckedChange = onCctfChange,
                        tooltip = stringResource(R.string.tool_export_cctf_help),
                    )
                    // Soft proof: what the preview, rendered in this space, says about the file.
                    ExportProofSection(
                        previewBitmap = previewBitmap,
                        colorSpace = colorSpace,
                        cctf = cctf,
                        spaceName = resources.getString(colorSpace.labelRes()),
                        format = options.format,
                        sharpened = options.effectiveSharpen() != OutputSharpen.NONE,
                    )
                }

                HorizontalDivider()

                // --- Naming + metadata ---
                OutlinedTextField(
                    value = options.customName,
                    onValueChange = { onOptionsChange(options.copy(customName = it)) },
                    label = {
                        // One line: a wrapped label overlaps the outline at large text (#456).
                        Text(
                            stringResource(R.string.tool_export_file_name),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    placeholder = { Text(stringResource(R.string.tool_export_file_name_placeholder)) },
                    supportingText = { Text(stringResource(R.string.tool_export_file_name_tokens)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isSceneLinear) {
                    SwitchRow(
                        label = stringResource(R.string.tool_export_include_gps),
                        checked = keepGps,
                        onCheckedChange = onKeepGpsChange,
                        tooltip = stringResource(R.string.tool_export_include_gps_help),
                    )
                }
            }

            if (savingPreset) {
                var name by remember { mutableStateOf(selectedPreset ?: "") }
                val cleaned = ExportPresetCodec.cleanName(name)
                AlertDialog(
                    onDismissRequest = { savingPreset = false },
                    title = { Text(stringResource(R.string.tool_export_preset_save_title)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { if (it.length <= ExportPresetCodec.MAX_NAME_CHARS) name = it },
                                singleLine = true,
                                label = { Text(stringResource(R.string.tool_export_preset_name)) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (presetNames.any { it.equals(cleaned, ignoreCase = true) }) {
                                Text(
                                    stringResource(R.string.tool_export_preset_overwrite),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { savingPreset = false; onSavePreset(cleaned) },
                            enabled = cleaned.isNotEmpty(),
                        ) { Text(stringResource(R.string.tool_export_preset_save_confirm)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { savingPreset = false }) { Text(stringResource(R.string.tool_cancel)) }
                    },
                )
            }

            if (managingPresets) {
                AlertDialog(
                    onDismissRequest = { managingPresets = false },
                    title = { Text(stringResource(R.string.tool_export_preset_manage)) },
                    text = {
                        // AlertDialog bounds the text slot to the window; scroll inside it
                        // so all 30 presets stay reachable on a phone.
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            for (preset in presetNames) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(preset, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { onDeletePreset(preset) }) {
                                        Text(stringResource(R.string.tool_export_preset_delete))
                                    }
                                }
                            }
                            if (presetNames.isEmpty()) {
                                Text(stringResource(R.string.tool_export_preset_none))
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { managingPresets = false }) { Text(stringResource(R.string.tool_done)) }
                    },
                )
            }

            Text(
                stringResource(R.string.tool_export_attribution),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

/** An output-only route: the live view and global Settings are never written here. */
@Composable
private fun ExportRouteControl(
    mode: ExportRenderMode,
    defaultFast: Boolean,
    onChange: (ExportRenderMode) -> Unit,
) {
    val isFast = mode.fast(defaultFast)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .padding(horizontal = if (LocalDensity.current.fontScale >= 1.35f) 8.dp else 14.dp, vertical = 12.dp),
        ) {
            val title = stringResource(R.string.export_route_title)
            val follow = stringResource(R.string.export_route_reset)
            val titleStyle = MaterialTheme.typography.titleSmall
            val actionStyle = MaterialTheme.typography.labelLarge
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            // A TextButton is measured before a weighted sibling. At a large type size
            // its translation can consume the whole Row; the heading then wraps by letter
            // and the rail just tapped moves out of the viewport. Decide before either state
            // is shown using each real localized one-line width, never the current selection.
            val inlineReset = remember(maxWidth, density, measurer, titleStyle, actionStyle, title, follow) {
                val titlePx = measurer.measure(title, titleStyle, maxLines = 1).size.width
                val actionPx = measurer.measure(follow, actionStyle, maxLines = 1).size.width
                with(density) {
                    titlePx + maxOf(58.dp.roundToPx(), actionPx + 32.dp.roundToPx()) + 8.dp.roundToPx() <= maxWidth.roundToPx()
                }
            }
            val reset: @Composable () -> Unit = {
                TextButton(
                    onClick = { onChange(ExportRenderMode.DEFAULT) },
                    modifier = Modifier.spControlId("ar_export_route_follow_settings"),
                ) { Text(follow) }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (inlineReset) 48.dp else 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = titleStyle, modifier = Modifier.weight(1f).semantics { heading() })
                    if (inlineReset && mode != ExportRenderMode.DEFAULT) reset()
                }
                SpOptionRail(
                    options = listOf(
                        true to stringResource(R.string.export_route_fast),
                        false to stringResource(R.string.export_route_exact),
                    ),
                    current = isFast, role = Role.RadioButton, repeatSelection = true,
                    labelStyle = MaterialTheme.typography.labelLarge,
                    controlId = { if (it) "ar_export_route_fast" else "ar_export_route_exact" },
                    onSelect = { onChange(if (it) ExportRenderMode.FAST else ExportRenderMode.EXACT) },
                )
                Text(
                    stringResource(if (isFast) R.string.export_route_fast_note else R.string.export_route_exact_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!inlineReset && mode != ExportRenderMode.DEFAULT) {
                    Box(Modifier.align(Alignment.End)) { reset() }
                }
            }
        }
    }
}

@Composable
private fun ExportDisclosure(
    label: String,
    summary: String?,
    expanded: Boolean,
    controlId: String,
    onToggle: () -> Unit,
    details: @Composable ColumnScope.() -> Unit,
) {
    val reduce = LocalSpReduceMotion.current
    // Animate only this section's footprint. Dispose the form immediately on
    // collapse, including its IME target and proof bitmap reader.
    Column(Modifier.fillMaxWidth()) {
        DisclosureHeader(label, summary, expanded, controlId, onToggle)
        val reveal = if (reduce) Modifier else Modifier.animateContentSize(SpMotion.smooth028())
        Column(
            Modifier.fillMaxWidth().then(reveal).padding(top = if (expanded) 12.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (expanded) details()
        }
    }
}

@Composable
private fun DisclosureHeader(
    label: String,
    summary: String?,
    expanded: Boolean,
    controlId: String,
    onToggle: () -> Unit,
) {
    val reduce = LocalSpReduceMotion.current
    val target = if (expanded) 180f else 0f
    val description = stringResource(if (expanded) R.string.widget_state_expanded else R.string.widget_state_collapsed)
    val angle = animateFloatAsState(
        target, if (reduce) SpMotion.snap() else SpMotion.smooth028(),
        label = "exportDisclosureChevron",
    )
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (reduce) Modifier else Modifier.animateContentSize(SpMotion.smooth028()))
            .spControlId(controlId).semantics { stateDescription = description },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                if (summary != null) Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                SpectraIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (reduce) target else angle.value },
                tint = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The modal sheet in the app; a plain surface where a window cannot open (layoutlib). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheetFrame(inSheet: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (inSheet) {
        // In a short window (or with large text), a half-height stop can put
        // focus in the scroller while clipping the control outside the modal.
        // Give the form the viewport before scrolling. Keep the normal
        // partial stop on roomier displays, and dismissal in both.
        val needsRoom = localConfigurationHeightDp() < 760 || LocalDensity.current.fontScale >= 1.5f
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = if (needsRoom) setOf(SheetValue.Hidden, SheetValue.Expanded) else SheetValue.entries.toSet(),
        )
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, content = content)
    } else {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(content = content) }
    }
}

@Composable
internal fun FilmBorderSection(
    options: ExportOptions,
    onOptionsChange: (ExportOptions) -> Unit,
    previewBitmap: Bitmap?,
    caption: String?,
    librarySelection: Boolean,
    globalFrame: FrameSpec? = null,
) {
    if (globalFrame != null) {
        val resolved = options.resolveFrameDefault(globalFrame)
        val inheritLabel = stringResource(R.string.export_use_global_frame)
        val pulse = rememberSpHaptics()
        val inheritFrame: (Boolean) -> Unit = { inherit ->
            pulse.select()
            onOptionsChange(
                if (inherit) options.copy(useGlobalFrame = true)
                else options.withFrame(resolved.frameSpec),
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = options.useGlobalFrame, role = Role.Switch, onValueChange = inheritFrame,
            ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(inheritLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            StudioSwitch(options.useGlobalFrame, onCheckedChange = inheritFrame)
        }
        if (options.useGlobalFrame) {
            Text(
                stringResource(globalFrame.style.labelRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!globalFrame.isNone) {
                // Review 1.4.6 #1: the delivery proof shows what THIS output gets, which the
                // format decides. A saved frame the format cannot carry is a future setting.
                if (!librarySelection) {
                    if (options.carriesFrame) OutputFrameProof(previewBitmap, globalFrame, caption)
                    else FutureFrameNote(options.format)
                } else {
                    SampleFrameControls(globalFrame, onChange = null)
                    if (options.carriesFrame) BorderOutputNote() else FutureFrameNote(options.format)
                }
            }
            return
        }
    }
    if (librarySelection) {
        // A library selection can contain many independent crops and captions.
        // Do not open a user's first photo or imply all copies will be identical.
        SampleFrameControls(options.frameSpec) { onOptionsChange(options.withFrame(it)) }
        if (!options.frameSpec.isNone) {
            if (options.carriesFrame) BorderOutputNote() else FutureFrameNote(options.format)
        }
        return
    }
    // Single-photo controls are mounted by the editor only.
    FrameControls(
        spec = options.frameSpec,
        onChange = { onOptionsChange(options.withFrame(it)) },
        preview = previewBitmap,
        frameless = !options.carriesFrame && !options.frameSpec.isNone,
        caption = caption,
        captionKnown = true,
    )
    // Never paint the saved frame as "the output" when the writer will force FrameSpec.NONE:
    // that showed both the frameless notice and a framed proof at once (review 1.4.6 #1).
    if (!options.frameSpec.isNone) {
        if (options.carriesFrame) OutputFrameProof(previewBitmap, options.frameSpec, caption)
        else FutureFrameNote(options.format)
    }
}

/**
 * The saved frame is kept but not part of this output. Worded as a future setting, never as a
 * preview, so a PNG16 or scene-linear export cannot look framed before it is written.
 */
@Composable
private fun FutureFrameNote(format: ExportFormat) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().spControlId("ar_export_frame_future"),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.frame_future_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                stringResource(R.string.frame_future_body, stringResource(format.labelRes())),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BorderOutputNote() {
    Text(
        stringResource(R.string.tool_export_border_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun OutputFrameProof(previewBitmap: Bitmap?, spec: FrameSpec, caption: String?) {
    BorderOutputNote()
    // A small framed copy of the current preview, painted by the same code as the export, so
    // what the sheet shows is what the file gets. Painted off the main thread under a preview
    // read lease, not in composition (#270); the old thumbnail stays up until the new one is ready.
    rememberFramedPreview(previewBitmap, spec, BORDER_THUMB_EDGE, caption)?.let { framed ->
        val image=rememberLeasedImage(framed)?:return@let
        Image(
            bitmap = image,
            contentDescription = stringResource(
                R.string.tool_export_border_preview_cd,
                stringResource(spec.style.labelRes),
            ),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp),
        )
    }
}

/** Long edge of the border thumbnail in the export sheet. */
private const val BORDER_THUMB_EDGE = 640

/** Localised display name for an [ExportFormat] (the enum's `display` stays as the log/diagnostic id). */
@StringRes
private fun ExportFormat.labelRes(): Int = when (this) {
    ExportFormat.PNG -> R.string.tool_export_format_png
    ExportFormat.JPEG -> R.string.tool_export_format_jpeg
    ExportFormat.ULTRA_HDR -> R.string.tool_export_format_ultra_hdr
    ExportFormat.TIFF -> R.string.tool_export_format_tiff
    ExportFormat.PNG16 -> R.string.tool_export_format_png16
    ExportFormat.TIFF32F -> R.string.tool_export_format_tiff32f
    ExportFormat.SCENE_LINEAR_TIFF -> R.string.tool_export_format_scene_linear_tiff
}

/** Friendly label for an output [ColorSpace] in the export sheet. */
@StringRes
private fun ColorSpace.labelRes(): Int = when (this) {
    ColorSpace.SRGB -> R.string.tool_color_space_srgb
    ColorSpace.ADOBE_RGB -> R.string.tool_color_space_adobe_rgb
    ColorSpace.PROPHOTO -> R.string.tool_color_space_prophoto
    ColorSpace.REC2020 -> R.string.tool_color_space_rec2020
    ColorSpace.ACES2065_1 -> R.string.tool_color_space_aces2065_1
    ColorSpace.LINEAR_SRGB -> R.string.tool_color_space_linear_srgb
}

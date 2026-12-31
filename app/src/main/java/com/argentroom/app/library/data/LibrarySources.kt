/*
 * Argentroom for Android — explicit source tray. GPL-3.0-or-later.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.library

import com.argentroom.app.ui.liquidControl
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.ui.SpectraIcons

/**
 * Opened only by an explicit tap. Separate one-off edits from batch imports (including
 * their destination) and in-place browsing. The first-run shortcuts still cost one tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryFabMenu(
    onOpenPhoto: () -> Unit,
    onOpenRaw: () -> Unit,
    onImportPhotos: () -> Unit,
    onImportFiles: () -> Unit,
    onChooseFolder: () -> Unit,
    changingFolder: Boolean,
    /** Fixed home navigation owns the bottom edge; keep the import tray in the app bar. */
    compact: Boolean = false,
    onOpenArchive: (() -> Unit)? = null,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.library_sources_add)
    val studioTouch = rememberSpHaptics()
    val open = {
        if (!expanded) {
            studioTouch.select()
            expanded = true
        }
    }
    val colors = MaterialTheme.colorScheme
    val label = Modifier.spControlId("ar_library_add").semantics { contentDescription = title }
    val press = remember { MutableInteractionSource() }
    val angle = animateFloatAsState(
        if (expanded) 45f else 0f,
        if (LocalSpReduceMotion.current) SpMotion.snap() else SpMotion.smooth028(.01f),
        label = "importMenu",
    )
    if (compact) {
        IconButton(onClick = open, modifier = label, interactionSource = press) {
            Icon(
                MaterialSymbols.Add, contentDescription = null,
                tint = colors.primary, modifier = Modifier.size(26.dp).spPressFeedback(press)
                    .graphicsLayer { rotationZ = angle.value },
            )
        }
    } else if (LocalStudioChrome.current.glass) {
        Box(
            label.size(56.dp)
                .liquidControl(press, selected = expanded, face = true).studioPressLight(press)
                .clickable(interactionSource = press, indication = null, role = Role.Button, onClick = open),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                MaterialSymbols.Add, contentDescription = null,
                modifier = Modifier.size(28.dp).spPressFeedback(press).graphicsLayer { rotationZ = angle.value },
                tint = colors.primary,
            )
        }
    } else {
        FloatingActionButton(
            onClick = open, modifier = label.liquidControl(press), interactionSource = press,
            shape = CircleShape,
        ) {
            Icon(MaterialSymbols.Add, contentDescription = null, modifier = Modifier.graphicsLayer { rotationZ = angle.value })
        }
    }
    if (!expanded) return
    // Dismiss synchronously before handing off to the system activity. Neither a slow
    // sheet animation nor a second click in this frame may trigger another launch.
    fun take(action: () -> Unit) {
        if (!expanded) return
        expanded = false
        action()
    }
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = { expanded = false },
        sheetState = sheet,
        containerColor = colors.surfaceContainerLow,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().testTag("library.sources").semantics { paneTitle = title }) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, top = 10.dp, end = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title, modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = { expanded = false }) {
                    Icon(SpectraIcons.Cancel, contentDescription = stringResource(R.string.screen_close))
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp).padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SourceGroup(stringResource(R.string.library_sources_one)) {
                    SourceChoice(
                        R.string.editor_open_photo, SpectraIcons.OpenPhoto, controlId = "ar_library_open_photo",
                    ) { take(onOpenPhoto) }
                    SourceChoice(R.string.editor_source_open_raw, SpectraIcons.ImportRaw) { take(onOpenRaw) }
                    if(onOpenArchive!=null) SourceChoice(R.string.camera_archive_title, SpectraIcons.StageFilm,
                        controlId="ar_library_original_archive") { take(onOpenArchive) }
                }
                SourceGroup(stringResource(R.string.library_sources_many, stringResource(R.string.album_imported))) {
                    SourceChoice(R.string.library_import_photos, SpectraIcons.AddToAlbum) { take(onImportPhotos) }
                    SourceChoice(R.string.library_import_files, SpectraIcons.ImportFiles) { take(onImportFiles) }
                }
                SourceGroup(stringResource(R.string.library_sources_in_place)) {
                    SourceChoice(
                        if (changingFolder) R.string.library_change_folder else R.string.library_choose_folder,
                        SpectraIcons.Folder,
                    ) { take(onChooseFolder) }
                }
            }
        }
    }
}

@Composable
private fun SourceGroup(caption: String, choices: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            caption,
            modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
        )
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh),
            content = choices,
        )
    }
}

@Composable
private fun SourceChoice(
    @StringRes text: Int, icon: ImageVector, controlId: String? = null, action: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).spControlId(controlId)
            .clickable(interactionSource = press, indication = ripple(), role = Role.Button, onClick = action)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(24.dp).spPressFeedback(press))
        Text(
            stringResource(text), modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge, color = colors.onSurface,
        )
    }
}

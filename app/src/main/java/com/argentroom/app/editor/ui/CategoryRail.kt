/*
 * Argentroom for Android — editor category rail. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * The export FAB and the stage/category icons. The stage row, tool row and
 * stage rail themselves live in EditorStageChrome.kt. Stateless; split out of
 * EditorChrome.kt (#273).
 */
package com.argentroom.app.editor

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.look.*
import com.argentroom.app.settings.*
import com.argentroom.app.ui.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.spSwapTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The editor's one primary action. M3: a FAB is for the constructive main action, is hidden
 * rather than disabled when unavailable, and may sit beside a floating toolbar. While an
 * export runs it shows the loading indicator in place of its icon and ignores taps.
 */
@Composable
internal fun ExportFab(exporting: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.editor_action_export)
    val busyLabel = stringResource(R.string.editor_exporting)
    TextTooltip(stringResource(R.string.editor_tooltip_export_gallery)) {
        FloatingActionButton(
            onClick = { if (!exporting) onClick() },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .helpSpot(LocalQuickHelp.current, HelpSpot.EXPORT)
                .semantics { contentDescription = if (exporting) busyLabel else label },
        ) {
            AnimatedContent(exporting, transitionSpec = spSwapTransition(LocalSpReduceMotion.current),
                contentAlignment = Alignment.Center, label = "exportButton") { busy ->
                if (busy) {
                    ExportProgressIndicator(
                        Modifier.size(28.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    Icon(SpectraIcons.Export, contentDescription = null)
                }
            }
        }
    }
}

/**
 * Share beside the rail's Export FAB: exports with the last-used choices and opens the share
 * sheet (or shares the file just saved). Same rules as the FAB: never disabled, inert while
 * an export runs.
 */
@Composable
internal fun ExportShareSmallFab(exporting: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.editor_export_share)
    TextTooltip(label) {
        SmallFloatingActionButton(
            onClick = { if (!exporting) onClick() },
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Icon(SpectraIcons.Share, contentDescription = null)
        }
    }
}

/** Bottom-bar icons for the editor's modes. */
internal fun modeIcon(mode: EditorMode) = when (mode) {
    EditorMode.LOOKS -> SpectraIcons.StageLook
    EditorMode.EDIT -> SpectraIcons.StageFinish
    EditorMode.MASKS -> SpectraIcons.Masks
}

internal fun categoryIcon(c: Category) = when (c) {
    Category.SIMULATION -> SpectraIcons.Simulation
    Category.PAPER -> SpectraIcons.Paper
    Category.PRESETS -> SpectraIcons.Presets
    Category.SOURCE -> SpectraIcons.Source
    Category.EXPOSURE -> MaterialSymbols.Exposure
    Category.TONE_CURVE -> SpectraIcons.ToneCurve
    Category.SCENE_LATITUDE -> MaterialSymbols.Tune
    Category.CONTRAST_MASK -> SpectraIcons.ContrastMask
    Category.RAW_WB -> SpectraIcons.WhiteBalance
    Category.SAT_VIB -> MaterialSymbols.Palette
    Category.PRINT_COLOR -> MaterialSymbols.Colorize
    Category.COUPLERS -> SpectraIcons.Couplers
    Category.FILM_FORMAT -> MaterialSymbols.AspectRatio
    Category.GRAIN -> SpectraIcons.Grain
    Category.HALATION -> SpectraIcons.Halation
    Category.CAMERA_DIFFUSION -> MaterialSymbols.BlurOn
    Category.PRINT_EXPOSURE -> MaterialSymbols.Print
    Category.PREFLASH -> SpectraIcons.Preflash
    Category.ENLARGER -> MaterialSymbols.ZoomIn
    Category.GLARE -> SpectraIcons.Glare
    Category.LENS_BLUR -> MaterialSymbols.BlurOn
    Category.DATE_STAMP -> MaterialSymbols.CameraRoll
    Category.SCANNER -> MaterialSymbols.DocumentScanner
    Category.RAW_CLEANUP -> MaterialSymbols.RawOn
    Category.FRAME -> MaterialSymbols.FilterFrames
    Category.OUTPUT -> SpectraIcons.Output
    Category.DISPLAY -> SpectraIcons.Display
    Category.INPUT -> SpectraIcons.Input
    Category.EXPERIMENTAL -> SpectraIcons.Experimental
    Category.MASKS -> SpectraIcons.Masks
}

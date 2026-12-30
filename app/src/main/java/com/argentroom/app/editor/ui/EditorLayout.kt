/*
 * Argentroom for Android — editor window-size layout rules. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Where the tool panel goes for a given window, following the M3 layout guidance the
 * redesign is built on: window size classes by width (compact < 600dp, medium 600-839dp,
 * expanded 840-1199dp, large >= 1200dp), the photo as the main pane and tools as a
 * supporting pane. The breakpoints are Jetpack WindowManager's [WindowSizeClass] (#457), not
 * local numbers. Pure functions over dp sizes so the rules are unit-tested on the JVM.
 */
package com.argentroom.app.editor

import com.argentroom.app.ui.*
import com.argentroom.app.silverphase.SpStage
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass

/** True only when Crop transitions closed -> open (a user opening it), never for a crop restored already-open on the first composition. */
internal fun cropJustOpened(previouslyOpen: Boolean, nowOpen: Boolean): Boolean =
    nowOpen && !previouslyOpen

/**
 * Phone-layout stage seed for a restored tool cursor. A checkpointed Crop reopens 构图, and a
 * checkpointed FRAME category reopens the 片边 stage: since 1.4.6 the edge desk lives in the
 * bottom dock, so a session written either by 1.4.6 (which projects 片边 onto
 * `activeCategory = FRAME`) or by an older build must not land in the retired tools drawer
 * (review 1.4.6 #4). The persisted format is unchanged; only its reading is migrated.
 */
internal fun restoredSpStageId(tool: EditorToolState?): String? = when {
    tool?.overlay == EditorOverlayTool.CROP -> SpStage.GEOMETRY.id
    tool?.category == Category.FRAME -> SpStage.FILM_EDGE.id
    else -> null
}

/** Categories that are stages in the phone dock rather than rows in the 更多工具 drawer. */
private fun Category.isPhoneDockStage(): Boolean = this == Category.FRAME

/** Phone-layout tool seed for a restored tool cursor: the checkpointed drawer tool, if any. */
internal fun restoredSpToolName(tool: EditorToolState?): String? =
    tool?.category?.takeUnless { it.isPhoneDockStage() }?.name

/** Whether the restored cursor reopens the 更多工具 drawer (never for a dock stage). */
internal fun restoredSpToolsOpen(tool: EditorToolState?): Boolean = restoredSpToolName(tool) != null

/** Where the editor hosts the open tool panel. */
internal enum class EditorPaneMode {
    /** Floating standard bottom sheet over the photo (compact and medium windows). */
    BOTTOM_SHEET,

    /** Docked supporting pane beside the photo (expanded+ windows, landscape phones). */
    SIDE_PANE,
}

/**
 * The M3 window size class of a [widthDp] x [heightDp] window, from WindowManager's V2
 * breakpoints (compact / medium 600 / expanded 840 / large 1200 / extra-large 1600 wide;
 * compact / medium 480 / expanded 900 tall).
 */
internal fun windowSizeClass(widthDp: Float, heightDp: Float): WindowSizeClass =
    WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(widthDp, heightDp)

/** Expanded width class and up: the editor docks a side pane, Settings goes two-pane. */
internal fun WindowSizeClass.isExpandedWidth(): Boolean =
    isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

/** Large width class and up: the wider M3 supporting pane. */
internal fun WindowSizeClass.isLargeWidth(): Boolean =
    isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_LARGE_LOWER_BOUND)

/** Compact height class: below it a bottom sheet would leave almost no photo. */
internal fun WindowSizeClass.isCompactHeight(): Boolean =
    !isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)

/** M3 fixed supporting pane: 360dp in expanded windows, 412dp in large and extra-large. */
internal const val PANE_EXPANDED_DP = 360f
internal const val PANE_LARGE_DP = 412f

/** Narrowest side pane that still fits a labelled slider row comfortably. */
internal const val PANE_MIN_DP = 280f

/** Share of a landscape phone's width the side pane takes before clamping. */
internal const val PANE_LANDSCAPE_FRACTION = 0.34f

/** M3 bottom sheet maximum width; wider windows centre the sheet. */
internal const val SHEET_MAX_WIDTH_DP = 640f

/**
 * Expanded and wider windows always get the side pane. A landscape phone (compact height,
 * wider than tall) gets it too: a bottom sheet there would cover most of a ~360dp-tall
 * photo. Medium windows in portrait (tablet portrait, unfolded foldable) keep the bottom
 * sheet, capped at [SHEET_MAX_WIDTH_DP], because M3 keeps medium windows single-pane.
 */
internal fun editorPaneMode(widthDp: Float, heightDp: Float): EditorPaneMode {
    val sizeClass = windowSizeClass(widthDp, heightDp)
    return when {
        sizeClass.isExpandedWidth() -> EditorPaneMode.SIDE_PANE
        sizeClass.isCompactHeight() && widthDp > heightDp -> EditorPaneMode.SIDE_PANE
        else -> EditorPaneMode.BOTTOM_SHEET
    }
}

/** Side pane width for a window [widthDp] wide (only meaningful in [EditorPaneMode.SIDE_PANE]). */
internal fun sidePaneWidthDp(widthDp: Float): Float {
    // Height does not affect the width class; any positive height will do.
    val sizeClass = windowSizeClass(widthDp, heightDp = 1f)
    return when {
        sizeClass.isLargeWidth() -> PANE_LARGE_DP
        sizeClass.isExpandedWidth() -> PANE_EXPANDED_DP
        else -> (widthDp * PANE_LANDSCAPE_FRACTION).coerceIn(PANE_MIN_DP, PANE_EXPANDED_DP)
    }
}

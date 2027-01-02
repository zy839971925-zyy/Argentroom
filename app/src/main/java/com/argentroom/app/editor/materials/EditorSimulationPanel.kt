/*
 * Argentroom for Android — the editor's film & print simulation panel. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.editor

import com.argentroom.engine.CinemaDevelopment

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.look.*
import com.argentroom.app.ui.*
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope

internal data class ProfileInspection(val asset: String, val title: String)

/** Same profile resolution for the classic panel, phone stages and both desks. */
internal fun ParamsState.profileInspection(ctx: Context, paper: Boolean): ProfileInspection {
    val clock = if (paper) CinemaDevelopment.PRINT else CinemaDevelopment.FILM
    val id = if (paper) printProfile else filmProfile
    val time = if (paper) printDevelopmentSeconds else filmDevelopmentSeconds
    val title = StockCatalog.displayName(ctx, id) +
        if (id == clock.stock) " · ${clock.developer} ${clock.label(time)}" else ""
    return ProfileInspection(clock.asset(id, time), title)
}

/**
 * The Film & print (simulation) panel with its stock-change callbacks: the snackbar that
 * offers Slide mode for a reversal film or the new stock's defaults, and the hand-off to the
 * profile-curve browser. Moved verbatim out of EditorScreen (#273).
 */
@Composable
internal fun EditorSimulationPanel(
    filmPreviewVm: StockPreviewViewModel,
    printPreviewVm: StockPreviewViewModel,
    ctx: Context,
    scope: CoroutineScope,
    state: ParamsState,
    snackbarHost: SnackbarHostState,
    photoDateStamp: String?,
    filmGroups: List<DropdownGroup>,
    printGroups: List<DropdownGroup>,
    stockPreviewHost: (vm: StockPreviewViewModel, forFilm: Boolean) -> StockPreviewHost,
    checkpointEditorSession: () -> Boolean,
    sourceKey: Any?,
    previewBusy: Boolean,
    onOpenFilmCurves: (id: String, name: String) -> Unit,
    onOpenPrintCurves: (id: String, name: String) -> Unit,
    onMeteringMethod:(String?)->Unit,
    part: SimPart = SimPart.FILM_STOCK,
    rawReferenceBrightness: RawReferenceBrightnessControl? = null,
) {
    val printIds = remember(printGroups) { printGroups.flatMap { g -> g.options.map { it.id } } }
    // A black-and-white film only prints on silver paper (on a colour paper it renders orange),
    // so its print list is the silver papers alone.
    val filmIsSilver = SilverPrint.isSilverFilm(state.filmProfile)
    val shownPrintGroups = remember(printGroups, filmIsSilver) {
        if (!filmIsSilver) printGroups else printGroups.mapNotNull { g ->
            g.copy(options = g.options.filter { SilverPrint.canPair(state.filmProfile, it.id) })
                .takeIf { it.options.isNotEmpty() }
        }
    }
    SimulationSection(
        s = state,
        part = part,
        onMeteringMethod=onMeteringMethod,
        rawReferenceBrightness=rawReferenceBrightness,
        photoDateStamp = photoDateStamp,
        filmPreviewHost = stockPreviewHost(filmPreviewVm, true),
        // Explicitly choosing a paper returns to printing, just like the phone picker.
        printPreviewHost = stockPreviewHost(printPreviewVm, false),
        filmGroups = filmGroups,
        printGroups = shownPrintGroups,
        filmStripSourceKey = sourceKey,
        filmStripPaused = previewBusy,
        onOpenFilmCurves = {
            checkpointEditorSession()
            val curve = state.profileInspection(ctx, paper = false)
            onOpenFilmCurves(curve.asset, curve.title)
        },
        onOpenPrintCurves = {
            checkpointEditorSession()
            val curve = state.profileInspection(ctx, paper = true)
            onOpenPrintCurves(curve.asset, curve.title)
        },
        onFilmProfileChange = { id ->
            state.filmicLc = false
            val oldFilm = state.filmProfile
            val changed = id != oldFilm
            state.filmProfile = id
            if (changed) {
                val oldPrint = state.printProfile
                val newPrint = SilverPrint.printAfterFilmChange(
                    oldFilm = oldFilm, newFilm = id, print = oldPrint,
                    lastColourPrint = state.lastColourPrint, available = printIds,
                    targetPrint = com.argentroom.app.silverphase.SpCatalog.stock(ctx, id)?.targetPrint,
                )
                state.lastColourPrint = SilverPrint.colourPrintToRemember(
                    newFilm = id, oldPrint = oldPrint, newPrint = newPrint,
                    remembered = state.lastColourPrint,
                )
                if (newPrint != oldPrint) state.printProfile = newPrint
                val route = FilmRoute(state.scanFilm, state.digitalIntermediate).changeFilm(
                    StockCatalog.isReversalFilm(ctx, oldFilm), StockCatalog.isReversalFilm(ctx, id),
                )
                state.scanFilm = route.scanFilm
                state.digitalIntermediate = route.digitalIntermediate
                val name = StockCatalog.displayName(ctx, id)
                if (SilverPrint.isSilverFilm(id) && newPrint != oldPrint) {
                    offerSnackbarSuggestion(scope, snackbarHost,
                        ctx.getString(R.string.editor_snack_silver_paper, StockCatalog.displayName(ctx, newPrint)),
                        ctx.getString(R.string.editor_snack_use_defaults)) { state.resetStockCharacter() }
                } else {
                    offerSnackbarSuggestion(scope, snackbarHost,
                        ctx.getString(R.string.editor_snack_switched_to, name),
                        ctx.getString(R.string.editor_snack_use_defaults)) { state.resetStockCharacter() }
                }
            }
        },
        onPrintProfileChange = { id ->
            state.scanFilm = false
            state.digitalIntermediate = false
            val changed = id != state.printProfile
            state.printProfile = id
            if (changed) {
                // A paper the user picks is theirs: nothing to restore on the way back.
                state.lastColourPrint = null
                offerSnackbarSuggestion(scope, snackbarHost,
                    ctx.getString(R.string.editor_snack_switched_to, StockCatalog.displayName(ctx, id)),
                    ctx.getString(R.string.editor_snack_use_defaults)) { state.resetStockCharacter() }
            }
        },
    )
}

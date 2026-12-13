/*
 * Argentroom for Android — editor stock and Look strip preview sessions. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 *
 * Split out of [EditorScreen] (#273): the caller passes the live reads as lambdas so each
 * host still sees the state at the moment a strip opens, as before.
 */
package com.argentroom.app.editor

import com.argentroom.app.*
import com.argentroom.app.look.*
import com.argentroom.app.render.*
import com.argentroom.app.source.*
import android.content.Context
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraParams
import org.json.JSONObject

/** The film-balance matrix the decode applies for [film] when [balance] is on, else null. */
internal fun filmBalanceFor(ctx: Context, balance: Boolean, film: String): FloatArray? =
    if (balance && FilmStockBalance.isMeaningful(ctx, film)) FilmStockBalance.matrix(ctx, film) else null

/**
 * The stock browser's preview session (StockPreviews.kt). Built when the sheet opens, from a
 * snapshot of the look with only the stock left free. It reads the proxy the settle render
 * already cached -- the same request, so it never moves the cache's generation -- and never
 * decodes: with no cached proxy the tiles simply stay dark.
 */
internal fun editorStockPreviewHost(
    vm: StockPreviewViewModel,
    forFilm: Boolean,
    ctx: Context,
    state: ParamsState,
    sourceCache: DecodedSourceCache,
    dispatchers: AppDispatchers,
    sourceUri: String?,
    canOpen: () -> Boolean,
    cachedSourceDecodeRequest: suspend (DecodedSourceCache, Int) -> CachedSourceDecodeRequest,
) = StockPreviewHost(
    sourceUri = sourceUri,
    previews = vm.previews,
    request = vm::request,
    open = open@{ owner ->
        if (sourceUri == null || !canOpen()) return@open
        val fullEdge = state.previewMaxSize.coerceAtLeast(256)
        val snapshot = runCatching { cachedSourceDecodeRequest(sourceCache, fullEdge) }
            .getOrNull() ?: return@open
        if (snapshot.ticket.request.uri != sourceUri) return@open
        vm.open(
            editorStockSession(ctx, state, forFilm, sourceUri, snapshot.ticket.request) {
                stockProofSource(sourceCache.acquire(snapshot.ticket), dispatchers)
            },
            owner,
        )
    },
    close = { owner -> vm.close(owner) },
)

/** Cancellation between the worker producing a copy and the main thread receiving it still closes it. */
internal suspend fun stockProofSource(
    lease: DecodedSourceCache.Lease?,
    dispatchers: AppDispatchers,
): LinearImage? = lease?.use {
    withOwnedContext(dispatchers.default, LinearImage::close) {
        downsampleLinearBox(it.image, STOCK_PREVIEW_SOURCE_EDGE)
    }
}

/** Both pickers apply exactly the same paper, polarity, white balance, grade and proof policy. */
internal fun editorStockSession(
    ctx: Context,
    state: ParamsState,
    forFilm: Boolean,
    sourceUri: String,
    sourceKey: Any,
    source: suspend () -> LinearImage?,
): StockPreviewSession {
    // Each tile renders its stock as a tap would apply it, so the paper-dependent
    // settings (a silver paper's grade, the colour-pack lookup) and the film-dependent
    // ones (grain sub-layers, the silver film's move onto silver paper) follow the
    // candidate. They depend only on whether the film and paper are silver and on which
    // paper a film tap would pick, so the few distinct variants are built here, from
    // this snapshot of the state, and each tile copies its own stock id in.
    val currentFilm = state.filmProfile
    val currentPrint = state.printProfile
    val lastColourPrint = state.lastColourPrint
    fun variant(film: String?, print: String?) = state.toParams(
        previewMaxSizeOverride = STOCK_PREVIEW_EDGE,
        filmOverride = film,
        printOverride = print,
    ).let { p ->
        val edge = p.camera.filmEdge
        // In particular, a date imprint alone must not depend on the first silver
        // film's display name. A paper proof, by contrast, keeps the real film.
        val camera = if (forFilm && edge.edgeText.isNotEmpty()) {
            p.camera.copy(filmEdge = edge.copy(edgeText = ""))
        } else p.camera
        p.copy(filmProfile = "", printProfile = "", camera = camera)
    }
    val silverFilm = SilverPrint.FILMS.first()
    // A film tap re-pairs the paper (SilverPrint.printAfterFilmChange); a paper tap
    // keeps the film. Every print a film tap can land on is in this set.
    // 1.0.1: a film tap also lands on the film's own catalogue paper (Silverphase applyFilm).
    val catalog = com.argentroom.app.silverphase.SpCatalog.all(ctx)
    val pairable = (listOfNotNull(currentPrint, SilverPrint.MULTIGRADE, lastColourPrint) +
        catalog.mapNotNull { it.targetPrint }).distinct()
    val route = FilmRoute(state.scanFilm, state.digitalIntermediate)
    val oldPositive = catalog.firstOrNull { it.id == currentFilm }?.isPositive == true
    fun pairedPrint(film: String) = if (film == currentFilm) currentPrint else SilverPrint.printAfterFilmChange(
        oldFilm = currentFilm, newFilm = film, print = currentPrint,
        lastColourPrint = lastColourPrint, available = pairable,
        targetPrint = catalog.firstOrNull { it.id == film }?.targetPrint,
    )
    val variants: Map<Pair<Boolean, String>, SpektraParams> = if (forFilm) {
        buildMap {
            for (silver in listOf(false, true)) {
                for (print in pairable) {
                    put(silver to print, variant(if (silver) silverFilm else "", print))
                }
            }
        }
    } else {
        // Only silver-or-not matters for a paper, so one representative of each.
        mapOf(
            (true to SilverPrint.MULTIGRADE) to variant(null, SilverPrint.MULTIGRADE),
            (false to "") to variant(null, ""),
        )
    }
    val free = variants.entries.sortedBy { it.key.toString() }.map { it.value }
    val balance = state.balanceToFilmStock
    val finish = StockProofFinish(state)
    // The pre-built representative film can stand in for sensitivity/grade, not
    // the manufacturer's edge inscription. Bind a snapshot only for actual edges.
    val edgeNames = if (forFilm && state.filmEdge.active) state.filmEdgeCapture.stockNames.toMap() else emptyMap()
    return StockPreviewSession(
        sourceUri = sourceUri,
        key = listOf(
            // A daylight source needs no WB matrix itself; its tungsten candidate
            // still does, so the source request alone cannot key this toggle.
            sourceKey, free, currentFilm, currentPrint, lastColourPrint, balance,
            finish.key, edgeNames,
        ),
        source = source,
        paramsFor = { id ->
            if (forFilm) {
                val print = pairedPrint(id)
                val p = variants.getValue(SilverPrint.isSilverFilm(id) to print)
                val next = if (id == currentFilm) route else route.changeFilm(
                    oldPositive, catalog.firstOrNull { it.id == id }?.isPositive == true,
                )
                val proof = next.proof(p, id, print, STOCK_PREVIEW_EDGE)
                val name = edgeNames[id]
                if (name == null) proof else proof.copy(
                    camera = proof.camera.copy(filmEdge = proof.camera.filmEdge.copy(edgeText = name)),
                )
            } else {
                val silver = SilverPrint.isSilverPaper(id)
                val p = variants.getValue(silver to if (silver) SilverPrint.MULTIGRADE else "")
                FilmRoute.PRINT.proof(p, currentFilm, id, STOCK_PREVIEW_EDGE)
            }
        },
        toBitmap = finish::bitmap,
        // "Balance to film stock" adapts the decoded photo to the CURRENT film; a
        // tile for another film must show that film's adaptation, as a tap would.
        retarget = if (forFilm) {
            { id ->
                ProofBalance {
                    filmBalanceRetarget(filmBalanceFor(ctx, balance, currentFilm), filmBalanceFor(ctx, balance, id))
                }
            }
        } else {
            null
        },
    )
}

/** Freeze the same display grade, local masks and skin field for a whole set of proofs. */
private class StockProofFinish(state: ParamsState) {
    private val cctf = state.savingCctfEncoding
    private val saturation = state.saturation
    private val vibrance = state.vibrance
    private val gamut = state.gamutCompress
    private val local = state.localAdjustments.toList()
    private val skin = SkinFields.current()
    private val cropIo = state.cropIo()

    // A late skin detection changes the look even if the user's sliders did not move.
    val key = listOf(cctf, saturation, vibrance, gamut, local, skin?.fingerprint)

    fun bitmap(res: com.argentroom.engine.SimResult) = simResultToBitmapGraded(
        res, cctf, saturation, vibrance, gamut,
        local.withSkinField(cropIo, entry = skin),
    )
}

/**
 * One 800T edit, one source. The stock never changes, so keep the exact scan/print
 * route, film name and grade without building the other film/paper combinations.
 * Balance-to-film is already in the selected source, so no retarget is needed.
 */
internal fun editorHeadroomSession(
    state: ParamsState,
    sourceUri: String,
    sourceKey: Any,
    source: suspend () -> LinearImage?,
): StockPreviewSession {
    check(state.cineStillHalo()?.canAdjustHeadroom == true)
    val params = state.toParams(previewMaxSizeOverride = STOCK_PREVIEW_EDGE).interactiveProof(STOCK_PREVIEW_EDGE)
    val render = params.filmRender
    val finish = StockProofFinish(state)
    return StockPreviewSession(
        key = listOf("800T-headroom", sourceKey, params, state.balanceToFilmStock, finish.key),
        sourceUri = sourceUri,
        source = source,
        paramsFor = { id ->
            val ev = HeadroomDraft.valueOf(id).ev
            params.copy(filmRender = render.copy(halation = render.halation.copy(headroomEv = ev)))
        },
        toBitmap = finish::bitmap,
    )
}

/**
 * The Look strip's preview session: the photo through each built-in look, rendered as a
 * tap would apply it -- the run's baseline (presetRunBaseline) with the look laid over,
 * so a tile never stacks on the look applied a moment ago. Same rules as the stock tiles:
 * the cached proxy only, interactiveProof, one tile at a time.
 */
internal fun editorPresetPreviewHost(
    vm: StockPreviewViewModel,
    ctx: Context,
    state: ParamsState,
    sourceCache: DecodedSourceCache,
    dispatchers: AppDispatchers,
    sourceUri: String?,
    canOpen: () -> Boolean,
    cachedSourceDecodeRequest: suspend (DecodedSourceCache, Int) -> CachedSourceDecodeRequest,
    builtInGroups: () -> Map<String, List<BuiltInPreset>>,
    lastBuiltInOutput: () -> String?,
    presetBaselineJson: () -> String?,
) = StockPreviewHost(
    sourceUri = sourceUri,
    previews = vm.previews,
    request = vm::request,
    open = open@{ owner ->
        if (sourceUri == null || !canOpen()) return@open
        val fullEdge = state.previewMaxSize.coerceAtLeast(256)
        val snapshot = runCatching { cachedSourceDecodeRequest(sourceCache, fullEdge) }
            .getOrNull() ?: return@open
        if (snapshot.ticket.request.uri != sourceUri) return@open
        val now = runCatching { Presets.toJsonString(state) }.getOrNull() ?: return@open
        val baseline = presetRunBaseline(now, lastBuiltInOutput(), presetBaselineJson()) ?: now
        val looks = builtInGroups().values.flatten().associateBy { it.id }
        val balanceNow = state.balanceToFilmStock
        val filmNow = state.filmProfile
        // Called on the main thread (StockPreviewViewModel), so a scratch ParamsState
        // is safe to build here.
        fun lookFor(id: String): ParamsState = ParamsState().also { look ->
            Presets.decode(JSONObject(baseline), look)
            looks[id]?.let { BuiltInPresets.apply(it, look) }
        }
        val cctf = state.savingCctfEncoding
        val saturation = state.saturation
        val vibrance = state.vibrance
        val gamut = state.gamutCompress
        val local = state.localAdjustments.toList()
        val skin = SkinFields.current()
        val cropIo = state.cropIo()
        vm.open(
            StockPreviewSession(
                sourceUri = sourceUri,
                key = listOf(
                    snapshot.ticket.request, baseline, looks.keys, cctf, saturation, vibrance, gamut, local,
                    skin?.fingerprint,
                ),
                source = {
                    stockProofSource(sourceCache.acquire(snapshot.ticket), dispatchers)
                },
                paramsFor = { id ->
                    lookFor(id).toParams().interactiveProof(STOCK_PREVIEW_EDGE)
                },
                // The shared source carries the current film's "Balance to film stock"
                // adaptation; a look on another film (or flipping the switch) gets that
                // look's own, as the decode after a tap would (Codex review on #435).
                retarget = { id ->
                    val look = lookFor(id)
                    val targetBalance = look.balanceToFilmStock
                    val targetFilm = look.filmProfile
                    ProofBalance {
                        filmBalanceRetarget(
                            filmBalanceFor(ctx, balanceNow, filmNow),
                            filmBalanceFor(ctx, targetBalance, targetFilm),
                        )
                    }
                },
                toBitmap = { res ->
                    simResultToBitmapGraded(
                        res, cctf, saturation, vibrance, gamut,
                        local.withSkinField(cropIo, entry = skin),
                    )
                },
            ),
            owner,
        )
    },
    close = { owner -> vm.close(owner) },
)

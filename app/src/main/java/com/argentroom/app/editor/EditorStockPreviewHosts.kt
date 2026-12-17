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
    // candidate. Warm silver exposure also depends on the specific negative base.
    // Precompute just the reachable variants from a frozen snapshot, never mutable
    // editor state on the background rendering thread.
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
    fun filmVariant(id: String, print: String): String = when {
        !SilverPrint.isSilverFilm(id) -> ""
        print == SilverPrint.UMBER -> id
        else -> silverFilm
    }
    val variants = buildMap<Pair<String, String>, SpektraParams> {
        if (forFilm) {
            for (candidate in catalog) {
                if (!candidate.isFilm) continue
                val print = pairedPrint(candidate.id)
                val rep = filmVariant(candidate.id, print)
                getOrPut(rep to print) { variant(rep, print) }
            }
        } else {
            for (print in SilverPrint.PAPERS + "") {
                put("" to print, variant(null, print))
            }
        }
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
        paramsFor = { key ->
            if (forFilm) {
                val id = LcPreset.filmFor(key)
                val print = pairedPrint(id)
                val p = variants.getValue(filmVariant(id, print) to print)
                val next = when {
                    key == LcPreset.CARD -> FilmRoute(scanFilm = true, digitalIntermediate = false)
                    id == currentFilm -> route
                    else -> route.changeFilm(oldPositive, catalog.firstOrNull { it.id == id }?.isPositive == true)
                }
                val proof = next.proof(p, id, print, STOCK_PREVIEW_EDGE)
                val name = edgeNames[id]
                if (name == null) proof else proof.copy(
                    camera = proof.camera.copy(filmEdge = proof.camera.filmEdge.copy(edgeText = name)),
                )
            } else {
                val id = key
                val silver = SilverPrint.isSilverPaper(id)
                val p = variants.getValue("" to if (silver) id else "")
                FilmRoute.PRINT.proof(p, currentFilm, id, STOCK_PREVIEW_EDGE)
            }
        },
        toBitmap = finish::bitmap,
        finishFor = { key ->
            if (forFilm) ({ result -> finish.filmProof(result, key == LcPreset.CARD) })
            else finish::bitmap
        },
        // "Balance to film stock" adapts the decoded photo to the CURRENT film; a
        // tile for another film must show that film's adaptation, as a tap would.
        retarget = if (forFilm) {
            { id ->
                ProofBalance {
                    filmBalanceRetarget(filmBalanceFor(ctx, balance, currentFilm), filmBalanceFor(ctx, balance, LcPreset.filmFor(id)))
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
    private val filmicLc = state.filmicLc
    private val gamut = state.gamutCompress
    private val local = state.localAdjustments.toList()
    private val skin = SkinFields.current()
    private val cropIo = state.cropIo()

    // A late skin detection changes the look even if the user's sliders did not move.
    val key = listOf(cctf, saturation, vibrance, gamut, filmicLc, local, skin?.fingerprint)

    fun bitmap(res: com.argentroom.engine.SimResult) = filmProof(res, filmicLc)

    fun filmProof(res: com.argentroom.engine.SimResult, applyLc: Boolean) = simResultToBitmapGraded(
        res, cctf, saturation, vibrance, gamut,
        local.withSkinField(cropIo, entry = skin),
        filmicLc = applyLc,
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
                        filmicLc = false, // bundled presets select an ordinary stock
                    )
                },
            ),
            owner,
        )
    },
    close = { owner -> vm.close(owner) },
)

/** Two input/output choices on the *same* decoded pixels. Do not transiently
 * install either pair on ParamsState: that would enqueue a normal preview,
 * change history and invalidate the cached negative before the second tile. */
internal fun editorIntentSession(
    state: ParamsState,
    sourceUri: String,
    sourceKey: Any,
    source: suspend () -> LinearImage?,
): StockPreviewSession {
    val params = state.toParams(previewMaxSizeOverride = STOCK_PREVIEW_EDGE).interactiveProof(STOCK_PREVIEW_EDGE)
    check(!params.io.digitalIntermediate || params.io.scanFilm)
    val finish = StockProofFinish(state)
    return StockPreviewSession(
        key = listOf("colour-intent", sourceKey, params, state.balanceToFilmStock, finish.key),
        sourceUri = sourceUri,
        source = source,
        paramsFor = { id ->
            if (id == CURRENT_PLATE) params
            else ColourIntent.valueOf(id).let { choice ->
                params.copy(io = params.io.copy(
                    inputGamutCompress = choice.input,
                    outputGamutCompress = choice.output,
                ))
            }
        },
        toBitmap = finish::bitmap,
    )
}

internal const val CURRENT_PLATE = "CURRENT"

/** Rendering can lag a dial change by a frame. Do not use the old right-hand
 * plate after the operator changes the paper brightness or meter in that gap. */
internal data class LightSettings(
    val filmEv: Float, val meterEnabled: Boolean, val meter: String,
    val direct: Boolean, val paperDose: Float, val linked: Boolean,
)

internal fun lightSettings(s: ParamsState) = LightSettings(
    s.exposureCompensationEv, s.autoExposure, s.autoExposureMethod,
    s.scanFilm, s.printExposure, s.printExposureCompensation,
)

/** Whole thirds away from the current compensation, including a custom value.
 * Do not clamp: a truncated option could map several labels to the same plate. */
internal enum class LightBracket(private val thirds: Int) {
    MINUS_TWO(-6), MINUS_ONE(-3), MINUS_TWO_THIRDS(-2), MINUS_THIRD(-1),
    PLUS_THIRD(1), PLUS_TWO_THIRDS(2), PLUS_ONE(3), PLUS_TWO(6);

    fun from(base: Float): Float? {
        if (base !in -4f..4f) return null
        val result = base.toDouble() + thirds / 3.0
        // Accommodate the sub-ULP error of a Float slider at a hard stop.
        if (result !in -4.0000002..4.0000002) return null
        return result.coerceIn(-4.0, 4.0).toFloat()
    }
}

/** A trial on the same cached linear image. No repeated decode, temporary
 * state change, automatic meter switch, or mutation of the halation headroom. */
internal fun editorBracketSession(
    state: ParamsState,
    sourceUri: String,
    sourceKey: Any,
    source: suspend () -> LinearImage?,
): StockPreviewSession {
    val params = state.toParams(previewMaxSizeOverride = STOCK_PREVIEW_EDGE).interactiveProof(STOCK_PREVIEW_EDGE)
    val finish = StockProofFinish(state)
    return StockPreviewSession(
        key = listOf("light-bracket", sourceKey, params, state.balanceToFilmStock, finish.key),
        sourceUri = sourceUri,
        source = source,
        paramsFor = { id ->
            if (id == CURRENT_PLATE) params else {
                val ev = requireNotNull(LightBracket.valueOf(id).from(params.camera.exposureCompensationEv))
                params.copy(camera = params.camera.copy(exposureCompensationEv = ev))
            }
        },
        toBitmap = finish::bitmap,
    )
}

/** The labels are absolute multipliers of the nominal amount, not edits
 * relative to the current gain. BYPASS leaves a custom amount stored. */
internal enum class DirTrial(val amount: Float?) {
    BYPASS(null), HALF(.5f), SOFT(.75f), NOMINAL(1f);

    fun differs(base: CouplersUiParams): Boolean = when (val v = amount) {
        null -> base.couplersActive
        else -> !base.couplersActive || kotlin.math.abs(base.couplersAmount - v) > .00005f
    }
}

internal fun editorDirSession(
    state: ParamsState,
    sourceUri: String,
    sourceKey: Any,
    source: suspend () -> LinearImage?,
): StockPreviewSession {
    val params = state.toParams(previewMaxSizeOverride = STOCK_PREVIEW_EDGE).interactiveProof(STOCK_PREVIEW_EDGE)
    val finish = StockProofFinish(state)
    return StockPreviewSession(
        key = listOf("dir-trial", sourceKey, params, state.balanceToFilmStock, finish.key),
        sourceUri = sourceUri,
        source = source,
        paramsFor = { id ->
            if (id == CURRENT_PLATE) params else {
                val amount = DirTrial.valueOf(id).amount
                val base = params.filmRender
                val dir = base.dirCouplers
                params.copy(filmRender = base.copy(dirCouplers = dir.copy(
                    active = amount != null,
                    amount = amount ?: dir.amount,
                )))
            }
        },
        toBitmap = finish::bitmap,
    )
}

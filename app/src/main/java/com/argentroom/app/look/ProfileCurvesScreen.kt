/*
 * Argentroom for Android — profile curve browser. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Plots, for a selected film or print profile, its:
 *   - Spectral sensitivities  (log_sensitivity  81×3, per R/G/B layer, vs wavelength 380–780 nm)
 *   - Density / H-D curves    (density_curves  256×3, density vs log-exposure)
 *   - Dye density spectra     (channel_density  81×3, per dye layer, vs wavelength)
 *
 * All data is read from the bundled assets: spektra/{profiles,processes}/<id>.json.
 * Charts are drawn entirely on Compose Canvas — no external charting library.
 *
 * Entry point: ProfileCurvesScreen(profileId, profileName, onBack).
 */
package com.argentroom.app.look

import com.argentroom.engine.CinemaDevelopment

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.editor.*
import com.argentroom.app.library.*
import com.argentroom.app.ui.*
import com.argentroom.app.silverphase.spStage
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Data model
// ---------------------------------------------------------------------------

/** Parsed curve data from one profile JSON. Null fields = not present / all-null. */
data class ProfileCurveData(
    /** Wavelengths in nm (typically 380–780 in 5 nm steps). */
    val wavelengths: List<Float>,
    /** log-sensitivity per wavelength, 3 channels (R, G, B).  Missing samples are NaN. */
    val logSensitivity: List<FloatArray>?,   // outer = wavelength index, inner = [R, G, B]
    /** log-exposure axis (256 points). */
    val logExposure: List<Float>?,
    /** Density values per log-exposure, 3 channels.  Missing samples are NaN. */
    val densityCurves: List<FloatArray>?,     // outer = exposure index, inner = [R, G, B]
    /** Dye/channel spectral density per wavelength, 3 channels. */
    val channelDensity: List<FloatArray>?,    // outer = wavelength index, inner = [R, G, B]
    /** Profile display name from JSON info.name (may be empty). */
    val profileName: String,
    /** Profile type ("negative", "reversal", …) */
    val profileType: String,
    val stage: String = "",
    val isMonochrome: Boolean = false,
    val illuminant: String = "",
    val proofGrade: String? = null,
    val baseDensity: List<Float>? = null,
    val inferredViolet: Boolean = false,
    val source: CurveSource? = null,
    val greenProof: GreenProof? = null,
)

internal data class DensityCoverage(val count: Int, val lowerNm: Int, val upperNm: Int)

/** The full C/M/Y + base support used by the optical integrals, NOT the
 * wavelength range of the stock's exposure sensitivity. */
internal fun ProfileCurveData.densityCoverage(): DensityCoverage? {
    val dyes = channelDensity ?: return null
    val base = baseDensity ?: return null
    if (dyes.size != wavelengths.size || base.size != wavelengths.size) return null
    val keep = wavelengths.indices.filter { i ->
        base[i].isFinite() && dyes[i].size == 3 && dyes[i].all(Float::isFinite)
    }
    if (keep.isEmpty()) return null
    return DensityCoverage(keep.size, wavelengths[keep.first()].toInt(), wavelengths[keep.last()].toInt())
}

/**
 * A fitted positive can encode an effective density below zero outside its
 * reliable range. Count full bands on the *stored* high-exposure row only.
 * This is neither a measurement of the frame nor a reason to clamp output.
 * 0.0005 D (~0.115% T) keeps tiny fit and rounding noise out of the warning.
 */
internal fun ProfileCurveData.slideLimitBands(): Int {
    if (stage != "filming" || profileType != "positive") return 0
    val rows = densityCurves ?: return 0
    val stops = logExposure ?: return 0
    if (rows.size != stops.size || stops.any { !it.isFinite() }) return 0
    val high = rows[stops.indices.maxByOrNull { stops[it] } ?: return 0]
    if (rows.any { it.size != 3 || !it.all(Float::isFinite) }) return 0
    // Same per-layer minimum subtraction as filming.cpp::develop, before DIR or grain.
    val last = FloatArray(3) { c -> high[c] - rows.minOf { it[c] } }
    val dyes = channelDensity ?: return 0
    val base = baseDensity ?: return 0
    if (dyes.size != wavelengths.size || base.size != wavelengths.size) return 0
    return wavelengths.indices.count { i ->
        val dye = dyes[i]
        if (!base[i].isFinite() || dye.size != 3 || !dye.all(Float::isFinite)) false
        else base[i].toDouble() + dye.indices.sumOf { dye[it].toDouble() * last[it] } < -0.0005
    }
}

// ---------------------------------------------------------------------------
// JSON loading (runs on IO thread)
// ---------------------------------------------------------------------------

internal fun loadProfileCurves(ctx: Context, profileId: String): ProfileCurveData? {
    if (profileId.length !in 1..128 || profileId.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it != '_' }) {
        return null
    }
    val group = if (CinemaDevelopment.isProcess(profileId)) "processes" else "profiles"
    val assetPath = "spektra/$group/$profileId.json"
    val text = runCatching {
        ctx.assets.open(assetPath).use { it.readBytes().decodeToString() }
    }.getOrNull() ?: return null

    val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
    val info = root.optJSONObject("info") ?: JSONObject()
    val data = root.optJSONObject("data") ?: return null

    fun jsonArrayToFloatList(arr: JSONArray?): List<Float>? {
        arr ?: return null
        val out = ArrayList<Float>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.opt(i) ?: return null
            out.add(if (v is Number) v.toFloat() else return null)
        }
        return out.takeIf { it.size >= 2 && it.all(Float::isFinite) && it.zipWithNext().all { (a, b) -> a < b } }
    }

    /** Read a 2D JSON array as List<FloatArray?>, where inner = one row; nulls within rows
     *  are replaced with Float.NaN so callers can skip them. */
    fun jsonArrayTo2D(arr: JSONArray?): List<FloatArray>? {
        arr ?: return null
        val out = ArrayList<FloatArray>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: return null
            val fa = FloatArray(row.length())
            for (j in 0 until row.length()) {
                fa[j] = if (row.isNull(j)) Float.NaN else (row.opt(j) as? Number)?.toFloat() ?: Float.NaN
            }
            out.add(fa)
        }
        return out
    }

    val wavelengths = jsonArrayToFloatList(data.optJSONArray("wavelengths")) ?: return null
    fun table(name: String, size: Int): List<FloatArray>? =
        jsonArrayTo2D(data.optJSONArray(name))?.takeIf { rows ->
            rows.size == size && rows.all { it.size == 3 } && rows.any { row -> row.any(Float::isFinite) }
        }
    val base = data.optJSONArray("base_density")?.let { a ->
        if (a.length() != wavelengths.size) null
        else List(a.length()) { i -> (a.opt(i) as? Number)?.toFloat() ?: Float.NaN }
            .takeIf { it.any(Float::isFinite) }
    }
    val logSensitivity = table("log_sensitivity", wavelengths.size)
    val logExposure = jsonArrayToFloatList(data.optJSONArray("log_exposure"))
    val densityCurves = logExposure?.let { table("density_curves", it.size) }
    val channelDensity = table("channel_density", wavelengths.size)

    val declaredGrade = root.optJSONObject("metadata")?.optJSONObject("film_lab")?.optString("grade")
    val source = CurveSources.resolve(ctx, profileId, text, declaredGrade)
    return ProfileCurveData(
        wavelengths = wavelengths,
        logSensitivity = logSensitivity,
        logExposure = logExposure,
        densityCurves = densityCurves,
        channelDensity = channelDensity,
        profileName = info.optString("name", profileId),
        profileType = info.optString("type", ""),
        stage = info.optString("stage", ""),
        isMonochrome = info.optString("channel_model") == "bw",
        illuminant = info.optString("reference_illuminant", ""),
        source = source,
        greenProof = if (source != null && info.optString("stage") == "filming" &&
            info.optString("channel_model") == "color") GreenProofs.resolve(ctx, source) else null,
        // No grade on a stale or unrecognised source. Keep the underlying plots usable.
        proofGrade = declaredGrade?.takeIf { source != null },
        baseDensity = base,
        inferredViolet = root.optJSONObject("metadata")?.optJSONObject("film_lab")
            ?.optString("model") == "violet_tail",
    )
}

// ---------------------------------------------------------------------------
// Top-level screen composable
// ---------------------------------------------------------------------------

/**
 * Profile-curve browser screen. Shows spectral sensitivities, density/H-D curves, and
 * dye density spectra for [profileId]. Call from a NavScaffold via [onBack].
 *
 * @param profileId   engine profile id ("kodak_portra_400", etc.)
 * @param displayName friendly name shown in the title (from StockCatalog)
 * @param onBack      close / navigate back
 */
@Composable
fun ProfileCurvesScreen(
    profileId: String,
    displayName: String,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val dispatchers = rememberAppDispatchers()
    var curveData by remember(profileId) { mutableStateOf<ProfileCurveData?>(null) }
    var loading by remember(profileId) { mutableStateOf(true) }
    var error by remember(profileId) { mutableStateOf<String?>(null) }

    LaunchedEffect(profileId) {
        loading = true
        error = null
        curveData = null
        val result = withContext(dispatchers.io) {
            runCatching { loadProfileCurves(ctx, profileId) }
        }
        result.onSuccess { curveData = it }
            .onFailure { error = it.message }
        loading = false
    }

    // The same sub-screen frame as Settings / About: medium app bar that folds on scroll.
    NavScaffold(stringResource(R.string.screen_curves_title, displayName), onBack = onBack) {
        Box(Modifier.fillMaxSize()) {
            // Status shown by a spinner / colour is also announced as text.
            val statusModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val loadingDesc = stringResource(R.string.screen_curves_loading)
                    SpectraLoadingIndicator(
                        modifier = statusModifier.semantics { contentDescription = loadingDesc },
                    )
                }
                error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.screen_curves_error, error ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = statusModifier)
                }
                curveData == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.screen_curves_not_found, profileId),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = statusModifier)
                }
                else -> curveData?.let { data ->
                    key(profileId) { CurveContent(data, displayName) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// The film, printing stock and process variants use one table reader.
// ---------------------------------------------------------------------------

@Composable
internal fun CurveContent(data: ProfileCurveData, displayName: String) {
    val wavelength = rememberSaveable(data.wavelengths) {
        mutableIntStateOf(nearestCurvePoint(data.wavelengths, 525f))
    }
    val exposure = rememberSaveable(data.logExposure) {
        mutableIntStateOf(data.logExposure?.let { nearestCurvePoint(it, 0f) } ?: 0)
    }
    val film = data.stage == "filming"
    val name = when {
        !film -> R.string.sp_print_material
        data.profileType == "positive" -> R.string.sp_kind_positive
        else -> R.string.sp_kind_negative
    }
    val proof = when (data.proofGrade) {
        "B" -> R.string.lab_grade_b
        "C" -> R.string.lab_grade_c
        "D" -> R.string.lab_grade_d
        else -> null
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val identity = listOfNotNull(
                stringResource(name),
                if (data.isMonochrome) stringResource(R.string.sp_kind_mono) else null,
                data.illuminant.takeIf(String::isNotBlank)?.let { stringResource(R.string.curve_light, it) },
            )
            Text(identity.joinToString(" · "), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (proof != null) Text(stringResource(proof), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(R.string.curve_probe),
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
            )
            val coverage = remember(data) { data.densityCoverage() }
            if (coverage != null && coverage.count < data.wavelengths.size) {
                Text(
                    stringResource(R.string.curve_coverage, coverage.count, data.wavelengths.size,
                        coverage.lowerNm, coverage.upperNm),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("curve.support"),
                )
                val limits = remember(data) { data.slideLimitBands() }
                if (limits > 0) Text(
                    stringResource(R.string.curve_slide_limit, limits, coverage.count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.testTag("curve.slideLimit"),
                )
            }
        }
        data.source?.let { CurveSourceCard(it) }
        data.greenProof?.let { GreenProofCard(it) }
        if (data.logSensitivity != null) {
            ProfileChartCard(
                R.string.screen_curves_sensitivity_title, R.string.screen_curves_sensitivity_subtitle,
                R.string.screen_curves_axis_log_s, displayName, PlotKind.SENSITIVITY,
                data.wavelengths, data.logSensitivity, wavelength,
                listOf(R.string.screen_curves_legend_r_layer, R.string.screen_curves_legend_g_layer, R.string.screen_curves_legend_b_layer),
            )
        } else MissingDataNote(stringResource(R.string.screen_curves_sensitivity_missing))

        if (data.logExposure != null && data.densityCurves != null) {
            ProfileChartCard(
                R.string.screen_curves_hd_title, R.string.curve_hd_detail, R.string.screen_curves_axis_density,
                displayName, PlotKind.CHARACTERISTIC, data.logExposure, data.densityCurves, exposure,
                listOf(R.string.screen_curves_legend_r, R.string.screen_curves_legend_g, R.string.screen_curves_legend_b),
            )
        } else MissingDataNote(stringResource(R.string.screen_curves_hd_missing))

        if (data.channelDensity != null) {
            val labels = if (data.isMonochrome) listOf(
                R.string.screen_curves_legend_r, R.string.screen_curves_legend_g, R.string.screen_curves_legend_b,
            ) else listOf(
                R.string.screen_curves_legend_c_dye, R.string.screen_curves_legend_m_dye, R.string.screen_curves_legend_y_dye,
            )
            ProfileChartCard(
                if (data.isMonochrome) R.string.curve_silver else R.string.screen_curves_dye_title,
                if (data.isMonochrome) R.string.curve_silver_detail else R.string.screen_curves_dye_subtitle,
                R.string.screen_curves_axis_density, displayName, PlotKind.SPECTRAL_DENSITY,
                data.wavelengths, data.channelDensity, wavelength, labels,
                inferredViolet = data.inferredViolet,
            )
        } else MissingDataNote(stringResource(R.string.screen_curves_dye_missing))

        // Do not present a reflective paper or a developed positive as a clear
        // negative rebate. The percentage concerns the model, not the photo.
        if (film && data.profileType == "negative" && data.baseDensity != null) {
            val title = stringResource(R.string.curve_base)
            val subtitle = stringResource(R.string.curve_base_detail)
            ChartCard(title, subtitle) {
                CurvePlot(
                    data.wavelengths, listOf(data.baseDensity), listOf(MaterialTheme.colorScheme.primary),
                    listOf("D · T"), stringResource(R.string.screen_curves_axis_wavelength),
                    stringResource(R.string.screen_curves_axis_density),
                    chartDescription(title, displayName, subtitle, listOf("D", "T")), wavelength, PlotKind.BASE,
                )
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

// ---------------------------------------------------------------------------
// Chart cards
// ---------------------------------------------------------------------------

@Composable
private fun ProfileChartCard(
    titleId: Int, subtitleId: Int, yId: Int, displayName: String, kind: PlotKind,
    x: List<Float>, rows: List<FloatArray>, cursor: MutableIntState, legends: List<Int>,
    inferredViolet: Boolean = false,
) {
    val title = stringResource(titleId)
    val subtitle = stringResource(subtitleId)
    val labels = legends.map { stringResource(it) }
    val layers = remember(rows) { transposeSeries(rows, 3) }
    ChartCard(title, subtitle) {
        if (inferredViolet) {
            Text(
                stringResource(R.string.lab_prism_64),
                Modifier.testTag("curve.violet.note"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        CurvePlot(
            x, layers, channelColors(), labels,
            stringResource(if (kind == PlotKind.CHARACTERISTIC) R.string.screen_curves_axis_log_e else R.string.screen_curves_axis_wavelength),
            stringResource(yId), chartDescription(title, displayName, subtitle, labels),
            cursor, kind, inferredViolet,
        )
    }
}

@Composable
private fun ChartCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ContentCard(modifier = modifier.spStage(1)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

/** Spoken summary of a chart, e.g. "Density curve chart for Kodak Portra 400: ... Series: R, G, B." */
@Composable
private fun chartDescription(
    title: String,
    displayName: String,
    subtitle: String,
    channelLabels: List<String>,
): String = stringResource(
    R.string.screen_curves_chart_desc, title, displayName, subtitle, channelLabels.joinToString(", "),
)

@Composable
private fun MissingDataNote(text: String) {
    Surface(
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

// ---------------------------------------------------------------------------
private fun transposeSeries(rows: List<FloatArray>, nChannels: Int): List<List<Float>> {
    val out = List(nChannels) { ArrayList<Float>(rows.size) }
    for (row in rows) {
        for (ch in 0 until nChannels) {
            out[ch].add(if (ch < row.size) row[ch] else Float.NaN)
        }
    }
    return out
}

/** Returns the three R/G/B channel colors appropriate for the current theme. */
@Composable
private fun channelColors(): List<Color> = listOf(
    SpektraBrand.profileRed, // red
    SpektraBrand.profileGreen, // green
    SpektraBrand.profileBlue, // blue
)

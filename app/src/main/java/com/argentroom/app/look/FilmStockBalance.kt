/*
 * Argentroom for Android — "balance to film stock" (virtual 85-filter). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * A legacy creative amber transform, not a measured 85-filter spectrum and not a second
 * camera white-balance correction. The engine already adapts the working white to the
 * selected stock (CAT16 on the native T path, approximately 3200 K). Existing recipes
 * intentionally keep their additional D50 -> 2856 K Bradford transform, which can shift
 * an otherwise neutral image toward amber. Only tungsten stocks apply this effect.
 *
 * The reference illuminant is read straight from the engine profile asset's info.reference_illuminant
 * (the authoritative source) and mapped to a correlated colour temperature; results are cached per id.
 */
package com.argentroom.app.look

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object FilmStockBalance {

    // ProPhoto's working white is D50 (5003 K) — adapting D50 -> D50 is identity.
    private const val D50_CCT = 5003.0

    // info.reference_illuminant string -> correlated colour temperature (K).
    //   D50/D55/D60/D65 : CIE daylight series (still-film daylight balances).
    //   T / A           : legacy amber target ≈ 2856 K, NOT the engine reference SPD.
    //   TH-KG3          : tungsten-halogen through a KG3 heat-absorbing filter ≈ 3200 K (cine prints).
    private val ILLUMINANT_CCT = mapOf(
        "D50" to 5003.0,
        "D55" to 5503.0,
        "D60" to 6000.0,
        "D65" to 6504.0,
        "T" to 2856.0,
        "A" to 2856.0,
        "TH-KG3" to 3200.0,
    )

    // Unknown / unreadable profiles fall back to D55 — a daylight balance whose adaptation from D50 is
    // sub-visible, so an unrecognised stock degrades to a safe near-no-op rather than a wrong strong cast.
    private const val DEFAULT_CCT = 5503.0

    private val cctCache = ConcurrentHashMap<String, Double>()

    /** Reference-illuminant CCT (Kelvin) for engine profile [profileId]; read once from the asset, cached. */
    fun referenceCct(ctx: Context, profileId: String): Double =
        cctCache.getOrPut(profileId) {
            val illum = runCatching {
                ctx.assets.open("spektra/profiles/$profileId.json").use {
                    JSONObject(it.readBytes().decodeToString())
                }.optJSONObject("info")?.optString("reference_illuminant", "").orEmpty()
            }.getOrNull().orEmpty()
            ILLUMINANT_CCT[illum] ?: DEFAULT_CCT
        }

    /**
     * True when applying the saved amber transform is a perceptible warm/cool — i.e. the stock is
     * tungsten-balanced (T ≈ 2856 K or TH-KG3 ≈ 3200 K, ≳1800 K from D50). Daylight stocks (D55, only
     * ~500 K away) fall below the threshold and are treated as a no-op: they already render neutral, so
     * the toggle skips both the per-pixel pass and a needless re-decode for them. The 1000 K threshold
     * sits cleanly between D55 and the tungsten references.
     */
    fun isMeaningful(ctx: Context, profileId: String): Boolean =
        abs(referenceCct(ctx, profileId) - D50_CCT) > 1000.0

    /** Row-major linear-ProPhoto 3x3 that warms the D50 input to the legacy target. */
    fun matrix(ctx: Context, profileId: String): FloatArray =
        CreativeWhiteBalance.adaptD50ToCct(referenceCct(ctx, profileId))
}

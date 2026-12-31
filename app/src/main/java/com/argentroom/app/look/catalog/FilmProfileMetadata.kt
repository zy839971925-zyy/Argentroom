/*
 * Argentroom for Android — shared, immutable profile metadata. GPL-3.0-only.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.look

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/**
 * The authoritative file remains the bundled profile, not a duplicated table.
 * Stock balance and HDR glow use the same immutable strings; avoid independently
 * allocating/parsing the large sensitivity/density arrays for the same ID.
 * Native film-profile loading and its numerical precision remain unchanged.
 */
internal data class FilmProfileMetadata(
    val referenceIlluminant: String = "",
    val use: String = "",
    val antihalation: String = "",
)

internal object SharedFilmProfileMetadata {
    private val values = ConcurrentHashMap<String, FilmProfileMetadata>()

    // Asset IDs are immutable within an installed APK. Cache successful reads;
    // a missing/malformed asset retains the historical caller's safe defaults
    // and is not added to this shared map. Concurrent misses for the same film
    // coalesce under the map's per-key computation.
    fun forProfile(ctx: Context, id: String): FilmProfileMetadata = try {
        values.computeIfAbsent(id) {
            ctx.assets.open("spektra/profiles/$id.json").use {
                parse(it.readBytes().decodeToString())
            }
        }
    } catch (_: Exception) {
        FilmProfileMetadata()
    }

    internal fun parse(json: String): FilmProfileMetadata {
        val info = JSONObject(json).optJSONObject("info")
        return FilmProfileMetadata(
            info?.optString("reference_illuminant", "").orEmpty(),
            info?.optString("use").orEmpty(),
            info?.optString("antihalation").orEmpty(),
        )
    }
}

/*
 * Argentroom · read-only reference strip. GPL-3.0-only.
 * No live-photo samples, edit state or image buffers.
 */
package com.argentroom.app.look

import android.content.Context
import org.json.JSONObject

/** Five synthetic, display-rounded chips are NOT the population behind [angle]. */
@ConsistentCopyVisibility
data class PathProof internal constructor(
    val intent: ColourIntent,
    val chips: List<String>,
    /** Signed median ∠h displacement from source on common greens, not ΔE. */
    val angle: Double?,
    /** Number of 19 outputs hitting a channel boundary, not the common subset. */
    val bounds: Int,
    /** Eligible on this path alone, including all [GreenProof.common] samples. */
    val available: Int,
    /** Same statistic as [angle] on this path's own population. Never a ranking. */
    val ownAngle: Double?,
)

@ConsistentCopyVisibility
data class GreenProof internal constructor(
    val asset: String,
    val print: String?, // null = direct scan
    val source: List<String>,
    val common: Int,
    val paths: List<PathProof>,
)

internal object GreenProofs {
    private const val PER_PATH = "bf4741bad94b6f54a9a04b34f68d179c675e08bd3a47b2faca65a5f8badb568b"
    private const val FIXTURE = "eac8a7436443292c70c0c8efbb89201786aaa0101e1659a3658e94301b0058a0"

    private fun chips(text: String) = text.split(' ').also { values ->
        require(values.size == 5 && values.all { value ->
            value.length == 6 && value.all { it in '0'..'9' || it in 'a'..'f' }
        })
    }

    // Frozen on first use from the inspector's IO dispatcher. Never walk a 103-film
    // table when switching chips, opening an editor or issuing a render.
    @Volatile private var book: JSONObject? = null
    private fun load(context: Context): JSONObject = book ?: synchronized(this) {
        book ?: context.assets.open("silverphase/green_proofs.json").bufferedReader().use {
            JSONObject(it.readText()).also { index ->
                require(index.getInt("schema") == 2 && index.getString("fixture") == FIXTURE &&
                    index.getString("audit") == PER_PATH)
                book = index
            }
        }
    }

    private fun medium(context: Context, index: JSONObject, id: String): String {
        require(id.length in 1..128 && id.all { it in 'a'..'z' || it in '0'..'9' || it == '_' })
        val reference = index.getJSONObject("prints").getJSONObject(id)
        // Check the print bytes too; validating the film alone is not sufficient.
        val text = context.assets.open("spektra/profiles/$id.json").bufferedReader().use { it.readText() }
        require(curveAssetHash(text) == reference.getString("digest"))
        return reference.getString("name").also { require(it.isNotBlank()) }
    }

    private fun angle(row: JSONObject, field: String, n: Int): Double? {
        require(row.has(field) && row.isNull(field) == (n < 3))
        return if (n < 3) null else row.getDouble(field).also { require(it in -180.0..180.0) }
    }

    fun resolve(context: Context, film: CurveSource): GreenProof? = try {
        val index = load(context)
        val row = index.getJSONObject("films").optJSONObject(film.asset)
        if (row == null || row.getString("digest") != film.digest) null else {
            val print = row.getString("medium").takeUnless { it == "direct" }?.let {
                medium(context, index, it)
            }
            val n = row.getInt("common").also { require(it in 0..19) }
            val probes = row.getJSONObject("paths")
            val paths = ColourIntent.entries.map { intent ->
                val p = probes.getJSONObject(when (intent) {
                    ColourIntent.CLASSIC -> "classic"
                    ColourIntent.BALANCED -> "balanced"
                    ColourIntent.STUDIO -> "studio"
                    ColourIntent.EXPERIMENT -> "observer"
                })
                val h = angle(p, "angle", n)
                val clipped = p.getInt("bounds").also { require(it in 0..(19 - n)) }
                val available = p.getInt("available").also { require(it in n..(19 - clipped)) }
                val own = angle(p, "ownAngle", available)
                require(available != n || own == h)
                PathProof(intent, chips(p.getString("chips")), h, clipped, available, own)
            }
            GreenProof(film.asset, print, chips(index.getString("source")), n, paths)
        }
    } catch (_: Exception) {
        // An unavailable proof cannot disable plots or turn into false zeroes.
        null
    }
}

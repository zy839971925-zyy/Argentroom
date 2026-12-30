/* Argentroom — reusable, local capture output setups. GPL-3.0-or-later. */
package com.argentroom.app.camera

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * A user-named reusable output recipe, never a photo, actual capture metadata,
 * lens identity, or sensor capability. The shutter owns its random frame seed.
 */
internal data class CameraSavedSetup(
    val name: String,
    val preset: CameraOutputPreset,
    val pixelLimit: CameraPixelLimit,
) {
    fun matches(draft: CameraOutputPreset, limit: CameraPixelLimit): Boolean =
        preset == draft.copy(frameSeed = 1) && pixelLimit == limit
}

internal object CameraOutputBank {
    const val MAX_SETUPS = 8
    const val MAX_NAME_CHARS = 40
    private const val MAX_PAYLOAD_CHARS = 24 * 1024

    fun normalizeName(raw: String): String? = raw.trim().takeIf { name ->
        name.isNotEmpty() && name.length <= MAX_NAME_CHARS &&
            name.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
    }

    private fun key(name: String) = name.lowercase(Locale.ROOT)

    fun named(setups: List<CameraSavedSetup>, name: String): CameraSavedSetup? =
        normalizeName(name)?.let { normalized -> setups.firstOrNull { key(it.name) == key(normalized) } }

    fun canSave(setups: List<CameraSavedSetup>, name: String, preset: CameraOutputPreset): Boolean =
        normalizeName(name) != null && preset.valid() &&
            (setups.size < MAX_SETUPS || named(setups, name) != null)

    /** Replacement requires explicit UI confirmation; a case change is the same name. */
    fun save(
        setups: List<CameraSavedSetup>, name: String, preset: CameraOutputPreset, limit: CameraPixelLimit,
        replace: Boolean = false,
    ): List<CameraSavedSetup>? {
        if (!canSave(setups, name, preset)) return null
        val normalized = normalizeName(name) ?: return null
        val existing = named(setups, normalized)
        if (existing != null && !replace) return null
        val item = CameraSavedSetup(normalized, preset.copy(frameSeed = 1), limit)
        return if (existing != null) setups.map { if (it == existing) item else it }
        else setups + item
    }

    fun remove(setups: List<CameraSavedSetup>, name: String): List<CameraSavedSetup> =
        setups.filterNot { it == named(setups, name) }

    fun encode(setups: List<CameraSavedSetup>): String {
        require(setups.size <= MAX_SETUPS)
        val names = HashSet<String>()
        require(setups.all { normalizeName(it.name) == it.name && names.add(key(it.name)) && it.preset.valid() })
        return JSONObject().put("version", 1).put("setups", JSONArray().apply {
            for (item in setups) put(JSONObject()
                .put("name", item.name)
                .put("preset", item.preset.copy(frameSeed = 1).encode())
                .put("pixelLimit", item.pixelLimit.name))
        }).toString().also { require(it.length <= MAX_PAYLOAD_CHARS) }
    }

    fun decode(raw: String?): List<CameraSavedSetup> = runCatching {
        if (raw == null || raw.length > MAX_PAYLOAD_CHARS) return emptyList()
        val json = JSONObject(raw)
        require(json.getInt("version") == 1)
        val list = json.getJSONArray("setups")
        require(list.length() <= MAX_SETUPS)
        val names = HashSet<String>()
        List(list.length()) { i ->
            val entry = list.getJSONObject(i)
            val name = requireNotNull(normalizeName(entry.getString("name")))
            require(names.add(key(name)))
            val preset = requireNotNull(CameraOutputPreset.decode(entry.getJSONObject("preset")))
            CameraSavedSetup(name, preset.copy(frameSeed = 1), CameraPixelLimit.valueOf(entry.getString("pixelLimit")))
        }
    }.getOrElse { emptyList() }
}

/** Conservative upper bound for photo content only, based on the advertised
 * current route. It is neither the actual saved dimension nor maximum sensor mode. */
internal fun estimatedCapturePixelCeiling(reportedPixels: Long, limit: CameraPixelLimit): Long? =
    reportedPixels.takeIf { it > 0 }?.let { minOf(it, limit.pixels ?: it) }

/* Argentroom — read-only visual index for saved photo versions. GPL-3.0-or-later. */
package com.argentroom.app.library

import org.json.JSONObject

/** A compact description, not a second recipe codec or an inferred render.
 * Unknown fields remain unknown; the original recipe is used unchanged on Apply. */
internal data class VersionReceipt(
    val filmId: String? = null,
    val printId: String? = null,
    val directScan: Boolean = false,
    val digitalIntermediate: Boolean = false,
    val displayLook: String? = null,
    val filmExposureEv: Double? = null,
    val cropped: Boolean = false,
    val masks: Int = 0,
    val filmEdge: String? = null,
) {
    companion object {
        fun parse(json: String): VersionReceipt = runCatching {
            val root=JSONObject(json)
            val camera=root.optJSONObject("camera")
            val output=root.optJSONObject("output")
            val edge=camera?.optJSONObject("filmEdge")
            fun value(o: JSONObject?, key: String): String? =
                o?.takeUnless { it.isNull(key) }?.optString(key)?.takeIf { it.isNotBlank() }
            VersionReceipt(
                filmId=value(root,"filmProfile"),
                printId=value(root,"printProfile"),
                directScan=output?.optBoolean("scanFilm")==true,
                digitalIntermediate=output?.optBoolean("digitalIntermediate")==true,
                displayLook=value(root.optJSONObject("grade"),"displayLook"),
                filmExposureEv=camera?.optDouble("exposureCompensationEv",Double.NaN)?.takeIf { it.isFinite() },
                cropped=root.optJSONObject("input")?.optBoolean("crop")==true,
                masks=(root.optJSONObject("masks")?.takeIf { it.optString("schema") == "org.argentroom.mask-set" }
                    ?.optJSONArray("adjustments") ?: root.optJSONArray("masks"))?.length() ?: 0,
                filmEdge=if(edge?.optBoolean("active")==true)value(edge,"format") else null,
            )
        }.getOrDefault(VersionReceipt())
    }
}

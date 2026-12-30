/* Argentroom · a camera film drawer without a keyboard over the finder. GPL-3.0-only. */
package com.argentroom.app.camera

import android.content.Context
import com.argentroom.app.R
import com.argentroom.app.look.LcPreset
import com.argentroom.app.silverphase.SpCatalog
import com.argentroom.app.silverphase.SpMaterialMemory
import com.argentroom.app.silverphase.SpStock

/** One off-main read. Never share the editor's writable picker or recent-paper history. */
internal data class CameraRollBook(
    val films: List<SpStock> = emptyList(),
    val favorites: List<String> = emptyList(),
) {
    companion object {
        fun load(context: Context) = CameraRollBook(
            SpCatalog.films(context), SpMaterialMemory.favoriteIds(context),
        )
    }
}

/** The standalone preset has a position, not a new film ID or invented spectrum. */
internal data class CameraRollBank(val films: List<SpStock>, val look: Int = -1)

/** Stable for an open drawer, including when a new roll is selected. */
internal fun cameraRollBanks(
    films: List<SpStock>,
    favorites: List<String>,
    recent: List<String>,
    offerLook: Boolean,
): Map<Int, CameraRollBank> {
    val lc = offerLook && films.any { it.id == LcPreset.BASE && it.isPositive }
    val byId = films.associateBy { it.id }
    val last = recent.distinct().filter { it in byId || (lc && it == LcPreset.CARD) }
    return buildMap {
        fun add(label: Int, items: List<SpStock>, look: Int = -1) {
            if (items.isNotEmpty() || look >= 0) put(label, CameraRollBank(items, look))
        }
        fun withPreset(label: Int, items: List<SpStock>, include: Boolean = lc) {
            add(label, items, if (include) items.size else -1)
        }
        withPreset(R.string.sp_filter_all, films)
        val lab = films.filter { it.labGrade != null }
        if (lab.isNotEmpty()) add(R.string.sp_filter_experimental, lab, if (lc) minOf(1, lab.size) else -1)
        if (favorites.isNotEmpty()) {
            withPreset(R.string.sp_filter_favorites, films.filter { it.id in favorites }, lc && LcPreset.CARD in favorites)
        }
        if (last.isNotEmpty()) {
            add(R.string.sp_filter_recent, last.mapNotNull(byId::get), last.indexOf(LcPreset.CARD))
        }
        add(R.string.sp_filter_negative, films.filter { !it.isMonochrome && !it.isPositive })
        add(R.string.sp_filter_positive, films.filter { !it.isMonochrome && it.isPositive })
        add(R.string.sp_filter_mono, films.filter { it.isMonochrome })
    }
}


/** Logical distance from start; direction independent. Don't recenter a visible tab. */
internal fun cameraTabOffset(current: Int, viewport: Int, start: Int, span: Int): Int {
    if (span >= viewport) return start
    return current.coerceIn((start + span - viewport).coerceAtLeast(0), start)
}

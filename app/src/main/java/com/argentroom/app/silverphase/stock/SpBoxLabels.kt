/*
 * Argentroom • packaging-reference artwork catalogue. GPL-3.0-only.
 * Artwork is an original study, not an official carton scan.
 */
package com.argentroom.app.silverphase

internal const val BOX_ART = "box-art:"
internal const val LC_ART = "preset-art:lc-standard"

private val cartons = setOf(
    "fujifilm_200",
    "fujifilm_400",
    "fujifilm_64t_type_ii",
    "fujifilm_astia_100f",
    "fujifilm_eterna_250",
    "fujifilm_eterna_250d",
    "fujifilm_eterna_400",
    "fujifilm_eterna_500",
    "fujifilm_eterna_vivid_160",
    "fujifilm_f_64d",
    "fujifilm_neopan_1600",
    "fujifilm_neopan_400",
    "fujifilm_nexia_400",
    "fujifilm_nexia_800",
    "fujifilm_nexia_a200",
    "fujifilm_npl_160",
    "fujifilm_pro_160c",
    "fujifilm_pro_160s",
    "fujifilm_pro_800z",
    "fujifilm_provia_400f",
    "fujifilm_reala_500d",
    "fujifilm_sensia_100",
    "fujifilm_sensia_200",
    "fujifilm_sensia_400",
    "fujifilm_superia_100",
    "fujifilm_superia_1600",
    "fujifilm_superia_200",
    "fujifilm_superia_reala",
    "fujifilm_superia_xtra_800",
    "fujifilm_true_definition_400",
    "fujifilm_velvia_100f",
    "fujifilm_velvia_50",
    "ilford_delta_100",
    "ilford_delta_3200",
    "ilford_delta_400",
    "ilford_fp4_plus_125",
    "ilford_ortho_plus_80",
    "ilford_pan_f_plus_50",
    "ilford_sfx_200",
    "ilford_xp2_super_400",
    "kodak_double_x_5222",
    "kodak_ektachrome_100_plus",
    "kodak_ektachrome_100d_7294",
    "kodak_ektachrome_160t",
    "kodak_ektachrome_320t",
    "kodak_ektachrome_400x",
    "kodak_ektachrome_64",
    "kodak_ektachrome_64t",
    "kodak_ektachrome_e100_2",
    "kodak_ektachrome_e100g",
    "kodak_ektachrome_e100vs",
    "kodak_ektachrome_e200",
    "kodak_ektachrome_p1600",
    "kodak_ektapress_pj100",
    "kodak_ektapress_pj800",
    "kodak_elite_chrome_400",
    "kodak_high_definition_400",
    "kodak_kodachrome_200",
    "kodak_kodachrome_25",
    "kodak_plus_x_125",
    "kodak_portra_100t",
    "kodak_portra_160nc",
    "kodak_portra_160vc",
    "kodak_portra_400nc",
    "kodak_portra_400vc",
    "kodak_pro_100",
    "kodak_pro_400mc",
    "kodak_pro_image_100",
    "kodak_profoto_100",
    "kodak_royal_gold_100",
    "kodak_royal_gold_200",
    "kodak_royal_gold_400",
    "kodak_royal_supra_400",
    "kodak_supra_200",
    "kodak_supra_400",
    "kodak_tmax_400",
    "kodak_tmax_p3200",
    "kodak_ultra_color_100uc",
    "kodak_ultra_color_400uc",
    "kodak_vericolor_iii",
    "kodak_vision2_100t",
    "kodak_vision2_200t",
    "kodak_vision2_250d",
    "kodak_vision2_500t",
    "kodak_vision2_50d",
    "kodak_vision2_expression_500t",
    "kodak_vision_200t",
    "kodak_vision_250d",
    "kodak_vision_320t",
    "kodak_vision_500t",
    "kodak_vision_500t_5263",
    "kodak_vision_800t",
)

internal fun spBoxArt(id: String): String? = if (id in cartons) BOX_ART + id else null

private const val PACKAGE_DIR = "silverphase/package-studies/"
private val packageStudyId = Regex("[a-z0-9_]+")

/** Resolve new artwork and keep existing catalog/variant identities intact. */
internal fun spCoverBitmapAsset(cover: String): String {
    val id = when {
        cover == LC_ART -> "lc_standard"
        cover.startsWith(BOX_ART) -> cover.removePrefix(BOX_ART)
        cover.startsWith(LAB_ART) -> cover.removePrefix(LAB_ART)
        else -> return cover
    }
    require(packageStudyId.matches(id))
    return "$PACKAGE_DIR$id.webp"
}

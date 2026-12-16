/*
 * Argentroom for Android — film halation glow for the Ultra HDR scene tap. GPLv3.
 * Film modeling powered by spektrafilm.
 */
package com.argentroom.app.render

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt
import org.json.JSONObject

/**
 * Use the film's resolved backing, not the editable Gaussian fields. Only
 * a native `no` tag in profile mode selects the bare-base reflection PSF.
 * A manual `none` retains the generic high-glow bounce mixture, as in
 * digest_user_halation_preset (spektra.cpp). The cached preset is immutable.
 */
internal class FilmHalationPreset private constructor(
    val sigmaUm: Float,
    val strength: Triple<Float, Float, Float>,
    val backReflection: Boolean,
) {
    fun forMode(mode: String): FilmHalationPreset = when (mode) {
        "strong", "weak", "none" -> gaussian(sigmaUm, mode)
        else -> this
    }

    companion object {
        private fun gaussian(sigma: Float, mode: String): FilmHalationPreset {
            val strength = when (mode) {
                "strong" -> Triple(0.015f, 0.005f, 0f)
                "weak" -> Triple(0.08f, 0.02f, 0f)
                "none" -> Triple(0.30f, 0.10f, 0.015f)
                else -> error("Not a Gaussian halation mode: $mode")
            }
            return FilmHalationPreset(sigma, strength, false)
        }

        fun of(use: String, antihalation: String): FilmHalationPreset? {
            val sigma = when (use) {
                "still" -> 65f
                "cine" -> 50f
                else -> return null
            }
            return when (antihalation) {
                "strong", "weak" -> gaussian(sigma, antihalation)
                // model/halation_psf.h: kBackReflectionStrength. Retain
                // sigma only for a subsequent USER override to Gaussian.
                "no" -> FilmHalationPreset(sigma, Triple(0.30f, 0.03f, 0.003f), true)
                else -> null
            }
        }

        private val cache = ConcurrentHashMap<String, Result<FilmHalationPreset?>>()

        /** The preset for engine profile [profileId], read once from its asset; null if none. */
        fun forProfile(ctx: Context, profileId: String): FilmHalationPreset? =
            cache.getOrPut(profileId) {
                runCatching {
                    val info = ctx.assets.open("spektra/profiles/$profileId.json").use {
                        JSONObject(it.readBytes().decodeToString())
                    }.optJSONObject("info")
                    of(info?.optString("use").orEmpty(), info?.optString("antihalation").orEmpty())
                }
            }.getOrNull()
    }
}

/**
 * Approximate white-light glow for an Ultra HDR gain map. This single
 * luminance plane cannot reproduce RGB film layers, scatter or headroom.
 * Use the same backing and physical scale as the render: pre-crop
 * source (film format long edge / source long edge, then / upscale factor); a crop does not
 * enlarge the film. So: [sourceLongEdge] is the decoded source's long edge, [renderedSourceWidth]
 * the width in source pixels the render covers (the crop box, or the whole source), and
 * [renderWidth] the render's width -- which also absorbs any upscale or resize.
 */
internal fun withFilmHalationGlow(
    tap: SceneLuma,
    params: com.argentroom.engine.SpektraParams,
    preset: FilmHalationPreset?,
    sourceLongEdge: Int,
    renderedSourceWidth: Int,
    renderWidth: Int,
    downsample: Int,
): SceneLuma {
    val h = params.filmRender.halation
    if (!h.active || preset == null) return tap
    if (!(h.halationAmount > 0f && h.halationSpatialScale > 0f)) return tap
    if (sourceLongEdge <= 0 || renderedSourceWidth <= 0 || renderWidth <= 0 || downsample <= 0) return tap
    val fmm = params.camera.filmFormatMm.takeIf { it > 0f } ?: 35f
    val sourcePixelUm = fmm * 1000f / sourceLongEdge
    val cellUm = sourcePixelUm * renderedSourceWidth / renderWidth * downsample
    val film = preset.forMode(h.antihalationMode)
    // Luminance weights of linear ProPhoto, the space the scene tap is measured in.
    val wr = 0.2880402f
    val wg = 0.7118741f
    val wb = 0.0000857f
    val (r, g, b) = film.strength
    if (film.backReflection) {
        // Project AFTER per-layer normalization: for a white patch the
        // direct + reflected weights must sum to one, at every strength.
        fun reflected(weight: Float): Float {
            val a = weight * h.halationAmount
            return if (h.halationRenormalize) a / (1f + a) else a
        }
        val glow = wr * reflected(r) + wg * reflected(g) + wb * reflected(b)
        val depth = 120f * h.halationSpatialScale * sqrt(h.halationAmount) / cellUm
        return SceneHighlightTap.withBackingGlow(tap, glow, depth, h.halationRenormalize)
    }
    val strength = h.halationAmount * (wr * r + wg * g + wb * b)
    return SceneHighlightTap.withHalationGlow(
        scene = tap,
        strength = strength,
        sigmaCells = h.halationSpatialScale * film.sigmaUm / cellUm,
        bounces = h.halationNBounces,
        decay = h.halationBounceDecay,
        renormalize = h.halationRenormalize,
    )
}

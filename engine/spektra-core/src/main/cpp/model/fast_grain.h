/*
 * Argentroom for Android — native engine: Fast-route grain (moment-matched AgX model).
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Film modeling powered by spektrafilm (GPLv3). FAST ROUTE ONLY.
 *
 * The exact sampler (model/grain.cpp, grain.py::layer_particle_model) draws, for
 * every pixel, channel c and sublayer s, a developed-grain count
 *     X ~ Poisson(m_s),   m_s = n_s * p_s / sat_s,   contribution X * od_s * sat_s,
 * where p_s, sat_s are functions of the pixel's sublayer density, which is itself
 * a 1D function of the pixel's channel density D_c (interp_density_cmy_layers).
 * So the per-pixel MEAN and VARIANCE of the grained density are 1D functions of
 * D_c. This model tabulates them once per render (2048 samples per channel, from
 * the same interpolation and the same clip/saturation arithmetic) and draws:
 *   - for every sublayer whose mean count is >= kGaussianCountThreshold (1), one
 *     Gaussian with the summed mean and variance (Poisson -> normal). Measured
 *     against the exact sampler, the residual noise std and skewness per channel
 *     agree to 0.1 % / 0.01 at thresholds 0..20 (docs/PERF_R6_REPORT.md), because
 *     the low-count cells that carry the skew stay exact;
 *   - for each sublayer below it, an exact Poisson count by CDF inversion.
 * Noise comes from a counter-based hash (kernels/fast_math.h), so it does not
 * depend on thread count or band layout. The per-particle dye-cloud blur (sigma
 * ~0.1-0.3 px at export sizes) is folded in as its variance factor. The final
 * grain blur is the same f32 FIR as the exact path.
 *
 * Same mean and variance per pixel as the exact model, different realisation --
 * exactly the class of change fast_export_noise already ships. Falls back to the
 * exact sampler when micro-structure is active (its clumping is one serial
 * stream) or the profile has no sublayer curves.
 */
#ifndef SPK_MODEL_FAST_GRAIN_H
#define SPK_MODEL_FAST_GRAIN_H

#include "model/grain.h"

#include <cstdlib>

namespace spk {
namespace fast {

constexpr double kGaussianCountThreshold = 1.0;
// Fixed in shipping builds. Host A/B benches may compile with
// -DSPK_FAST_AB_KNOBS=1 to let SPK_FAST_GRAIN_THR override it; no Android build
// (debug or optimized) defines that macro, so the threshold cannot drift at runtime.
inline double gaussian_count_threshold() {
#if defined(SPK_FAST_AB_KNOBS) && SPK_FAST_AB_KNOBS
    if (const char* e = std::getenv("SPK_FAST_GRAIN_THR")) return std::atof(e);
#endif
    return kGaussianCountThreshold;
}

// True when apply_grain_fast models this configuration (otherwise run the exact
// sampler).
bool grain_fast_supported(const GrainParams& grain, double pixel_size_um);

// Rows of developed density needed for this Fast grain window. Dye cloud
// variance is pointwise here, so the last grain blur is the only footprint.
void grain_input_rows(const GrainParams& grain, int height, int& begin, int& end);

// density_cmy (npix*3, post-DIR, normalized film density) -> out (npix*3, grained,
// after the density_min subtraction and the final blur), the same contract as
// interp_density_cmy_layers + apply_grain_to_density_layers. `ndc` is the
// normalized density curves (n*3), `layers` the raw density_curves_layers (n*9).
// out may alias density_cmy. When a row window is set, only the requested
// rows of out are defined. Hash indices always use the original full band.
void apply_grain_fast(const float* density_cmy, int width, int height, const float* ndc,
                      const float* layers, int n, bool positive_film,
                      const double density_max_layers[9], double pixel_size_um,
                      const GrainParams& grain, float* out);

}  // namespace fast
}  // namespace spk

#endif  // SPK_MODEL_FAST_GRAIN_H

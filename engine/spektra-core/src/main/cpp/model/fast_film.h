/*
 * Argentroom for Android — native engine: Fast-route film-side spatial passes.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Film modeling powered by spektrafilm (GPLv3). FAST ROUTE ONLY: the same
 * operators as model/diffusion.cpp::apply_halation_um and the DIR-coupler
 * diffusion in model/couplers.cpp, using f32 planes. Films with the signed
 * back-reflection PSF retain separate scatter and reflection and the reference
 * YvV response above the FIR threshold (f64 feedback, f32 storage). The
 * weights, sigmas, order of the two halation steps and the renormalisation are
 * those of the exact pass.
 */
#ifndef SPK_MODEL_FAST_FILM_H
#define SPK_MODEL_FAST_FILM_H

#include "model/couplers.h"
#include "model/diffusion.h"

namespace spk {
namespace fast {

// In place on three f32 irradiance planes (R, G, B).
void apply_halation_planes_fast(float* const planes[3], int w, int h,
                                const HalationParams& params, double pixel_size_um);

// Same signed back-reflection operator, in place on a packed f32 gate.
void apply_halation_packed_fast(float* raw, int w, int h, const HalationParams& params,
                                double pixel_size_um);

// In place on the interleaved float64 irradiance, like apply_halation_um.
void apply_halation_um_fast(double* raw, int w, int h, const HalationParams& params,
                            double pixel_size_um);

// correction (interleaved float64, 3 channels) <- (1-tw) G(size) corr + tw Exp(tail) corr
void diffuse_dir_correction_fast(double* correction, int w, int h, double size_px,
                                 double tail_px, double tail_w);

// develop() up to (not including) grain: density curves, then the DIR-coupler
// correction (diffused with fast_multi_gauss_plane when its spatial size is set)
// and the re-development through the coupler curves -- the exact pass's math
// with every 1D curve resampled on kCurveTableSamples uniform knots (f32) and
// planar f32 buffers. Returns false (writing nothing) for curves it cannot
// tabulate (a non-increasing exposure axis), so the caller runs the exact code.
// If a valid row window is passed, only that output window is guaranteed.
constexpr int kCurveTableSamples = 8192;
bool develop_density_fast(const float* log_raw, int w, int h, const float* log_exposure,
                          const float* ndc, int n, bool positive_film,
                          const float gamma[3], const DirCouplersParams& dir,
                          double pixel_size_um, float* density_out,
                          int need_row_begin = 0, int need_row_end = -1,
                          int frame_y = 0, int frame_height = 0);

}  // namespace fast
}  // namespace spk

#endif  // SPK_MODEL_FAST_FILM_H

/*
 * Argentroom for Android — native engine: Fast-route f32 Gaussian blurs.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * FAST ROUTE ONLY (spk_params.fast_render). The Exact route keeps the float64
 * FIR / Young-van Vliet blurs in kernels/exponential_filter.cpp.
 *
 * fast_multi_gauss_plane evaluates  dst = alpha*src + sum_j w_j * G(sigma_j) * src
 * in float32. Small sigmas (< kFastPyramidSigma) are a separable FIR at full
 * resolution with the exact float64-derived taps (truncate 3, reflect edges, the
 * same kernel the reference FIR uses). Large sigmas are evaluated on a 2x box
 * pyramid: the source is box-downsampled L times, blurred there with
 *     sigma_L^2 = (sigma^2 - (4^L - 1)/3) / 4^L
 * (the (4^L-1)/3 is the variance the L box-downs and L bilinear 2x ups add, in
 * full-resolution pixels^2, so the composite kernel keeps the requested second
 * moment), accumulated per level and collapsed with bilinear 2x upsampling. The
 * coarse blur keeps sigma_L >= kFastPyramidMinSigma so the composite stays within
 * a fraction of a percent of the Gaussian (tests/test_fast_route.cpp measures it).
 * Cost: ~4/3 of a plane of box-down plus a small FIR per term at its level,
 * instead of a full-resolution float64 IIR per term.
 */
#ifndef SPK_KERNELS_FAST_BLUR_H
#define SPK_KERNELS_FAST_BLUR_H

namespace spk {
namespace fast {

struct GaussTerm {
    double sigma;   // pixels at full resolution
    double weight;
};

constexpr double kFastPyramidSigma = 4.0;     // sigma at/above which the pyramid is used
constexpr double kFastPyramidMinSigma = 2.0;  // smallest blur sigma at a coarse level

// dst = alpha*src + sum_j terms[j].weight * G(terms[j].sigma) * src. src and dst
// must not alias. Deterministic for any thread count.
void fast_multi_gauss_plane(const float* src, int w, int h, float alpha,
                            const GaussTerm* terms, int nterms, float* dst);

// Return a conservative row subimage whose Fast pyramid result on the
// requested [begin,end) is identical to the full band, including its phase.
// Values are band-relative. Unsupported/empty requests select the full band.
void fast_multi_gauss_rows(int w, int h, const GaussTerm* terms, int nterms,
                           int& begin, int& end);

// DIR-specific finite recursive stencils. Use the matching row-support helper.
void fast_dir_gauss_plane(const float* src, int w, int h, float alpha,
                            const GaussTerm* terms, int nterms, float* dst);
void fast_dir_gauss_rows(int w, int h, const GaussTerm* terms, int nterms,
                           int& begin, int& end);

// In-place single Gaussian (same dispatch as above).
void fast_gauss_plane(float* img, int w, int h, double sigma);

// In-place per-channel Gaussian on an interleaved (h, w, channels) float image.
void fast_gauss_interleaved(float* img, int w, int h, int channels, double sigma);

// The n=3 Gaussian-mixture fit of the 2D exponential PSF used by the reference
// exponential filter (kernels/exponential_filter.cpp, _EXPONENTIAL_GAUSSIAN_FITS[3]).
constexpr int kExpMixN = 3;
constexpr double kExpMixAmplitude[kExpMixN] = {0.1633, 0.6496, 0.1870};
constexpr double kExpMixSigmaRatio[kExpMixN] = {0.5360, 1.5236, 2.7684};

}  // namespace fast
}  // namespace spk

#endif  // SPK_KERNELS_FAST_BLUR_H

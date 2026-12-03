/*
 * Argentroom for Android — native engine: Fast-route film-side spatial passes.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Film modeling powered by spektrafilm (GPLv3). See model/fast_film.h.
 */
#include "model/fast_film.h"

#include <cmath>
#include <cstring>
#include <memory>
#include <vector>

#include "kernels/fast_blur.h"
#include "kernels/parallel.h"
#include "model/halation_psf.h"

namespace spk {
namespace fast {

namespace {

inline double max_eps(double v) { return v > 1e-6 ? v : 1e-6; }

void gather(const double* raw, int c, size_t np, float* dst) {
    parallel_for(0, static_cast<int>(np), [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p) dst[p] = static_cast<float>(raw[static_cast<size_t>(p) * 3 + c]);
    });
}

void scatter(const float* src, int c, size_t np, double* raw) {
    parallel_for(0, static_cast<int>(np), [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p) raw[static_cast<size_t>(p) * 3 + c] = static_cast<double>(src[p]);
    });
}

}  // namespace

void apply_halation_planes_fast(float* const planes[3], int w, int h,
                                const HalationParams& params, double pixel_size_um) {
    if (!params.active || w <= 0 || h <= 0 || pixel_size_um <= 0.0) return;
    const size_t np = static_cast<size_t>(w) * h;
    std::unique_ptr<float[]> tmp(new float[np]);

    const double s_amount = params.scatter_amount;
    const double s_scale = params.scatter_spatial_scale;
    const double h_amount = params.halation_amount;
    const double h_scale = params.halation_spatial_scale;
    const int N = params.halation_n_bounces;
    const double rho = params.halation_bounce_decay;
    std::vector<double> decay;
    if (N >= 1) {
        double dsum = 0.0;
        for (int k = 1; k <= N; ++k) { decay.push_back(std::pow(rho, k - 1.0)); dsum += decay.back(); }
        for (double& d : decay) d /= dsum;
    }
    bool any_a = false, any_sigma_h = false, any_scatter_sigma = false;
    for (int c = 0; c < 3; ++c) {
        if (params.halation_strength[c] * h_amount > 0.0) any_a = true;
        if (params.halation_first_sigma_um[c] * h_scale / pixel_size_um > 0.0) any_sigma_h = true;
        if (params.scatter_core_um[c] * s_scale / pixel_size_um > 0.0 ||
            params.scatter_tail_um[c] * s_scale / pixel_size_um > 0.0)
            any_scatter_sigma = true;
    }
    const double d_px = params.base_thickness_um * h_scale *
                        std::sqrt(std::max(0.0, h_amount)) / pixel_size_um;

    for (int c = 0; c < 3; ++c) {
        const double a_tot = params.halation_strength[c] * h_amount;
        const bool do_scatter = s_amount > 0.0 && any_scatter_sigma;
        // Step 2 (scatter) as alpha*delta + sum_j beta_j G(s_j).
        double alpha = 1.0;
        std::vector<GaussTerm> S;
        if (do_scatter) {
            const double sc = params.scatter_core_um[c] * s_scale / pixel_size_um;
            const double lt = params.scatter_tail_um[c] * s_scale / pixel_size_um;
            const double ws = params.scatter_tail_weight[c];
            alpha = 1.0 - s_amount;
            S.push_back({max_eps(sc), s_amount * (1.0 - ws)});
            for (int k = 0; k < kExpMixN; ++k)
                S.push_back({kExpMixSigmaRatio[k] * max_eps(lt), s_amount * ws * kExpMixAmplitude[k]});
        }
        // Step 3 (halation on the scattered image) as sum_k d_k G(h_k).
        std::vector<GaussTerm> H;
        if (params.back_reflection) {
            if (any_a && d_px > 0.0 && a_tot != 0.0)
                for (int k = 0; k < kBackReflectionComponents; ++k)
                    H.push_back({max_eps(kBackReflectionSigmaOverBase[k][c] * d_px),
                                 a_tot * kBackReflectionWeight[k][c]});
        } else if (N >= 1 && any_a && any_sigma_h && a_tot != 0.0) {
            const double sh = params.halation_first_sigma_um[c] * h_scale / pixel_size_um;
            for (int k = 1; k <= N; ++k)
                H.push_back({max_eps(sh * std::sqrt(static_cast<double>(k))),
                             a_tot * decay[static_cast<size_t>(k - 1)]});
        }
        if (!do_scatter && H.empty()) continue;  // the exact pass leaves it unchanged too
        // Gaussians compose by adding variances, so
        //   (I + sum_k d_k G_k) (alpha I + sum_j b_j G_j)
        //     = alpha I + sum_j b_j G_j + sum_k alpha d_k G_k + sum_kj d_k b_j G(sqrt(h_k^2+s_j^2))
        // and the whole channel is ONE multi-Gaussian of the unscattered plane:
        // one full-resolution pass for the small scatter terms, the rest on the
        // pyramid.
        std::vector<GaussTerm> T = S;
        for (const GaussTerm& hk : H) {
            T.push_back({hk.sigma, hk.weight * alpha});
            for (const GaussTerm& sj : S)
                T.push_back({std::sqrt(hk.sigma * hk.sigma + sj.sigma * sj.sigma), hk.weight * sj.weight});
        }
        const double norm = (!H.empty() && params.halation_renormalize) ? 1.0 / (1.0 + a_tot) : 1.0;
        for (GaussTerm& t : T) t.weight *= norm;
        fast_multi_gauss_plane(planes[c], w, h, static_cast<float>(alpha * norm), T.data(),
                               static_cast<int>(T.size()), tmp.get());
        std::memcpy(planes[c], tmp.get(), np * sizeof(float));
    }
}

void apply_halation_um_fast(double* raw, int w, int h, const HalationParams& params,
                            double pixel_size_um) {
    if (!params.active || w <= 0 || h <= 0 || pixel_size_um <= 0.0) return;
    const size_t np = static_cast<size_t>(w) * h;
    std::unique_ptr<float[]> buf(new float[np * 3]);
    float* planes[3] = {buf.get(), buf.get() + np, buf.get() + 2 * np};
    parallel_for(0, static_cast<int>(np), [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p)
            for (int c = 0; c < 3; ++c)
                planes[c][p] = static_cast<float>(raw[static_cast<size_t>(p) * 3 + c]);
    });
    apply_halation_planes_fast(planes, w, h, params, pixel_size_um);
    parallel_for(0, static_cast<int>(np), [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p)
            for (int c = 0; c < 3; ++c)
                raw[static_cast<size_t>(p) * 3 + c] = static_cast<double>(planes[c][p]);
    });
}

void diffuse_dir_correction_fast(double* correction, int w, int h, double size_px,
                                 double tail_px, double tail_w) {
    const size_t np = static_cast<size_t>(w) * h;
    if (np == 0) return;
    std::unique_ptr<float[]> a(new float[np]), b(new float[np]);
    std::vector<GaussTerm> t;
    t.push_back({size_px, 1.0 - tail_w});
    for (int k = 0; k < kExpMixN; ++k)
        t.push_back({kExpMixSigmaRatio[k] * tail_px, tail_w * kExpMixAmplitude[k]});
    for (int c = 0; c < 3; ++c) {
        gather(correction, c, np, a.get());
        fast_multi_gauss_plane(a.get(), w, h, 0.0f, t.data(), static_cast<int>(t.size()), b.get());
        scatter(b.get(), c, np, correction);
    }
}

}  // namespace fast
}  // namespace spk

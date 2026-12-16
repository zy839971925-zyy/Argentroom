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
#include "kernels/gaussian.h"
#include "kernels/parallel.h"
#include "model/halation_psf.h"

namespace spk {
namespace fast {

namespace {

inline double max_eps(double v) { return v > 1e-6 ? v : 1e-6; }

template <typename Sample>
void gather(const Sample* raw, int c, size_t np, float* dst) {
    parallel_for(0, static_cast<int>(np), [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p) dst[p] = static_cast<float>(raw[static_cast<size_t>(p) * 3 + c]);
    });
}

template <typename Sample>
void scatter(const float* src, int c, size_t np, Sample* raw) {
    parallel_for(0, static_cast<int>(np), [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p) raw[static_cast<size_t>(p) * 3 + c] = static_cast<Sample>(src[p]);
    });
}

// The YvV response above the reference switch has a longer tail than
// a truncated FIR or Gaussian pyramid. Evaluate those lobes separately
// after scatter, with one reusable f32 work plane. Preserve f32 Fast
// arithmetic for small FIRs, mixing and storage.
void back_reflection_mix(const float* src, int w, int h, float alpha,
                         const std::vector<GaussTerm>& terms, float* dst,
                         std::unique_ptr<float[]>& scratch) {
    std::vector<GaussTerm> small;
    for (const auto& t : terms)
        if (t.sigma < kSmallSigmaMax) small.push_back(t);
    fast_multi_gauss_plane(src, w, h, alpha, small.data(), static_cast<int>(small.size()), dst);
    const size_t n = static_cast<size_t>(w) * h;
    for (const auto& t : terms) {
        if (t.sigma < kSmallSigmaMax || t.weight == 0.0) continue;
        if (!scratch) scratch.reset(new float[n]);
        yvv_add(src, dst, scratch.get(), w, h, t.sigma, t.weight);
    }
}

// Interleaved back-reflection needs only one channel live at a time.
// The fused expose path already owns three f32 planes.
template <typename Sample>
void apply_halation_impl(float* const planes[3], Sample* raw, int w, int h,
                          const HalationParams& params, double pixel_size_um) {
    if (!params.active || w <= 0 || h <= 0 || pixel_size_um <= 0.0) return;
    const size_t np = static_cast<size_t>(w) * h;
    std::unique_ptr<float[]> tmp(new float[np]);
    std::unique_ptr<float[]> scratch;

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

    auto process = [&](float* channel, int c) {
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
        if (!do_scatter && H.empty()) return;  // the exact pass leaves it unchanged too
        // YvV responses do not compose like ideal Gaussians. Keep the
        // profile's signed PSF separate from scatter: the wider tails are
        // visible around a lamp after the headroom gain (up to +8 EV).
        if (params.back_reflection && !H.empty()) {
            const double norm = params.halation_renormalize ? 1.0 / (1.0 + a_tot) : 1.0;
            for (GaussTerm& t : H) t.weight *= norm;
            if (do_scatter) {
                back_reflection_mix(channel, w, h, static_cast<float>(alpha), S, tmp.get(), scratch);
                back_reflection_mix(tmp.get(), w, h, static_cast<float>(norm), H, channel, scratch);
            } else {
                back_reflection_mix(channel, w, h, static_cast<float>(norm), H, tmp.get(), scratch);
                std::memcpy(channel, tmp.get(), np * sizeof(float));
            }
            return;
        }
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
        fast_multi_gauss_plane(channel, w, h, static_cast<float>(alpha * norm), T.data(),
                               static_cast<int>(T.size()), tmp.get());
        std::memcpy(channel, tmp.get(), np * sizeof(float));
    };
    std::unique_ptr<float[]> staging(raw ? new float[np] : nullptr);
    for (int c = 0; c < 3; ++c) {
        float* channel = raw ? staging.get() : planes[c];
        if (raw) gather(raw, c, np, channel);
        process(channel, c);
        if (raw) scatter(channel, c, np, raw);
    }
}

}  // namespace

void apply_halation_planes_fast(float* const planes[3], int w, int h,
                                const HalationParams& params, double pixel_size_um) {
    apply_halation_impl<float>(planes, nullptr, w, h, params, pixel_size_um);
}

void apply_halation_packed_fast(float* raw, int w, int h, const HalationParams& params,
                                double pixel_size_um) {
    apply_halation_impl(nullptr, raw, w, h, params, pixel_size_um);
}

void apply_halation_um_fast(double* raw, int w, int h, const HalationParams& params,
                            double pixel_size_um) {
    if (!params.active || w <= 0 || h <= 0 || pixel_size_um <= 0.0) return;
    if (params.back_reflection) {
        apply_halation_impl(nullptr, raw, w, h, params, pixel_size_um);
        return;
    }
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
        fast_dir_gauss_plane(a.get(), w, h, 0.0f, t.data(), static_cast<int>(t.size()), b.get());
        scatter(b.get(), c, np, correction);
    }
}

namespace {

// Uniformly resampled np.interp(x, axis, curve): clamps to the end values outside
// [axis[0], axis[n-1]], NaN in -> NaN out.
struct CurveTable {
    float x0 = 0, scale = 0;
    std::vector<float> y;
    bool build(const double* axis, const double* curve, int n) {
        if (n < 2) return false;
        for (int k = 1; k < n; ++k)
            if (!(axis[k] > axis[k - 1])) return false;
        const int S = kCurveTableSamples;
        x0 = static_cast<float>(axis[0]);
        const double x1 = axis[n - 1];
        scale = static_cast<float>((S - 1) / (x1 - axis[0]));
        y.resize(static_cast<size_t>(S) + 1);
        int seg = 0;
        for (int i = 0; i < S; ++i) {
            const double x = axis[0] + (x1 - axis[0]) * i / (S - 1);
            while (seg < n - 2 && axis[seg + 1] <= x) ++seg;
            const double t = (x - axis[seg]) / (axis[seg + 1] - axis[seg]);
            const double tt = t < 0 ? 0 : (t > 1 ? 1 : t);
            y[static_cast<size_t>(i)] = static_cast<float>(curve[seg] + tt * (curve[seg + 1] - curve[seg]));
        }
        y[static_cast<size_t>(S)] = y[static_cast<size_t>(S - 1)];
        return true;
    }
    inline float eval(float x) const {
        float t = (x - x0) * scale;
        if (std::isnan(t)) return t;
        const float tmax = static_cast<float>(kCurveTableSamples - 1);
        t = t < 0.0f ? 0.0f : (t > tmax ? tmax : t);
        const int i = static_cast<int>(t);
        const float f = t - static_cast<float>(i);
        return y[static_cast<size_t>(i)] + f * (y[static_cast<size_t>(i) + 1] - y[static_cast<size_t>(i)]);
    }
};

}  // namespace

bool develop_density_fast(const float* log_raw, int w, int h, const float* log_exposure,
                          const float* ndc, int n, bool positive_film,
                          const float gamma[3], const DirCouplersParams& dir,
                          double pixel_size_um, float* density_out,
                          int need_row_begin, int need_row_end, int frame_y, int frame_height) {
    std::vector<GaussTerm> t;
    if (dir.active && dir.diffusion_size_um > 0.0 && pixel_size_um > 0.0) {
        const double size_px = dir.diffusion_size_um / pixel_size_um;
        const double tail_px = dir.diffusion_tail_um / pixel_size_um;
        const double tw = dir.diffusion_tail_weight;
        t.push_back({size_px, 1.0 - tw});
        for (int k = 0; k < kExpMixN; ++k)
            t.push_back({kExpMixSigmaRatio[k] * tail_px, tw * kExpMixAmplitude[k]});
    }
    // Halation sets the original band width. DIR needs a much smaller
    // footprint, with the same coarse grid origin at every pyramid level.
    // The filter reads a wider halo than the caller consumes. Keep its
    // original write span independent: producing density in the unused
    // apron touches three more floats per pixel while four DIR planes
    // are still live. Mixed grain and other full-plane readers deliberately
    // request the entire output; preserve that contract and invalid-range
    // fallback. The origin of all downsampled filter cells is unchanged.
    const bool window = need_row_begin >= 0 && need_row_begin < need_row_end && need_row_end <= h;
    int first = 0, last = h;
    if (need_row_begin > 0 || need_row_end >= 0) {
        const int requested_begin = need_row_begin, requested_end = need_row_end;
        // A gate can start on any canvas row. An origin rounded relative to
        // this band shifts every downsampled DIR level. Derive the support
        // in physical canvas coordinates when the band contains all of it.
        int begin = frame_y + need_row_begin, end = frame_y + need_row_end;
        const bool physical = frame_height > 0 && frame_y >= 0 && frame_y + h <= frame_height &&
                              need_row_begin >= 0 && need_row_end > need_row_begin && need_row_end <= h;
        if (physical)
            fast_dir_gauss_rows(w, frame_height, t.data(), static_cast<int>(t.size()), begin, end);
        if (physical && begin >= frame_y && end <= frame_y + h) {
            need_row_begin = begin - frame_y;
            need_row_end = end - frame_y;
        } else {
            fast_dir_gauss_rows(w, h, t.data(), static_cast<int>(t.size()),
                                  need_row_begin, need_row_end);
        }
        const size_t off = static_cast<size_t>(need_row_begin) * w * 3;
        log_raw += off;
        density_out += off;
        h = need_row_end - need_row_begin;
        first = window ? requested_begin - need_row_begin : 0;
        last = window ? requested_end - need_row_begin : h;
    }
    const size_t np = static_cast<size_t>(w) * h;
    const int npix = static_cast<int>(np);
    // 1) density_cmy = interp(log_raw, log_exposure / gamma, ndc)
    CurveTable dev[3];
    for (int c = 0; c < 3; ++c) {
        std::vector<double> ax(static_cast<size_t>(n)), cv(static_cast<size_t>(n));
        const float g = gamma[c];
        for (int k = 0; k < n; ++k) {
            const float a = g != 0.0f ? log_exposure[k] / g : log_exposure[k];
            ax[static_cast<size_t>(k)] = static_cast<double>(a);
            cv[static_cast<size_t>(k)] = static_cast<double>(ndc[static_cast<size_t>(k) * 3 + c]);
        }
        if (!dev[c].build(ax.data(), cv.data(), n)) return false;
    }
    if (!dir.active) {
        parallel_for(0, npix, [&](int lo, int hi) {
            for (int p = lo; p < hi; ++p)
                for (int c = 0; c < 3; ++c)
                    density_out[static_cast<size_t>(p) * 3 + c] =
                        dev[c].eval(log_raw[static_cast<size_t>(p) * 3 + c]);
        });
        return true;
    }
    // 2) DIR couplers.
    std::vector<double> axis[3], curve[3];
    double M[9], dmax[3];
    dir_couplers_curves(log_exposure, ndc, n, dir, positive_film, gamma, axis, curve, M, dmax);
    CurveTable dc0[3];
    for (int c = 0; c < 3; ++c)
        if (!dc0[c].build(axis[c].data(), curve[c].data(), n)) return false;
    const float Mf[9] = {static_cast<float>(M[0]), static_cast<float>(M[1]), static_cast<float>(M[2]),
                         static_cast<float>(M[3]), static_cast<float>(M[4]), static_cast<float>(M[5]),
                         static_cast<float>(M[6]), static_cast<float>(M[7]), static_cast<float>(M[8])};
    const float shift = static_cast<float>(dir.high_exposure_couplers_shift);
    const float dm[3] = {static_cast<float>(dmax[0]), static_cast<float>(dmax[1]), static_cast<float>(dmax[2])};
    // Filtering writes C0 to the spare plane, then C1 to C0 and C2 to C1.
    // C2's original storage is no longer needed at writeback. Keep it in a
    // separate allocation so the peak is not tied to density_out's pages.
    std::unique_ptr<float[]> cb(new float[np * 2]);
    std::unique_ptr<float[]> last_input(new float[np]);
    float* C[3] = {cb.get(), cb.get() + np, last_input.get()};
    parallel_for(0, npix, [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p) {
            float sv[3];
            for (int k = 0; k < 3; ++k) {
                float d = dev[k].eval(log_raw[static_cast<size_t>(p) * 3 + k]);
                if (positive_film) d = dm[k] - d;
                if (shift != 0.0f) d += shift * d * d;
                sv[k] = d;
            }
            for (int c = 0; c < 3; ++c)
                C[c][p] = sv[0] * Mf[0 * 3 + c] + sv[1] * Mf[1 * 3 + c] + sv[2] * Mf[2 * 3 + c];
        }
    });
    // Keep the filtered plane and recycle its consumed input as scratch.
    std::unique_ptr<float[]> filtered;
    if (!t.empty()) {
        filtered.reset(new float[np]);
        float* scratch = filtered.get();
        for (int c = 0; c < 3; ++c) {
            fast_dir_gauss_plane(C[c], w, h, 0.0f, t.data(), static_cast<int>(t.size()), scratch);
            std::swap(C[c], scratch);
        }
        last_input.reset();  // scratch is the only alias left; no dereference after this point.
    }
    parallel_for(first * w, last * w, [&](int lo, int hi) {
        for (int p = lo; p < hi; ++p)
            for (int c = 0; c < 3; ++c)
                density_out[static_cast<size_t>(p) * 3 + c] =
                    dc0[c].eval(log_raw[static_cast<size_t>(p) * 3 + c] - C[c][p]);
    });
    return true;
}

}  // namespace fast
}  // namespace spk

/*
 * Argentroom for Android — native engine: Fast-route grain (moment-matched AgX model).
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Film modeling powered by spektrafilm (GPLv3). See model/fast_grain.h.
 */
#include "model/fast_grain.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>

#include "kernels/fast_blur.h"
#include "kernels/fast_math.h"
#include "kernels/parallel.h"
#include "model/density_curves.h"
#include "runtime/stage_timer.h"

namespace spk {
namespace fast {

namespace {
constexpr int kGrainSamples = 2048;
constexpr int kMaxPoissonIter = 160;

inline float uniform_from_hash(uint32_t h) {
    return (static_cast<float>(h >> 8) + 0.5f) * (1.0f / 16777216.0f);
}

double dye_cloud_variance_factor(double sigma) {
    // gaussian_blur_plane (f32, truncate 3): radius int(3 sigma + 0.5).
    if (!(sigma > 0.0)) return 1.0;
    const int r = static_cast<int>(3.0 * sigma + 0.5);
    if (r <= 0) return 1.0;
    double tot = 0.0, sq = 0.0;
    std::vector<double> k(static_cast<size_t>(2 * r + 1));
    for (int i = -r; i <= r; ++i) {
        k[static_cast<size_t>(i + r)] = std::exp(-0.5 * (i / sigma) * (i / sigma));
        tot += k[static_cast<size_t>(i + r)];
    }
    for (double v : k) sq += (v / tot) * (v / tot);
    return sq * sq;  // separable 2D kernel
}

struct ChannelTable {
    float lo = 0, scale = 0;
    // per sample: mean count m[s] and contribution scale k[s] (od * sat), s = 0..2
    std::vector<float> m[3], k[3];
    float f[3] = {1, 1, 1};  // dye-cloud variance factor per sublayer
};

}  // namespace

bool grain_fast_supported(const GrainParams& grain, double pixel_size_um) {
    if (!grain.active || !(pixel_size_um > 0.0)) return false;
    if (grain.micro_structure[1] * 0.001 / pixel_size_um > 0.05) return false;
    return true;
}

void apply_grain_fast(const float* density_cmy, int width, int height, const float* ndc,
                      const float* layers, int n, bool positive_film,
                      const double density_max_layers[9], double pixel_size_um,
                      const GrainParams& grain, float* out) {
    const int npix = width * height;

    // Per-cell constants, exactly as apply_grain_to_density_layers derives them.
    double dmax_total[3] = {0, 0, 0};
    for (int sl = 0; sl < 3; ++sl)
        for (int c = 0; c < 3; ++c) dmax_total[c] += density_max_layers[sl * 3 + c];
    double dmin_l[3][3], dmax_l[3][3], nppp[3][3];
    const double area = pixel_size_um * pixel_size_um;
    for (int sl = 0; sl < 3; ++sl)
        for (int c = 0; c < 3; ++c) {
            const double frac = density_max_layers[sl * 3 + c] / dmax_total[c];
            dmin_l[sl][c] = frac * grain.density_min[c];
            dmax_l[sl][c] = density_max_layers[sl * 3 + c] + dmin_l[sl][c];
            nppp[sl][c] = area * frac / (grain.agx_particle_area_um2 * grain.agx_particle_scale[c] *
                                         grain.agx_particle_scale_layers[sl]);
        }

    // 1D tables of the layer densities as a function of D_c (the same
    // interp_density_cmy_layers the exact path runs), then m and k per sublayer.
    ChannelTable tab[3];
    {
        float lo[3], hi[3];
        for (int c = 0; c < 3; ++c) {
            lo[c] = INFINITY; hi[c] = -INFINITY;
            for (int k = 0; k < n; ++k) {
                const float a = ndc[static_cast<size_t>(k) * 3 + c];
                if (std::isnan(a)) continue;
                lo[c] = std::min(lo[c], a);
                hi[c] = std::max(hi[c], a);
            }
            if (!(hi[c] > lo[c])) { lo[c] = 0.0f; hi[c] = 1.0f; }
        }
        const int S = kGrainSamples;
        std::vector<float> q(static_cast<size_t>(S) * 3), lay(static_cast<size_t>(S) * 9);
        for (int i = 0; i < S; ++i)
            for (int c = 0; c < 3; ++c)
                q[static_cast<size_t>(i) * 3 + c] =
                    lo[c] + (hi[c] - lo[c]) * static_cast<float>(i) / static_cast<float>(S - 1);
        interp_density_cmy_layers(q.data(), S, ndc, layers, n, positive_film, lay.data());
        for (int c = 0; c < 3; ++c) {
            ChannelTable& T = tab[c];
            T.lo = lo[c];
            T.scale = static_cast<float>(S - 1) / (hi[c] - lo[c]);
            for (int sl = 0; sl < 3; ++sl) {
                T.m[sl].resize(S);
                T.k[sl].resize(S);
                const double np_ = nppp[sl][c];
                const double dmax = dmax_l[sl][c];
                const double od = (np_ > 0.0 && std::isfinite(np_)) ? dmax / np_ : 0.0;
                const double sigma_dc = grain.blur_dye_clouds_um > 0.0 ? grain.blur_dye_clouds_um * std::sqrt(od) : 0.0;
                T.f[sl] = static_cast<float>(dye_cloud_variance_factor(sigma_dc));
                for (int i = 0; i < S; ++i) {
                    if (!(np_ > 0.0) || !std::isfinite(np_)) {
                        // The exact sampler copies the shifted density unchanged.
                        T.m[sl][i] = 0.0f;
                        T.k[sl][i] = 0.0f;
                        continue;
                    }
                    const float v = lay[static_cast<size_t>(i) * 9 + sl * 3 + c];
                    const float shifted = static_cast<float>(static_cast<double>(v) + dmin_l[sl][c]);
                    double p = static_cast<double>(shifted) / dmax;
                    if (p < 1e-6) p = 1e-6;
                    else if (p > 1.0 - 1e-6) p = 1.0 - 1e-6;
                    const double sat = 1.0 - p * grain.uniformity[c] * (1.0 - 1e-6);
                    const double lam = np_ / sat;
                    T.m[sl][i] = static_cast<float>(lam * p);
                    T.k[sl][i] = static_cast<float>(od * sat);
                }
            }
        }
    }

    // Rows the caller needs (r5 band window); others are left at 0.
    int r0 = 0, r1 = height;
    {
        int a = 0, b = height;
        if (grain_layers_sample_window(density_max_layers, width, height, pixel_size_um, grain, &a, &b)) {
            r0 = a;
            r1 = b;
        }
    }
    float inv_k[kMaxPoissonIter + 2];
    for (int i = 1; i < kMaxPoissonIter + 2; ++i) inv_k[i] = 1.0f / static_cast<float>(i);
    inv_k[0] = 0.0f;
    uint32_t seed_c[3];
    for (int c = 0; c < 3; ++c)
        seed_c[c] = hash32(static_cast<uint32_t>(grain.seed_base[c]) * 0x9E3779B9u ^
                           hash32(static_cast<uint32_t>(grain.seed_offset) + 0x6A09E667u));
    const float thr = static_cast<float>(gaussian_count_threshold());
    const float dmin_c[3] = {static_cast<float>(grain.density_min[0]),
                             static_cast<float>(grain.density_min[1]),
                             static_cast<float>(grain.density_min[2])};
    {
        ScopedGrainPhase _p(GrainPhase::Sampler);
        parallel_for_weighted(0, height, static_cast<long long>(width) * 30, [&](int ylo, int yhi) {
            for (int y = ylo; y < yhi; ++y) {
                const size_t row = static_cast<size_t>(y) * width;
                if (y < r0 || y >= r1) {
                    for (int x = 0; x < width; ++x)
                        for (int c = 0; c < 3; ++c) out[(row + x) * 3 + c] = 0.0f;
                    continue;
                }
                for (int x = 0; x < width; ++x) {
                    const size_t pix = row + static_cast<size_t>(x);
                    for (int c = 0; c < 3; ++c) {
                        const ChannelTable& T = tab[c];
                        float t = (density_cmy[pix * 3 + c] - T.lo) * T.scale;
                        if (!(t > 0.0f)) t = 0.0f;
                        const float tmax = static_cast<float>(kGrainSamples - 1) - 1e-3f;
                        if (t > tmax) t = tmax;
                        const int i = static_cast<int>(t);
                        const float fr = t - static_cast<float>(i);
                        float mean_g = 0.0f, var_g = 0.0f, exact = 0.0f;
                        const uint32_t h0 = hash32(static_cast<uint32_t>(pix * 3 + c) ^ seed_c[c]);
                        for (int sl = 0; sl < 3; ++sl) {
                            const float m = T.m[sl][i] + fr * (T.m[sl][i + 1] - T.m[sl][i]);
                            const float k = T.k[sl][i] + fr * (T.k[sl][i + 1] - T.k[sl][i]);
                            if (m >= thr) {
                                mean_g += m * k;
                                var_g += m * k * k * T.f[sl];
                            } else if (m > 0.0f) {
                                // Exact Poisson(m) by sequential CDF inversion.
                                const float u = uniform_from_hash(hash32(h0 + 0x9E3779B9u * static_cast<uint32_t>(sl + 1)));
                                float pk = fast_exp2f(-m * 1.44269504f);
                                float F = pk;
                                int cnt = 0;
                                while (u > F && cnt < kMaxPoissonIter) {
                                    ++cnt;
                                    pk *= m * inv_k[cnt];
                                    F += pk;
                                }
                                // Dye-cloud blur keeps the mean and scales the
                                // variance by f: shrink the deviation accordingly.
                                const float sf = std::sqrt(T.f[sl]);
                                exact += k * (m + sf * (static_cast<float>(cnt) - m));
                            }
                        }
                        const float g = normal_from_hash32(h0);
                        out[pix * 3 + c] = exact + mean_g + std::sqrt(var_g) * g - dmin_c[c];
                    }
                }
            }
        });
    }
    if (grain.blur > 0.0) {
        ScopedGrainPhase _p(GrainPhase::Final);
        fast_gauss_interleaved(out, width, height, 3, grain.blur);
    }
    (void)npix;
}

}  // namespace fast
}  // namespace spk

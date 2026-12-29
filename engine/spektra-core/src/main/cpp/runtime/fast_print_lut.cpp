/*
 * Argentroom for Android — native engine: Fast route, fused print -> scan LUT.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Film modeling powered by spektrafilm (GPLv3). See fast_print_lut.h.
 */
#include "runtime/fast_print_lut.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <list>
#include <mutex>
#include <stdexcept>
#include <utility>

#include "kernels/fast_math.h"
#include "kernels/exponential_filter.h"
#include "kernels/parallel.h"
#include "model/color_output.h"
#include "model/spectral.h"
#include "runtime/stages/printing.h"
#include "runtime/stage_timer.h"

namespace spk {
namespace fast {

namespace {

std::atomic<uint64_t> g_builds{0};
std::atomic<uint64_t> g_hits{0};

struct Hasher {
    uint64_t h = 1469598103934665603ULL;
    void bytes(const void* p, size_t n) {
        const unsigned char* b = static_cast<const unsigned char*>(p);
        for (size_t i = 0; i < n; ++i) { h ^= b[i]; h *= 1099511628211ULL; }
    }
    template <typename T> void vec(const std::vector<T>& v) {
        const uint64_t n = v.size();
        bytes(&n, sizeof n);
        if (!v.empty()) bytes(v.data(), v.size() * sizeof(T));
    }
    template <typename T> void val(const T& v) { bytes(&v, sizeof v); }
};

struct MemoEntry {
    uint64_t key;
    std::shared_ptr<const PrintScanLut> lut;
};
std::mutex g_memo_mutex;
std::list<MemoEntry> g_memo;  // most recent first
constexpr size_t kMemoEntries = 3;

// scan(): density_cmy -> XYZ, steps 1-4 of compute_pixel for the print route, in
// float64, on the print paper's dyes and its resolved viewing illuminant.
void scan_xyz(const Profile& print, const double cmy[3], double xyz[3]) {
    const int S = print.n_samples;
    const ViewingIlluminant& viewing = print.resolved_viewing_illuminant
        ? *print.resolved_viewing_illuminant
        : require_viewing_illuminant(print.viewing_illuminant);
    const float* illum = viewing.spectrum;
    const double inv_norm = 1.0 / viewing.normalization;
    double X = 0.0, Y = 0.0, Z = 0.0;
    for (int l = 0; l < S; ++l) {
        const float* cd = print.channel_density.data() + static_cast<size_t>(l) * 3;
        const double spectral = cmy[0] * cd[0] + cmy[1] * cd[1] + cmy[2] * cd[2] +
                                static_cast<double>(print.base_density[l]);
        double w = std::pow(10.0, -spectral) * static_cast<double>(illum[l]);
        if (std::isnan(w)) w = 0.0;
        X += w * kCieCmf1931[l][0];
        Y += w * kCieCmf1931[l][1];
        Z += w * kCieCmf1931[l][2];
    }
    xyz[0] = std::fmax(X * inv_norm, 0.0) + 1e-10;
    xyz[1] = std::fmax(Y * inv_norm, 0.0) + 1e-10;
    xyz[2] = std::fmax(Z * inv_norm, 0.0) + 1e-10;
}

void init_grid(Lut3* L, int n, const float lo[3], const float hi[3]) {
    L->n = n;
    for (int c = 0; c < 3; ++c) {
        L->lo[c] = lo[c];
        L->hi[c] = hi[c];
        L->scale[c] = static_cast<float>(n - 1) / (hi[c] - lo[c]);
    }
    L->table.assign(static_cast<size_t>(n) * n * n * 3, 0.0f);
}

void fill_grid(const Lut3& L, std::vector<float>* grid) {
    const int n = L.n;
    grid->resize(static_cast<size_t>(n) * n * n * 3);
    for (int i = 0; i < n; ++i)
        for (int j = 0; j < n; ++j)
            for (int k = 0; k < n; ++k) {
                float* g = grid->data() + (static_cast<size_t>(i * n + j) * n + k) * 3;
                const int idx[3] = {i, j, k};
                for (int c = 0; c < 3; ++c)
                    g[c] = L.lo[c] + (L.hi[c] - L.lo[c]) * static_cast<float>(idx[c]) /
                                         static_cast<float>(n - 1);
            }
}

}  // namespace

std::shared_ptr<const PrintScanLut> print_scan_lut(const Profile& film, const Profile& print,
                                                   const PrintingParams& pparams,
                                                   const double film_density_floor[3],
                                                   int n) {
#if defined(SPK_FAST_AB_KNOBS) && SPK_FAST_AB_KNOBS
    // A/B knob, host bench builds only (-DSPK_FAST_AB_KNOBS=1): SPK_FAST_LUT_N
    // overrides the grid size. Shipping builds always use the caller's n.
    if (const char* e = std::getenv("SPK_FAST_LUT_N")) n = std::atoi(e);
#endif
    n = std::max(2, std::min(n, 129));
    // Domain: the normalized film density runs from 0 to the curves' max; grain can
    // take it down to -density_min and a little above the max.
    float lo[3], hi[3];
    {
        const int N = film.n_density_pts;
        float mn[3] = {INFINITY, INFINITY, INFINITY}, mx[3] = {-INFINITY, -INFINITY, -INFINITY};
        for (int k = 0; k < N; ++k)
            for (int c = 0; c < 3; ++c) {
                const float v = film.density_curves[static_cast<size_t>(k) * 3 + c];
                if (std::isnan(v)) continue;
                mn[c] = std::min(mn[c], v);
                mx[c] = std::max(mx[c], v);
            }
        for (int c = 0; c < 3; ++c) {
            const float range = (std::isfinite(mx[c]) && std::isfinite(mn[c])) ? mx[c] - mn[c] : 3.0f;
            lo[c] = -static_cast<float>(std::max(0.0, film_density_floor[c])) - 0.05f;
            hi[c] = range + 0.35f;
        }
    }

    Hasher hs;
    hs.val(n);
    hs.bytes(lo, sizeof lo);
    hs.bytes(hi, sizeof hi);
    hs.val(film.n_samples);
    hs.vec(film.channel_density);
    hs.vec(film.base_density);
    hs.vec(print.log_sensitivity);
    hs.vec(print.density_curves);
    hs.vec(print.log_exposure);
    hs.vec(print.channel_density);
    hs.vec(print.base_density);
    hs.val(print.n_density_pts);
    hs.val(print.dc_model_n_layers);
    hs.vec(print.dc_model_centers);
    hs.vec(print.dc_model_amplitudes);
    hs.vec(print.dc_model_sigmas);
    hs.val(print.is_positive());
    {
        const ViewingIlluminant& viewing = print.resolved_viewing_illuminant
            ? *print.resolved_viewing_illuminant
            : require_viewing_illuminant(print.viewing_illuminant);
        hs.bytes(viewing.spectrum, sizeof(float) * static_cast<size_t>(print.n_samples));
        hs.val(viewing.normalization);
    }
    hs.bytes(pparams.filtered_illuminant, sizeof pparams.filtered_illuminant);
    hs.val(pparams.exposure_factor_midgray);
    hs.val(pparams.print_exposure);
    hs.val(pparams.bw_exposure_correction);
    hs.bytes(pparams.density_curve_gamma, sizeof pparams.density_curve_gamma);
    hs.bytes(pparams.preflash_illuminant, sizeof pparams.preflash_illuminant);
    hs.val(pparams.preflash_exposure);
    hs.val(pparams.morph.active);
    hs.val(pparams.morph.gamma_factor);
    hs.val(pparams.morph.gamma_factor_fast);
    hs.val(pparams.morph.gamma_factor_slow);
    hs.val(pparams.morph.gamma_factor_red);
    hs.val(pparams.morph.gamma_factor_green);
    hs.val(pparams.morph.gamma_factor_blue);
    hs.val(pparams.morph.developer_exhaustion);
    const uint64_t key = hs.h;
    {
        std::lock_guard<std::mutex> g(g_memo_mutex);
        for (auto it = g_memo.begin(); it != g_memo.end(); ++it) {
            if (it->key == key) {
                g_memo.splice(g_memo.begin(), g_memo, it);
                g_hits.fetch_add(1, std::memory_order_relaxed);
                return g_memo.front().lut;
            }
        }
    }

    auto lut = std::make_shared<PrintScanLut>();
    // The exact stage functions, pointwise, with every spatial / GPU / banded hook
    // of the enlarger switched off (the caller only routes frames without them).
    PrintingParams pp = pparams;
    pp.allow_gpu = false;
    pp.allow_gpu_diffusion_fft = false;
    pp.diffusion_filter.active = false;
    pp.lens_blur_sigma_px = 0.0; // a synthetic LUT lattice has no optical neighbours
    pp.contrast_mask.active = false;
    pp.use_enlarger_lut = false;
    pp.gpu_raw_in = nullptr;
    pp.gpu_raw_out = nullptr;
    pp.gpu_raw_out_failed = nullptr;
    pp.raw_only = false;

    // 1) film density -> print log10 raw (the enlarger integral).
    Lut3& E = lut->expose;
    init_grid(&E, n, lo, hi);
    {
        std::vector<float> grid;
        fill_grid(E, &grid);
        print_expose(film, print, pp, grid.data(), n * n * n, 1, E.table.data());
    }
    // 2) print_develop, resampled on the log-raw range the expose LUT can produce
    //    (tetrahedral interpolation is a convex combination of table entries).
    float rmin[3] = {INFINITY, INFINITY, INFINITY}, rmax[3] = {-INFINITY, -INFINITY, -INFINITY};
    for (size_t i = 0; i < E.table.size(); ++i) {
        const int c = static_cast<int>(i % 3);
        const float v = E.table[i];
        if (!std::isfinite(v)) throw std::runtime_error("fast print lut: non-finite expose");
        rmin[c] = std::min(rmin[c], v);
        rmax[c] = std::max(rmax[c], v);
    }
    const int cn = kCurveSamples;
    lut->curve_n = cn;
    {
        std::vector<float> lr(static_cast<size_t>(cn) * 3);
        for (int c = 0; c < 3; ++c) {
            const float a = rmin[c] - 1e-3f, b = rmax[c] + 1e-3f;
            lut->curve_lo[c] = a;
            lut->curve_scale[c] = static_cast<float>(cn - 1) / (b - a);
            for (int k = 0; k < cn; ++k)
                lr[static_cast<size_t>(k) * 3 + c] =
                    a + (b - a) * static_cast<float>(k) / static_cast<float>(cn - 1);
        }
        lut->curve.resize(static_cast<size_t>(cn) * 3);
        print_develop(print, pp, lr.data(), cn, lut->curve.data());
    }
    float dmin[3] = {INFINITY, INFINITY, INFINITY}, dmax[3] = {-INFINITY, -INFINITY, -INFINITY};
    for (size_t i = 0; i < lut->curve.size(); ++i) {
        const int c = static_cast<int>(i % 3);
        const float v = lut->curve[i];
        if (!std::isfinite(v)) throw std::runtime_error("fast print lut: non-finite develop");
        dmin[c] = std::min(dmin[c], v);
        dmax[c] = std::max(dmax[c], v);
    }
    for (int c = 0; c < 3; ++c) {
        if (!(dmax[c] > dmin[c])) dmax[c] = dmin[c] + 1e-3f;
    }
    // 3) print density -> log2 XYZ (the scan integral).
    Lut3& Sx = lut->scan;
    init_grid(&Sx, n, dmin, dmax);
    {
        std::vector<float> grid;
        fill_grid(Sx, &grid);
        float* tab = Sx.table.data();
        const int total = n * n * n;
        parallel_for(0, total, [&](int a, int b) {
            for (int p = a; p < b; ++p) {
                const double cmy[3] = {grid[static_cast<size_t>(p) * 3],
                                       grid[static_cast<size_t>(p) * 3 + 1],
                                       grid[static_cast<size_t>(p) * 3 + 2]};
                double xyz[3];
                scan_xyz(print, cmy, xyz);
                for (int c = 0; c < 3; ++c) {
                    double v = std::log2(xyz[c]);
                    if (!std::isfinite(v)) v = std::log2(1e-10);
                    tab[static_cast<size_t>(p) * 3 + c] = static_cast<float>(v);
                }
            }
        });
    }
    g_builds.fetch_add(1, std::memory_order_relaxed);
    std::shared_ptr<const PrintScanLut> out = lut;
    {
        std::lock_guard<std::mutex> g(g_memo_mutex);
        g_memo.push_front(MemoEntry{key, out});
        while (g_memo.size() > kMemoEntries) g_memo.pop_back();
    }
    return out;
}

namespace {

// Tetrahedral interpolation (Kasson et al.): walk from corner 000 to 111 along the
// axes in decreasing order of their fractions.
inline void tetra(const Lut3& L, const float in[3], float out[3]) {
    const int n = L.n;
    const float maxc = static_cast<float>(n - 1) - 1e-4f;
    const size_t sk = 3, sj = static_cast<size_t>(n) * 3, si = static_cast<size_t>(n) * n * 3;
    int ix[3];
    float f[3];
    for (int c = 0; c < 3; ++c) {
        float v = (in[c] - L.lo[c]) * L.scale[c];
        if (!(v > 0.0f)) v = 0.0f;  // NaN -> face
        if (v > maxc) v = maxc;
        ix[c] = static_cast<int>(v);
        f[c] = v - static_cast<float>(ix[c]);
    }
    const float* b0 = L.table.data() + ix[0] * si + ix[1] * sj + ix[2] * sk;
    size_t o1, o2;
    float w0, w1, w2, w3;
    const float fx = f[0], fy = f[1], fz = f[2];
    if (fx >= fy) {
        if (fy >= fz) {        // x y z
            o1 = si; o2 = si + sj; w0 = 1 - fx; w1 = fx - fy; w2 = fy - fz; w3 = fz;
        } else if (fx >= fz) { // x z y
            o1 = si; o2 = si + sk; w0 = 1 - fx; w1 = fx - fz; w2 = fz - fy; w3 = fy;
        } else {               // z x y
            o1 = sk; o2 = si + sk; w0 = 1 - fz; w1 = fz - fx; w2 = fx - fy; w3 = fy;
        }
    } else {
        if (fz >= fy) {        // z y x
            o1 = sk; o2 = sj + sk; w0 = 1 - fz; w1 = fz - fy; w2 = fy - fx; w3 = fx;
        } else if (fz >= fx) { // y z x
            o1 = sj; o2 = sj + sk; w0 = 1 - fy; w1 = fy - fz; w2 = fz - fx; w3 = fx;
        } else {               // y x z
            o1 = sj; o2 = si + sj; w0 = 1 - fy; w1 = fy - fx; w2 = fx - fz; w3 = fz;
        }
    }
    const float* c1 = b0 + o1;
    const float* c2 = b0 + o2;
    const float* c3 = b0 + si + sj + sk;
    for (int c = 0; c < 3; ++c) out[c] = w0 * b0[c] + w1 * c1[c] + w2 * c2[c] + w3 * c3[c];
}

}  // namespace

void apply_print_scan_lut(const PrintScanLut& lut, const float* film_density, int npix,
                          float* xyz_out) {
    const int cn = lut.curve_n;
    const float cmax = static_cast<float>(cn - 1) - 1e-4f;
    const float* curve = lut.curve.data();
    parallel_for(0, npix, [&](int a, int b) {
        for (int p = a; p < b; ++p) {
            float lr[3], pd[3], l2[3];
            tetra(lut.expose, film_density + static_cast<size_t>(p) * 3, lr);
            for (int c = 0; c < 3; ++c) {
                float v = (lr[c] - lut.curve_lo[c]) * lut.curve_scale[c];
                if (!(v > 0.0f)) v = 0.0f;
                if (v > cmax) v = cmax;
                const int i = static_cast<int>(v);
                const float t = v - static_cast<float>(i);
                const float y0 = curve[static_cast<size_t>(i) * 3 + c];
                const float y1 = curve[static_cast<size_t>(i + 1) * 3 + c];
                pd[c] = y0 + t * (y1 - y0);
            }
            tetra(lut.scan, pd, l2);
            float* o = xyz_out + static_cast<size_t>(p) * 3;
            o[0] = fast_exp2f(l2[0]);
            o[1] = fast_exp2f(l2[1]);
            o[2] = fast_exp2f(l2[2]);
        }
    });
}

void apply_print_scan_lut_with_lens(const PrintScanLut& lut,
                                    const float* film_density,
                                    int width, int height, double sigma_px,
                                    float* xyz_out) {
    const int npix = width * height;
    if (!(sigma_px > 0.0)) {
        apply_print_scan_lut(lut, film_density, npix, xyz_out);
        return;
    }
    // The original Fast expose table is logarithmic (light+1e-10).
    // Decode light, blur the light, then return to the same log coordinate.
    // The 1D paper curves and scanner remain the existing Fast approximation.
    std::vector<double> exposure(static_cast<size_t>(npix) * 3);
    parallel_for(0, npix, [&](int a, int b) {
        for (int p = a; p < b; ++p) {
            const size_t offset = static_cast<size_t>(p) * 3;
            float lr[3];
            tetra(lut.expose, film_density + offset, lr);
            for (int c = 0; c < 3; ++c)
                exposure[offset + c] = std::max(0.0, std::pow(10.0, double(lr[c])) - 1e-10);
        }
    });
    {
        ScopedStage _lens(STG_LENS_BLUR);
        const double sg[3] = {sigma_px, sigma_px, sigma_px};
        gaussian_blur_per_channel_d(exposure.data(), width, height, 3, sg);
    }
    const int cn = lut.curve_n;
    const float cmax = static_cast<float>(cn - 1) - 1e-4f;
    const float* curve = lut.curve.data();
    parallel_for(0, npix, [&](int a, int b) {
        for (int p = a; p < b; ++p) {
            const size_t offset = static_cast<size_t>(p) * 3;
            float lr[3], pd[3], l2[3];
            for (int c = 0; c < 3; ++c)
                lr[c] = float(std::log10(std::max(0.0, exposure[offset + c]) + 1e-10));
            for (int c = 0; c < 3; ++c) {
                float v = (lr[c] - lut.curve_lo[c]) * lut.curve_scale[c];
                if (!(v > 0.0f)) v = 0.0f;
                if (v > cmax) v = cmax;
                const int i = static_cast<int>(v);
                const float t = v - static_cast<float>(i);
                const float y0 = curve[static_cast<size_t>(i) * 3 + c];
                const float y1 = curve[static_cast<size_t>(i + 1) * 3 + c];
                pd[c] = y0 + t * (y1 - y0);
            }
            tetra(lut.scan, pd, l2);
            float* o = xyz_out + offset;
            o[0] = fast_exp2f(l2[0]);
            o[1] = fast_exp2f(l2[1]);
            o[2] = fast_exp2f(l2[2]);
        }
    });
}

uint64_t print_scan_lut_builds() { return g_builds.load(std::memory_order_relaxed); }
uint64_t print_scan_lut_hits() { return g_hits.load(std::memory_order_relaxed); }

}  // namespace fast
}  // namespace spk

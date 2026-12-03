/*
 * Argentroom for Android — native engine: Fast-route f32 Gaussian blurs.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * See kernels/fast_blur.h. FAST ROUTE ONLY.
 */
#include "kernels/fast_blur.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <memory>
#include <utility>
#include <vector>

#include "kernels/parallel.h"

namespace spk {
namespace fast {

namespace {

inline int reflect(int i, int n) {
    if (n == 1) return 0;
    const int period = 2 * n;
    i %= period;
    if (i < 0) i += period;
    if (i >= n) i = period - 1 - i;
    return i;
}

// _gaussian_kernel_1d(sigma, truncate=3) in float64, narrowed once.
void kernel_1d(double sigma, std::vector<float>* k, int* radius) {
    int r = static_cast<int>(3.0 * sigma + 0.5);
    if (r < 0) r = 0;
    std::vector<double> kd(static_cast<size_t>(2 * r + 1));
    double total = 0.0;
    for (int i = 0; i <= 2 * r; ++i) {
        const double x = static_cast<double>(i - r) / sigma;
        kd[static_cast<size_t>(i)] = std::exp(-0.5 * x * x);
        total += kd[static_cast<size_t>(i)];
    }
    k->resize(kd.size());
    for (size_t i = 0; i < kd.size(); ++i) (*k)[i] = static_cast<float>(kd[i] / total);
    *radius = r;
}

// Separable FIR, src -> dst (may alias), reflect edges.
void fir_plane(const float* src, int w, int h, double sigma, float* dst) {
    std::vector<float> K;
    int r = 0;
    if (sigma > 0.0) kernel_1d(sigma, &K, &r);
    if (r == 0) {
        if (dst != src) std::memcpy(dst, src, sizeof(float) * static_cast<size_t>(w) * h);
        return;
    }
    std::unique_ptr<float[]> tmp(new float[static_cast<size_t>(w) * h]);
    float* T = tmp.get();
    const float* Kp = K.data();
    // Vertical pass.
    parallel_for_weighted(0, h, w, [&](int lo, int hi) {
        for (int i = lo; i < hi; ++i) {
            float* trow = T + static_cast<size_t>(i) * w;
            {
                const float* s0 = src + static_cast<size_t>(reflect(i - r, h)) * w;
                const float k0 = Kp[0];
                for (int j = 0; j < w; ++j) trow[j] = k0 * s0[j];
            }
            for (int k = 1; k <= 2 * r; ++k) {
                const float* s = src + static_cast<size_t>(reflect(i - r + k, h)) * w;
                const float kw = Kp[k];
                for (int j = 0; j < w; ++j) trow[j] += kw * s[j];
            }
        }
    });
    // Horizontal pass through a reflected row buffer.
    parallel_for_weighted(0, h, w, [&](int lo, int hi) {
        std::vector<float> pad(static_cast<size_t>(w + 2 * r));
        for (int i = lo; i < hi; ++i) {
            const float* trow = T + static_cast<size_t>(i) * w;
            for (int j = 0; j < w + 2 * r; ++j) pad[static_cast<size_t>(j)] = trow[reflect(j - r, w)];
            float* orow = dst + static_cast<size_t>(i) * w;
            const float* pp = pad.data();
            {
                const float k0 = Kp[0];
                for (int j = 0; j < w; ++j) orow[j] = k0 * pp[j];
            }
            for (int k = 1; k <= 2 * r; ++k) {
                const float kw = Kp[k];
                const float* q = pp + k;
                for (int j = 0; j < w; ++j) orow[j] += kw * q[j];
            }
        }
    });
}

// dst (+)= alpha*src + sum_t weight_t * FIR(sigma_t)(src), all terms at full
// resolution, processed in row strips so the vertical-pass rows and the
// horizontal temp stay in cache. accumulate=false overwrites dst. src and dst
// must not alias.
void fir_multi_strip(const float* src, int w, int h, float alpha,
                     const std::vector<std::pair<double, double>>& terms, bool accumulate,
                     float* dst) {
    struct K { std::vector<float> k; int r; float wt; };
    std::vector<K> ks;
    float alpha_eff = alpha;
    for (const auto& t : terms) {
        K k;
        if (t.first > 0.0) kernel_1d(t.first, &k.k, &k.r); else { k.r = 0; k.k.assign(1, 1.0f); }
        k.wt = static_cast<float>(t.second);
        if (k.r == 0) { alpha_eff += k.wt; continue; }  // identity kernel
        ks.push_back(std::move(k));
    }
    constexpr int kStrip = 16;
    const int nstrips = (h + kStrip - 1) / kStrip;
    long long taps = 1;
    for (const K& k : ks) taps += 4 * k.r + 2;
    parallel_for_weighted(0, nstrips, static_cast<long long>(w) * kStrip * taps, [&](int lo, int hi) {
        int rmax = 0;
        for (const K& k : ks) rmax = std::max(rmax, k.r);
        std::vector<float> vt(static_cast<size_t>(w));
        std::vector<float> pad(static_cast<size_t>(w + 2 * rmax));
        for (int sidx = lo; sidx < hi; ++sidx) {
            const int y0 = sidx * kStrip, y1 = std::min(h, y0 + kStrip);
            for (int y = y0; y < y1; ++y) {
                float* orow = dst + static_cast<size_t>(y) * w;
                const float* srow = src + static_cast<size_t>(y) * w;
                if (accumulate) {
                    for (int x = 0; x < w; ++x) orow[x] += alpha_eff * srow[x];
                } else {
                    for (int x = 0; x < w; ++x) orow[x] = alpha_eff * srow[x];
                }
                for (const K& k : ks) {
                    const int r = k.r;
                    const float* Kp = k.k.data();
                    // vertical
                    {
                        const float* s0 = src + static_cast<size_t>(reflect(y - r, h)) * w;
                        float* v = vt.data();
                        const float k0 = Kp[0];
                        for (int x = 0; x < w; ++x) v[x] = k0 * s0[x];
                        for (int q = 1; q <= 2 * r; ++q) {
                            const float* sq = src + static_cast<size_t>(reflect(y - r + q, h)) * w;
                            const float kq = Kp[q];
                            for (int x = 0; x < w; ++x) v[x] += kq * sq[x];
                        }
                    }
                    // horizontal into pad
                    float* pp = pad.data();
                    std::memcpy(pp + r, vt.data(), sizeof(float) * static_cast<size_t>(w));
                    for (int j = 0; j < r; ++j) {
                        pp[j] = vt[static_cast<size_t>(reflect(j - r, w))];
                        pp[r + w + j] = vt[static_cast<size_t>(reflect(w + j, w))];
                    }
                    const float wt = k.wt;
                    // acc = sum_q K[q] * pp[x+q], then orow += wt * acc
                    float* v = vt.data();  // reuse as horizontal accumulator
                    {
                        const float k0 = Kp[0];
                        for (int x = 0; x < w; ++x) v[x] = k0 * pp[x];
                    }
                    for (int q = 1; q <= 2 * r; ++q) {
                        const float kq = Kp[q];
                        const float* pq = pp + q;
                        for (int x = 0; x < w; ++x) v[x] += kq * pq[x];
                    }
                    for (int x = 0; x < w; ++x) orow[x] += wt * v[x];
                }
            }
        }
    });
}

struct Level {
    int w = 0, h = 0;
    std::unique_ptr<float[]> data;  // owned (level 0 uses the caller's src)
    const float* view = nullptr;
};

void down2(const float* s, int w, int h, float* d, int dw, int dh) {
    parallel_for_weighted(0, dh, dw * 4, [&](int lo, int hi) {
        for (int y = lo; y < hi; ++y) {
            const int y0 = std::min(2 * y, h - 1), y1 = std::min(2 * y + 1, h - 1);
            const float* r0 = s + static_cast<size_t>(y0) * w;
            const float* r1 = s + static_cast<size_t>(y1) * w;
            float* o = d + static_cast<size_t>(y) * dw;
            const int full = w / 2;
            for (int x = 0; x < full; ++x)
                o[x] = 0.25f * (r0[2 * x] + r0[2 * x + 1] + r1[2 * x] + r1[2 * x + 1]);
            if (dw > full) o[full] = 0.5f * (r0[w - 1] + r1[w - 1]);
        }
    });
}

// acc (w x h) += bilinear 2x upsample of c (cw x ch); fine pixel x samples coarse
// coordinate x/2 - 0.25.
void up2_add(const float* c, int cw, int ch, float* acc, int w, int h) {
    parallel_for_weighted(0, h, w, [&](int lo, int hi) {
        std::vector<float> row(static_cast<size_t>(cw));
        for (int y = lo; y < hi; ++y) {
            const int m = y >> 1;
            int ya, yb;
            float wa, wb;
            if ((y & 1) == 0) { ya = m - 1; yb = m; wa = 0.25f; wb = 0.75f; }
            else { ya = m; yb = m + 1; wa = 0.75f; wb = 0.25f; }
            ya = std::max(0, std::min(ya, ch - 1));
            yb = std::max(0, std::min(yb, ch - 1));
            const float* ra = c + static_cast<size_t>(ya) * cw;
            const float* rb = c + static_cast<size_t>(yb) * cw;
            for (int x = 0; x < cw; ++x) row[static_cast<size_t>(x)] = wa * ra[x] + wb * rb[x];
            float* o = acc + static_cast<size_t>(y) * w;
            const float* rr = row.data();
            // even x = 2m: 0.25*row[m-1] + 0.75*row[m]; odd x = 2m+1: 0.75*row[m] + 0.25*row[m+1]
            if (w > 0) o[0] += rr[0];
            const int last = cw - 1;
            for (int mm = 0; mm < cw; ++mm) {
                const int xe = 2 * mm, xo = 2 * mm + 1;
                const float cm = rr[mm];
                const float cl = rr[mm > 0 ? mm - 1 : 0];
                const float cr = rr[mm < last ? mm + 1 : last];
                if (xe > 0 && xe < w) o[xe] += 0.25f * cl + 0.75f * cm;
                if (xo < w) o[xo] += 0.75f * cm + 0.25f * cr;
            }
        }
    });
}

int pick_level(double sigma, int w, int h) {
    if (!(sigma >= kFastPyramidSigma)) return 0;
    const double need = 1.0 / 3.0 + kFastPyramidMinSigma * kFastPyramidMinSigma;
    int L = 0;
    while (true) {
        const double f = std::pow(4.0, L + 1);
        if (f * need > sigma * sigma) break;
        const int lw = (w + (1 << (L + 1)) - 1) >> (L + 1);
        const int lh = (h + (1 << (L + 1)) - 1) >> (L + 1);
        if (lw < 16 || lh < 16) break;
        ++L;
        if (L >= 8) break;
    }
    return L;
}

}  // namespace

void fast_multi_gauss_plane(const float* src, int w, int h, float alpha,
                            const GaussTerm* terms, int nterms, float* dst) {
    const size_t np = static_cast<size_t>(w) * h;
    int Lmax = 0;
    std::vector<int> lev(static_cast<size_t>(std::max(nterms, 0)));
    for (int t = 0; t < nterms; ++t) {
        lev[static_cast<size_t>(t)] = terms[t].weight != 0.0 ? pick_level(terms[t].sigma, w, h) : -1;
        Lmax = std::max(Lmax, lev[static_cast<size_t>(t)]);
    }
    std::vector<Level> P(static_cast<size_t>(Lmax + 1));
    P[0].w = w; P[0].h = h; P[0].view = src;
    for (int l = 1; l <= Lmax; ++l) {
        Level& L = P[static_cast<size_t>(l)];
        const Level& U = P[static_cast<size_t>(l - 1)];
        L.w = (U.w + 1) / 2;
        L.h = (U.h + 1) / 2;
        L.data.reset(new float[static_cast<size_t>(L.w) * L.h]);
        down2(U.view, U.w, U.h, L.data.get(), L.w, L.h);
        L.view = L.data.get();
    }
    // Accumulators; level 0 is dst.
    std::vector<std::unique_ptr<float[]>> A(static_cast<size_t>(Lmax + 1));
    parallel_for_weighted(0, h, w, [&](int lo, int hi) {
        for (size_t i = static_cast<size_t>(lo) * w; i < static_cast<size_t>(hi) * w; ++i)
            dst[i] = alpha * src[i];
    });
    for (int l = 1; l <= Lmax; ++l) {
        const size_t n = static_cast<size_t>(P[static_cast<size_t>(l)].w) * P[static_cast<size_t>(l)].h;
        A[static_cast<size_t>(l)].reset(new float[n]);
        std::fill(A[static_cast<size_t>(l)].get(), A[static_cast<size_t>(l)].get() + n, 0.0f);
    }
    // Level-0 terms: one strip-fused pass over the full-resolution plane.
    {
        std::vector<std::pair<double, double>> t0;
        for (int t = 0; t < nterms; ++t)
            if (lev[static_cast<size_t>(t)] == 0) t0.push_back({terms[t].sigma, terms[t].weight});
        if (!t0.empty()) {
            fir_multi_strip(src, w, h, 0.0f, t0, /*accumulate=*/true, dst);
        }
    }
    std::unique_ptr<float[]> scratch;
    for (int t = 0; t < nterms; ++t) {
        const int l = lev[static_cast<size_t>(t)];
        if (l <= 0) continue;
        const Level& L = P[static_cast<size_t>(l)];
        const size_t n = static_cast<size_t>(L.w) * L.h;
        if (!scratch) scratch.reset(new float[np]);
        const double var = terms[t].sigma * terms[t].sigma - (std::pow(4.0, l) - 1.0) / 3.0;
        const double sl = std::sqrt(std::max(var, 0.0)) / std::pow(2.0, l);
        fir_plane(L.view, L.w, L.h, sl, scratch.get());
        float* acc = l == 0 ? dst : A[static_cast<size_t>(l)].get();
        const float wt = static_cast<float>(terms[t].weight);
        const float* sp = scratch.get();
        parallel_for_weighted(0, L.h, L.w, [&](int lo, int hi) {
            for (size_t i = static_cast<size_t>(lo) * L.w; i < static_cast<size_t>(hi) * L.w; ++i)
                acc[i] += wt * sp[i];
        });
        (void)n;
    }
    for (int l = Lmax; l >= 1; --l) {
        const Level& L = P[static_cast<size_t>(l)];
        const Level& U = P[static_cast<size_t>(l - 1)];
        float* up = l - 1 == 0 ? dst : A[static_cast<size_t>(l - 1)].get();
        up2_add(A[static_cast<size_t>(l)].get(), L.w, L.h, up, U.w, U.h);
    }
}

void fast_gauss_plane(float* img, int w, int h, double sigma) {
    if (!(sigma > 0.0) || w <= 0 || h <= 0) return;
    if (pick_level(sigma, w, h) == 0) {
        std::unique_ptr<float[]> src(new float[static_cast<size_t>(w) * h]);
        std::memcpy(src.get(), img, sizeof(float) * static_cast<size_t>(w) * h);
        fir_multi_strip(src.get(), w, h, 0.0f, {{sigma, 1.0}}, /*accumulate=*/false, img);
        return;
    }
    std::unique_ptr<float[]> src(new float[static_cast<size_t>(w) * h]);
    std::memcpy(src.get(), img, sizeof(float) * static_cast<size_t>(w) * h);
    const GaussTerm t{sigma, 1.0};
    fast_multi_gauss_plane(src.get(), w, h, 0.0f, &t, 1, img);
}

void fast_gauss_interleaved(float* img, int w, int h, int channels, double sigma) {
    if (!(sigma > 0.0) || w <= 0 || h <= 0 || channels <= 0) return;
    const size_t np = static_cast<size_t>(w) * h;
    std::unique_ptr<float[]> plane(new float[np]);
    float* pl = plane.get();
    for (int c = 0; c < channels; ++c) {
        parallel_for_weighted(0, h, w, [&](int lo, int hi) {
            for (size_t i = static_cast<size_t>(lo) * w; i < static_cast<size_t>(hi) * w; ++i)
                pl[i] = img[i * channels + c];
        });
        fast_gauss_plane(pl, w, h, sigma);
        parallel_for_weighted(0, h, w, [&](int lo, int hi) {
            for (size_t i = static_cast<size_t>(lo) * w; i < static_cast<size_t>(hi) * w; ++i)
                img[i * channels + c] = pl[i];
        });
    }
}

}  // namespace fast
}  // namespace spk

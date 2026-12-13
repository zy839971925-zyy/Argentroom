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

// Strip-fused separable FIR at one resolution. Vertical and horizontal
// intermediates stay in cache. src and dst must not alias.
enum class StripInit { ScaleSource, BaseAndIdentity, Zero };
void fir_multi_strip(const float* src, int w, int h, float alpha,
                     const std::vector<std::pair<double, double>>& terms, StripInit init,
                     float* dst) {
    struct K { std::vector<float> k; int r; float wt; };
    std::vector<K> ks;
    float alpha_eff = init == StripInit::BaseAndIdentity ? 0.0f : alpha;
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
                if (init == StripInit::Zero) {
                    // Coarse levels have only positive-radius kernels. As before,
                    // start their sum at +0, even for signed input or negative taps.
                    std::fill(orow, orow + w, 0.0f);
                } else if (init == StripInit::BaseAndIdentity) {
                    // Keep the two multiplies separate, as in the original
                    // two-pass version; combining the weights changes rounding.
                    for (int x = 0; x < w; ++x) orow[x] = alpha * srow[x];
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

double level_sigma(double sigma, int level) {
    if (!level) return sigma;
    const double var = sigma * sigma - (std::pow(4.0, level) - 1.0) / 3.0;
    return std::sqrt(std::max(var, 0.0)) / std::pow(2.0, level);
}

}  // namespace

void fast_multi_gauss_rows(int w, int h, const GaussTerm* terms, int nterms,
                           int& begin, int& end) {
    const auto whole = [&]() { begin = 0; end = h; };
    if (begin < 0 || begin >= end || end > h || w <= 0) return whole();
    int reach = 0, phase = 1;
    for (int t = 0; t < nterms; ++t) {
        if (terms[t].weight == 0.0) continue;
        const double sigma = terms[t].sigma;
        if (!(sigma > 0.0)) continue;
        const int l = pick_level(sigma, w, h);
        const int f = 1 << l;
        // In full rows: radius * f for the FIR, < 2*f of bilinear
        // ancestors, and < f of box-down footprint. Round outward.
        const double rows = (3.0 * level_sigma(sigma, l) + 3.5) * f;
        if (!(rows < h)) return whole();
        reach = std::max(reach, static_cast<int>(std::ceil(rows)));
        phase = std::max(phase, f);
    }
    begin = std::max(0, begin - reach) / phase * phase;
    end += std::min(h - end, reach);
    // Even the deepest level must still pass pick_level's size gate.
    if (phase > 1 && end - begin < 16 * phase) return whole();
}

void fast_multi_gauss_plane(const float* src, int w, int h, float alpha,
                            const GaussTerm* terms, int nterms, float* dst) {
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
    // Accumulate each level directly in strips, in the original term order.
    // A level depends on its own source and only the next coarser result.
    // Avoid a full-plane scratch allocation and two sweeps per coarse term,
    // and release each source and accumulator as soon as it is consumed.
    std::unique_ptr<float[]> coarse;
    for (int l = Lmax; l >= 0; --l) {
        Level& L = P[static_cast<size_t>(l)];
        const size_t n = static_cast<size_t>(L.w) * L.h;
        std::unique_ptr<float[]> storage(l ? new float[n] : nullptr);
        float* acc = l ? storage.get() : dst;
        std::vector<std::pair<double, double>> local;
        for (int t = 0; t < nterms; ++t) {
            if (lev[static_cast<size_t>(t)] != l) continue;
            local.emplace_back(level_sigma(terms[t].sigma, l), terms[t].weight);
        }
        if (l) {
            // pick_level ensures a coarse kernel has positive radius.
            if (local.empty()) std::fill(acc, acc + n, 0.0f);
            else fir_multi_strip(L.view, L.w, L.h, 0.0f, local, StripInit::Zero, acc);
            L.data.reset();
            L.view = nullptr;
        } else if (local.empty()) {
            parallel_for_weighted(0, h, w, [&](int lo, int hi) {
                for (size_t i = static_cast<size_t>(lo) * w; i < static_cast<size_t>(hi) * w; ++i)
                    dst[i] = alpha * src[i];
            });
        } else {
            fir_multi_strip(src, w, h, alpha, local, StripInit::BaseAndIdentity, dst);
        }
        if (coarse) {
            const Level& C = P[static_cast<size_t>(l + 1)];
            up2_add(coarse.get(), C.w, C.h, acc, L.w, L.h);
        }
        coarse = std::move(storage);
    }
}

void fast_gauss_plane(float* img, int w, int h, double sigma) {
    if (!(sigma > 0.0) || w <= 0 || h <= 0) return;
    if (pick_level(sigma, w, h) == 0) {
        std::unique_ptr<float[]> src(new float[static_cast<size_t>(w) * h]);
        std::memcpy(src.get(), img, sizeof(float) * static_cast<size_t>(w) * h);
        fir_multi_strip(src.get(), w, h, 0.0f, {{sigma, 1.0}}, StripInit::ScaleSource, img);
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

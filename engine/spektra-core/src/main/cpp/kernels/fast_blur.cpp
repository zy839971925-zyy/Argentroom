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
#include "kernels/gaussian.h"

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

// A 5.5 sigma causal radius keeps the 3--4 pixel DIR core within
// one percent of the squared error of the mirrored FIR on a ramp.
// Cap the *level* sigma: extreme aspect ratios can prevent downsampling.
constexpr double kDirExtent = 5.5;
// A DIR blur must not replace a recursive response by reflection at a
// negative's edge. Construct a finite version of the same two passes.
// If a is the impulse response of the causal section, a row d samples
// from the far end uses:
//   out[x] = sum_j sum_i a[j] a[i] in[max(x + min(j,d) - i, 0)].
// The first state is filled from the left sample. At the other edge,
// the anti-causal pass is seeded from the *last causal result*, which
// is not the right sample or a reflected copy. At d>=r the expression
// reduces to the autocorrelation of a, so only r edge stencils remain.
// The bounded kernels keep exact row-window locality in banded exports.
struct DirStencil {
    int r = 0;
    std::vector<float> taps;

    const float* row(int d) const {
        return taps.data() + static_cast<size_t>(std::min(d, r)) * (2 * r + 1);
    }

    bool build(double local, int level) {
        if (level < 0 || !(local > 0) || local > 5.0) return false;
        const int f = 1 << level;
        if (!level && local < kSmallSigmaMax) return false;
        r = static_cast<int>(kDirExtent * local + .5);
        // Match the full-scale pole shape on the same pyramid used by
        // the other spatial stages. The caller has removed the box and
        // bilinear variance before decimating the response.
        const double sigma = local * f;
        // Young-van Vliet 3rd-order coefficients. Only the sigma >= 2.5
        // branch is reachable here (kernels/exponential_filter.cpp).
        const double q = .98711 * sigma - .96330;
        const double q2 = q*q, q3 = q2*q;
        const double d = 1.57825 + 2.44413*q + 1.4281*q2 + .422205*q3;
        const double b1 = (2.44413*q + 2.85619*q2 + 1.26661*q3) / d;
        const double b2 = -(1.4281*q2 + 1.26661*q3) / d;
        const double b3 = .422205*q3 / d;
        // The DC gain cancels when we normalise the finite impulse.
        double p = 0, u = 0, v = 0, sum = 0;
        std::vector<double> a(static_cast<size_t>(r + 1));
        for (int t = 0; t <= r * f; ++t) {
            const double next = t == 0 ? 1. : b1*p + b2*u + b3*v;
            v = u; u = p; p = next;
            if (t % f == 0) {
                a[static_cast<size_t>(t / f)] = next;
                sum += next;
            }
        }
        if (!(sum > 0.) || !std::isfinite(sum)) return false;
        for (double& t : a) t /= sum;
        const int count = 2*r + 1;
        std::vector<double> tmp(static_cast<size_t>(r + 1) * count);
        double tail = 1.0;
        std::vector<double> partial(count);
        for (int edge = 0; edge <= r; ++edge) {
            double* row = tmp.data() + static_cast<size_t>(edge) * count;
            std::copy(partial.begin(), partial.end(), row);
            for (int i = 0; i <= r; ++i) {
                const int j = r + edge - i;
                row[j] += tail * a[i];
                partial[j] += a[edge] * a[i];
            }
            tail -= a[edge];
        }
        taps.assign(tmp.begin(), tmp.end());
        return true;
    }
};

void dir_row(const float* src, int w, int h, int y, float* dst, float wt,
             const DirStencil& k, float* pad, float* acc) {
    const int r = k.r;
    float* v = pad + r;
    const int dy = h - 1 - y;
    const float* mid = k.row(r);
    if (dy >= r) {
        const float* centre = src + static_cast<size_t>(y) * w;
        for (int x = 0; x < w; ++x) v[x] = mid[r] * centre[x];
        for (int i = 1; i <= r; ++i) {
            const float* a = src + static_cast<size_t>(std::max(0, y - i)) * w;
            const float* b = src + static_cast<size_t>(y + i) * w;
            const float weight = mid[r + i];
            for (int x = 0; x < w; ++x) v[x] += weight * (a[x] + b[x]);
        }
    } else {
        const float* taps = k.row(dy);
        std::fill(v, v + w, 0.0f);
        for (int i = 0; i <= r + dy; ++i) {
            const float* line = src + static_cast<size_t>(std::max(0, y + i - r)) * w;
            const float weight = taps[i];
            for (int x = 0; x < w; ++x) v[x] += weight * line[x];
        }
    }
    std::fill(pad, v, v[0]);
    const int stop = std::max(0, w - r);
    for (int x = 0; x < stop; ++x) acc[x] = mid[r] * v[x];
    for (int i = 1; i <= r; ++i) {
        const float weight = mid[r + i];
        for (int x = 0; x < stop; ++x) acc[x] += weight * (v[x-i] + v[x+i]);
    }
    for (int x = 0; x < stop; ++x) dst[x] += wt * acc[x];
    for (int x = stop; x < w; ++x) {
        const int dx = w - 1 - x;
        const float* kernel = k.row(dx);
        float sum = 0;
        for (int i = 0; i <= r + dx; ++i) sum += kernel[i] * pad[x+i];
        dst[x] += wt * sum;
    }
}

// Strip-fused separable FIR at one resolution. Vertical and horizontal
// intermediates stay in cache. src and dst must not alias.
enum class StripInit { ScaleSource, BaseAndIdentity, Zero };
void fir_multi_strip(const float* src, int w, int h, float alpha,
                     const std::vector<std::pair<double, double>>& terms, StripInit init,
                     float* dst, int dir_level = -1) {
    struct K { std::vector<float> k; int r; float wt; DirStencil dir; };
    std::vector<K> ks;
    float alpha_eff = init == StripInit::BaseAndIdentity ? 0.0f : alpha;
    for (const auto& t : terms) {
        K k;
        if (k.dir.build(t.first, dir_level)) k.r = k.dir.r;
        else if (t.first > 0.0) kernel_1d(t.first, &k.k, &k.r); else { k.r = 0; k.k.assign(1, 1.0f); }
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
                    if (!k.dir.taps.empty()) {
                        dir_row(src, w, h, y, orow, k.wt, k.dir, pad.data(), vt.data());
                        continue;
                    }
                    const int r = k.r;
                    const float* Kp = k.k.data();
                    // Write the vertical convolution into the padded row's
                    // interior. Only the two reflected margins need copying.
                    float* pp = pad.data();
                    float* inner = pp + r;
                    {
                        const float* s0 = src + static_cast<size_t>(reflect(y - r, h)) * w;
                        float* v = inner;
                        const float k0 = Kp[0];
                        for (int x = 0; x < w; ++x) v[x] = k0 * s0[x];
                        for (int q = 1; q <= 2 * r; ++q) {
                            const float* sq = src + static_cast<size_t>(reflect(y - r + q, h)) * w;
                            const float kq = Kp[q];
                            for (int x = 0; x < w; ++x) v[x] += kq * sq[x];
                        }
                    }

                    for (int j = 0; j < r; ++j) {
                        pp[j] = inner[static_cast<size_t>(reflect(j - r, w))];
                        pp[r + w + j] = inner[static_cast<size_t>(reflect(w + j, w))];
                    }
                    const float wt = k.wt;
                    // acc = sum_q K[q] * pp[x+q], then orow += wt * acc
                    float* v = vt.data();  // disjoint horizontal accumulator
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

static void multi_gauss_rows(bool dir, int w, int h, const GaussTerm* terms, int nterms,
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
        const double rows = ((dir ? kDirExtent : 3.0) * level_sigma(sigma, l) + 3.5) * f;
        if (!(rows < h)) return whole();
        reach = std::max(reach, static_cast<int>(std::ceil(rows)));
        phase = std::max(phase, f);
    }
    begin = std::max(0, begin - reach) / phase * phase;
    end += std::min(h - end, reach);
    // Even the deepest level must still pass pick_level's size gate.
    if (phase > 1 && end - begin < 16 * phase) return whole();
}

static void multi_gauss_plane(bool dir, const float* src, int w, int h, float alpha,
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
            else fir_multi_strip(L.view, L.w, L.h, 0.0f, local, StripInit::Zero, acc, dir ? l : -1);
            L.data.reset();
            L.view = nullptr;
        } else if (local.empty()) {
            parallel_for_weighted(0, h, w, [&](int lo, int hi) {
                for (size_t i = static_cast<size_t>(lo) * w; i < static_cast<size_t>(hi) * w; ++i)
                    dst[i] = alpha * src[i];
            });
        } else {
            fir_multi_strip(src, w, h, alpha, local, StripInit::BaseAndIdentity, dst, dir ? 0 : -1);
        }
        if (coarse) {
            const Level& C = P[static_cast<size_t>(l + 1)];
            up2_add(coarse.get(), C.w, C.h, acc, L.w, L.h);
        }
        coarse = std::move(storage);
    }
}

void fast_multi_gauss_plane(const float* src, int w, int h, float alpha,
                            const GaussTerm* terms, int nterms, float* dst) {
    multi_gauss_plane(false, src, w, h, alpha, terms, nterms, dst);
}

void fast_multi_gauss_rows(int w, int h, const GaussTerm* terms, int nterms,
                           int& begin, int& end) {
    multi_gauss_rows(false, w, h, terms, nterms, begin, end);
}

void fast_dir_gauss_plane(const float* src, int w, int h, float alpha,
                            const GaussTerm* terms, int nterms, float* dst) {
    multi_gauss_plane(true, src, w, h, alpha, terms, nterms, dst);
}

void fast_dir_gauss_rows(int w, int h, const GaussTerm* terms, int nterms,
                           int& begin, int& end) {
    multi_gauss_rows(true, w, h, terms, nterms, begin, end);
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

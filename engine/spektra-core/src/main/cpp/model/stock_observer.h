// SPDX-License-Identifier: GPL-3.0-only
// Argentroom • Film Lab. Fit the film eye, not the hue wheel.
//
// A colour seen by an RGB camera can correspond to many different spectra.
// Compare the predicted exposure of the Hanatos table with the direct response
// of *this stock* on 185 general reflectances and 12 foliage landmarks
// under its reference light.
// A smooth bounded surface models only the repeatable part of that residual.
// We cannot infer the true spectrum of an arbitrary pixel (metamerism).
//
// Applied once when building the existing 2-D LUT; no per-pixel work, no
// persistent derived coefficients, no user data. See docs/FILM_LAB.md.
#pragma once

#include "kernels/spectral_upsampling.h"
#include "model/spectral.h"
#include "model/stock_observer_samples.h"
#include "model/stock_observer_leaves.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <vector>

namespace spk::stock_observer {
constexpr int kPolynomial = 9;
constexpr int kLocal = sizeof(kLeaves) / sizeof(kLeaves[0]);
static_assert(kLocal == sizeof(kClusterSizes) / sizeof(kClusterSizes[0]));
constexpr int kTerms = kPolynomial + kLocal;
constexpr int kBands = 81;
using Tri = std::array<double, 3>;
using Basis = std::array<double, kTerms>;
using Model = std::array<Tri, kTerms>;
struct Datum {
    Basis basis;
    Tri target;
    double prior = 1.0;
    double weight = 1.0;
};

// Local supports in the native square t/c coordinates. Green paints and
// foliage can have opposite metameric residuals. The centres are measured
// spectra, never hard-coded display hues or hard material classifications.
struct Supports {
    std::array<Vec2, kLocal> relative{};
    double sigma_t = .021, sigma_c = .062;
};

// Coordinates are those of the existing square t/c film table, never display
// HSV. The zero plateau covers the complete Mitchell footprint for a neutral
// input on the production 192² lattice, including the small CMF/CAT mismatch.
inline Basis features(double dt, double dc, const Supports* local = nullptr) {
    const double x = 5.0 * dt;
    const double y = 5.0 * dc;
    const double r2 = x * x + y * y;
    const double z = std::clamp((std::sqrt(r2) - 0.078) / 0.075, 0.0, 1.0);
    const double gate = z * z * (3.0 - 2.0 * z);
    const double t = gate / std::sqrt(1.0 + (r2 / 2.2) * (r2 / 2.2));
    const double c = t / (1.0 + 0.15 * r2);
    Basis f{x * t, y * t, x * x * t, x * y * t, y * y * t,
            x * x * x * c, x * x * y * c, x * y * y * c, y * y * y * c};
    if (local && gate > 0) {
        for (int i = 0; i < kLocal; ++i) {
            const double a = (dt - local->relative[i].x) / local->sigma_t;
            const double b = (dc - local->relative[i].y) / local->sigma_c;
            const double d2 = a * a + b * b;
            // Skip contributions below 1.3e-14 outside 8 standard deviations.
            if (d2 < 64.) f[kPolynomial + i] = gate * std::exp(-.5 * d2);
        }
    }
    return f;
}

inline void remove_common_mode(Tri& v) {
    const double mean = (v[0] + v[1] + v[2]) / 3.0;
    for (auto& c : v) c -= mean;
}

inline Tri correction(const Basis& f, const Model& model) {
    Tri result{};
    for (int i = 0; i < kTerms; ++i)
        for (int c = 0; c < 3; ++c) result[c] += f[i] * model[i][c];
    // A common soft knee preserves ratios among residuals and zero-sum log
    // exposure: no new exposure slider, no hard cuts, at most ±0.40 EV/layer.
    remove_common_mode(result);
    const double mag = std::max({std::abs(result[0]), std::abs(result[1]), std::abs(result[2])});
    const double scale = 1.0 / std::sqrt(1.0 + (mag / 0.40) * (mag / 0.40));
    for (auto& c : result) c *= scale;
    return result;
}

// Robust ridge regression. The same outlier weight applies to a whole patch,
// so highly metameric materials cannot dominate any one emulsion layer. The
// strictly positive diagonal permits an unpivoted Cholesky factorization.
inline bool regress(std::vector<Datum>& samples, Model& model) {
    constexpr std::array<double, kPolynomial> ridge{.125, .125, .4, .4, .4, .7, .7, .7, .7};
    if (samples.size() < 3 * kTerms) return false;
    for (auto& row : samples) row.weight = row.prior;
    for (int iter = 0; iter < 4; ++iter) {
        std::array<Basis, kTerms> a{};
        Model b{};
        for (int i = 0; i < kTerms; ++i) a[i][i] = i < kPolynomial ? ridge[i] : .2;
        for (const auto& row : samples) {
            for (int i = 0; i < kTerms; ++i) {
                const double u = row.weight * row.basis[i];
                for (int j = 0; j <= i; ++j) a[i][j] += u * row.basis[j];
                for (int c = 0; c < 3; ++c) b[i][c] += u * row.target[c];
            }
        }
        for (int i = 0; i < kTerms; ++i) {
            for (int j = 0; j <= i; ++j) {
                double v = a[i][j];
                for (int k = 0; k < j; ++k) v -= a[i][k] * a[j][k];
                if (i == j && !(v > 1e-12)) return false;
                a[i][j] = (i == j) ? std::sqrt(v) : v / a[j][j];
            }
            for (int c = 0; c < 3; ++c) {
                for (int j = 0; j < i; ++j) b[i][c] -= a[i][j] * b[j][c];
                b[i][c] /= a[i][i];
            }
        }
        for (int i = kTerms - 1; i >= 0; --i) {
            for (int c = 0; c < 3; ++c) {
                for (int j = i + 1; j < kTerms; ++j) b[i][c] -= a[j][i] * model[j][c];
                model[i][c] = b[i][c] / a[i][i];
                if (!std::isfinite(model[i][c])) return false;
            }
        }
        if (iter < 3) {
            for (auto& row : samples) {
                const auto fit = correction(row.basis, model);
                double error = 0;
                for (int c = 0; c < 3; ++c)
                    error = std::max(error, std::abs(row.target[c] - fit[c]));
                row.weight = row.prior * 0.12 / std::max(0.12, error);
            }
        }
    }
    return true;
}

// Reference-light sample: compare direct integration and the current t/c LUT
// in exposure stops. Absolute sensitivities and irradiance scale cancel against
// the perfect reflector. Keep the stock's white balance intact.
inline bool observe(const std::uint16_t* reflectance, const double* light,
                    const std::vector<double>& sensitivity, const NdArray& lut,
                    Vec2& tc, Tri& residual) {
    Tri xyz{}, direct{}, predicted{};
    for (int w = 0; w < kBands; ++w) {
        const double e = light[w] * (reflectance ? reflectance[w] / 65535.0 : 1.0);
        for (int c = 0; c < 3; ++c) {
            xyz[c] += e * kCieCmf1931[w][c];
            direct[c] += e * sensitivity[w * 3 + c];
        }
    }
    const double sum = xyz[0] + xyz[1] + xyz[2];
    if (!(sum > 0.0) || !std::isfinite(sum)) return false;
    tc = tri2quad({xyz[0] / sum, xyz[1] / sum});
    if (!(tc.x >= 0 && tc.x <= 1 && tc.y >= 0 && tc.y <= 1)) return false;
    const double scale = lut.shape[0] - 1;
    cubic_interp_lut_at_2d(lut, tc.x * scale, tc.y * scale, predicted.data());
    for (int c = 0; c < 3; ++c) {
        if (!(direct[c] > 0.0 && predicted[c] > 0.0)) return false;
        residual[c] = std::log2(direct[c] / (predicted[c] * sum));
        if (!std::isfinite(residual[c])) return false;
    }
    return true;
}

inline bool bake(const double* light, const std::vector<double>& sensitivity, NdArray& lut,
                 bool tungsten = false) {
    if (!light || sensitivity.size() != kBands * 3 || lut.shape.size() != 3 ||
        lut.shape[0] < 192 || lut.shape[1] != lut.shape[0] || lut.shape[2] != 3 ||
        lut.data.size() != lut.count()) return false;
    Vec2 center{};
    Tri white{};
    if (!observe(nullptr, light, sensitivity, lut, center, white)) return false;
    Supports local;
    if (tungsten) {
        // The same measured set occupies a narrower locus under the T lamp.
        local.sigma_t = .012;
        local.sigma_c = .038;
    }
    std::array<Tri, kLocal> leaf{};
    int total = 0;
    for (int i = 0; i < kLocal; ++i) {
        Vec2 tc{};
        if (!observe(kLeaves[i], light, sensitivity, lut, tc, leaf[i])) return false;
        local.relative[i] = {tc.x - center.x, tc.y - center.y};
        total += kClusterSizes[i];
    }
    if (total <= 0) return false;
    std::vector<Datum> samples;
    samples.reserve(sizeof(kTraining) / sizeof(*kTraining) + kLocal);
    auto add = [&](Vec2 relative, Tri residual, double prior) {
        for (int c = 0; c < 3; ++c) residual[c] -= white[c];
        remove_common_mode(residual);
        samples.push_back({features(relative.x, relative.y, &local), residual, prior});
    };
    for (const auto& patch : kTraining) {
        Vec2 tc{};
        Tri residual{};
        if (!observe(patch, light, sensitivity, lut, tc, residual)) continue;
        add({tc.x - center.x, tc.y - center.y}, residual, 1.);
    }
    // Sqrt population weighting resists both isolated outliers and an
    // accidental majority cluster; robust reweighting still applies.
    for (int i = 0; i < kLocal; ++i)
        add(local.relative[i], leaf[i], 3. * std::sqrt(double(kClusterSizes[i] * kLocal) / total));
    Model model{};
    if (!regress(samples, model)) return false;
    const int side = lut.shape[0];
    const double scale = 1.0 / (side - 1);
    for (int i = 0; i < side; ++i) {
        for (int j = 0; j < side; ++j) {
            const auto f = features(i * scale - center.x, j * scale - center.y, &local);
            const auto shift = correction(f, model);
            auto* cell = lut.data.data() + (static_cast<size_t>(i) * side + j) * 3;
            for (int c = 0; c < 3; ++c) cell[c] *= std::exp2(shift[c]);
        }
    }
    return true;
}
}  // namespace spk::stock_observer

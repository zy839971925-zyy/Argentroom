/*
 * Argentroom for Android — native engine: Fast-route math helpers (normal table).
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 */
#include "kernels/fast_math.h"

#include <array>
#include <cmath>
#include <vector>

namespace spk {
namespace fast {

namespace {

constexpr int kTableSize = 1 << kNormalTableBits;

double inv_norm_cdf(double p) {
    // Acklam's rational approximation + one Halley step on erfc.
    static const double a[] = {-3.969683028665376e+01, 2.209460984245205e+02,
                               -2.759285104469687e+02, 1.383577518672690e+02,
                               -3.066479806614716e+01, 2.506628277459239e+00};
    static const double b[] = {-5.447609879822406e+01, 1.615858368580409e+02,
                               -1.556989798598866e+02, 6.680131188771972e+01,
                               -1.328068155288572e+01};
    static const double c[] = {-7.784894002430293e-03, -3.223964580411365e-01,
                               -2.400758277161838e+00, -2.549732539343734e+00,
                               4.374664141464968e+00, 2.938163982698783e+00};
    static const double d[] = {7.784695709041462e-03, 3.224671290700398e-01,
                               2.445134137142996e+00, 3.754408661907416e+00};
    const double pl = 0.02425;
    double x;
    if (p < pl) {
        const double q = std::sqrt(-2 * std::log(p));
        x = (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) /
            ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
    } else if (p <= 1 - pl) {
        const double q = p - 0.5, r = q * q;
        x = (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q /
            (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1);
    } else {
        const double q = std::sqrt(-2 * std::log(1 - p));
        x = -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) /
            ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
    }
    const double e = 0.5 * std::erfc(-x / std::sqrt(2.0)) - p;
    const double u = e * std::sqrt(2 * M_PI) * std::exp(x * x / 2);
    return x - u / (1 + x * u / 2);
}

// Piecewise-linear inverse normal CDF on (0,1), 4096 knots, rescaled to unit
// variance (its tails stop at +-3.5 sigma).
struct NormalTable {
    std::array<float, kTableSize + 1> t{};
    NormalTable() {
        std::vector<double> v(kTableSize + 1);
        for (int i = 0; i <= kTableSize; ++i)
            v[static_cast<size_t>(i)] = inv_norm_cdf((i + 0.5) / (kTableSize + 1.0));
        // Variance of the piecewise-linear distribution: each segment is uniform in
        // u over 1/kTableSize between two knots.
        double var = 0.0;
        for (int i = 0; i < kTableSize; ++i) {
            const double x0 = v[static_cast<size_t>(i)], x1 = v[static_cast<size_t>(i + 1)];
            var += (x0 * x0 + x0 * x1 + x1 * x1) / 3.0;
        }
        var /= kTableSize;
        const double s = 1.0 / std::sqrt(var);
        for (int i = 0; i <= kTableSize; ++i) t[static_cast<size_t>(i)] = static_cast<float>(v[static_cast<size_t>(i)] * s);
    }
};



}  // namespace

const float* normal_table() {
    static const NormalTable table;
    return table.t.data();
}

}  // namespace fast
}  // namespace spk

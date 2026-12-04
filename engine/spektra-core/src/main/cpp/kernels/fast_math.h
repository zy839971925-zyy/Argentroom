/*
 * Argentroom for Android — native engine: small f32 math helpers for the Fast route.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Branch-free, auto-vectorisable approximations used ONLY by the Fast route
 * (spk_params.fast_render). fast_exp2f: relative error < 1e-7; fast_log2f: absolute
 * error < 1.1e-6 (tests/test_fast_route.cpp checks both), far below the 16-bit
 * output quantum (1.5e-5). The Exact route never includes this header.
 */
#ifndef SPK_KERNELS_FAST_MATH_H
#define SPK_KERNELS_FAST_MATH_H

#include <cmath>
#include <cstdint>
#include <cstring>

namespace spk {
namespace fast {

inline float bits_to_float(uint32_t u) { float f; std::memcpy(&f, &u, 4); return f; }
inline uint32_t float_to_bits(float f) { uint32_t u; std::memcpy(&u, &f, 4); return u; }

// 2^x for x in roughly [-126, 127]; clamps outside.
inline float fast_exp2f(float x) {
    x = x < -126.0f ? -126.0f : (x > 127.0f ? 127.0f : x);
    const float fl = std::floor(x);
    const float f = x - fl;  // [0,1)
    // minimax polynomial for 2^f on [0,1), degree 6 (LS fit, rel err ~2e-9 in exact arithmetic)
    float p = 2.16141020e-4f;
    p = p * f + 1.24672907e-3f;
    p = p * f + 9.67554191e-3f;
    p = p * f + 5.54852156e-2f;
    p = p * f + 2.40229326e-1f;
    p = p * f + 6.93147042e-1f;
    p = p * f + 1.0f;
    const int32_t e = static_cast<int32_t>(fl) + 127;
    return p * bits_to_float(static_cast<uint32_t>(e) << 23);
}

// log2(x) for finite x > 0 (normal range). x <= 0 returns -126.
inline float fast_log2f(float x) {
    // Branch-free so loops vectorise; x <= 0 / NaN / denormal clamp to the
    // smallest normal (log2 = -126).
    x = x > 1.1754944e-38f ? x : 1.1754944e-38f;
    const uint32_t u = float_to_bits(x);
    int32_t e = static_cast<int32_t>((u >> 23) & 0xff) - 127;
    float m = bits_to_float((u & 0x007fffffu) | 0x3f800000u);  // [1,2)
    const bool hi = m > 1.41421356f;                             // -> [0.707, 1.414)
    m = hi ? m * 0.5f : m;
    e += hi ? 1 : 0;
    const float t = (m - 1.0f) / (m + 1.0f);                     // |t| < 0.1716
    const float t2 = t * t;
    // log(m) = 2 atanh(t) = 2(t + t^3/3 + t^5/5 + t^7/7 + t^9/9)
    float s = 1.0f / 9.0f;
    s = s * t2 + 1.0f / 7.0f;
    s = s * t2 + 1.0f / 5.0f;
    s = s * t2 + 1.0f / 3.0f;
    s = s * t2 + 1.0f;
    const float ln = 2.0f * t * s;
    return static_cast<float>(e) + ln * 1.44269504f;
}

inline float fast_powf(float x, float y) {  // x > 0
    return fast_exp2f(y * fast_log2f(x));
}

// Counter-based 32-bit hash (lowbias32, Chris Wellons). Pure function of its input:
// a pixel's noise does not depend on thread count, band layout or visit order.
inline uint32_t hash32(uint32_t x) {
    x ^= x >> 16;
    x *= 0x7feb352dU;
    x ^= x >> 15;
    x *= 0x846ca68bU;
    x ^= x >> 16;
    return x;
}

// Standard normal deviate from a 32-bit hash: piecewise-linear inverse CDF on
// 4096 knots (Acklam + one Halley step), rescaled to exactly unit variance; its
// tails stop at +-3.5 sigma. Implemented in kernels/fast_math.cpp.
constexpr int kNormalTableBits = 12;
const float* normal_table();  // (1 << kNormalTableBits) + 1 knots
inline float normal_from_hash32(uint32_t h) {
    static const float* const T = normal_table();
    const uint32_t idx = h >> (32 - kNormalTableBits);
    const float f = static_cast<float>(h & ((1u << (32 - kNormalTableBits)) - 1)) *
                    (1.0f / static_cast<float>(1u << (32 - kNormalTableBits)));
    return T[idx] + f * (T[idx + 1] - T[idx]);
}

}  // namespace fast
}  // namespace spk

#endif  // SPK_KERNELS_FAST_MATH_H

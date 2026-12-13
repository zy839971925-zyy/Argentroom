/*
 * Argentroom for Android — opaque sRGB bitmap ingress. GPLv3.
 */
#include "kernels/unpack_srgb.h"
#include <limits>

// Release uses -ffast-math for the engine. The addition order here is the
// app's exact Float order, including its first rounding before adding blue.
#if defined(__clang__)
#pragma clang fp reassociate(off)
#pragma clang fp contract(off)
#elif defined(__GNUC__)
#pragma GCC optimize ("no-fast-math")
#endif

namespace spk {

bool unpack_srgb_band(const std::uint8_t* rgba, std::size_t stride,
                      int width, int height, int first_row, int rows,
                      const float* terms, float* dst, std::size_t dst_floats) noexcept {
    if (!rgba || !terms || !dst || width <= 0 || height <= 0 || first_row < 0 ||
        rows <= 0 || first_row >= height || rows > height - first_row) return false;
    const auto w = static_cast<std::size_t>(width);
    const auto h = static_cast<std::size_t>(height);
    if (w > stride / 4 || h > std::numeric_limits<std::size_t>::max() / stride ||
        w > dst_floats / 3 / h) return false;
    for (int y = first_row; y < first_row + rows; ++y) {
        const auto row = static_cast<std::size_t>(y);
        const auto* src = rgba + row * stride;
        float* out = dst + row * w * 3;
        for (int x = 0; x < width; ++x, src += 4, out += 3) {
            if (src[3] != 255) return false;
            const float* r = terms + src[0] * 3;
            const float* g = terms + (256 + src[1]) * 3;
            const float* b = terms + (512 + src[2]) * 3;
            out[0] = (r[0] + g[0]) + b[0];
            out[1] = (r[1] + g[1]) + b[1];
            out[2] = (r[2] + g[2]) + b[2];
        }
    }
    return true;
}

}  // namespace spk

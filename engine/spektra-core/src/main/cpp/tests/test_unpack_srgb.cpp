/* Argentroom for Android — all RGB8 inputs, odd strides, band tails, and fallback. GPLv3. */
#include "kernels/unpack_srgb.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <vector>

namespace {
constexpr int w = 256, h = 256, stride = w * 4 + 13;
void require(bool condition, const char* what) {
    if (!condition) {
        std::fprintf(stderr, "test_unpack_srgb: %s\n", what);
        std::exit(1);
    }
}

// Independent equivalent of ImagePipeline.kt's R2 Float arithmetic. Volatile
// temporaries prevent release flags from fusing/reordering the reference itself.
float reference(const float* m, float r, float g, float b) {
    volatile float red = m[0] * r, green = m[1] * g, blue = m[2] * b;
    volatile float rg = red + green;
    return rg + blue;
}
}  // namespace

int main() {
    std::vector<std::uint8_t> rgba(stride * h, 0);
    std::vector<float> dst(w * h * 3 + 1, -1.f);
    float terms[spk::kSrgbTerms], lut[256];
    constexpr float m[] = {
        0.5290825f, 0.3303437f, 0.1405738f,
        0.0982640f, 0.8734031f, 0.0283329f,
        0.0167029f, 0.1176946f, 0.8656026f,
    };
    for (int i = 0; i < 256; ++i) {
        const float v = i / 255.f;
        lut[i] = v <= .04045f ? v / 12.92f :
            static_cast<float>(std::pow((v + .055) / 1.055, 2.4));
        for (int in = 0; in < 3; ++in) for (int out = 0; out < 3; ++out) {
            terms[(in * 256 + i) * 3 + out] = m[out * 3 + in] * lut[i];
        }
    }
    auto decode = [&](int y, int rows, std::size_t pitch = stride, std::size_t n = w * h * 3) {
        return spk::unpack_srgb_band(rgba.data(), pitch, w, h, y, rows, terms, dst.data(), n);
    };
    require(!decode(-1, 1) && !decode(h, 1) && !decode(h - 1, 2), "invalid start or end");
    require(!decode(0, 0) && !decode(1, std::numeric_limits<int>::max()), "row overflow");
    require(!decode(0, h, 0) && !decode(0, h, w * 4 - 1), "short stride");
    require(!decode(0, h, std::numeric_limits<std::size_t>::max()), "stride overflow");
    require(!decode(0, h, stride, w * h * 3 - 1), "short destination");
    require(!decode(0, h), "transparent data must fall back");
    for (int r = 0; r < 256; ++r) {
        for (int g = 0; g < h; ++g) for (int b = 0; b < w; ++b) {
            auto* p = rgba.data() + g * stride + b * 4;
            p[0] = r; p[1] = g; p[2] = b; p[3] = 255;
        }
        if (r == 0) {
            require(decode(1, 1), "single row");
            require(dst[0] == -1.f && dst[2 * w * 3 - 1] != -1.f &&
                    dst[2 * w * 3] == -1.f, "row bounds");
        }
        for (int y = 0; y < h; y += 17) {
            require(decode(y, std::min(h - y, 17)), "odd stride / band tail");
        }
        for (int g = 0; g < h; ++g) for (int b = 0; b < w; ++b) for (int c = 0; c < 3; ++c) {
            const float want = reference(m + c * 3, lut[r], lut[g], lut[b]);
            const float actual = dst[(g * w + b) * 3 + c];
            require(std::memcmp(&want, &actual, sizeof(float)) == 0, "non-identical float");
        }
    }
    require(dst.back() == -1.f, "destination tail overwritten");
    rgba[(h - 1) * stride + (w - 1) * 4 + 3] = 254;
    require(!decode(0, h), "late non-opaque pixel must fall back");
    std::puts("test_unpack_srgb PASS: all 16,777,216 RGB8 triplets, exact float words");
}

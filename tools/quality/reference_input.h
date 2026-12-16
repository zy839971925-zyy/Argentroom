// Argentroom · host-only linear light input helpers. GPL-3.0-only.
#pragma once
#include "kernels/unpack_srgb.h"

#include <cmath>
#include <cstdint>
#include <iostream>
#include <stdexcept>
#include <vector>

namespace reference_input {
// Generate the same terms as ImagePipeline.kt. The actual ingress kernel
// handles RGBA row strides and coefficient lookup, just like import.
inline std::vector<float> target(std::istream& in, int w, int h, bool strip) {
    std::vector<std::uint8_t> bytes(w * h * 4);
    if (!in.read(reinterpret_cast<char*>(bytes.data()), bytes.size()) || (!strip && in.peek() != EOF))
        throw std::runtime_error("Expected opaque RGBA8 input");
    constexpr float m[] = {
        .5290825f, .3303437f, .1405738f,
        .0982640f, .8734031f, .0283329f,
        .0167029f, .1176946f, .8656026f,
    };
    float terms[3 * 256 * 3];
    for (int i = 0; i < 256; ++i) {
        const float s = i / 255.f;
        const float linear = s <= .04045f ? s / 12.92f : float(std::pow((s + .055) / 1.055, 2.4));
        for (int c = 0; c < 3; ++c)
            for (int k = 0; k < 3; ++k)
                terms[3 * (c * 256 + i) + k] = m[k * 3 + c] * linear;
    }
    std::vector<float> rgb(w * h * 3);
    if (!spk::unpack_srgb_band(bytes.data(), w * 4, w, h, 0, h, terms, rgb.data(), rgb.size()))
        throw std::runtime_error("sRGB ingress failed");
    return rgb;
}

// Same native sRGB ingestion as the sheet. Process one complete box row
// at a time: no original JPEG, full float frame or output image is retained.
inline std::vector<float> photo(int width, int height, int step) {
    const int w = width / step, h = height / step;
    std::vector<float> pixels(w * h * 3);
    for (int y = 0; y < h; ++y) {
        auto strip = target(std::cin, width, step, true);
        for (int x = 0; x < w; ++x) {
            for (int c = 0; c < 3; ++c) {
                double sum = 0;
                for (int j = 0; j < step; ++j)
                    for (int i = 0; i < step; ++i)
                        sum += strip[3 * (j * width + x * step + i) + c];
                pixels[3 * (y * w + x) + c] = float(sum / (step * step));
            }
        }
    }
    // Right and bottom partial boxes are intentionally excluded.
    const int tail = width * 4 * (height % step);
    std::cin.ignore(tail);
    if (std::cin.gcount() != tail || std::cin.peek() != EOF)
        throw std::runtime_error("Malformed photo stream");
    return pixels;
}

}  // namespace reference_input

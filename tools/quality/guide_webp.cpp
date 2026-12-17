// Argentroom · encode the two first-light teaching frames. GPL-3.0-only.
// Input: decoded CC0 Hong Kong reference, matching native photo_pair output.
// This never processes a user's photo. The Android app does not link libwebp here.
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#if __has_include(<webp/encode.h>)
#include <webp/encode.h>
#else
// Runtime-only Linux images can link the same public, non-versioned API
// using -l:libwebp.so.7. See developers.google.com/speed/webp/docs/api.
extern "C" size_t WebPEncodeRGB(const uint8_t*, int, int, int, float, uint8_t**);
extern "C" int WebPGetEncoderVersion();
extern "C" void WebPFree(void*);
#endif

namespace {
constexpr int w = 2714, h = 2549, box = 5;
constexpr int nx = w / box, ny = h / box;
constexpr float quality = 80.f;

double linear(double s) {
    if (!std::isfinite(s) || s < 0 || s > 1) throw std::runtime_error("Expected encoded sRGB");
    return s <= .04045 ? s / 12.92 : std::pow((s+.055)/1.055, 2.4);
}

uint8_t encode(double l) {
    const double s = l <= .0031308 ? l * 12.92 : 1.055 * std::pow(l, 1./2.4) - .055;
    return uint8_t(std::lround(255 * std::clamp(s, 0., 1.)));
}

template<class T, int channels>
void shrink(const std::string& path, const std::string& name, double factor) {
    std::ifstream in(path, std::ios::binary);
    std::vector<T> strip(w * box * channels);
    std::vector<uint8_t> bytes(nx * ny * 3);
    for (int y = 0; y < ny; ++y) {
        if (!in.read(reinterpret_cast<char*>(strip.data()), strip.size() * sizeof(T)))
            throw std::runtime_error("Truncated reference");
        for (int x = 0; x < nx; ++x) {
            std::array<double,3> sum{};
            for (int j = 0; j < box; ++j)
                for (int i = 0; i < box; ++i) {
                    auto sample = &strip[(j*w + x*box + i)*channels];
                    if constexpr (channels == 4)
                        if (sample[3] != 255) throw std::runtime_error("Expected opaque reference");
                    for (int c = 0; c < 3; ++c) sum[c] += linear(sample[c] / factor);
                }
            for (int c = 0; c < 3; ++c) bytes[(y*nx + x)*3+c] = encode(sum[c] / (box * box));
        }
    }
    const auto tail = (h % box) * w * channels * sizeof(T);
    if (in.ignore(tail).gcount() != tail || in.peek() != EOF)
        throw std::runtime_error("Unexpected reference dimensions");

    uint8_t* pixels = nullptr;
    const auto count = WebPEncodeRGB(bytes.data(), nx, ny, nx * 3, quality, &pixels);
    std::unique_ptr<uint8_t,decltype(&WebPFree)> webp(pixels, WebPFree);
    if (!count || !pixels) throw std::runtime_error("WebP encode failed");
    std::ofstream out(name, std::ios::binary);
    out.write(reinterpret_cast<const char*>(pixels), count);
    out.close();
    if (!out) throw std::runtime_error("Could not create the teaching frame");
    std::printf("%s: %dx%d %zu bytes; libwebp %06x Q%.0f\n", name.c_str(), nx, ny, count,
                WebPGetEncoderVersion(), quality);
}
} // namespace

int main(int argc, char** argv) try {
    if (argc != 4)
        throw std::runtime_error("Usage: guide_webp hongkong.rgba render.f32 existing-output-dir");
    const std::string dir(argv[3]);
    shrink<uint8_t,4>(argv[1], dir + "/guide_harbour.webp", 255.);
    shrink<float,3>(argv[2], dir + "/guide_harbour_800t.webp", 1.);
    return 0;
} catch (const std::exception& e) {
    std::fprintf(stderr, "%s\n", e.what());
    return 1;
}

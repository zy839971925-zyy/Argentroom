// Argentroom · native film / paper quality checks. GPL-3.0-only.
// This uses the public engine path, not a display LUT or mock.
#include "kernels/pack_display.h"
#include "kernels/unpack_srgb.h"
#include "spektra.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
constexpr int kW = 193, kH = 97;
constexpr int kTileW = 352, kTileH = 176;
constexpr const char* kSilverPaper = "ilford_multigrade_iv_rc";

struct Route {
    std::string film, paper, group;
    bool direct;
};

std::vector<float> wedge() {
    std::vector<float> input(kW * kH * 3);
    for (int y = 0; y < kH; ++y) {
        for (int x = 0; x < kW; ++x) {
            const float value = .005f * std::exp2(8.f * x / (kW - 1));
            float* px = input.data() + 3 * (y * kW + x);
            px[0] = px[1] = px[2] = value;
            if (y < 16) {
                px[0] *= 1.3f;
                px[2] *= .65f;
            } else if (y >= kH - 16) {
                px[0] *= .65f;
                px[1] *= 1.1f;
                px[2] *= 1.3f;
            }
        }
    }
    return input;
}

// Generate the same terms as ImagePipeline.kt. The actual ingress kernel
// handles RGBA row strides and coefficient lookup, just like import.
std::vector<float> target(std::istream& in, int w, int h, bool strip) {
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
std::vector<float> photo(int width, int height, int step) {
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

enum class Sample { Wedge, Tile, Photo };

struct Result {
    spk_image image{};
    ~Result() { if (image.data) spk_image_free(&image); }
};

void render(spk_engine* engine, spk_image& input, const Route& route,
            bool fast, Sample sample, const std::string& directory,
            float amount = 1.f, float ev = 4.f) {
    spk_params p{};
    spk_default_params(&p);
    p.film_profile = route.film.c_str();
    p.print_profile = route.paper.c_str();
    p.scan_film = route.direct;
    p.fast_render = fast;
    p.gpu_export = SPK_GPU_EXPORT_OFF;
    p.disable_buffer_memos = 1;
    p.halation_headroom_ev = ev;
    p.extended_dynamic_range = 1;
    p.grain_active = p.glare_active = p.print_glare_active = 0;
    p.auto_exposure = sample == Sample::Photo;
    if (p.auto_exposure) {
        p.auto_exposure_method = "center_weighted";
        p.input_cctf_decoding = 0;
        p.halation_active = 1;
        p.halation_halation_amount = amount;
    }
    if (route.paper == kSilverPaper) {
        // SilverPrint.kt: Ilford Multigrade IV RC, neutral grade 2.
        p.neutral_print_filters_from_database = 0;
        p.y_filter_neutral = 68.f;
        p.m_filter_neutral = p.c_filter_neutral = 0.f;
        p.grain_sublayers_active = 0;
    }
    Result result;
    const auto status = sample == Sample::Photo
        ? spk_simulate_cancellable(engine, &input, &p, &result.image, [](void*) { return 0; }, nullptr)
        : spk_simulate(engine, &input, &p, &result.image);
    auto& out = result.image;
    if (status != SPK_OK || !out.data || out.width != input.width || out.height != input.height)
        throw std::runtime_error(route.film + "/" + route.paper + ": " + spk_status_str(status));
    const size_t size = static_cast<size_t>(out.width) * out.height * 3;
    double chroma = 0;
    for (size_t i = 0; i < size; i += 3) {
        const float* rgb = out.data + i;
        for (int c = 0; c < 3; ++c) {
            if (!std::isfinite(rgb[c]) || rgb[c] < 0 || rgb[c] > 1)
                throw std::runtime_error("Invalid sRGB output in " + route.film + "/" + route.paper);
        }
        const auto range = std::minmax_element(rgb, rgb + 3);
        chroma = std::max(chroma, double(*range.second - *range.first));
    }
    if (sample == Sample::Photo) {
        std::uint64_t hash = 14695981039346656037ull;
        double total = 0;
        int white = 0;
        for (size_t i = 0; i < size; i += 3) {
            const float* px = out.data + i;
            const double y = 255. * (.2126 * px[0] + .7152 * px[1] + .0722 * px[2]);
            total += y;
            white += y >= 245.;
            for (int c = 0; c < 3; ++c)
                hash = (hash ^ std::lround(255. * px[c])) * 1099511628211ull;
        }
        std::printf("%s,%s,%d,%d,%.2f,%.2f,%.6f,%.6f,%016llx\n", route.film.c_str(),
                    route.paper.c_str(), route.direct, fast, amount, ev, total / (size / 3),
                    100. * white / (size / 3), static_cast<unsigned long long>(hash));
        return;
    }
    if (sample == Sample::Tile) {
        std::vector<std::uint8_t> packed(kTileW * kTileH * 4);
        spk::pack_rgbf_to_rgba8(out.data, kTileW, kTileH, packed.data(), kTileW * 4);
        std::ofstream file(directory + "/" + route.film + ".rgba", std::ios::binary);
        if (!file.write(reinterpret_cast<const char*>(packed.data()), packed.size()))
            throw std::runtime_error("Cannot write packed " + route.film);
        return;
    }
    // Y' of three encoded-sRGB pixels on the neutral center line. These
    // are polarity/range sentinels, not a full-image perceptual statistic.
    const auto code = [&](int x) {
        const float* rgb = out.data + 3 * ((kH / 2) * kW + x);
        return .2126 * rgb[0] + .7152 * rgb[1] + .0722 * rgb[2];
    };
    std::printf("%s,%s,%s,%d,%d,%.9f,%.9f,%.9f,%.9f,%.9f\n", route.film.c_str(),
                route.paper.c_str(), route.group.c_str(), route.direct, fast,
                code(24), code(125), code(180), code(180) - code(24), chroma);
}

// Separate scene-wide headroom from the strength of spatial reflections.
// A flat neutral plate deliberately has no light/dark boundary. It is useful
// here precisely because a change in overall output is NOT proof of a halo.
// The bright-spot / outer-annulus gate lives in tests/test_fast_route.cpp.
void check_headroom(spk_engine* engine) {
    constexpr int width = 255, height = 145;
    struct Setting { float amount, ev; };
    constexpr Setting steps[] = {
        {0.f, 4.f}, {1.f, 0.f}, {1.f, 1.f}, {1.f, 2.f}, {1.f, 4.f}, {.05f, 4.f},
    };
    std::puts("800T / 2383 · center metering · flat linear ProPhoto RGB · no grain/glare");
    std::puts("route input meter_EV   amount=0    +0EV    +1EV    +2EV    +4EV   .05/+4EV  (Y' × 255)");
    double reference[6]{};
    bool first = true;
    for (int fast : {0, 1}) {
        for (float gray : {.18f, 1.f}) {
            std::vector<float> pixels(width * height * 3, gray);
            spk_image input{pixels.data(), width, height, SPK_CS_PROPHOTO};
            spk_params p{};
            spk_default_params(&p);
            p.film_profile = "cinestill_800t";
            p.print_profile = "kodak_2383";
            p.auto_exposure = p.extended_dynamic_range = p.halation_active = 1;
            p.grain_active = p.glare_active = p.print_glare_active = 0;
            p.disable_buffer_memos = 1;
            p.gpu_export = SPK_GPU_EXPORT_OFF;
            p.fast_render = fast;
            double meter = 0;
            if (spk_meter_exposure_ev(engine, &input, &p, &meter) != SPK_OK ||
                !std::isfinite(meter) || std::abs(gray * std::exp2(meter) - .184) > 1e-5)
                throw std::runtime_error("Unexpected neutral center-meter result");
            double y[6]{};
            int i = 0;
            for (const auto& step : steps) {
                p.halation_halation_amount = step.amount;
                p.halation_headroom_ev = step.ev;
                Result result;
                auto& frame = result.image;
                if (spk_simulate(engine, &input, &p, &frame) != SPK_OK || !frame.data ||
                    frame.width != width || frame.height != height)
                    throw std::runtime_error("800T neutral render failed");
                const float* rgb = frame.data + 3 * ((height / 2) * width + width / 2);
                y[i] = 255. * (.2126 * rgb[0] + .7152 * rgb[1] + .0722 * rgb[2]);
                if (!std::isfinite(y[i]) || y[i] < 0 || y[i] > 255. ||
                    (!first && std::abs(y[i] - reference[i]) > .5))
                    throw std::runtime_error("Inconsistent neutral headroom response");
                if (first) reference[i] = y[i];
                ++i;
            }
            // Only on this flat neutral target: spatial scattering cannot
            // move light across an edge. Any nonzero amount still enables
            // the selected headroom; zero amount suppresses that boost.
            if (std::abs(y[0] - y[1]) > .5 || std::abs(y[4] - y[5]) > .5 ||
                !(y[1] + 1 < y[2] && y[2] + 1 < y[3] && y[3] + 1 < y[4]))
                throw std::runtime_error("Check amount and headroom gating");
            std::printf("%-5s %.2f %+.6f  %8.2f %8.2f %7.2f %7.2f %7.2f  %8.2f\n",
                        fast ? "Fast" : "Exact", gray, meter, y[0], y[1], y[2], y[3], y[4], y[5]);
            first = false;
        }
    }
    std::puts("PASS: 24 neutral renders. This diagnostic does not measure spatial halo size.");
}

// A constant surround appears in both annuli. R - (G+B)/2 controls
// for neutral brightening; subtracting the matching zero-amount run
// removes the rendered film/print cast and background scatter.
void check_halo_edge(spk_engine* engine) {
    constexpr int w = 768, h = 448;
    const auto radius2 = [](int x, int y) {
        return (x - 512) * (x - 512) + (y - 224) * (y - 224);
    };
    struct Setting { float amount, ev; };
    constexpr Setting steps[] = {
        {0, 0}, {0, 4}, {1, 0}, {1, 1}, {1, 4}, {.05f, 4},  // 800T
        {1, 0}, {1, 4},  // Vision3 500T: a backed film, no 800T headroom
    };
    std::puts("CPU / 2383 · linear ProPhoto · center_weighted AE + EDR · profile backing");
    std::puts("Native scatter unchanged; no grain, glare, extra highlight boost or input CCTF.");
    std::puts("Disc r=24 px. Near [26,42), far [96,112) px. Encoded sRGB codes × 255.");
    std::puts("Lift = near−far R−(G+B)/2 minus the same zero-amount difference.");
    std::puts("800T    mode    meter  far Y' @ amount 1        red lift @ amount 1        .05");
    std::puts("                          0 EV    1 EV    4 EV      0 EV    1 EV    4 EV    4 EV");
    for (bool day : {false, true}) {
        std::vector<float> rgb(w * h * 3);
        std::uint64_t hash = 14695981039346656037ull;
        for (int y = 0; y < h; ++y) {
            for (int x = 0; x < w; ++x) {
                const bool light = radius2(x, y) <= 24 * 24;
                const int value = day ? (light ? 1023 : x < 256 ? 910 : 276) : (light ? 1014 : 29);
                std::fill_n(rgb.data() + 3 * (y * w + x), 3, value / 1024.f);
                // FNV-1a, one little-endian uint16 numerator per neutral pixel.
                hash = (hash ^ (value & 255)) * 1099511628211ull;
                hash = (hash ^ (value >> 8)) * 1099511628211ull;
            }
        }
        if (hash != (day ? 0xd0a48f16aed13bf0ull : 0xcc3353da3f7e42f3ull))
            throw std::runtime_error("Unexpected halo diagnostic scene");
        const auto original = rgb;
        spk_image input{rgb.data(), w, h, SPK_CS_PROPHOTO};
        for (bool fast : {false, true}) {
            spk_params p{};
            spk_default_params(&p);
            p.print_profile = "kodak_2383";
            p.auto_exposure = p.extended_dynamic_range = p.halation_active = 1;
            p.auto_exposure_method = "center_weighted";
            p.antihalation_mode = "profile";
            p.halation_boost_ev = 0.f;
            p.grain_active = p.glare_active = p.print_glare_active = p.input_cctf_decoding = 0;
            p.disable_buffer_memos = 1;
            p.gpu_export = SPK_GPU_EXPORT_OFF;
            p.fast_render = fast;
            double meter = 0, far_y[8]{}, red[8]{};
            std::vector<float> reference;
            for (int i = 0; i < 8; ++i) {
                p.film_profile = i < 6 ? "cinestill_800t" : "kodak_vision3_500t";
                p.halation_halation_amount = steps[i].amount;
                p.halation_headroom_ev = steps[i].ev;
                double ev = 0;
                if (spk_meter_exposure_ev(engine, &input, &p, &ev) != SPK_OK ||
                    !std::isfinite(ev) || (i && ev != meter))
                    throw std::runtime_error("Halo probe changed the scene meter");
                meter = ev;
                Result result;
                auto& frame = result.image;
                if (spk_simulate(engine, &input, &p, &frame) != SPK_OK || !frame.data ||
                    frame.width != w || frame.height != h || frame.color_space != SPK_CS_SRGB ||
                    rgb != original)
                    throw std::runtime_error("Halo render failed or changed its input");
                if (i == 0 || i == 6) reference.assign(frame.data, frame.data + rgb.size());
                if ((i == 1 || i == 7) &&
                    std::memcmp(reference.data(), frame.data, rgb.size() * sizeof(float)))
                    throw std::runtime_error("Headroom affected zero amount or a backed profile");
                double near_bias = 0, far_bias = 0;
                int near_count = 0, far_count = 0;
                for (int y = 0; y < h; ++y) {
                    for (int x = 0; x < w; ++x) {
                        const float* px = frame.data + 3 * (y * w + x);
                        for (int c = 0; c < 3; ++c)
                            if (!std::isfinite(px[c]) || px[c] < 0 || px[c] > 1)
                                throw std::runtime_error("Invalid halo output");
                        const double bias = 255. * (px[0] - .5 * (px[1] + double(px[2])));
                        const int r2 = radius2(x, y);
                        if (26 * 26 <= r2 && r2 < 42 * 42) {
                            near_bias += bias;
                            ++near_count;
                        } else if (96 * 96 <= r2 && r2 < 112 * 112) {
                            far_bias += bias;
                            far_y[i] += 255. * (.2126 * px[0] + .7152 * px[1] + .0722 * px[2]);
                            ++far_count;
                        }
                    }
                }
                if (near_count != 3412 || far_count != 10464)
                    throw std::runtime_error("Unexpected halo annulus");
                far_y[i] /= far_count;
                red[i] = near_bias / near_count - far_bias / far_count;
            }
            if (!(red[4] > red[0]))
                throw std::runtime_error("Expected positive red lift near the 800T light");
            std::printf("%-7s %-5s %+7.3f  %8.2f%8.2f%8.2f  %8.2f%8.2f%8.2f%8.2f\n",
                        day ? "day" : "lamp", fast ? "Fast" : "Exact", meter,
                        far_y[2], far_y[3], far_y[4],
                        red[2] - red[0], red[3] - red[0], red[4] - red[0], red[5] - red[0]);
        }
    }
    std::puts("PASS: 32 synthetic renders, including zero-amount and 500T controls.");
    std::puts("Directional signal only; not a physical halo radius or a phone test.");
}
}  // namespace

int main(int argc, char** argv) try {
    if (argc != 3 && argc != 5) throw std::runtime_error("Use film_matrix.py");
    spk_engine* raw = nullptr;
    if (spk_engine_create(argv[1], &raw) != SPK_OK || !raw)
        throw std::runtime_error("Cannot create the native engine with the given assets");
    std::unique_ptr<spk_engine, decltype(&spk_engine_destroy)> engine(raw, spk_engine_destroy);
    if (argc == 3 && std::string(argv[2]) == "--headroom") {
        check_headroom(engine.get());
        return 0;
    }
    if (argc == 3 && std::string(argv[2]) == "--halo-edge") {
        check_halo_edge(engine.get());
        return 0;
    }
    const bool scene = argc == 5 && std::string(argv[3]) == "--photo";
    const bool tiles = argc == 5 && !scene;
    const auto sample = scene ? Sample::Photo : tiles ? Sample::Tile : Sample::Wedge;
    std::vector<float> samples;
    int w = kW, h = kH;
    if (tiles) {
        std::ifstream source(argv[3], std::ios::binary);
        w = kTileW; h = kTileH;
        samples = target(source, w, h, false);
    } else if (scene) {
        const bool day = std::string(argv[4]) == "oia";
        if (!day && std::string(argv[4]) != "hk") throw std::runtime_error("Unknown fixture");
        const int width = day ? 5856 : 2714, height = day ? 3909 : 2549, box = day ? 9 : 5;
        w = width / box; h = height / box;
        samples = photo(width, height, box);
    } else {
        samples = wedge();
    }
    spk_image input{samples.data(), w, h, SPK_CS_PROPHOTO};
    std::ifstream routes(argv[2]);
    if (!routes) throw std::runtime_error("Missing routes");
    if (scene) std::puts("film,paper,direct,fast,amount,EV,mean_Y255,Y245_pct,FNV1a64_RGB8");
    else if (!tiles) std::puts("film,paper,group,direct,fast,low,mid,high,slope,peak_chroma");
    Route r{};
    while (routes >> r.film >> r.paper >> r.direct >> r.group) {
        for (bool fast : {false, true}) {
            if (!fast && tiles) continue;
            render(engine.get(), input, r, fast, sample, tiles ? argv[4] : "");
            if (scene && r.film == "cinestill_800t") {
                render(engine.get(), input, r, fast, sample, "", 0.f, 4.f);
                render(engine.get(), input, r, fast, sample, "", 1.f, 0.f);
                render(engine.get(), input, r, fast, sample, "", 1.f, 1.f);
            }
        }
    }
    if (!routes.eof()) throw std::runtime_error("Malformed route list");
    return 0;
} catch (const std::exception& error) {
    std::fprintf(stderr, "%s\n", error.what());
    return 1;
}

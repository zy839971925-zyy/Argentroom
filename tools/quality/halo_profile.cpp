// Argentroom · controlled step/point responses, linear ProPhoto -> encoded sRGB.
// GPL-3.0-only. Uses the app's public native surface; no taps in shipping code.
#include "spektra.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
using Engine = std::unique_ptr<spk_engine, decltype(&spk_engine_destroy)>;
struct Frame {
    spk_image image{};
    ~Frame() { if (image.data) spk_image_free(&image); }
};

int integer(const char* s, int lo, int hi) {
    char* tail{};
    const auto x = std::strtol(s, &tail, 10);
    if (tail == s || *tail || x < lo || x > hi)
        throw std::runtime_error("Numeric argument out of range");
    return static_cast<int>(x);
}

float headroom_ev(const char* s) {
    char* tail{};
    const float value = std::strtof(s, &tail);
    if (tail == s || *tail || !std::isfinite(value) ||
        (value != -1.f && (value < 0.f || value > 8.f)))
        throw std::runtime_error("Headroom must be -1 (off) or within 0 to 8 EV");
    return value;
}

std::string stock(const std::string& s) {
    if (s.empty() || s.size() > 80 ||
        s.find_first_not_of("abcdefghijklmnopqrstuvwxyz_0123456789") != std::string::npos)
        throw std::runtime_error("Invalid stock");
    return s;
}

int keepGoing(void* n) { ++*static_cast<size_t*>(n); return 0; }
} // namespace

int main(int argc, char** argv) try {
    if (argc != 14)
        throw std::runtime_error("halo_profile assets w h film paper fast|exact|preview "
                                 "halo[-1:off,0..8:headroom EV] boost edr sharpen dir direct amount_percent "
                                 "< linear-prophoto.f32 > encoded-srgb.f32");
    const int w = integer(argv[2], 32, 8192), h = integer(argv[3], 32, 8192);
    if (size_t(w) * h > (32u << 20)) throw std::runtime_error("Frame too large");
    const auto film = stock(argv[4]), paper = stock(argv[5]);
    const std::string route = argv[6];
    const float halo = headroom_ev(argv[7]);
    const bool boost = integer(argv[8], 0, 1);
    const bool preview = route == "preview";
    if (!preview && route != "fast" && route != "exact") throw std::runtime_error("Invalid route");
    spk_params p{};
    spk_default_params(&p);
    p.extended_dynamic_range = integer(argv[9], 0, 1);
    if (!integer(argv[10], 0, 1)) p.scanner_unsharp[1] = 0.f;
    p.dir_couplers_active = integer(argv[11], 0, 1);
    p.scan_film = integer(argv[12], 0, 1);
    p.film_profile = film.c_str();
    p.print_profile = paper.c_str();
    p.input_cctf_decoding = 0;
    p.output_color_space = SPK_CS_SRGB;
    p.output_cctf_encoding = 1;
    p.fast_render = route != "exact";
    p.gpu_export = preview ? SPK_GPU_EXPORT_OFF : SPK_GPU_EXPORT_FAST_NOISE;
    p.gpu_preview = preview;
    p.preview_max_size = std::max(w, h);
    p.disable_buffer_memos = 1;
    // Fixed camera, no stochastic grain, no scanner glare: all fields have
    // identical exposure even when the object moves across the frame.
    p.auto_exposure = 0;
    p.exposure_compensation_ev = 0.f;
    p.grain_active = p.glare_active = p.print_glare_active = 0;
    p.halation_active = halo >= 0;
    p.halation_halation_amount = integer(argv[13], 0, 400) / 100.f;
    p.halation_headroom_ev = std::max(halo, 0.f);
    p.halation_boost_ev = boost ? .6f : 0.f;
    p.halation_boost_range = .35f;
    p.halation_protect_ev = 3.5f;

    std::vector<float> data(size_t(w) * h * 3);
    if (std::fread(data.data(), sizeof(float), data.size(), stdin) != data.size() ||
        std::fgetc(stdin) != EOF || std::ferror(stdin))
        throw std::runtime_error("Wrong input dimensions");
    for (float v : data)
        if (!std::isfinite(v) || v < 0 || v > 128) throw std::runtime_error("Invalid test input");
    spk_image input{data.data(), w, h, SPK_CS_PROPHOTO};
    spk_engine* raw{};
    if (spk_engine_create(argv[1], &raw) != SPK_OK || !raw)
        throw std::runtime_error("Could not load assets");
    Engine engine(raw, spk_engine_destroy);
    Frame out;
    size_t polls = 0;
    const auto status = preview
        ? spk_simulate_preview_cancellable(raw, &input, &p, &out.image, keepGoing, &polls)
        : spk_simulate_cancellable(raw, &input, &p, &out.image, keepGoing, &polls);
    if (status != SPK_OK) throw std::runtime_error(spk_status_str(status));
    if (!polls || !out.image.data || out.image.width != w || out.image.height != h)
        throw std::runtime_error("Invalid result dimensions or missing checkpoints");
    for (size_t i = 0; i < data.size(); ++i) {
        const float v = out.image.data[i];
        if (!std::isfinite(v) || v < 0 || v > 1) throw std::runtime_error("Invalid encoded sRGB");
    }
    char trace[16384]{};
    if (!spk_stage_timings_json(trace, sizeof(trace))) throw std::runtime_error("No timing trace");
    std::fprintf(stderr, "%s\n", trace);
    if (std::fwrite(out.image.data, sizeof(float), data.size(), stdout) != data.size() ||
        std::fflush(stdout)) throw std::runtime_error("Could not write frame");
    return 0;
} catch (const std::exception& e) {
    std::fprintf(stderr, "halo_profile: %s\n", e.what());
    return 1;
}

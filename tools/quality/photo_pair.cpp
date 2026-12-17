// Argentroom · paired host measurements. GPL-3.0-only.
// One process per cold leg. No test-only taps, backdoor, or Android claims.
#include "spektra.h"
#include "runtime/stage_timer.h"
#include "model/gamut_compression.h"
#include "reference_input.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <memory>
#include <stdexcept>
#include <string>
#include <sys/resource.h>

namespace {
struct Output {
    spk_image image{};
    ~Output() { if (image.data) spk_image_free(&image); }
};
using Engine = std::unique_ptr<spk_engine, decltype(&spk_engine_destroy)>;

int number(const char* token, int lo, int hi) {
    char* end;
    const long n = std::strtol(token, &end, 10);
    if (end == token || *end || n < lo || n > hi)
        throw std::runtime_error("Argument out of range");
    return static_cast<int>(n);
}

std::string stock(const std::string& name) {
    if (name.empty() || name.size() > 80 ||
        name.find_first_not_of("abcdefghijklmnopqrstuvwxyz_0123456789") != std::string::npos)
        throw std::runtime_error("Invalid stock identifier");
    return name;
}

int poll(void* arg) {
    ++*static_cast<unsigned long long*>(arg);
    return 0;
}

double cpuTime() {
    rusage r{};
    if (getrusage(RUSAGE_SELF, &r)) throw std::runtime_error("CPU clock");
    return r.ru_utime.tv_sec + r.ru_stime.tv_sec +
           1e-6 * (r.ru_utime.tv_usec + r.ru_stime.tv_usec);
}

double peakRssMiB() {
#if defined(__linux__)
    // A process launched by a Python decoder may inherit its parent's
    // ru_maxrss through fork/exec. VmHWM belongs to this address space.
    std::ifstream stream("/proc/self/status");
    std::string label;
    while (stream >> label) {
        if (label == "VmHWM:") {
            unsigned long kb = 0;
            std::string unit;
            if (stream >> kb >> unit && unit == "kB" && kb) return kb / 1024.;
            break;
        }
        std::getline(stream, label);
    }
    return 0;  // unsupported is reported as null, never as zero memory usage
#elif defined(__APPLE__)
    rusage r{};
    return getrusage(RUSAGE_SELF, &r) ? 0. : r.ru_maxrss / (1024. * 1024.);
#else
    return 0;
#endif
}

std::uint64_t validate(const spk_image& src, const spk_image& out) {
    if (out.width != src.width || out.height != src.height || !out.data)
        throw std::runtime_error("Render dimensions do not match source");
    std::uint64_t hash = 14695981039346656037ull;
    for (size_t i = 0; i < size_t(src.width) * src.height * 3; ++i) {
        const float value = out.data[i];
        if (!std::isfinite(value) || value < 0 || value > 1)
            throw std::runtime_error("Invalid encoded sRGB");
        std::uint32_t bits{};
        std::memcpy(&bits, out.data + i, sizeof(bits));
        hash = (hash ^ bits) * 1099511628211ull;
    }
    return hash; // repeatability sentinel only, not a cryptographic checksum
}
} // namespace

int main(int argc, char** argv) try {
    const bool chart = argc == 17 && std::string(argv[14]) == "camera-chart";
    if (argc < 14 || (argc > 16 && !chart))
        throw std::runtime_error("Usage: photo_pair assets width height box film paper direct "
                                 "intent route noise repeat halo output.f32 [rows-16x9 | rect-4x3 | "
                                 "off|dir-percent [no-sharpen] | camera-chart ev-hundredths usm-percent] < photo.rgba");
    const int width = number(argv[2], 64, 8192);
    const int height = number(argv[3], 64, 8192);
    const int box = number(argv[4], 1, 64);
    if (width / box < 32 || height / box < 32 || (width / box) * (height / box) > (32 << 20))
        throw std::runtime_error("Invalid photo size");
    const auto film = stock(argv[5]);
    const auto paper = stock(argv[6]);
    const bool direct = number(argv[7], 0, 1);
    const std::string intent = argv[8], route = argv[9], noise = argv[10];
    const int repeat = number(argv[11], 1, 12);
    const int halo = number(argv[12], 0, 2);
    const bool rows = argc == 15 && std::string(argv[14]) == "rows-16x9";
    const bool rect = argc == 15 && std::string(argv[14]) == "rect-4x3";
    const bool trial = argc >= 15 && !rows && !rect && !chart;
    if (chart && (width != 512 || height != 384 || box != 1))
        throw std::runtime_error("Camera control requires the 512 x 384 fixture at native size");
    if (argc == 16 && std::string(argv[15]) != "no-sharpen")
        throw std::runtime_error("Invalid scanner control");
    const bool bypass = trial && std::string(argv[14]) == "off";
    const int amount = trial && !bypass ? number(argv[14], 0, 140) : 100;
    const bool preview = route == "preview";
    if ((noise != "clean" && noise != "grain") || (!preview && route != "exact" && route != "fast"))
        throw std::runtime_error("Unknown render option");

    auto pixels = reference_input::photo(width, height, box);
    spk_image input{pixels.data(), width / box, height / box, SPK_CS_PROPHOTO};
    spk_engine* raw = nullptr;
    if (spk_engine_create(argv[1], &raw) != SPK_OK || !raw) throw std::runtime_error("Engine init");
    Engine engine(raw, spk_engine_destroy);
    spk_params p{};
    spk_default_params(&p);
    if (argc == 16) p.scanner_unsharp[1] = 0.f;
    if (trial) {
        p.dir_couplers_active = !bypass;
        p.dir_amount = amount / 100.f;
    }
    p.film_profile = film.c_str();
    p.print_profile = paper.c_str();
    p.scan_film = direct;
    p.input_cctf_decoding = 0;
    if (chart) {
        p.film_format_mm = 32.f; // 24 mm short side, 4:3, as in cameraFilmFormatMm().
        p.exposure_compensation_ev = number(argv[15], -400, 400) / 100.f;
        p.scanner_unsharp[1] = number(argv[16], 0, 100) / 100.f;
    }
    p.output_color_space = SPK_CS_SRGB;
    spk_image expected = input;
    if (rows) {
        // Keep a genuine full-width off-centre window: no implicit resize,
        // centre shift, partial column or fractional-height rounding.
        if (preview || input.width % 16 || input.width / 16 * 9 > input.height * .94)
            throw std::runtime_error("rows-16x9 expects an export with enough height and 16-aligned width");
        p.crop = 1;
        p.crop_center[0] = .5f;
        p.crop_center[1] = .47f;
        p.crop_size[0] = 1.f;
        p.crop_size[1] = .5625f;
        expected.height = input.width / 16 * 9;
    } else if (rect) {
        // A real off-axis 4800 x 3600 region, with no scaling or padding.
        if (preview || input.width != 5856 || input.height != 3909)
            throw std::runtime_error("rect-4x3 expects the uncropped 5856 x 3909 export input");
        p.crop = 1;
        p.crop_center[0] = .54f;
        p.crop_center[1] = .47f;
        p.crop_size[0] = 4800.f / input.width;
        p.crop_size[1] = 3600.f / input.width;
        expected.width = 4800;
        expected.height = 3600;
    }
    p.output_cctf_encoding = 1;
    p.fast_render = route != "exact";
    // Request the app's normal accelerated export on both legs. In a host
    // build WITHOUT SPK_ENABLE_VULKAN this exercises the real CPU fallback.
    p.gpu_export = preview ? SPK_GPU_EXPORT_OFF : SPK_GPU_EXPORT_FAST_NOISE;
    p.gpu_preview = preview;
    p.preview_max_size = std::max(input.width, input.height);
    p.disable_buffer_memos = 1;  // warm tables, not the last full image
    p.auto_exposure = 1;
    p.auto_exposure_method = "center_weighted";
    p.halation_active = halo != 0;
    p.halation_headroom_ev = 4;
    p.extended_dynamic_range = 1;
    if (halo == 2) {
        p.halation_boost_ev = .6f;
        p.halation_boost_range = .35f;
        p.halation_protect_ev = 3.5f;
    }
    p.grain_active = p.glare_active = p.print_glare_active = noise == "grain";
    if (paper.rfind("lab_print_2302", 0) == 0) {
        p.neutral_print_filters_from_database = 0;
        p.y_filter_neutral = p.m_filter_neutral = p.c_filter_neutral = 0;
        p.grain_sublayers_active = 0;
    } else if (paper == "ilford_multigrade_iv_rc" || paper == "lab_umber_fibre") {
        p.neutral_print_filters_from_database = 0;
        p.y_filter_neutral = 68; p.m_filter_neutral = p.c_filter_neutral = 0;
        p.grain_sublayers_active = 0;
    }
    using In = spk::InputGamutCompress;
    using Out = spk::OutputGamutCompress;
    if (intent != "classic") {
        if (intent != "balanced" && intent != "observer" && intent != "studio")
            throw std::runtime_error("Unknown colour intent");
        p.input_gamut_compress = int(intent == "observer" ? In::kStockObserver : In::kCat16Xy);
        p.output_gamut_compress = int(intent == "studio" ? Out::kCam16ucs : Out::kOklch);
    }
    for (int pass = 0; pass < repeat; ++pass) {
        Output out;
        unsigned long long polls = 0;
        const auto cpu = cpuTime();
        const auto start = std::chrono::steady_clock::now();
        const auto status = preview ?
            spk_simulate_preview_cancellable(raw, &input, &p, &out.image, poll, &polls) :
            spk_simulate_cancellable(raw, &input, &p, &out.image, poll, &polls);
        const auto wall = std::chrono::duration<double>(std::chrono::steady_clock::now()-start).count();
        const auto work = cpuTime() - cpu;
        if (status != SPK_OK) throw std::runtime_error(spk_status_str(status));
        if (!polls) throw std::runtime_error("No cancellation checkpoints");
        const auto check = validate(expected, out.image);
        if (rows || rect)
            std::fprintf(stderr, "window W=%d H=%d shared=%d\n", out.image.width, out.image.height,
                         int(spk::stage_timing_snapshot().edge.shared));
        const double rss = peakRssMiB();
        char memory[32] = "null";
        if (rss > 0) std::snprintf(memory, sizeof(memory), "%.3f", rss);
        char stages[16384]{};
        if (!spk_stage_timings_json(stages, sizeof(stages))) throw std::runtime_error("No stage data");
        std::printf("{\"pass\":%d,\"wall_s\":%.8f,\"cpu_s\":%.8f,\"rss_mib\":%s,"
                    "\"polls\":%llu,\"bands\":%llu,\"hash\":\"%016llx\",\"trace\":%s}\n",
                    pass, wall, work, memory, polls, (unsigned long long)spk_band_render_bands(),
                    (unsigned long long)check, stages);
        std::fflush(stdout);
        if (!pass) {
            std::ofstream file(argv[13], std::ios::binary);
            const auto bytes = size_t(out.image.width) * out.image.height * 3 * sizeof(float);
            file.write(reinterpret_cast<const char*>(out.image.data), bytes);
            file.close();
            if (!file)
                throw std::runtime_error("Output write failed");
        }
    }
    return 0;
} catch (const std::exception& e) {
    std::fprintf(stderr, "photo_pair: %s\n", e.what());
    return 1;
}

// Argentroom. GPL-3.0-only. CPU patch probe: actual pipeline, not a display approximation.
// One fixed ProPhoto input and a list of route requests, serviced by one native engine.
// Keeping the engine alive deliberately exercises snapshot / film / paper cache transitions.
#include "spektra.h"
#include "model/gamut_compression.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#if defined(SPK_SPECTRAL_REFERENCE_TEST) && !defined(__ANDROID__)
// Host-only, one-shot oracle. The same hook checks that injecting the engine's
// own film_log_raw reproduces its ordinary final RGB before evaluating a new
// target. Bypass image memos on both oracle calls, not the spectral LUT.
static std::vector<float> known_exposure;
static bool consumed = false;
bool spk_test_spectral_exposure(float* data, size_t count) {
    if (known_exposure.empty()) return true;
    if (!data || consumed || known_exposure.size() != count) return false;
    std::copy(known_exposure.begin(), known_exposure.end(), data);
    consumed = true;
    return true;
}
#endif

namespace {
using Clock = std::chrono::steady_clock;
struct Frame {
    spk_image image{};
    ~Frame() { if (image.data) spk_image_free(&image); }
};

void check(spk_status code, const std::string& context) {
    if (code != SPK_OK) throw std::runtime_error(
        context + ": " + spk_status_str(code) + " " + spk_last_error_message());
}
bool valid(const std::string& id) {
    return !id.empty() && id.size() <= 128 && id.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789_") == std::string::npos;
}
}

int main(int argc, char** argv) try {
    if (argc != 3) throw std::runtime_error("Usage: spectral_probe ASSETS PATCHES < ROUTES");
    int n = 0;
    std::ifstream src(argv[2]);
    if (!(src >> n) || n < 1 || n > 4096) throw std::runtime_error("Invalid patch count");
    // Repeated scan lines. No lens blur, spatial coupler diffusion, halation, grain,
    // scanner unsharp or auto-exposure: neighbours cannot colour each other's centres.
    constexpr int height = 4;
    std::vector<float> pixels(n * height * 3);
    for (int i = 0; i < n * 3; ++i)
        if (!(src >> pixels[i]) || !std::isfinite(pixels[i])) throw std::runtime_error("Invalid patch");
    for (int i = 1; i < height; ++i)
        std::copy_n(pixels.data(), n * 3, pixels.data() + n * i * 3);
    spk_image input{pixels.data(), n, height, SPK_CS_PROPHOTO};
    spk_engine* raw = nullptr;
    check(spk_engine_create(argv[1], &raw), "Engine");
    std::unique_ptr<spk_engine, decltype(&spk_engine_destroy)> engine(raw, spk_engine_destroy);
    std::string film, paper, variant;
    int direct;
    while (std::cin >> film >> paper >> direct >> variant) {
        if (!valid(film) || !valid(paper) || (direct != 0 && direct != 1))
            throw std::runtime_error("Invalid ID or polarity");
        spk_params p{};
        spk_default_params(&p);
        p.film_profile = film.c_str();
        p.print_profile = paper.c_str();
        p.scan_film = direct;
        p.input_cctf_decoding = 0;
        p.output_color_space = SPK_CS_SRGB;
        p.output_cctf_encoding = 1;
        p.gpu_export = SPK_GPU_EXPORT_OFF;
        p.auto_exposure = p.grain_active = p.glare_active = p.print_glare_active = p.halation_active = 0;
        p.lens_blur_um = p.scanner_lens_blur = p.enlarger_lens_blur = 0;
        p.dir_diffusion_size_um = p.dir_diffusion_tail_um = p.dir_diffusion_tail_weight = 0;
        p.scanner_unsharp[0] = p.scanner_unsharp[1] = 0;
        p.preview_max_size = std::max(n, height);
        p.disable_buffer_memos = variant != "preview";
        // Flags are ordered: [integral_][nodir_|dirpct_][preview_|fast_][edr_][camera_][paperstep_]
        //                    [xy_|fit_|cat16_]<operation>.
        // A lone flag means that path's ordinary final RGB.
        std::string op = variant;
        auto take = [&](const std::string& token) {
            if (op == token) { op.clear(); return true; }
            if (op.rfind(token + "_", 0) != 0) return false;
            op.erase(0, token.size() + 1);
            return true;
        };
#if defined(SPK_SPECTRAL_REFERENCE_TEST) && !defined(__ANDROID__)
        known_exposure.clear();
        consumed = false;
        const bool oracle = take("integral");
        if (oracle) {
            p.disable_buffer_memos = 1;
            known_exposure.resize(pixels.size());
            for (int i = 0; i < n * 3; ++i) {
                auto& v = known_exposure[i];
                if (!(std::cin >> v) || !std::isfinite(v) || v < -20 || v > 20)
                    throw std::runtime_error("Invalid reference log exposure");
            }
            for (int y = 1; y < height; ++y)
                std::copy_n(known_exposure.begin(), n * 3, known_exposure.begin() + n * 3 * y);
        }
#endif
        // The no_dir terminal operation below predates the composable prefix.
        // Keep both: the latter permits *the same* scanner and exposure oracle
        // on the control and on the DIR-ablation legs of a factorial check.
        if (take("nodir")) {
            p.dir_couplers_active = 0;
        } else if (take("dirpct")) {
            int amount;
            if (!(std::cin >> amount) || amount < 0 || amount > 140)
                throw std::runtime_error("DIR percentage outside the editor range");
            p.dir_couplers_active = 1;
            p.dir_amount = amount / 100.f;
        }
        const bool preview = take("preview");
        p.fast_render = preview || take("fast");
        p.extended_dynamic_range = take("edr");
        // camera_<operation> thirds-of-a-stop link-to-print. Unlike multiplying
        // the fixture's radiances, this exercises the actual camera/print linkage.
        if (take("camera")) {
            int thirds, link;
            if (!(std::cin >> thirds >> link) || thirds < -12 || thirds > 12 ||
                (link != 0 && link != 1))
                throw std::runtime_error("Invalid camera thirds or print link");
            p.exposure_compensation_ev = static_cast<float>(thirds) / 3.f;
            p.print_exposure_compensation = link;
        }
        // Match the user-facing print brightness dial in quarter stops.
        // More light on negative paper makes the result darker, hence the sign.
        if (take("paperstep")) {
            int quarters;
            if (direct || !(std::cin >> quarters) || quarters < -12 || quarters > 12)
                throw std::runtime_error("Invalid print brightness step");
            p.print_exposure = std::exp2(-quarters / 4.f);
        }
        if (paper.rfind("lab_print_2302", 0) == 0) {
            p.neutral_print_filters_from_database = 0;
            p.y_filter_neutral = p.m_filter_neutral = p.c_filter_neutral = 0;
            p.grain_sublayers_active = 0;
        } else if (paper == "ilford_multigrade_iv_rc" || paper == "lab_umber_fibre") {
            p.neutral_print_filters_from_database = 0;
            p.y_filter_neutral = 68; p.m_filter_neutral = 0; p.c_filter_neutral = 0;
            p.grain_sublayers_active = 0;
        }
        // Desktop production defaults at 3bb2c2d: XY input and CAM16-UCS output.
        // Compare each separately; in particular, these are not CPU Fast approximations.
        if (take("xy")) p.input_gamut_compress = static_cast<int>(spk::InputGamutCompress::kXy);
        else if (take("cat16"))
            p.input_gamut_compress = static_cast<int>(spk::InputGamutCompress::kCat16Xy);
        else if (take("fit"))
            p.input_gamut_compress = static_cast<int>(spk::InputGamutCompress::kStockObserver);
        const char* tap = nullptr;
        if (op == "film_log_raw" || op == "film_density_cmy" || op == "print_density_cmy")
            tap = op.c_str();
        else if (op == "cam16")
            p.output_gamut_compress = static_cast<int>(spk::OutputGamutCompress::kCam16ucs);
        else if (op == "oklch")
            p.output_gamut_compress = static_cast<int>(spk::OutputGamutCompress::kOklch);
        else if (op == "oklrab")
            p.output_gamut_compress = static_cast<int>(spk::OutputGamutCompress::kOklrab);
        else if (op == "aces")
            p.output_gamut_compress = static_cast<int>(spk::OutputGamutCompress::kAcesRgc);
        else if (op == "surface") p.apply_hanatos_surface = 1;
        else if (op == "no_window") p.apply_hanatos_window = 0;
        else if (op == "no_dir") p.dir_couplers_active = 0;
        else if (op == "pack" || op == "grade") {
            if (!(std::cin >> p.y_filter_neutral >> p.m_filter_neutral >> p.c_filter_neutral))
                throw std::runtime_error("Expected neutral filter triplet");
            if (op == "grade" &&
                (!(std::cin >> p.print_exposure) || !std::isfinite(p.print_exposure) ||
                 p.print_exposure < .01f || p.print_exposure > 100.f))
                throw std::runtime_error("Expected a finite grade exposure");
            p.neutral_print_filters_from_database = 0;
        } else if (!op.empty() && op != "exact")
            throw std::runtime_error("Unknown variant: " + variant);
        Frame out;
        auto t = Clock::now();
        auto status = tap ? spk_simulate_tap(raw, &input, &p, tap, &out.image) :
            preview ? spk_simulate_preview(raw, &input, &p, &out.image) :
            spk_simulate_cancellable(raw, &input, &p, &out.image, [](void*) { return 0; }, nullptr);
        const double ms = std::chrono::duration<double, std::milli>(Clock::now() - t).count();
        check(status, film + "/" + paper + "/" + variant);
#if defined(SPK_SPECTRAL_REFERENCE_TEST) && !defined(__ANDROID__)
        if (oracle && !consumed) throw std::runtime_error("Reference exposure was bypassed");
#endif
        if (!out.image.data || out.image.width != n || out.image.height != height)
            throw std::runtime_error("Unexpected probe dimensions");
        std::printf("%s %s %d %s %.6f", film.c_str(), paper.c_str(), direct, variant.c_str(), ms);
        for (int x = 0; x < n * 3; ++x) {
            const auto v = out.image.data[n * 3 + x];
            if (!std::isfinite(v) || (!tap && (v < 0 || v > 1)))
                throw std::runtime_error(film + "/" + paper + ": invalid sample");
            std::printf(" %.9g", v);
        }
        std::putchar('\n');
        std::fflush(stdout);
    }
    if (!std::cin.eof()) throw std::runtime_error("Invalid routes");
    return 0;
} catch (const std::exception& error) {
    std::fprintf(stderr, "%s\n", error.what());
    return 1;
}

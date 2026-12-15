// Fixed synthetic CPU/no-Vulkan export workloads. SPDX-License-Identifier: GPL-3.0-or-later
// No Android decode, persistence, JPEG encoder, thermal policy or GPU timing.
#include "spektra.h"
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <sys/resource.h>
#include <vector>

int main(int argc, char** argv) {
    if (argc < 4 || argc > 10) {
        std::fprintf(stderr, "%s ASSETS WIDTH EDGE [gradient|lamp|sky|strip|portrait] "
                             "[auto|whole|forced|phone] [GRAIN] [FAST] [HEADROOM] [stdout]\n", argv[0]);
        return 2;
    }
    const int w = std::atoi(argv[2]), edge = std::atoi(argv[3]);
    const std::string scene = argc > 4 ? argv[4] : "gradient";
    const std::string mode = argc > 5 ? argv[5] : "auto";
    const int grain = argc > 6 ? std::atoi(argv[6]) : 1;
    const int fast = argc > 7 ? std::atoi(argv[7]) : 1;
    const int headroom = argc > 8 ? std::atoi(argv[8]) : 4;
    const bool pixels = argc > 9 && std::string(argv[9]) == "stdout";
    const bool portrait = scene == "portrait";
    if (w < 256 || w > 8192 || w % 4 || (edge != 0 && edge != 1) ||
        (mode == "whole" && w > 4096) || (grain != 0 && grain != 1) ||
        (fast != 0 && fast != 1) || (argc > 9 && !pixels)) return 2;
    const int h = w / 4 * 3;
    spk_engine* engine = nullptr;
    if (spk_engine_create(argv[1], &engine) != SPK_OK) return 3;
    // Reproduce the shipped 800T highlight settings or force a narrow
    // fallback. The default remains the historical zero-boost benchmark.
    const bool boost = std::getenv("SPK_BENCH_800T") != nullptr;
    const bool cpu = std::getenv("SPK_BENCH_CPU") != nullptr;
    const bool narrow = std::getenv("SPK_BENCH_NARROW") != nullptr;
    spk_set_whole_frame_pixel_limit(narrow ? 1 : 32LL << 20);
    if (mode == "forced") spk_set_band_render_limits(1, 220000);
    else if (mode == "phone") spk_set_band_render_limits(1, 70000);
    else if (mode == "whole") spk_set_band_render_limits(1LL << 30, 0);
    else if (mode != "auto") return 2;
    std::vector<float> rgb(size_t(w) * h * 3);
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) {
        float* v = &rgb[(size_t(y) * w + x) * 3];
        if (scene == "gradient") {
            v[0] = .02f + .9f * x / w;
            v[1] = .02f + .9f * y / h;
            v[2] = .92f - .45f * (1.f * x / w + 1.f * y / h);
        } else if (scene == "sky") {
            v[0] = .18f; v[1] = .24f; v[2] = .32f;
        } else if (scene == "lamp") {
            const int dx = x - w / 2, dy = y - h / 2, radius = w / 25;
            v[0] = v[1] = v[2] = dx * dx + dy * dy < radius * radius ? 1.f : .001f;
        } else if (scene == "strip" || portrait) {
            // Same contiguous bytes in both orientations: the deliberately
            // severe portrait reshape puts alternating detail across bands.
            const int dx = x - w * 5 / 8, dy = y - h / 2;
            v[0] = v[1] = v[2] = x < w / 3 ? .18f : x >= w * 4 / 5
                ? ((x + y) & 1 ? .9f : .01f) : dx * dx + dy * dy < 900 ? 1.f : .001f;
        } else return 2;
    }
    spk_image src{rgb.data(), portrait ? h : w, portrait ? w : h, SPK_CS_PROPHOTO}, out{};
    spk_params p{};
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    spk_default_params(&p);
    p.disable_buffer_memos = p.halation_active = p.extended_dynamic_range = 1;
    p.gpu_export = fast && !cpu ? SPK_GPU_EXPORT_FAST_NOISE : SPK_GPU_EXPORT_OFF;
    p.grain_active = p.print_glare_active = grain;
    p.fast_render = fast;
    p.halation_headroom_ev = float(headroom);
    p.halation_boost_ev = boost ? .6f : 0.f;
    if (boost) {
        p.halation_boost_range = .35f;
        p.halation_protect_ev = 3.5f;
    }
    p.film_format_mm = 56;
    p.overscan_active = edge;
    p.overscan_format = portrait ? "135" : "120_645";
    p.overscan_mode = "strip";
    if (portrait) {
        p.overscan_carrier = "open";
        p.overscan_holes = "white";
        p.overscan_fog = p.overscan_leaks = 2;
        p.date_imprint_active = 1;
        p.date_imprint_text = "'26 09 01";
    }
    // The handoff times spk_simulate. This optional control also exercises
    // the cancellable entry point used by Android without a JNI call.
    const char* flag = std::getenv("SPK_BENCH_CANCELLABLE");
    const bool cancellable = flag && std::string(flag) == "1";
    unsigned long long polls = 0;
    std::fprintf(stderr, "boost=%.1f route=%s narrow=%d\n", p.halation_boost_ev,
                 p.gpu_export ? "auto" : "cpu", narrow);
    const auto begin = std::chrono::steady_clock::now();
    const auto rc = cancellable ? spk_simulate_cancellable(engine, &src, &p, &out, [](void* value) {
        ++*static_cast<unsigned long long*>(value);
        return 0;
    }, &polls) : spk_simulate(engine, &src, &p, &out);
    const double wall = std::chrono::duration<double>(std::chrono::steady_clock::now() - begin).count();
    rusage rss{};
    getrusage(RUSAGE_SELF, &rss);
    char timings[4096]{};
    spk_stage_timings(timings, sizeof(timings));
    std::fprintf(pixels ? stderr : stdout, "input=%dx%d edge=%d out=%dx%d status=%d "
        "wall_s=%.6f rss_MiB=%ld bands=%llu prepasses=%llu scene=%s mode=%s noise=%d "
        "fast=%d headroom=%d polls=%llu %s\n", src.width, src.height, edge, out.width, out.height, int(rc),
        wall, rss.ru_maxrss / 1024, (unsigned long long)spk_band_render_bands(),
        (unsigned long long)spk_band_boost_prepasses(), scene.c_str(), mode.c_str(),
        grain, fast, headroom, polls, timings);
    bool ok = rc == SPK_OK && out.data && out.width > 0 && out.height > 0;
    if (cancellable && !polls) ok = false;
    if (!edge) ok &= src.width == out.width && src.height == out.height;
    if (edge && !portrait && w == 1024) ok &= out.width == 1114 && out.height == 823;
    if (edge && !portrait && w == 6000) ok &= out.width == 6527 && out.height == 4824;
    if (edge && !portrait && w == 8192) ok &= out.width == 8912 && out.height == 6585;
    if (ok && pixels) {
        const size_t n = size_t(out.width) * out.height * 3;
        ok = std::fwrite(out.data, sizeof(float), n, stdout) == n;
    }
    spk_image_free(&out);
    spk_engine_destroy(engine);
#ifdef __ANDROID__
    // The standalone CLI has no Java process lifetime. Exit after engine
    // cleanup to avoid vendor driver destructors racing static teardown.
    std::fflush(nullptr);
    std::_Exit(ok ? 0 : 1);
#endif
    return ok ? 0 : 4;
}

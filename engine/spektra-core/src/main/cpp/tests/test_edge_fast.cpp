// Physical-gate Fast print regressions. SPDX-License-Identifier: GPL-3.0-or-later
#include "spektra.h"
#include "runtime/stage_timer.h"
#include "model/film_reference.h"
#include "model/overscan.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <vector>

namespace {
struct Output : spk_image {
    Output() : spk_image{} {}
    ~Output() { spk_image_free(this); }
};

void check(bool ok, const char* what) {
    if (!ok) { std::fprintf(stderr, "FAIL: %s\n", what); std::exit(1); }
}

double compare(const Output& a, const Output& b) {
    check(a.width == b.width && a.height == b.height && a.data && b.data, "output geometry");
    double peak = 0;
    for (size_t i = 0; i < size_t(a.width) * a.height * 3; ++i) {
        check(std::isfinite(a.data[i]) && std::isfinite(b.data[i]), "finite pixels");
        peak = std::max(peak, std::abs(double(a.data[i]) - b.data[i]));
    }
    return peak;
}

// Compare the optimized camera opening directly against the full SDF, before
// any stochastic processing, scanner LUT, or frame planning can hide a change.
void camera(const std::string& root) {
    const auto film = spk::load_profile_file(root + "/profiles/cinestill_800t.json");
    const auto paper = spk::load_profile_file(root + "/profiles/kodak_2383.json");
    spk_params p{};
    spk_default_params(&p);
    p.overscan_active = 1;
    p.overscan_fog = p.overscan_leaks = 2;
    int cases = 0;
    for (const char* gate : {"eared", "rounded", "square", "shouldered", "kicked"}) {
        p.overscan_gate = gate;
        for (int seed : {1, 47, 99, 307}) {
            p.overscan_format = seed == 1 ? "120_645" : seed == 99 ? "135_half" : "135";
            p.overscan_camera_seed = seed;
            p.overscan_frame_seed = seed * 7;
            int w = seed == 47 ? 171 : 319, h = seed == 47 ? 319 : 171;
            spk::OverscanPlan plan;
            std::string error;
            check(spk::prepare_overscan(p, film, paper, spk::kTungstenFilmIlluminant,
                                         w, h, 76., plan, error), "physical layout");
            std::unique_ptr<double[]> a(new double[w * h * 3]), b(new double[w * h * 3]);
            for (int i = 0; i < w * h * 3; ++i) a[i] = b[i] = (i * 19 % 257) * .015625;
            int w2 = w, h2 = h;
            p.fast_render = 0;
            spk::apply_overscan_exposure(plan, a, w, h);
            p.fast_render = 1;
            spk::apply_overscan_exposure(plan, b, w2, h2);
            check(w == w2 && h == h2 &&
                  !std::memcmp(a.get(), b.get(), size_t(w) * h * 3 * sizeof(double)),
                  "camera opening preserves all samples");
            ++cases;
        }
    }
    std::printf("%d gate/seed combinations match full SDF\n", cases);
}

void edge(spk_engine* engine, const spk_image& in, const char* format) {
    spk_params p{};
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    spk_default_params(&p);
    p.disable_buffer_memos = p.fast_render = p.extended_dynamic_range = 1;
    p.gpu_export = SPK_GPU_EXPORT_FAST_NOISE;
    p.grain_active = p.print_glare_active = 0;
    p.halation_active = 1;
    p.halation_headroom_ev = 4;
    p.halation_boost_ev = 0;
    p.film_format_mm = 56;
    p.overscan_active = 1;
    p.overscan_format = format;
    p.overscan_mode = "strip";
    const bool perf = std::strcmp(format, "135") == 0;
    if (perf) {
        p.overscan_carrier = "open";
        p.overscan_holes = "white";
        p.overscan_fog = p.overscan_leaks = 2;
        p.date_imprint_active = 1;
        p.date_imprint_text = "'26 09 01";
    }

    auto render = [&](Output& out) {
        check(spk_simulate(engine, &in, &p, &out) == SPK_OK && out.data, "simulate");
        return spk::stage_timing_snapshot().edge;
    };
    Output whole, band;
    const auto full = render(whole);
    spk_set_band_render_limits(1, 220000);
    const auto first = spk_band_render_bands();
    const auto w = render(band);
    const auto count = spk_band_render_bands() - first;
    const auto peak = compare(whole, band);
    std::printf("%s %dx%d -> %dx%d, bands %llu, peak RGB %.7g; rows %llu/%llu/%llu\n",
                format, in.width, in.height, whole.width, whole.height,
                static_cast<unsigned long long>(count), peak,
                static_cast<unsigned long long>(w.canvas),
                static_cast<unsigned long long>(w.print),
                static_cast<unsigned long long>(w.light));
    check(count >= 2, "forced bands");
    check(full.deferred == 1 && w.deferred == count, "deferred sRGB EDR");
    check(w.print == w.scan && w.print <= uint64_t(band.height) + 12 * count &&
          w.light == uint64_t(band.height), "only scan/print FIR reach; core-only light");
    check(w.shared == 1 && w.canvas == uint64_t(band.height) && w.halo == w.canvas &&
          w.source == uint64_t(in.height), "single source, gate and signed reflection");
    check(peak <= 1e-4, "deterministic edge whole vs band");

    // Clipped plateaux also used to show isolated full-scale outliers with
    // headroom disabled. The gate must not restart the DIR pyramid per band.
    Output dark, dark_band;
    p.halation_headroom_ev = 0;
    spk_set_band_render_limits(0, 0);
    render(dark);
    spk_set_band_render_limits(1, 220000);
    check(render(dark_band).shared == 1, "zero-headroom signed PSF");
    const auto dark_peak = compare(dark, dark_band);
    std::printf("0 EV peak RGB %.7g\n", dark_peak);
    check(dark_peak <= 1e-4, "0 EV whole vs band");
    if (perf) {
        // Core 144: the 0 EV sign-sensitive sample at (299,722) now
        // touches the 720 seam. Cancel after the fifth core, then run
        // the real non-null cancellation entry point through to the end.
        spk_set_band_render_limits(1, 758 * (144 + 2 * 129));
        struct Probe {
            std::thread::id owner = std::this_thread::get_id();
            uint64_t first = spk_band_render_bands();
            std::atomic<bool> wrong_thread{false};
            bool cancel = true;
        } probe;
        const auto callback = [](void* opaque) -> int {
            auto& x = *static_cast<Probe*>(opaque);
            if (std::this_thread::get_id() != x.owner) { x.wrong_thread = true; return 1; }
            return x.cancel && spk_band_render_bands() >= x.first + 5;
        };
        Output cut, replay;
        check(spk_simulate_cancellable(engine, &in, &p, &cut, callback, &probe) == SPK_ERR_CANCELLED &&
              !cut.data && !cut.width && !cut.height && !probe.wrong_thread, "0 EV seam cancel");
        probe.cancel = false;
        probe.first = spk_band_render_bands();
        check(spk_simulate_cancellable(engine, &in, &p, &replay, callback, &probe) == SPK_OK &&
              spk_band_render_bands() - probe.first == 6 && !probe.wrong_thread &&
              compare(dark, replay) <= 1e-4, "0 EV seam retry matches whole");
        std::printf("0 EV seam retry peak %.7g, red (299,722) %.7g vs %.7g\n",
                    compare(dark, replay), replay.data[(722 * replay.width + 299) * 3],
                    dark.data[(722 * dark.width + 299) * 3]);
        spk_set_band_render_limits(1, 220000);
    }
    p.halation_headroom_ev = 4;

    // The device cap is also a limit on shared scratch. Below it, the
    // original narrow exposure and highlight prepass are still available.
    spk_set_whole_frame_pixel_limit(1);
    Output narrow;
    const auto fallback = render(narrow);
    check(!fallback.shared && fallback.canvas > uint64_t(narrow.height) &&
          narrow.width == whole.width && narrow.height == whole.height &&
          std::isfinite(compare(whole, narrow)), "low cap keeps narrow exposure");
    spk_set_whole_frame_pixel_limit(0);

    // Same band phase, same seeds: cancellation must never publish a partial frame.
    p.grain_active = p.print_glare_active = 1;
    p.print_glare_percent = 0.5f;
    p.print_glare_blur = 1.5f;
    Output noisy, interrupted, retry;
    const auto work = render(noisy);
    check(work.fast_grain && work.glare >= work.scan && work.glare < 2 * work.scan,
          "bounded counter-based glare and grain");
    struct Cut {
        std::thread::id owner = std::this_thread::get_id();
        std::atomic<bool> wrong_thread{false};
        uint64_t first = spk_band_render_bands();
        bool fired = false;
    } cut;
    const auto rc = spk_simulate_cancellable(engine, &in, &p, &interrupted, [](void* ctx) {
        auto& c = *static_cast<Cut*>(ctx);
        if (c.owner != std::this_thread::get_id()) { c.wrong_thread = true; return 1; }
        if (spk_band_render_bands() == c.first) return 0;
        c.fired = true;
        return 1;
    }, &cut);
    check(rc == SPK_ERR_CANCELLED && cut.fired && !cut.wrong_thread && !interrupted.data &&
          !interrupted.width && !interrupted.height, "cancel on owner, publish nothing");
    render(retry);
    check(compare(noisy, retry) == 0, "retry preserves seeded grain and glare");
    p.output_cctf_encoding = 0;
    Output linear;
    check(render(linear).deferred == 0, "true linear output retains the existing fallback");
    spk_set_band_render_limits(0, 0);
}
} // namespace

int main(int argc, char** argv) {
    if (argc < 2) return 2;
    camera(argv[1]);
    spk_engine* engine = nullptr;
    check(spk_engine_create(argv[1], &engine) == SPK_OK, "engine open");
    // Flat sky, clipped lamps on black, alternating high-contrast detail.
    constexpr int w = 768, h = 576;
    std::vector<float> pixels(w * h * 3);
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const int dx = x - w * 5 / 8, dy = y - h / 2;
            const float v = x < w / 3 ? .18f : x >= w * 4 / 5 ? ((x + y) & 1 ? .9f : .01f)
                          : dx * dx + dy * dy < 30 * 30 ? 1.0f : .001f;
            for (int c = 0; c < 3; ++c) pixels[(y * w + x) * 3 + c] = v;
        }
    }
    edge(engine, {pixels.data(), w, h, SPK_CS_PROPHOTO}, "120_645");
    edge(engine, {pixels.data(), h, w, SPK_CS_PROPHOTO}, "135");
    spk_engine_destroy(engine);
    std::puts("test_edge_fast: ALL OK");
}

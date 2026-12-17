// Physical-gate Fast print regressions. SPDX-License-Identifier: GPL-3.0-or-later
#include "spektra.h"
#include "kernels/gaussian.h"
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

// Exercise every remainder, signed weights, odd row starts and the same
// 6K stride as the photo sweep. Compare to the independent scalar IIR, not
// another call to the packed code. Feedback is double, intermediate storage
// and the final multiply-add may round differently.
void back_reflection_lobes() {
    constexpr float sentinel = 36.75f;
    double peak = 0;
    for (int width : {1, 2, 3, 4, 5, 6, 7, 8, 255, 256, 259, 5856}) {
        for (int height : {1, 3, 4, 5, 6, 7, 16}) {
            const size_t n = size_t(width) * height;
            std::vector<float> source(n + 2, sentinel);
            for (size_t i = 0; i < n; ++i)
                source[i + 1] = i % 103 == 9 ? 9.0f : float(int(i * 197 % 503) - 20) / 321.f;
            const auto original = source;
            for (float sigma : {3.f, 6.77f, 183.81f, 500.f}) {
                const double weight = sigma < 10.f ? .037 : -.194;
                std::vector<float> reference = source;
                spk::gaussian_blur_plane(reference.data() + 1, width, height, sigma);
                std::vector<float> out(n + 2, .15f), work(n + 2, sentinel);
                spk::fast::yvv_add(source.data() + 1, out.data() + 1, work.data() + 1,
                                   width, height, sigma, weight);
                check(work.front() == sentinel && work.back() == sentinel &&
                      out.front() == .15f && out.back() == .15f && source == original,
                      "back-reflection additive plane bounds");
                for (size_t i = 1; i <= n; ++i) {
                    const double expected = .15f + weight * reference[i];
                    check(std::isfinite(out[i]), "finite back-reflection");
                    peak = std::max(peak, std::abs(expected - out[i]));
                }
            }
        }
    }
    std::printf("YvV additive vs independent IIR: peak %.9g\n", peak);
    check(peak < 1.e-5, "back-reflection feedback and transpose");
}

// The Android ISA check links just the real convolution kernels, without
// a package, storage, JNI, or the much larger end-to-end print fixture.
#ifdef SPK_HALO_FEEDBACK_ONLY
}  // namespace

int main() {
    back_reflection_lobes();
    return 0;
}
#else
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

// A high-resolution virtual negative in a slim column keeps the working set
// small. Source pixels are 5.97 μm apart => the +4 EV feather grid has a
// five-row cadence. Two different band budgets can't both land on that grid.
// Exercise both entry points; compare each to its own one-piece Exact output.
void exact_headroom(spk_engine* engine) {
    constexpr int w = 72, h = 3631;
    std::vector<float> pixels(w * h * 3);
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const int a = (x * 3 + y * 11) % 73;
            const float gain = a < 22 ? 1.f : (a < 45 ? .64f : .033f);
            for (int c = 0; c < 3; ++c)
                pixels[(y * w + x) * 3 + c] = gain * (1.f - .021f * c);
        }
    }
    spk_image input{pixels.data(), w, h, SPK_CS_PROPHOTO};
    spk_params p{};
    spk_default_params(&p);
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    p.film_format_mm = .00597f * h;
    p.disable_buffer_memos = p.extended_dynamic_range = 1;
    p.fast_render = p.auto_exposure = p.grain_active = 0;
    p.glare_active = p.print_glare_active = 0;
    p.halation_active = 1;
    p.halation_headroom_ev = 4;
    p.gpu_export = SPK_GPU_EXPORT_OFF;
    p.allow_gpu_scan = 0;
    for (int direct : {0, 1}) {
        p.scan_film = direct;
        Output whole;
        spk_set_band_render_limits(0, 0);
        const auto before = spk_band_render_bands();
        check(spk_simulate(engine, &input, &p, &whole) == SPK_OK && whole.data, "whole Exact 800T");
        check(spk_band_render_bands() == before, "one-piece Exact reference");
        for (int budget : {3131, 3133}) {
            spk_set_band_render_limits(1, w * budget);
            Output split;
            const auto start = spk_band_render_bands();
            check(spk_simulate(engine, &input, &p, &split) == SPK_OK && split.data, "banded Exact 800T");
            const auto count = spk_band_render_bands() - start;
            check(count >= 3, "nontrivial Exact partition");
            const double peak = compare(whole, split);
            std::printf("Exact 800T direct=%d rows=%d bands=%llu peak=%.9g\n",
                        direct, budget, static_cast<unsigned long long>(count), peak);
            check(peak < 0.0005, "Exact headroom cells are anchored to source rows");
        }
    }
    spk_set_band_render_limits(0, 0);
}

// Frame after rotating and selecting a 1:1 gate on a portrait. Keep the
// brightest patch outside the crop, to catch metering or headroom mistakes.
void crop_rows(spk_engine* engine) {
    constexpr int width = 576, height = 768;
    std::vector<float> pixels(width * height * 3);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const int dx = x - 317, dy = y - 260;
            const float value = y < 38 ? 32.f : x < 92 ? .18f :
                dx * dx + dy * dy < 900 ? 1.f : x < 482 ? .001f : ((x + y) % 8) * .04f;
            for (int c = 0; c < 3; ++c) pixels[(y * width + x) * 3 + c] = value;
        }
    }
    spk_image in{pixels.data(), width, height, SPK_CS_PROPHOTO};
    spk_params p{};
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    spk_default_params(&p);
    p.disable_buffer_memos = p.fast_render = p.extended_dynamic_range = 1;
    p.glare_active = p.print_glare_active = p.allow_gpu_scan = 0;
    p.halation_active = 1;
    p.halation_headroom_ev = 4;
    p.halation_boost_ev = .6f;
    p.film_format_mm = 35;
    p.crop = 1;
    p.crop_center[0] = .5f;
    p.crop_center[1] = .4375f;
    p.crop_size[0] = p.crop_size[1] = .75f;
    auto render = [&](Output& out) {
        check(spk_simulate(engine, &in, &p, &out) == SPK_OK && out.data, "crop simulate");
        return spk::stage_timing_snapshot().edge;
    };
    for (int grain : {0, 1}) {
        p.grain_active = grain;
        p.gpu_export = grain ? SPK_GPU_EXPORT_FAST_NOISE : SPK_GPU_EXPORT_OFF;
        Output whole, narrow, shared;
        if (!grain) {
            spk_set_band_render_limits(0, 0);
            render(whole);
        }
        spk_set_band_render_limits(1, 166000);
        spk_set_whole_frame_pixel_limit(1);
        check(!render(narrow).shared, "small device refuses contiguous crop");
        spk_set_whole_frame_pixel_limit(0);
        const auto start = spk_band_render_bands();
        const auto work = render(shared);
        const auto count = spk_band_render_bands() - start;
        const double delta = grain ? 0. : compare(whole, shared);
        const double legacy = compare(narrow, shared);
        std::printf("Contiguous crop grain=%d shape %d x %d, bands=%llu shared=%d whole=%g narrow=%g\n",
                    grain, shared.width, shared.height, static_cast<unsigned long long>(count),
                    int(work.shared), delta, legacy);
        check(shared.width == width && shared.height == width, "1:1 row geometry");
        check(count >= 4 && work.shared == 1, "one exposure on complete rows");
        check(delta < .002 && legacy < .002, "cropped Fast parity");
    }
    // A very bright strip remains outside the cut. Test an interior crop
    // then a bottom/right-aligned crop ending at the last input sample.
    // An odd pitch also exercises mid-row parallel chunk boundaries.
    for (int y = 0; y < height; ++y)
        for (int x = 0; x < 10; ++x)
            pixels[(y * width + x) * 3] = 80.f;
    const auto input_copy = pixels;
    p.auto_exposure = 1;
    for (int grain : {0, 1}) {
        const int cut = grain ? 551 : 539;
        p.crop_size[0] = float(cut) / height;
        p.crop_size[1] = 575.f / height;
        p.crop_center[0] = grain ? .75f : .51f;
        p.crop_center[1] = grain ? .75f : .48f;
        p.grain_active = grain;
        p.gpu_export = grain ? SPK_GPU_EXPORT_FAST_NOISE : SPK_GPU_EXPORT_OFF;
        p.scene_latitude_active = grain;
        Output whole, narrow, shared;
        if (!grain) {
            spk_set_band_render_limits(0, 0);
            render(whole);
        }
        spk_set_band_render_limits(1, 166000);
        spk_set_whole_frame_pixel_limit(1);
        check(!render(narrow).shared, "column crop still honors the input memory cap");
        spk_set_whole_frame_pixel_limit(0);
        const auto start = spk_band_render_bands();
        const auto work = render(shared);
        const auto count = spk_band_render_bands() - start;
        const double delta = grain ? 0. : compare(whole, shared);
        const double legacy = compare(narrow, shared);
        std::printf("Strided crop grain=%d shape %d x %d, bands=%llu shared=%d whole=%g narrow=%g\n",
                    grain, shared.width, shared.height, static_cast<unsigned long long>(count),
                    int(work.shared), delta, legacy);
        check(shared.width == cut && shared.height == 575, "off-axis crop geometry");
        check(count >= 4 && work.shared == 1, "one exposure on selected columns");
        check(delta < .002 && legacy < .002, "strided crop Fast parity");
        check(input_copy == pixels, "crop never overwrites its source");
    }
    spk_set_band_render_limits(0, 0);
}

// Without a physical gate, a +4 EV print still needs the real 800T PSF.
// Only exposure is shared, not the output. Compare the old low-cap pass,
// the whole-frame reference and a retry after cancellation.
void plain_print(spk_engine* engine, const spk_image& in) {
    spk_params p{};
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    spk_default_params(&p);
    p.disable_buffer_memos = p.fast_render = p.extended_dynamic_range = 1;
    p.gpu_export = SPK_GPU_EXPORT_OFF;
    p.allow_gpu_scan = 0;
    p.grain_active = p.glare_active = p.print_glare_active = 0;
    p.halation_active = 1;
    p.halation_headroom_ev = 4;
    p.film_format_mm = 35;
    auto render = [&](Output& out) {
        check(spk_simulate(engine, &in, &p, &out) == SPK_OK && out.data, "plain simulate");
        return spk::stage_timing_snapshot().edge;
    };
    for (const float boost : {0.f, .6f}) {
        p.halation_boost_ev = boost;
        Output whole, narrow, shared;
        spk_set_band_render_limits(0, 0);
        render(whole);
        spk_set_band_render_limits(1, 220000);
        spk_set_whole_frame_pixel_limit(1);
        check(!render(narrow).shared, "low memory disables shared exposure");
        spk_set_whole_frame_pixel_limit(0);
        const auto start = spk_band_render_bands();
        const auto work = render(shared);
        const auto count = spk_band_render_bands() - start;
        const double delta = compare(whole, shared);
        const double legacy = compare(narrow, shared);
        std::printf("plain %.1f boost, bands=%llu shared=%d, whole=%g narrow=%g\n",
                    boost, static_cast<unsigned long long>(count), int(work.shared), delta, legacy);
        check(count >= 2 && work.shared == 1, "one plain headroom exposure");
        check(delta < .002 && legacy < .002, "plain Fast parity");
        if (boost == 0) continue;
        Output interrupted, retry;
        auto before = spk_band_render_bands();
        const auto rc = spk_simulate_cancellable(engine, &in, &p, &interrupted, [](void* ctx) {
            return spk_band_render_bands() > *static_cast<decltype(before)*>(ctx) ? 1 : 0;
        }, &before);
        check(rc == SPK_ERR_CANCELLED && !interrupted.data && !interrupted.width && !interrupted.height,
              "no deferred tail published on cancellation");
        render(retry);
        check(compare(shared, retry) == 0, "plain shared retry");
    }
    spk_set_band_render_limits(0, 0);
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
    back_reflection_lobes();
    camera(argv[1]);
    spk_engine* engine = nullptr;
    check(spk_engine_create(argv[1], &engine) == SPK_OK, "engine open");
    exact_headroom(engine);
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
    plain_print(engine, {pixels.data(), w, h, SPK_CS_PROPHOTO});
    crop_rows(engine);
    edge(engine, {pixels.data(), w, h, SPK_CS_PROPHOTO}, "120_645");
    edge(engine, {pixels.data(), h, w, SPK_CS_PROPHOTO}, "135");
    spk_engine_destroy(engine);
    std::puts("test_edge_fast: ALL OK");
}
#endif  // SPK_HALO_FEEDBACK_ONLY

// SPDX-License-Identifier: GPL-3.0-only
// Offloading the spectral integrals must not silently skip the chosen input
// model, replace a viewing light, or clip before the selected gamut transform.
// Counts verify engagement on each route, not just once at driver startup.
#include "gpu/vulkan_compute.h"
#include "model/gamut_compression.h"
#include "runtime/stage_timer.h"
#include "spektra.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
using In = spk::InputGamutCompress;
using Out = spk::OutputGamutCompress;
using Frame = std::vector<float>;
constexpr int w = 71, chart_h = 53, h = chart_h + 2;
constexpr size_t samples = w * h * 3;

void require(bool ok, const char* message) {
    if (!ok) throw std::runtime_error(message);
}

Frame chart() {
    // Banded green–yellow sweeps, possible skin hues, and a neutral ladder
    // in the native linear ProPhoto input. Not a physical reference chart.
    Frame rgb(samples);
    for (int y = 0; y < h; ++y) {
        const float lum = .03f + .85f * y / (chart_h - 1);
        for (int x = 0; x < w; ++x) {
            const float t = float(x) / (w - 1);
            float* p = rgb.data() + (y * w + x) * 3;
            if (y >= chart_h) {
                // The original 53-row exercise stops at Y=.88. Quartz
                // intentionally changes the slide's *clear end*, which is
                // outside that input range. Keep all original samples and
                // append a 0..+8 EV neutral bracket and a warm highlight.
                const float v = .18f * std::exp2(8.f * t);
                p[0] = v;
                p[1] = y == chart_h ? v : .79f * v;
                p[2] = y == chart_h ? v : .55f * v;
            } else if (x % 11 == 0) {
                p[0] = p[1] = p[2] = lum;
            } else if (y % 5 == 0) {
                p[0] = lum;
                p[1] = lum * (.4f + .38f * t);
                p[2] = lum * (.28f + .32f * t);
            } else {
                p[0] = lum * (.15f + t);
                p[1] = lum;
                p[2] = lum * (.02f + .5f * (1.f - t));
            }
        }
    }
    return rgb;
}

Frame render(spk_engine* engine, Frame& input, spk_params p, bool preview, bool device) {
    spk_image in{input.data(), w, h, SPK_CS_PROPHOTO};
    spk_image out{};
    p.gpu_export = !preview && device ? SPK_GPU_EXPORT_FAST_NOISE : SPK_GPU_EXPORT_OFF;
    p.gpu_preview = preview && device;
    p.allow_gpu_scan = 0;  // The public entry points own this internal latch.
    const auto scans = spk_gpu_scan_frames(), prints = spk_gpu_print_frames();
    const auto rc = preview ? spk_simulate_preview(engine, &in, &p, &out)
                            : spk_simulate(engine, &in, &p, &out);
    std::unique_ptr<spk_image, decltype(&spk_image_free)> cleanup(&out, spk_image_free);
    if (rc != SPK_OK) throw std::runtime_error(spk_last_error_message());
    require(out.width == w && out.height == h && out.data, "unexpected output shape");
    const auto& film = spk::film_routes().completed;
    const bool used_print = spk_gpu_print_frames() > prints;
    const bool used_scan = spk_gpu_scan_frames() > scans;
    // These small pointwise Fast frames fuse density -> XYZ in the CPU
    // print LUT. Do not label them all-GPU; the negative still has to
    // exercise Vulkan. Exact must actually run both spectral integrals.
    // Direct slides skip printing entirely, including the fused Fast print
    // LUT. They should still exercise the spectral scan on all three legs.
    const bool use_print = device && !p.fast_render && !p.scan_film;
    const bool use_scan = device && (!p.fast_render || p.scan_film);
    if (device)
        std::printf("  film_gpu=%u/%u print_gpu=%d scan_gpu=%d\n",
                    film.gpu_engaged, film.gpu_calls, used_print, used_scan);
    require((film.gpu_engaged > 0) == device, "unexpected film backend");
    require(used_print == use_print, "unexpected print backend");
    require(used_scan == use_scan, "unexpected scan backend");
    Frame result(out.data, out.data + samples);
    for (float f : result)
        require(std::isfinite(f) && f >= 0.f && f <= 1.f, "invalid encoded pixel");
    return result;
}

double peak(const Frame& a, const Frame& b) {
    require(a.size() == samples && b.size() == samples, "incomplete colour response");
    double d = 0;
    for (size_t i = 0; i < samples; ++i) d = std::max(d, std::abs(double(a[i]) - b[i]));
    return d;
}

void compare(spk_engine* engine, Frame& input, bool fast, bool preview) {
    enum class Paper { Normal, Ultra, UltraEdr, Lumen, LumenEdr };
    struct Route {
        const char* film;
        const char* print;
        In in;
        Out out;
        bool direct = false;
        const char* sibling_of = nullptr;
        Paper paper = Paper::Normal;
    };
    const Route paths[] = {
        {"cinestill_800t", "kodak_2383", In::kCat16Xy, Out::kOklch},
        {"cinestill_800t", "kodak_2383", In::kStockObserver, Out::kOklch},
        {"cinestill_800t", "kodak_2383", In::kCat16Xy, Out::kCam16ucs},
        {"cinestill_800t", "fujifilm_crystal_archive_typeii", In::kCat16Xy, Out::kOklch},
        {"lab_altitude_d", "lab_carbon_print", In::kStockObserver, Out::kOklch},
        {"lab_nocturne_t", "kodak_2383", In::kCat16Xy, Out::kCam16ucs},
        // Same negative. Switch the emulsion and EDR separately *within*
        // one warm engine to catch aliases in the pack, LUT or scan cache.
        {"kodak_portra_400", "kodak_ultra_endura", In::kCat16Xy, Out::kOklch, false, nullptr, Paper::Ultra},
        {"kodak_portra_400", "kodak_ultra_endura", In::kCat16Xy, Out::kOklch, false, nullptr, Paper::UltraEdr},
        {"kodak_portra_400", "lab_lumen_40", In::kCat16Xy, Out::kOklch, false, nullptr, Paper::Lumen},
        {"kodak_portra_400", "lab_lumen_40", In::kCat16Xy, Out::kOklch, false, nullptr, Paper::LumenEdr},
        {"kodak_kodachrome_64", "kodak_supra_endura", In::kStockObserver, Out::kOklch, true},
        {"lab_prism_64", "kodak_supra_endura", In::kStockObserver, Out::kOklch, true, "kodak_kodachrome_64"},
        {"kodak_kodachrome_25", "kodak_supra_endura", In::kStockObserver, Out::kOklch, true},
        {"lab_quartz_25", "kodak_supra_endura", In::kStockObserver, Out::kOklch, true, "kodak_kodachrome_25"},
    };
    Frame reference, slide, slide_cpu, ultra, ultra_edr, lumen;
    std::string parent;
    for (const auto& r : paths) {
        spk_params p{};
        spk_default_params(&p);
        p.film_profile = r.film;
        p.print_profile = r.print;
        p.scan_film = r.direct;
        p.auto_exposure = p.input_cctf_decoding = 0;
        p.output_color_space = SPK_CS_SRGB;
        p.output_cctf_encoding = 1;
        p.extended_dynamic_range = !r.direct && r.paper != Paper::Ultra && r.paper != Paper::Lumen;
        p.input_gamut_compress = int(r.in);
        p.output_gamut_compress = int(r.out);
        p.grain_active = p.glare_active = p.print_glare_active = p.halation_active = 0;
        p.lens_blur_um = p.scanner_lens_blur = p.enlarger_lens_blur = 0;
        p.dir_diffusion_size_um = p.dir_diffusion_tail_um = p.dir_diffusion_tail_weight = 0;
        p.scanner_unsharp[0] = p.scanner_unsharp[1] = 0;
        p.fast_render = fast;
        p.preview_max_size = w;
        p.disable_buffer_memos = 1;
        std::printf("%s/%s in=%d out=%d fast=%d preview=%d edr=%d\n",
                    r.film, r.direct ? "direct" : r.print, int(r.in), int(r.out), int(fast), int(preview), int(p.extended_dynamic_range));
        const auto cpu = render(engine, input, p, preview, false);
        const auto gpu = render(engine, input, p, preview, true);
        const auto warm = render(engine, input, p, preview, true);
        const double delta = peak(cpu, gpu);
        double mae = 0;
        for (size_t i = 0; i < samples; ++i) mae += std::abs(double(cpu[i]) - gpu[i]);
        mae /= samples;
        std::printf("engaged=1 peak=%.8f mean=%.8f\n", delta, mae);
        require(peak(gpu, warm) == 0, "unstable repeated GPU render");
        // LUT differences in a preview are real even with no stochastic stages.
        // Never accept bands larger than one 8-bit code or a systematic drift.
        require(delta <= 1. / 255 && mae <= .05 / 255, "GPU print colour drift");
        switch (r.paper) {
            case Paper::Ultra: ultra = gpu; break;
            case Paper::UltraEdr:
                require(peak(ultra, gpu) > 1. / 255, "ignored Ultra print shoulder");
                ultra_edr = gpu;
                break;
            case Paper::Lumen:
                require(peak(ultra, gpu) > 1. / 255, "ignored print change without EDR");
                lumen = gpu;
                break;
            case Paper::LumenEdr:
                require(peak(lumen, gpu) > 1. / 255, "ignored Lumen print shoulder");
                require(peak(ultra_edr, gpu) > 1. / 255, "ignored print change with EDR");
                break;
            case Paper::Normal: break;
        }
        if (r.sibling_of) {
            require(r.direct && parent == r.sibling_of, "missing reference slide for this sibling");
            const double change = peak(slide, gpu);
            // A drift gate alone cannot tell an ignored sibling from a
            // small effect in both implementations. Prove the change on
            // CPU too; compare directed deltas on the original domain and
            // on the appended bracket separately.
            const double expected = peak(slide_cpu, cpu);
            double residual = 0., before = 0., shoulder = 0.;
            for (size_t i = 0; i < samples; ++i) {
                const double observed = double(gpu[i]) - slide[i];
                const double target = double(cpu[i]) - slide_cpu[i];
                residual = std::max(residual, std::abs(observed - target));
                double& area = i < chart_h * w * 3 ? before : shoulder;
                area = std::max(area, std::abs(observed));
            }
            std::printf("  cpu=%.8f chart=%.8f bracket=%.8f delta_error=%.8f\n",
                        expected, before, shoulder, residual);
            require(expected > 1. / 255, "fixture misses the slide response");
            require(residual <= 1. / 255, "slide response differs from CPU");
            std::printf("  sibling=%s peak_change=%.8f\n", r.film, change);
            require(change > 1. / 255, "ignored modified slide spectral response");
            parent.clear();
        } else if (r.direct) {
            require(parent.empty(), "reference slide was never compared");
            parent = r.film;
            slide = gpu;
            slide_cpu = cpu;
        }
        if (reference.empty()) reference = gpu;
        else require(peak(reference, gpu) > 1. / 255, "ignored colour intent or profile");
    }
    require(parent.empty(), "last slide was never compared");
}
}  // namespace

int main(int argc, char** argv) try {
    require(argc == 2, "expected the spektra asset directory");
    require(spk::gpu::available(), "no Vulkan compute device");
    spk_engine* raw = nullptr;
    require(spk_engine_create(argv[1], &raw) == SPK_OK && raw, "engine creation failed");
    std::unique_ptr<spk_engine, decltype(&spk_engine_destroy)> engine(raw, spk_engine_destroy);
    auto input = chart();
    compare(raw, input, false, false);
    compare(raw, input, true, false);
    compare(raw, input, true, true);
    std::puts("test_colour_print_gpu: ALL OK");
    return 0;
} catch (const std::exception& error) {
    std::fprintf(stderr, "FAIL: %s\n", error.what());
    return 1;
}

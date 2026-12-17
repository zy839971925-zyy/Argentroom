/*
 * Argentroom for Android — Fast CPU row-footprint gate. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Compiled like test_fast_route.cpp. Argument: Spektra asset directory.
 * Compare against the same operators on the FULL CONTEXT, not a similarly
 * cropped reference. Include ragged pyramids, real boundaries and mixed grain.
 */
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "spektra.h"
#include "kernels/fast_blur.h"
#include "kernels/exponential_filter.h"
#include "model/fast_grain.h"
#include "runtime/stages/filming.h"

namespace {

std::vector<float> ramp(int count) {
    std::vector<float> out(static_cast<size_t>(count));
    unsigned s = 17;
    for (float& v : out) {
        s = 1664525u * s + 1013904223u;
        v = static_cast<float>(s >> 16) / 16384.0f - 2.75f;
    }
    return out;
}

bool same(const float* a, const float* b, int count) {
    for (int i = 0; i < count; ++i) {
        if (!std::isfinite(a[i]) || std::memcmp(a + i, b + i, sizeof(float)) != 0) {
            std::fprintf(stderr, "mismatch at %d: %.9g vs %.9g\n", i, a[i], b[i]);
            return false;
        }
    }
    return true;
}

constexpr int width = 167, height = 643;
constexpr int ranges[][2] = {{0, 7}, {45, 119}, {103, 104}, {213, 397},
                             {231, 520}, {height - 5, height}};

bool pyramid() {
    using namespace spk::fast;
    const auto src = ramp(width * height);
    std::vector<float> ref(src.size()), got(src.size());
    int trimmed = 0;
    for (const double scale : {0.0, 0.23, 2.91, 4.0, 4.17, 8.5, 17.1, 33.4, 110.0}) {
        GaussTerm t[] = {{scale, 0.81}, {0.3 * scale, -0.01}, {1.3, 0.13}, {91.0, 0.0}};
        fast_multi_gauss_plane(src.data(), width, height, 0.07f, t, 4, ref.data());
        for (const auto& r : ranges) {
            int a = r[0], b = r[1];
            fast_multi_gauss_rows(width, height, t, 4, a, b);
            if (a < 0 || a > r[0] || b < r[1] || b > height) return false;
            trimmed += b - a < height;
            fast_multi_gauss_plane(src.data() + a * width, width, b - a, 0.07f,
                                   t, 4, got.data());
            if (!same(ref.data() + r[0] * width, got.data() + (r[0] - a) * width,
                      (r[1] - r[0]) * width)) {
                std::fprintf(stderr, "pyramid sigma=%g request=[%d,%d) used=[%d,%d)\n",
                             scale, r[0], r[1], a, b);
                return false;
            }
        }
    }
    std::printf("pyramid: %d trimmed comparisons; all context checks passed\n", trimmed);
    return trimmed > 24;
}

// Inhibition crosses the frame boundary on the negative. The reference
// switches from reflected FIR to recursive filtering at sigma=3. A reflected
// Gaussian at sigma=3.1 looks plausible in the interior but changes the last
// few rows, which a signed unsharp edge and the EDR toe can amplify.
bool dir_boundary() {
    using namespace spk::fast;
    const auto src = ramp(width * height);
    std::vector<float> fitted(src.size()), trimmed(src.size()), old(src.size());
    for (double sigma : {2.999, 3., 3.25, 4.05, 4.25, 7.9, 12., 25., 65.}) {
        const GaussTerm term{sigma, 1.};
        fast_dir_gauss_plane(src.data(), width, height, 0, &term, 1, fitted.data());
        fast_multi_gauss_plane(src.data(), width, height, 0, &term, 1, old.data());
        if (sigma < 3 && !same(fitted.data(), old.data(), width * height)) return false;
        if (sigma >= 3 && sigma < 4.1) {
            std::vector<double> exact(src.begin(), src.end());
            spk::gaussian_blur_plane_d(exact.data(), width, height, sigma);
            double prior = 0, after = 0, worst = 0;
            for (size_t i = 0; i < exact.size(); ++i) {
                const double a = exact[i] - old[i], b = exact[i] - fitted[i];
                prior += a*a;
                after += b*b;
                worst = std::max(worst, std::abs(b));
            }
            if (!(after < .01 * prior && worst < .005)) {
                std::fprintf(stderr, "DIR sigma=%g old=%g new=%g max=%g\n", sigma, prior, after, worst);
                return false;
            }
        }
        for (const auto& range : ranges) {
            int lo = range[0], hi = range[1];
            fast_dir_gauss_rows(width, height, &term, 1, lo, hi);
            fast_dir_gauss_plane(src.data() + lo*width, width, hi - lo, 0, &term, 1, trimmed.data());
            if (!same(fitted.data() + range[0]*width, trimmed.data() + (range[0]-lo)*width,
                      (range[1]-range[0])*width)) return false;
        }
    }
    // Degenerate axes exercise overlapping near and far boundaries.
    for (int w : {1, 2, 11, 35}) for (int h : {1, 3, 17, 40}) {
        const GaussTerm terms[] = {{3., .25}, {3.7, .25}, {5.1, .5}};
        std::vector<float> flat(static_cast<size_t>(w)*h, .75f);
        fast_dir_gauss_plane(flat.data(), w, h, 0, terms, 3, fitted.data());
        for (size_t i = 0; i < flat.size(); ++i)
            if (!(std::abs(fitted[i] - flat[i]) < 2.e-6)) return false;
    }
    std::puts("DIR edge response, DC and finite band support passed");
    return true;
}

bool film_window(const std::string& root) {
    const auto film = spk::load_profile_file(root + "/profiles/cinestill_800t.json");
    const auto raw = ramp(width * height * 3);
    std::vector<float> ref(raw.size()), got(raw.size());
    int cases = 0;
    for (const double blur : {-1.0, 0.0, 0.68, 2.75, 3.99, 4.25, 0.77}) {
        auto p = spk::digest_filming_params(film.is_negative(), true, "cinestill_800t");
        p.pixel_size_um = 7.8;
        p.dir_couplers.fast = true;
        p.dir_couplers.diffusion_tail_um = 37;
        if (blur >= 0.0) {
            spk::digest_grain_params(p);
            p.grain.fast_model = true;
            p.grain.blur = blur;
            p.grain.seed_offset = 139;
            p.grain.amount = blur == 0.77 ? 0.43 : 1.0;
        }
        spk::develop(raw.data(), width, height, film, p, ref.data());
        for (const auto& r : ranges) {
            p.grain.need_row_begin = r[0];
            p.grain.need_row_end = r[1];
            std::fill(got.begin(), got.end(), -1000.0f);
            spk::develop(raw.data(), width, height, film, p, got.data());
            const int off = r[0] * width * 3;
            if (!same(ref.data() + off, got.data() + off, (r[1] - r[0]) * width * 3)) {
                std::fprintf(stderr, "DIR/grain blur=%g request=[%d,%d)\n", blur, r[0], r[1]);
                return false;
            }
            if (blur < 0.0) {
                // Unused halo rows must not be written back at all. This also
                // catches regressions that silently inflate the live working
                // set while preserving every pixel of a narrow output crop.
                for (int y = 0; y < height; ++y) {
                    if (y >= r[0] && y < r[1]) continue;
                    for (int p = y * width * 3; p < (y + 1) * width * 3; ++p) {
                        if (got[p] != -1000.0f) {
                            std::fprintf(stderr, "Unneeded DIR write at row %d outside [%d,%d)\n", y, r[0], r[1]);
                            return false;
                        }
                    }
                }
            }
            ++cases;
        }
    }
    std::printf("DIR/grain: %d windows match full-context counter noise and contrast\n", cases);
    return true;
}

// Cancel on the actual last band, not a poll ordinal: worker scheduling
// can change the number of owner polls without changing the render at all.
bool final_band(const std::string& root) {
    constexpr int w = 47, h = 2437;
    spk_engine* raw = nullptr;
    if (spk_engine_create(root.c_str(), &raw) != SPK_OK || !raw) return false;
    std::unique_ptr<spk_engine, decltype(&spk_engine_destroy)> engine(raw, spk_engine_destroy);
    auto input = ramp(w * h * 3);
    for (float& x : input) x = .01f + .4f * std::abs(x);
    spk_image image{input.data(), w, h, SPK_CS_PROPHOTO};
    spk_params p{};
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    spk_default_params(&p);
    p.fast_render = 1;
    p.gpu_export = SPK_GPU_EXPORT_OFF;
    p.disable_buffer_memos = 1;
    p.halation_boost_ev = .6f;
    struct Result {
        spk_image frame{};
        ~Result() { spk_image_free(&frame); }
    } first, cancelled, retry;
    struct Limits {
        ~Limits() { spk_set_band_render_limits(0, 0); }
    } reset;
    spk_set_band_render_limits(1, w * h / 2);
    struct Cut {
        std::thread::id owner = std::this_thread::get_id();
        std::atomic<bool> wrong{false};
        uint64_t base = spk_band_render_bands(), after = 0;
        bool fired = false;
    } cut;
    auto check = [](void* ctx) -> int {
        auto& c = *static_cast<Cut*>(ctx);
        if (c.owner != std::this_thread::get_id()) {
            c.wrong = true;
            return 1;
        }
        if (!c.after || spk_band_render_bands() - c.base < c.after) return 0;
        c.fired = true;
        return 1;
    };
    auto run = [&](Result& r) {
        return spk_simulate_cancellable(raw, &image, &p, &r.frame, check, &cut);
    };
    if (run(first) != SPK_OK || !first.frame.data ||
        first.frame.width != w || first.frame.height != h) return false;
    cut.after = spk_band_render_bands() - cut.base;
    if (cut.after < 2) return false;
    cut.base = spk_band_render_bands();
    const auto rc = run(cancelled);
    if (rc != SPK_ERR_CANCELLED || !cut.fired || cancelled.frame.data ||
        cancelled.frame.width || cancelled.frame.height ||
        spk_band_render_bands() - cut.base != cut.after) {
        std::fprintf(stderr, "Final band did not cancel: status %d, fired %d\n",
                     static_cast<int>(rc), static_cast<int>(cut.fired));
        return false;
    }
    cut.after = 0;
    if (run(retry) != SPK_OK || cut.wrong || !retry.frame.data ||
        retry.frame.width != w || retry.frame.height != h ||
        !same(first.frame.data, retry.frame.data, w * h * 3)) return false;
    std::puts("final band: cancelled before publication; retry matched");
    return true;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    return dir_boundary() && final_band(argv[1]) && pyramid() && film_window(argv[1]) ? 0 : 1;
}

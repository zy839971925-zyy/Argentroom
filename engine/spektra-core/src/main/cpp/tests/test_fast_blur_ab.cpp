/*
 * Argentroom — Linux host differential and microbenchmark for Fast blur.
 * GPLv3. Film modeling powered by spektrafilm (GPLv3).
 *
 * From engine/spektra-core/src/main/cpp, compile the old translation unit
 * under alternate symbol names with EXACTLY the same flags as the new one.
 * This intentionally stays out of CTest: it needs the R6 Git object.
 *
 *   d=$(mktemp -d)
 *   git show 16df9f88e6df099783ce4d12d3ab00b1cf73602d:engine/spektra-core/src/main/cpp/kernels/fast_blur.cpp > "$d/ref.cpp"
 *   flags="-pthread -std=c++17 -O3 -ffast-math -fno-finite-math-only -I."
 *   g++ $flags -Dfast_multi_gauss_plane=reference_multi_gauss_plane -Dfast_gauss_plane=reference_gauss_plane -Dfast_gauss_interleaved=reference_gauss_interleaved -c "$d/ref.cpp" -o "$d/ref.o"
 *   g++ $flags kernels/fast_blur.cpp kernels/parallel.cpp tests/test_fast_blur_ab.cpp "$d/ref.o" -o "$d/ab"
 *   SPK_NUM_THREADS=4 "$d/ab"
 *   SPK_NUM_THREADS=4 "$d/ab" bench
 *   SPK_NUM_THREADS=4 "$d/ab" baseline 6k
 *   SPK_NUM_THREADS=4 "$d/ab" candidate 6k
 *
 * bench = alternating-order pairs, byte comparison every pair.
 * baseline/candidate = separate processes for peak RSS (4k or 6k).
 * This times ONE synthetic plane, NOT an Android export.
 */
#include "kernels/fast_blur.h"
#include "model/halation_psf.h"

#include <sys/resource.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <utility>
#include <vector>

namespace spk::fast {
void reference_multi_gauss_plane(const float*, int, int, float, const GaussTerm*, int, float*);
}  // namespace spk::fast

namespace {
using namespace spk::fast;
using Terms = std::vector<GaussTerm>;
using Clock = std::chrono::steady_clock;
enum class Mode { Verify, Bench, Baseline, Candidate };

Terms mix(int shape, int width) {
    switch (shape) {
        case 0: return {{0.65, 1.0}};  // final grain blur
        case 1: return {{0, 2.0}, {0.5, -1.2}, {0.13, 0.77}, {1.3, 1.2}, {3.99, 0.024}};
        case 2: return {{5.7, 0.6}, {8.33, 0.3}, {4.3, 0.035}, {24.0, 0.1},
                        {85.76, 0.93}, {18.1, -0.15}, {11, -0.27}};
        case 3: return {{0.1, 0.0}, {4.25, 0.0}};
        case 4: return {{120.2, -0.5}, {105.1, 1.127}};  // empty intermediate levels
        case 5: return {};
        case 6: return {{0.3, 0.85}, {3.5, 0.15}, {7.5, -0.1}, {15, 0.1}};
        default: break;
    }
    // Representative CineStill-like red-channel mixture: scattered light,
    // plus scatter convolved with the four signed back-reflection lobes.
    const double k = width / 35000.0;
    const Terms scatter = {{2.2*k, 0.8}, {9.3*k*0.536, 0.03266},
                           {9.3*k*1.5236, 0.12992}, {9.3*k*2.7684, 0.03740}};
    Terms terms = scatter;
    for (int i = 0; i < spk::kBackReflectionComponents; ++i) {
        const double sd = 120 * k * spk::kBackReflectionSigmaOverBase[i][0];
        const double a = 0.3 * spk::kBackReflectionWeight[i][0];
        for (const auto& j : scatter)
            terms.push_back({std::sqrt(sd*sd + j.sigma*j.sigma), a * j.weight});
    }
    for (auto& term : terms) term.weight /= 1.3;
    return terms;
}

bool check(int w, int h, Mode mode) {
    const size_t n = static_cast<size_t>(w) * h;
    std::vector<float> src(n);
    uint32_t seed = 21385;
    for (auto& v : src) {
        seed = seed * 1664525u + 1013904223u;
        v = static_cast<int32_t>(seed) * (1.f / 2147483648.f);
    }
    src[0] = 0.f;
    src[n / 2] = -0.f;
    src[n - 1] = 100.f;
    std::vector<float> a(mode == Mode::Candidate ? 0 : n), b(mode == Mode::Baseline ? 0 : n);
    for (int shape = mode == Mode::Verify ? 0 : 7; shape <= 7; ++shape) {
        const auto terms = mix(shape, w);
        const float alpha = shape == 1 || shape == 2 ? 0.33f : 0.f;
        const auto run = [&](bool old) {
            const auto start = Clock::now();
            (old ? reference_multi_gauss_plane : fast_multi_gauss_plane)(
                src.data(), w, h, alpha, terms.data(), static_cast<int>(terms.size()),
                (old ? a : b).data());
            return std::chrono::duration<double, std::milli>(Clock::now() - start).count();
        };
        if (mode == Mode::Baseline || mode == Mode::Candidate) {
            const double ms = run(mode == Mode::Baseline);
            rusage usage{};
            if (getrusage(RUSAGE_SELF, &usage) != 0) return false;
            std::printf("%dx%d %s %.3f ms, peak RSS %ld KiB\n", w, h,
                        mode == Mode::Baseline ? "baseline" : "candidate", ms, usage.ru_maxrss);
            continue;
        }
        std::vector<double> before, after;
        for (int iter = 0; iter < (mode == Mode::Bench ? 7 : 1); ++iter) {
            const bool first_old = (iter % 2 == 0);
            const double first = run(first_old);
            const double second = run(!first_old);
            before.push_back(first_old ? first : second);
            after.push_back(first_old ? second : first);
            if (std::memcmp(a.data(), b.data(), n * sizeof(float)) != 0) {
                std::fprintf(stderr, "FAIL %dx%d shape=%d iteration=%d\n", w, h, shape, iter);
                return false;
            }
        }
        if (mode == Mode::Bench) {
            std::sort(before.begin(), before.end());
            std::sort(after.begin(), after.end());
            std::printf("%dx%d 7 pairs, median %.3f -> %.3f ms, byte-identical\n",
                        w, h, before[3], after[3]);
        }
    }
    return true;
}
}  // namespace

int main(int argc, char** argv) {
    if (argc == 1) {
        const std::pair<int, int> sizes[] = {
            {1, 1}, {1, 37}, {7, 11}, {32, 34}, {33, 65}, {65, 127}, {67, 128},
            {251, 189}, {768, 512}, {1023, 513}, {2049, 1537},
        };
        for (const auto& [w, h] : sizes) if (!check(w, h, Mode::Verify)) return 1;
        std::puts("Fast blur: 88 byte-identical cases");
        return 0;
    }
    if (argc == 2 && std::strcmp(argv[1], "bench") == 0)
        return check(4096, 3072, Mode::Bench) && check(6001, 4001, Mode::Bench) ? 0 : 1;
    if (argc == 3 && (!std::strcmp(argv[1], "baseline") || !std::strcmp(argv[1], "candidate"))) {
        const auto mode = !std::strcmp(argv[1], "baseline") ? Mode::Baseline : Mode::Candidate;
        if (!std::strcmp(argv[2], "4k")) return check(4096, 3072, mode) ? 0 : 1;
        if (!std::strcmp(argv[2], "6k")) return check(6001, 4001, mode) ? 0 : 1;
    }
    std::fprintf(stderr, "Usage: %s [bench | {baseline|candidate} {4k|6k}]\n", argv[0]);
    return 2;
}

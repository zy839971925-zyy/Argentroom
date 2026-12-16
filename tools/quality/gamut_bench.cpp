// Argentroom. GPL-3.0-only. Perceptual scanner microbenchmark, not an export timer.
// Compile against model/gamut_compression.cpp and kernels/parallel.cpp; see docs/FILM_LAB.md.
#include "model/gamut_compression.h"
#include "kernels/parallel.h"

#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <vector>

using Filter = void (*)(double*, int, int, double, double, double);
struct Job { const char* name; Filter filter; };

int main(int argc, char** argv) {
    int n = argc == 2 ? std::atoi(argv[1]) : 262144;
    if (n <= 0 || n > 25000000) return 2;
    const Job jobs[] = {
        {"oklch", spk::compress_rgb_oklch_chroma}, {"oklrab", spk::compress_rgb_oklrab_chroma},
        {"jzazbz", spk::compress_rgb_jzazbz_chroma}, {"cam16ucs", spk::compress_rgb_cam16ucs_chroma},
    };
    std::vector<double> input(static_cast<size_t>(n) * 3);
    uint32_t seed = 34781;
    for (double& c : input) {
        seed = seed * 1664525u + 1013904223u;
        c = static_cast<double>(seed >> 8) / 16777216.0 * 1.45 - 0.12;
    }
    std::printf("algorithm,pixels,workers,iteration,elapsed_ms,fnv1a64\n");
    for (const auto& job : jobs) {
        uint64_t expected = 0;
        for (int i = 0; i < 5; ++i) {
            auto out = input;
            const auto t = std::chrono::steady_clock::now();
            job.filter(out.data(), n, 0, 0., 1., 6.);
            const double dt = std::chrono::duration<double, std::milli>(
                std::chrono::steady_clock::now() - t).count();
            uint64_t hash = 14695981039346656037ULL;
            for (double v : out) {
                if (!std::isfinite(v)) return 3;
                uint64_t bits;
                std::memcpy(&bits, &v, sizeof bits);
                for (int k = 0; k < 8; ++k) {
                    hash ^= (bits >> (k * 8)) & 255;
                    hash *= 1099511628211ULL;
                }
            }
            if (i == 0) expected = hash;
            if (hash != expected) return 4;
            std::printf("%s,%d,%d,%d,%.6f,%016llx\n", job.name, n, spk::parallel_num_threads(),
                        i, dt, static_cast<unsigned long long>(hash));
            std::fflush(stdout);
        }
    }
    return 0;
}

/*
 * Argentroom for Android -- stand-alone Fast band partition gate. GPLv3.
 * c++ -std=c++17 -O2 -I. tests/test_band_partition.cpp -o test_partition
 */
#include "runtime/band_partition.h"

#include <algorithm>
#include <climits>
#include <cstdio>
#include <cstdlib>

namespace {
int cases = 0;
int changed = 0;

void verify(int h, int core, int margin) {
    const auto edges = spk::edge_partition(h, core, margin);
    auto require = [&](bool condition, const char* reason) {
        if (!condition) {
            std::fprintf(stderr, "%s: h=%d core=%d m=%d new=%d\n",
                         reason, h, core, margin, edges.count);
            std::exit(1);
        }
    };
    ++cases;
    if (margin <= 0 || core < margin || int64_t{core} + 2LL * margin >= h) {
        require(!edges.count, "changed an ineligible plan");
        return;
    }
    const int old_count = 1 + (h - 1) / core;
    const int best = 1 + (h - 2 * margin - 1) / core;
    if (best == old_count) {
        require(!edges.count, "changed RNG layout without reducing bands");
        return;
    }
    ++changed;
    require(edges.count == best && best >= 2 && best < old_count, "count");
    int old_peak = 0;
    int64_t old_work = 0;
    for (int i = 0; i < old_count; ++i) {
        const int y0 = std::max(0, i * core - margin);
        const int y1 = static_cast<int>(std::min<int64_t>(h, int64_t{i + 1} * core + margin));
        old_work += y1 - y0;
        old_peak = std::max(old_peak, y1 - y0);
    }
    int64_t work = 0;
    int covered = 0;
    for (int i = 0; i < edges.count; ++i) {
        const int a = edges.boundary(i), b = edges.boundary(i + 1);
        require(a == covered && b > a && b <= h, "duplicate or missing row");
        const int y0 = i == 0 ? 0 : a - margin;
        const int y1 = i + 1 == edges.count ? h : b + margin;
        require(y0 >= 0 && y1 <= h, "lost context");
        require(y1 - y0 <= old_peak, "higher peak including both margins");
        require(y0 % edges.alignment == 0, "misaligned source origin");
        work += y1 - y0;
        covered = b;
    }
    require(covered == h && work < old_work && work == edges.rendered_rows(),
            "total rendered rows / progress weight");
}
}  // namespace

int main() {
    // Every possible end remainder for small odd and even plans, including
    // clipped last bands shorter than their halo and cores at the margin floor.
    for (int m = 1; m <= 48; ++m)
        for (int core = m; core <= 96; ++core)
            for (int h = 1; h <= 6 * core + 1; ++h) verify(h, core, m);
    for (int h : {3999, 4000, 4001, 4096, 6000, 6144, 8193}) {
        verify(h, 983, 983);   // 6K 800T, 35 mm
        verify(h, 1209, 444);  // 6K Portra, 35 mm
    }
    verify(INT_MAX, 900000000, 400000000);
    verify(INT_MAX, 100000, 99999);
    verify(INT_MAX, INT_MAX, INT_MAX);
    verify(1, 0, 0);
    verify(128, 4, 16);
    const auto night = spk::edge_partition(4000, 983, 983);
    if (night.count != 3 || night.rendered_rows() != 7932) return 1;
    std::printf("PASS %d partitions, %d compacted\n", cases, changed);
    return 0;
}

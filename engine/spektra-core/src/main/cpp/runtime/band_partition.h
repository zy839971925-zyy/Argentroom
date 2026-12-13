/*
 * Argentroom for Android -- Fast-only band partition. GPLv3.
 * Film modeling powered by spektrafilm.
 */
#ifndef SPK_RUNTIME_BAND_PARTITION_H
#define SPK_RUNTIME_BAND_PARTITION_H

#include <cstdint>

namespace spk {

// A conventional core has room for C rows plus M rows on each side.
// The first and last bands need only ONE such margin. Reclaim that M as
// extra core in each; no change to the convolution reach or frame size.
// A zero count means keep the original partition (including its RNG seeds).
struct EdgePartition {
    int count = 0;
    int height = 0;
    int margin = 0;
    int units = 0;
    int alignment = 1;

    // Balanced interior boundaries. With P=height-2*margin and
    // u_i=floor(i*units/count)*alignment (u_0=0, u_count=P), each source
    // window is [u_i, u_(i+1)+2*margin). Units are chosen so no window
    // exceeds C+2*M, even when P is odd or the final unit is partial.
    int boundary(int i) const {
        if (i <= 0) return 0;
        if (i >= count) return height;
        return margin + static_cast<int>((int64_t{i} * units / count) * alignment);
    }

    int64_t rendered_rows() const {
        return int64_t{height} + 2LL * margin * (count - 1);
    }
};

inline EdgePartition edge_partition(int h, int core, int margin) {
    // Only multi-band plans. core>=margin is also the old planner's floor.
    if (margin <= 0 || core < margin || int64_t{core} + 2LL * margin >= h) return {};
    const int payload = h - 2 * margin;
    const int old_count = 1 + (h - 1) / core;
    const int count = 1 + (payload - 1) / core;
    if (count >= old_count) return {};
    // Align source origins for the small dyadic blur pyramids where doing
    // so neither grows a band nor adds a pass.
    constexpr int kAlign = 16;
    const int blocks = 1 + (payload - 1) / kAlign;
    // A previous three-band layout can have a clipped middle band. In
    // that case its *actual* peak may be below C+2*M. Split exactly in
    // halves instead: ceil(h/2)+M <= h-C+M since h>2*C.
    const bool clipped = old_count == 3 && h < 2LL * core + margin;
    if (!clipped && int64_t{core / kAlign} * count >= blocks)
        return {count, h, margin, blocks, kAlign};
    return {count, h, margin, payload, 1};
}

}  // namespace spk

#endif  // SPK_RUNTIME_BAND_PARTITION_H

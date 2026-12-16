/*
 * Argentroom for Android -- Fast band exposure lifetime. GPLv3.
 */
#ifndef SPK_RUNTIME_BAND_CARRY_H
#define SPK_RUNTIME_BAND_CARRY_H

#include <algorithm>
#include <cstddef>
#include <cstring>
#include <vector>

namespace spk {

// A shared pass stores unconsumed exposure in the same frame as finished RGB.
// Commit only rows *before* the next exposure window. A balanced interior core
// can be shorter than the margin, so part of the previous RGB tail may have
// to survive another iteration. No exposure row is overwritten too early.
// 'rendered' has its own storage and begins at row y0; [first,last) is its
// output core. All indices are in full-frame rows. The caller has checked
// frame and band element counts, and owns both until publication.
inline bool commit_shared_core(float* frame, std::vector<float>& pending,
                               const float* rendered, std::size_t row, int y0, int first,
                               int last, int margin, bool final) {
    if (first < y0 || y0 < 0 || last <= first || margin < 0 ||
        pending.size() != std::size_t(first - y0) * row) return false;
    const int safe = final ? last : std::max(0, last - margin);
    if (safe < y0) return false;
    const std::size_t flush = std::size_t(std::min(first, safe) - y0) * row;
    const std::size_t keep = pending.size() - flush;
    if (flush)
        std::memcpy(frame + std::size_t(y0) * row, pending.data(), flush * sizeof(float));
    if (keep && flush)
        std::memmove(pending.data(), pending.data() + flush, keep * sizeof(float));
    pending.resize(keep);
    if (safe > first)
        std::memcpy(frame + std::size_t(first) * row, rendered + std::size_t(first - y0) * row,
                    std::size_t(safe - first) * row * sizeof(float));
    if (!final && safe < last) {
        // insert only new tail values; avoid zero-filling an entire margin.
        pending.insert(pending.end(), rendered + std::size_t(std::max(first, safe) - y0) * row,
                       rendered + std::size_t(last - y0) * row);
    }
    return true;
}

}  // namespace spk

#endif  // SPK_RUNTIME_BAND_CARRY_H

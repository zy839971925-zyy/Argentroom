// SPDX-License-Identifier: GPL-3.0-or-later
#ifndef SPK_SPECTRAL_DENSITY_PAIRS_H
#define SPK_SPECTRAL_DENSITY_PAIRS_H

#include "kernels/exp10.h"
#include <cstddef>
#include <vector>

namespace spk {

// Widen the immutable profile coefficients once per direct spectral stage
// rather than on every wavelength of every pixel. Keep the scalar lane
// expression and the integration order; this is not a new spectral model.
struct SpectralDensityPair {
    exp10_vd d0{}, d1{}, d2{}, base{};
};

inline std::vector<SpectralDensityPair> pack_spectral_density_pairs(
    const float* channel_density, const float* base_density, int samples) {
    std::vector<SpectralDensityPair> pairs(static_cast<std::size_t>(samples / kExp10Lanes));
    for (int l = 0; l + kExp10Lanes <= samples; l += kExp10Lanes) {
        auto& pair = pairs[l / kExp10Lanes];
        for (int q = 0; q < kExp10Lanes; ++q) {
            const float* cd = channel_density + static_cast<std::size_t>(l + q) * 3;
            pair.d0[q] = static_cast<double>(cd[0]);
            pair.d1[q] = static_cast<double>(cd[1]);
            pair.d2[q] = static_cast<double>(cd[2]);
            pair.base[q] = static_cast<double>(base_density[l + q]);
        }
    }
    return pairs;
}

} // namespace spk
#endif

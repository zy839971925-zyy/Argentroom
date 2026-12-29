// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DisplayPacking.h"
#include "model/color_output.h"
#include <array>

namespace ar_reference {
// Only for the 8-bit SDR original viewer. Never used for linear RAW storage,
// metering, spectral development, print, or the film output conversion.
class ByteEncoder {
    static constexpr int bins=16384;
    std::array<uint8_t,bins+3> endpoints{};
    static uint8_t exact(float x) noexcept {
        return ar_display::byte(spk::srgb_cctf_encode(x));
    }
public:
    ByteEncoder() noexcept {
        for(int i=0;i<bins+3;++i)
            endpoints[i]=exact(float(std::clamp(i-1,0,bins))/bins);
    }
    uint8_t operator()(float x) const noexcept {
        if(x>=0.f&&x<1.f){
            const int i=int(x*bins); // exact binary scaling
            // Quantized sRGB is monotone. Only reuse a constant byte when
            // even a guard bin on BOTH sides gives the same byte. Evaluate
            // transitions with the original platform math, no interpolation.
            if(endpoints[i]==endpoints[i+3])return endpoints[i];
        }
        return exact(x);
    }
};
}

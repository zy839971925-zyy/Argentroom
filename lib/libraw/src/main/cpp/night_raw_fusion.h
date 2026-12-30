// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "raw_decoder.h"
#include <array>
#include <vector>

namespace argentroom::night {
// Only for a sealed ordinary Bayer burst, validated by NightDngContract.
// Source and all scratch FDs remain owned exclusively by the caller. Output
// and input snapshot must be empty, unlinked regular O_RDWR files.
struct MosaicRequest {
    int width = 0, height = 0;
    std::array<int,4> cfa{};  // TIFF phase order R=0/G=1/B=2
};
DecodeResult unpackMosaicFromFd(int sourceFd, int outputFd,
                              const MosaicRequest&, const DecodeOptions&);
struct FusionRequest {
    MosaicRequest mosaic;
    std::array<float,4> black{};  // actual unrounded reference DNG black by phase
    float white = 0;
    std::array<float,3> slope{}, offset{}; // DNG NoiseProfile by CFA colour
    size_t reference = 0;
    int bandCells = 64;
    uint64_t admittedBytes = 0;
    const std::atomic<bool>* cancelFlag = nullptr;
    // Optional actual black by phase, in capture order. All other calibration
    // must match, and the reference entry must equal black above. An empty
    // vector preserves the existing equal-black algorithm exactly.
    std::vector<std::array<float,4>> frameBlack;
};
struct FusionResult {
    bool ok = false;
    std::string error;
    uint64_t supportedCells = 0, totalCells = 0;
    std::vector<std::array<int,2>> shiftCells;
};
// Input and output are raw little-endian uint16 codes (not demosaiced RGB).
// Requires the same frozen lens/exposure/ISO/calibration and exact physical
// geometry across frames, apart from bounded genuine per-frame black offsets.
// Does NOT support GainMap or other pixel opcodes.
FusionResult fuseMosaics(const std::vector<int>& sourceFds, int outputFd,
                         const FusionRequest&);
}

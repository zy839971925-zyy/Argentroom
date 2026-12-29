// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cstdint>
#include "ARToneCurve.h"
#include <functional>
#include <optional>
#include <string>

namespace ar::portable {
// Only changes explicitly made by the user. Do not serialize UI defaults.
struct Crop {
    bool enabled;
    double centerX, centerY; // upright axis fractions
    double sizeX, sizeY;     // fractions of the longer side
};
struct CustomWB { double kelvin, tint; };
struct Materials {
    std::string film,paper;
    std::optional<bool> nativePrintEDR = std::nullopt;
    int nativeRoute = 0;

};
struct FilmRebate { std::string format; double fog, leaks; }; // empty = off
struct EnlargerLens { double micrometers; int model; };
struct Changes {
    std::optional<double> filmEV, paperEV, highlights, shadows, whites, blacks;
    std::optional<double> halation, headroom;
    std::optional<bool> grain, autoExposure, printEDR;
    std::optional<int> outputRoute;
    int currentNativeRoute = 0;
    std::optional<bool> currentNativeEDR;
    std::optional<bool> diBlue;
    bool nativeGradeKnown=false;
    std::optional<double> saturation,vibrance,gamut;
    bool nativeCreativeWBKnown=false;
    std::optional<double> creativeTemperature,creativeTint;
    std::optional<CustomWB> customWB;  // DNG only
    std::optional<Crop> crop;
    std::optional<int> rotation;
    bool nativeToneKnown=false;
    std::optional<ARToneCurve> toneCurve;
    bool nativeDevelopmentKnown=false;
    std::optional<int> filmDevelopment,printDevelopment;
    bool nativeOpticsKnown=false;
    std::optional<EnlargerLens> enlargerLens;
    std::optional<int> printMidgray;
    std::optional<double> filmGamma,printGamma;
    std::optional<Materials> materials;
    std::optional<FilmRebate> frame;
};
// Pure exact-token manifest transformation; the caller separately verifies
// the original receipt and source. No IO, hashing, platform dependency or
// publication occurs here.
std::string editManifest(const std::string&,const Changes&);
struct Input {
    std::string file; // complete v1 package OR private original with verifiedManifest
    // Trusted SHA of the package including trailer. When verifiedManifest
    // is present, use the stored SHA of that manifest instead (existing
    // ForeignRecipeReceipt.sha256 / manifest.sha256). Never from user edits.
    std::string expectedSHA256;
    std::optional<std::string> verifiedManifest; // exact bytes retained at import
};
struct Receipt {
    std::string parentManifest; // exact source recipe, including unknown data
    std::string parentSHA256, sourceSHA256, packageSHA256, bodySHA256;
    uint64_t sourceBytes, packageBytes;
};
struct Policy {
    std::function<bool()> cancelled;
    uint64_t reserveBytes = 16u << 20; // extra free space to leave
};
// POSIX private regular files in trusted directories. Throws on invalid,
// unsupported, cancelled or failed transfers. The commit point is an
// exclusive link after re-reading staged bytes. Never edits the input.
Receipt derive(const Input&, const Changes&, const std::string& destination,
               const Policy& = {});
}

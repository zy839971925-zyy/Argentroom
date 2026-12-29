/*
 * Argentroom for Android — native engine: Fast route, fused print -> scan LUT.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Film modeling powered by spektrafilm (GPLv3). This file is an app-side
 * ACCELERATION of the existing chain, not a new model: on the Fast route
 * (spk_params.fast_render != 0) the per-pixel chain
 *
 *     film density cmy -> print_expose (81-band enlarger integral)
 *                      -> print_develop (paper density curves)
 *                      -> scan density -> XYZ (81-band viewing integral)
 *
 * has no spatial operation inside it, so it is a pure function of the three film
 * densities. It is sampled ONCE on an n^3 grid by calling the very same exact
 * stage functions (print_expose / print_develop / the scan integral) and then
 * evaluated per pixel by tetrahedral interpolation of log2(XYZ). Everything after
 * the XYZ integral (scanner b/w correction, viewing glare, XYZ->RGB, gamut
 * compression, lens blur, unsharp, CCTF, tone curve) still runs in scan().
 *
 * The Exact route never reaches this file.
 */
#ifndef SPK_RUNTIME_FAST_PRINT_LUT_H
#define SPK_RUNTIME_FAST_PRINT_LUT_H

#include <cstdint>
#include <memory>
#include <vector>

#include "profiles/profile.h"
#include "runtime/params.h"

namespace spk {
namespace fast {

struct Lut3 {
    int n = 0;                  // grid points per axis
    float lo[3] = {0, 0, 0};    // input domain per channel
    float hi[3] = {0, 0, 0};
    float scale[3] = {0, 0, 0}; // (n-1)/(hi-lo)
    std::vector<float> table;   // n^3 * 3, index ((i*n + j)*n + k)*3
};

// The chain is split where it is separable: two smooth, nearly log-linear 3D maps
// (enlarger integral, scan integral) around the paper's per-channel 1D density
// curves, which carry almost all of the chain's curvature. Each 3D map is
// tetrahedrally interpolated; the 1D curves are resampled densely (kCurveSamples).
struct PrintScanLut {
    Lut3 expose;                // film density -> print log10 raw (print_expose)
    int curve_n = 0;            // print_develop, per channel, uniform in log raw
    float curve_lo[3] = {0, 0, 0};
    float curve_scale[3] = {0, 0, 0};
    std::vector<float> curve;   // curve_n * 3, print density
    Lut3 scan;                  // print density -> log2 XYZ (scan integral)
};

constexpr int kCurveSamples = 4096;

// Default grid size of the fused LUT (measured: see docs/PERF_R6_REPORT.md).
constexpr int kPrintScanLutSize = 49;

// Builds (or fetches from a small process-wide memo) the fused LUT for this
// (film, paper, enlarger) state. `film_density_floor` is the grain density_min
// (the lowest film density grain can produce is -density_min).
std::shared_ptr<const PrintScanLut> print_scan_lut(const Profile& film, const Profile& print,
                                                   const PrintingParams& pparams,
                                                   const double film_density_floor[3],
                                                   int n = kPrintScanLutSize);

// xyz_out[p*3+c] = 2^interp(table) for p in [0, npix). Values outside the domain
// clamp to its faces. Thread-parallel, deterministic.
void apply_print_scan_lut(const PrintScanLut& lut, const float* film_density, int npix,
                          float* xyz_out);

// Same existing pointwise Fast maps, with the physical achromatic PSF
// inserted between linear print exposure and paper development. Do not bake
// spatial operations into the 3D tables, and do not blur logarithmic density.
void apply_print_scan_lut_with_lens(const PrintScanLut& lut,
                                    const float* film_density,
                                    int width, int height, double sigma_px,
                                    float* xyz_out);

// Number of LUT builds / memo hits since process start (diagnostics, tests).
uint64_t print_scan_lut_builds();
uint64_t print_scan_lut_hits();

}  // namespace fast
}  // namespace spk

#endif  // SPK_RUNTIME_FAST_PRINT_LUT_H

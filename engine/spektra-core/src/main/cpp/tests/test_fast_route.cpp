/*
 * Argentroom for Android — host gate for the R6 FAST RENDER ROUTE
 * (spk_params.fast_render). GPLv3. Film modeling powered by spektrafilm.
 *
 * The Fast route is the same film model with approximations (fused print->scan
 * LUT, f32 pyramid halation/DIR blurs, moment-matched grain, f32 scan tail);
 * the Exact route must stay byte-identical to v1.1.0. This test gates both:
 *
 *   A. Exact route: two renders are byte-identical, and their FNV-1a-64 digest
 *      equals the v1.1.0 golden for the reference toolchain (clang 19 + libc++,
 *      -O3 -ffast-math -fno-finite-math-only, the flags the engine ships with).
 *      Any other toolchain/flag set rounds differently, so the golden is only
 *      enforced there; elsewhere the digest is printed and the check is SKIP.
 *      A golden can be passed explicitly as argv[2]=<16 hex digits>.
 *   B. Grain OFF (deterministic), default look otherwise (halation, DIR,
 *      glare off for determinism, scanner blur/unsharp): Fast vs Exact
 *      CIEDE2000 on the sRGB output, mean and p99, for kodak_portra_400 and
 *      cinestill_800t on kodak_portra_endura.
 *   C. Grain ON: the Fast route draws a different noise realisation, so only its
 *      statistics are gated: the residual (pixel minus 8x8 block mean) noise std
 *      per channel must be within +-3 % of the Exact route's, and the block-mean
 *      colour must agree (block CIEDE2000 mean gate).
 *   D. Fast route is deterministic (repeat render byte-identical).
 *   E. Without Vulkan, requesting GPU export must not prevent the R6 CPU
 *      kernels from running. Exact with CPU noise stays byte-identical.
 *   F. Fast sRGB scans retain the paper EDR transform after unsharp.
 *   G. CineStill 800T + 2383, stock and Night: compare both the full frame
 *      and the outer red halo to Exact with the app's 4 EV headroom.
 *
 * Synthetic frame: integer-built ramp + highlight blobs + 3x checker (see
 * synthetic_frame), so the input bytes do not depend on compiler or flags.
 *
 * Regenerating the golden: build this file with -DSPK_TEST_V110_BASELINE
 * against a v1.1.0 (e082b8a) engine at the reference flags and run it; it
 * prints the digest of section A only.
 *
 * Build from the cpp root like the other e2e gates:
 *   g++ -std=c++17 -O2 -pthread -I. tests/test_fast_route.cpp spektra.cpp \
 *     gpu/*.cpp kernels/*.cpp io/*.cpp model/*.cpp profiles/*.cpp \
 *     runtime/*.cpp runtime/stages/*.cpp -o /tmp/test_fast_route
 * Run: /tmp/test_fast_route <asset_dir> [exact_fnv_golden_hex]
 */
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "spektra.h"
#ifndef SPK_TEST_V110_BASELINE
#include "runtime/stages/scanning.h"
#include "runtime/stage_timer.h"
#include "model/edr_tone_map.h"
#include "model/color_output.h"
#endif

namespace {

constexpr int kW = 768;
constexpr int kH = 512;

// v1.1.0 (e082b8a) Exact-route digest of this frame, portra_400 on
// kodak_portra_endura, default params, disable_buffer_memos=1, measured with the
// reference toolchain (see header) via the SPK_TEST_V110_BASELINE build.
constexpr const char* kExactGoldenRefToolchain = "54b2cfb9bf978874";

// Gates (measured values in docs/PERF_R6_REPORT.md; gates carry ~2-3x headroom).
constexpr double kPortraMeanMax = 0.03, kPortraP99Max = 0.20;
constexpr double kCinestillMeanMax = 0.15, kCinestillP99Max = 1.50;
constexpr double kNoiseRatioTol = 0.03;
constexpr double kBlockMeanDeMax = 0.50;

int g_fail = 0;
void check(bool ok, const char* what) {
    std::printf("%s %s\n", ok ? "OK  " : "FAIL", what);
    if (!ok) ++g_fail;
}

// Built with integer arithmetic only (values are k/65536, exact in float), so
// the input is bit-identical under any compiler and -ffast-math setting; the
// exact-route digest then depends on the engine alone. A smooth colour ramp,
// two over-range highlight blobs (drive halation) and a 3x checker.
int tri(int t) {  // triangle wave, period 4096, range [-1024, 1024]
    t &= 4095;
    return t < 2048 ? t - 1024 : 3071 - t;
}
std::vector<float> synthetic_frame() {
    std::vector<float> img(static_cast<size_t>(kW) * kH * 3);
    for (int y = 0; y < kH; ++y)
        for (int x = 0; x < kW; ++x) {
            const long fx = static_cast<long>(x) * 4096 / kW, fy = static_cast<long>(y) * 4096 / kH;
            const long base = 1311 + ((39322L * fx * fy) >> 24);  // 0.02 + 0.6 fx fy, /65536
            long r = base * (52429 + 13 * tri(static_cast<int>(17 * fx))) >> 16;
            long g = base * (58982 + 6 * tri(static_cast<int>(11 * fy) + 1024)) >> 16;
            long b = base * (45875 + 10 * tri(static_cast<int>(7 * (fx + fy)))) >> 16;
            long dx = fx - 1229, dy = fy - 1638;
            if (dx * dx + dy * dy < 6711) r = g = b = 8L * 65536;            // r < 0.02
            dx = fx - 2867; dy = fy - 2703;
            if (dx * dx + dy * dy < 1678) { r = 12L * 65536; g = 9L * 65536; b = 6L * 65536; }
            if (((x / 37) + (y / 53)) % 9 == 0) { r *= 3; g *= 3; b *= 3; }
            float* p = &img[(static_cast<size_t>(y) * kW + x) * 3];
            p[0] = static_cast<float>(r) / 65536.f;
            p[1] = static_cast<float>(g) / 65536.f;
            p[2] = static_cast<float>(b) / 65536.f;
        }
    return img;
}

std::vector<float> render(spk_engine* eng, const std::vector<float>& img, const char* film,
                          int fast, bool grain, bool glare,
                          int gpu_export = SPK_GPU_EXPORT_OFF) {
    spk_image in{const_cast<float*>(img.data()), kW, kH, 0};
    spk_params p{};
    p.film_profile = film;
    p.print_profile = "kodak_portra_endura";
    spk_default_params(&p);
    p.disable_buffer_memos = 1;
    p.gpu_export = gpu_export;
#ifndef SPK_TEST_V110_BASELINE
    p.fast_render = fast;
#else
    (void)fast;  // v1.1.0 headers have no fast_render: golden regeneration build
#endif
    if (!grain) p.grain_active = 0;
    if (!glare) p.glare_active = 0;
    spk_image out{};
    spk_status st = spk_simulate(eng, &in, &p, &out);
    if (st != SPK_OK || out.width != kW || out.height != kH) {
        std::printf("FAIL render film=%s fast=%d: %s\n", film, fast, spk_status_str(st));
        ++g_fail;
        if (st == SPK_OK) spk_image_free(&out);
        return {};
    }
    std::vector<float> v(out.data, out.data + static_cast<size_t>(kW) * kH * 3);
    spk_image_free(&out);
    return v;
}

uint64_t fnv1a64(const std::vector<float>& v) {
    uint64_t h = 1469598103934665603ULL;
    const auto* b = reinterpret_cast<const unsigned char*>(v.data());
    for (size_t i = 0; i < v.size() * sizeof(float); ++i) { h ^= b[i]; h *= 1099511628211ULL; }
    return h;
}

double lin(double v) { return v <= 0.04045 ? v / 12.92 : std::pow((v + 0.055) / 1.055, 2.4); }
void lab(const float* p, double* L) {
    double r = lin(p[0]), g = lin(p[1]), b = lin(p[2]);
    double X = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047;
    double Y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b;
    double Z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883;
    auto f = [](double t) { return t > 216.0 / 24389.0 ? std::cbrt(t) : (24389.0 / 27.0 * t + 16.0) / 116.0; };
    double fx = f(X), fy = f(Y), fz = f(Z);
    L[0] = 116 * fy - 16; L[1] = 500 * (fx - fy); L[2] = 200 * (fy - fz);
}
double de2000(const double* a, const double* b) {
    const double PI = 3.14159265358979323846;
    double C1 = std::hypot(a[1], a[2]), C2 = std::hypot(b[1], b[2]), Cb = (C1 + C2) / 2;
    double G = 0.5 * (1 - std::sqrt(std::pow(Cb, 7) / (std::pow(Cb, 7) + std::pow(25.0, 7))));
    double a1p = (1 + G) * a[1], a2p = (1 + G) * b[1];
    double C1p = std::hypot(a1p, a[2]), C2p = std::hypot(a2p, b[2]);
    auto hp = [&](double x, double y) { if (x == 0 && y == 0) return 0.0; double h = std::atan2(y, x) * 180 / PI; return h < 0 ? h + 360 : h; };
    double h1p = hp(a1p, a[2]), h2p = hp(a2p, b[2]);
    double dLp = b[0] - a[0], dCp = C2p - C1p, dhp;
    if (C1p * C2p == 0) dhp = 0; else { dhp = h2p - h1p; if (dhp > 180) dhp -= 360; else if (dhp < -180) dhp += 360; }
    double dHp = 2 * std::sqrt(C1p * C2p) * std::sin(dhp * PI / 360);
    double Lbp = (a[0] + b[0]) / 2, Cbp = (C1p + C2p) / 2, hbp;
    if (C1p * C2p == 0) hbp = h1p + h2p;
    else if (std::fabs(h1p - h2p) <= 180) hbp = (h1p + h2p) / 2;
    else hbp = (h1p + h2p + (h1p + h2p < 360 ? 360 : -360)) / 2;
    double T = 1 - 0.17 * std::cos((hbp - 30) * PI / 180) + 0.24 * std::cos(2 * hbp * PI / 180) +
               0.32 * std::cos((3 * hbp + 6) * PI / 180) - 0.20 * std::cos((4 * hbp - 63) * PI / 180);
    double dth = 30 * std::exp(-std::pow((hbp - 275) / 25, 2));
    double RC = 2 * std::sqrt(std::pow(Cbp, 7) / (std::pow(Cbp, 7) + std::pow(25.0, 7)));
    double SL = 1 + 0.015 * std::pow(Lbp - 50, 2) / std::sqrt(20 + std::pow(Lbp - 50, 2));
    double SC = 1 + 0.045 * Cbp, SH = 1 + 0.015 * Cbp * T;
    double RT = -std::sin(2 * dth * PI / 180) * RC;
    return std::sqrt(std::pow(dLp / SL, 2) + std::pow(dCp / SC, 2) + std::pow(dHp / SH, 2) +
                     RT * (dCp / SC) * (dHp / SH));
}

struct DeStats { double mean = 0, p99 = 0, max = 0; size_t nonfinite = 0; };
DeStats de_stats(const std::vector<float>& A, const std::vector<float>& B) {
    std::vector<double> de;
    DeStats s;
    const size_t n = A.size() / 3;
    de.reserve(n);
    for (size_t i = 0; i < n; ++i) {
        const float* a = &A[i * 3];
        const float* b = &B[i * 3];
        if (!std::isfinite(a[0] + a[1] + a[2]) || !std::isfinite(b[0] + b[1] + b[2])) { ++s.nonfinite; continue; }
        double la[3], lb[3];
        lab(a, la); lab(b, lb);
        de.push_back(de2000(la, lb));
    }
    if (de.empty()) return s;
    std::sort(de.begin(), de.end());
    for (double v : de) s.mean += v;
    s.mean /= de.size();
    s.p99 = de[std::min(de.size() - 1, static_cast<size_t>(0.99 * de.size()))];
    s.max = de.back();
    return s;
}

// Residual noise std per channel (pixel minus its 8x8 block mean) and the
// block-mean CIEDE2000 between two frames.
void noise_stats(const std::vector<float>& A, const std::vector<float>& B, double ratio[3],
                 double* block_de_mean) {
    const int BS = 8;
    double vA[3] = {0, 0, 0}, vB[3] = {0, 0, 0}, de_sum = 0;
    size_t nb = 0;
    for (int by = 0; by < kH / BS; ++by)
        for (int bx = 0; bx < kW / BS; ++bx) {
            double sa[3] = {0, 0, 0}, sb[3] = {0, 0, 0};
            for (int y = 0; y < BS; ++y)
                for (int x = 0; x < BS; ++x) {
                    size_t i = (static_cast<size_t>(by * BS + y) * kW + bx * BS + x) * 3;
                    for (int c = 0; c < 3; ++c) { sa[c] += A[i + c]; sb[c] += B[i + c]; }
                }
            float fa[3], fb[3];
            for (int c = 0; c < 3; ++c) { fa[c] = static_cast<float>(sa[c] / (BS * BS)); fb[c] = static_cast<float>(sb[c] / (BS * BS)); }
            for (int y = 0; y < BS; ++y)
                for (int x = 0; x < BS; ++x) {
                    size_t i = (static_cast<size_t>(by * BS + y) * kW + bx * BS + x) * 3;
                    for (int c = 0; c < 3; ++c) {
                        double da = A[i + c] - fa[c], db = B[i + c] - fb[c];
                        vA[c] += da * da; vB[c] += db * db;
                    }
                }
            double la[3], lb[3];
            lab(fa, la); lab(fb, lb);
            de_sum += de2000(la, lb);
            ++nb;
        }
    for (int c = 0; c < 3; ++c) ratio[c] = vA[c] > 0 ? std::sqrt(vB[c] / vA[c]) : 0;
    *block_de_mean = nb ? de_sum / nb : 0;
}

#ifndef SPK_TEST_V110_BASELINE
// Hold the processed density plane fixed so a difference in grain or exposure
// cannot hide a scanner regression. Include both rails, inter-knot densities,
// and saturated CMY mixtures that expose errors near the sRGB clipping knees.
void check_positive_scan(const char* assets, const char* stock, bool guards) {
    const auto film = spk::load_profile_file(
        std::string(assets) + "/profiles/" + stock + ".json");
    constexpr int w = 257, h = 257;
    std::vector<float> cmy(w * h * 3), ref(cmy.size()), fast(cmy.size()), again(cmy.size());
    uint32_t seed = 20261212;
    for (float& v : cmy) {
        seed = 1664525u * seed + 1013904223u;
        v = -0.25f + (seed >> 12) * (5.f / 1048576.f);
    }
    cmy[0] = -0.25f;
    cmy[1] = std::nextafter(4.75f, 0.f);
    cmy[2] = 0.f;
    spk::ScanningParams normal;
    normal.unsharp_sigma = 0.7f;
    normal.unsharp_amount = 0.7f;
    auto pair = [&](spk::ScanningParams p, bool expected = false) {
        const auto before = spk::fast_positive_scans_rendered();
        p.fast_spatial = false;
        spk::scan(film, p, cmy.data(), w, h, ref.data());
        p.fast_spatial = true;
        spk::scan(film, p, cmy.data(), w, h, fast.data());
        const bool path_ok = spk::fast_positive_scans_rendered() == before + (expected ? 1 : 0);
        return path_ok && (expected ||
            std::memcmp(ref.data(), fast.data(), ref.size() * sizeof(float)) == 0);
    };
    const bool engaged = pair(normal, true);
    const DeStats d = de_stats(ref, fast);
    double peak = 0;
    for (size_t i = 0; i < cmy.size(); ++i)
        peak = std::max(peak, std::abs(double(ref[i]) - fast[i]));
    std::printf("I %s peak=%.8f p99=%.8f max=%.8f\n", stock, peak, d.p99, d.max);
    check(engaged && !d.nonfinite && peak <= 1e-4 && d.p99 <= 0.002,
          "I Fast slide scan engages and preserves direct f64 spectral response");
    normal.fast_spatial = true;
    spk::scan(film, normal, cmy.data(), w, h, again.data());
    check(again == fast, "I Fast slide table builds deterministically");
    if (!guards) return;
    auto p = normal;
    p.output_color_space = SPK_CS_REC2020;
    check(pair(p), "I wide gamut retains original scanner");
    p = normal; p.output_cctf_encoding = false;
    check(pair(p), "I linear output retains original scanner");
    p = normal; p.bw_xyz_correction = true; p.bw_xyz_m = 1.12; p.bw_xyz_q = -0.03;
    check(pair(p), "I white/black correction retains original scanner");
    p = normal; p.unsharp_sigma = 0.55f;
    check(pair(p), "I custom sharpening retains original scanner");
    p = normal; p.use_lut = true; p.lut_resolution = 17;
    check(pair(p), "I preview LUT retains the original scanner");
    p = normal; p.lens_blur = 0.5;
    check(pair(p), "I nonzero lens blur retains the original scanner");
    p = normal; p.scan_film = false;
    check(pair(p), "I non-fused print keeps direct scanner");
    for (const float v : {-0.251f, 4.75f, -2.f, 12.f, NAN, INFINITY, -INFINITY}) {
        cmy.back() = v;
        check(pair(normal), "I unsupported density falls back for the entire plane");
    }
}

// Hold the fused print LUT's XYZ output fixed to isolate the scan tail. With
// glare disabled, fast_spatial=false selects the original f64 scanner against
// the exact same input. Exercise both dark and bright ends of the paper table.
void check_edr_scan(const char* assets, const char* profile, float sigma) {
    const auto paper = spk::load_profile_file(
        std::string(assets) + "/profiles/" + profile + ".json");
    std::printf("F paper=%s unsharp=%.2f/0.70\n", profile, sigma);
    check(paper.edr_tone_map.available(), "F paper has an EDR map");
    if (!paper.edr_tone_map.available()) return;
    if (std::string(profile) == "kodak_2383" && sigma == 0.7f) {
        const auto& map = paper.edr_tone_map;
        const auto* weights = spk::edr_luminance_row(SPK_CS_SRGB);
        // RGB linear after native unsharp, 800T/2383 on the CC0 Hong Kong
        // exposure at 301 x 283. Old signed Y ~= 1.28e-6 yielded ~70x red.
        double spike[3] = {0.01378651, -0.004096419, 0.000000472};
        spk::edr_apply(map, weights, spike);
        check(spike[0] > 0 && spike[0] < 1e-5 && spike[1] < 0 &&
              std::abs(spike[1] / spike[0] + 0.004096419 / 0.01378651) < 1e-10,
              "F no EDR red spark at signed black, no component clipping");

        // Alongside signed edges, the paper's first *physical* sample and
        // highlight expansion must not be lost. Test the actual table floor.
        double ink[3] = {1e-6, 1e-6, 1e-6};
        double y = (weights[0] + weights[1] + weights[2]) * ink[0];
        const double expected = std::exp2(map.target_log2_y.front()) * ink[0] / (y + 1e-10);
        spk::edr_apply(map, weights, ink);
        check(std::abs(ink[0] - expected) < 1e-12 && ink[0] == ink[1] && ink[1] == ink[2],
              "F nonnegative paper floor is unchanged");
        double bright[3] = {5., -.01, -.25};
        y = weights[0] * bright[0] + weights[1] * bright[1] + weights[2] * bright[2];
        spk::edr_apply(map, weights, bright);
        check(std::abs(bright[0] - 5. * std::exp2(map.target_log2_y.back()) / (y + 1e-10)) < 1e-10,
              "F signed highlights above the shoulder are unchanged");

        const auto* ap0 = spk::edr_luminance_row(SPK_CS_ACES2065_1);
        double signedAp0[3] = {0.07, -0.02, 0.10};
        y = ap0[0] * signedAp0[0] + ap0[1] * signedAp0[1] + ap0[2] * signedAp0[2];
        const double mid = signedAp0[1] * y / (y + 1e-10);
        spk::edr_apply(map, ap0, signedAp0);
        check(y > map.toe_y && y < map.shoulder_y && std::abs(signedAp0[1] - mid) < 1e-14,
              "F signed AP0 middle values use the original Y row");
    }
    constexpr int w = 257, h = 131;
    std::vector<float> xyz(w * h * 3), ref(xyz.size()), fast(xyz.size()), off(xyz.size());
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const float level = (x / 256.f) * (x / 256.f);
            const int i = (y * w + x) * 3;
            xyz[i] = level * (y % 2 ? 0.98f : 0.94f);
            xyz[i + 1] = level;
            xyz[i + 2] = level * (y % 3 ? 0.79f : 0.86f);
        }
    }
    spk::ScanningParams p;
    p.scan_film = false;
    p.unsharp_sigma = sigma;
    p.unsharp_amount = 0.7f;
    p.xyz_in = xyz.data();
    p.edr = &paper.edr_tone_map;
    spk::scan(paper, p, xyz.data(), w, h, ref.data());
    p.fast_spatial = true;
    spk::scan(paper, p, xyz.data(), w, h, fast.data());
    p.edr = nullptr;
    spk::scan(paper, p, xyz.data(), w, h, off.data());
    double peak = 0.0, effect = 0.0;
    bool finite = true;
    for (size_t i = 0; i < ref.size(); ++i) {
        finite &= std::isfinite(fast[i]) && std::isfinite(ref[i]);
        peak = std::max(peak, std::abs(double(fast[i]) - ref[i]));
        effect = std::max(effect, std::abs(double(fast[i]) - off[i]));
    }
    check(finite && peak <= 1e-4, "F Fast EDR matches f64 scan within 1e-4");
    check(effect > 1e-3, "F EDR still changes the tonal extremes");

    // An edge print defers the CCTF until after backlight. It must keep the
    // *linear* f64 reference, not return already encoded pixels to the gate.
    p.output_cctf_encoding = false;
    p.edr = &paper.edr_tone_map;
    p.fast_spatial = false;
    spk::scan(paper, p, xyz.data(), w, h, ref.data());
    p.fast_spatial = true;
    spk::scan(paper, p, xyz.data(), w, h, off.data());
    check(ref == off, "linear EDR without a deferred CCTF keeps f64 scan");
    p.deferred_edge_cctf = true;
    spk::scan(paper, p, xyz.data(), w, h, fast.data());
    peak = 0.0;
    for (size_t i = 0; i < ref.size(); ++i) {
        finite &= std::isfinite(fast[i]) && std::isfinite(ref[i]);
        peak = std::max(peak, std::abs(double(fast[i]) - ref[i]));
    }
    check(finite && peak <= 1e-4, "deferred EDR stays linear and within 1e-4");

    // Synthetic 800T portrait, 0 EV clipped-light fixture. The sample at
    // (299,722) has signed luminance just below zero after double unsharp.
    // A float-only unsharp pushed it just ABOVE zero, so EDR turned black
    // into saturated red. Preserve the exact neighbourhood in hex.
    if (std::string(profile) == "kodak_2383" && sigma == 0.7f) {
        const float point[75] = {
            0x1.13abdep-3f, 0x1.2ec744p-3f, 0x1.5ea9b6p-3f, 0x1.119f04p-3f, 0x1.2c9b6ap-3f, 0x1.5c7ca4p-3f,
            0x1.0f8accp-3f, 0x1.2a60f8p-3f, 0x1.5a35d8p-3f, 0x1.0d885p-3f, 0x1.2833ap-3f, 0x1.57f302p-3f,
            0x1.0b9ef2p-3f, 0x1.2618c6p-3f, 0x1.55b59cp-3f, 0x1.a631ap-10f, 0x1.47766p-10f, 0x1.d6068ep-12f,
            0x1.a4331p-10f, 0x1.464248p-10f, 0x1.d5ce04p-12f, 0x1.a2f786p-10f, 0x1.4581c4p-10f, 0x1.d5a34p-12f,
            0x1.a278f8p-10f, 0x1.453298p-10f, 0x1.d58bf8p-12f, 0x1.a2afccp-10f, 0x1.454f6p-10f, 0x1.d5842cp-12f,
            0x1.5fd90ep-6f, 0x1.73b168p-6f, 0x1.31013ep-6f, 0x1.68f83cp-6f, 0x1.7e2bfp-6f, 0x1.3c5e82p-6f,
            0x1.7214a4p-6f, 0x1.886f2cp-6f, 0x1.47b6dap-6f, 0x1.7bfba2p-6f, 0x1.93789cp-6f, 0x1.53d134p-6f,
            0x1.85f1b8p-6f, 0x1.9e6224p-6f, 0x1.5fdf64p-6f, 0x1.799d84p-3f, 0x1.9d4c5cp-3f, 0x1.cbd53ap-3f,
            0x1.79704cp-3f, 0x1.9d255cp-3f, 0x1.cbbc86p-3f, 0x1.7949f8p-3f, 0x1.9d00bcp-3f, 0x1.cb9eccp-3f,
            0x1.792954p-3f, 0x1.9cdd7p-3f, 0x1.cb7b9ep-3f, 0x1.790f1ep-3f, 0x1.9cbc54p-3f, 0x1.cb5466p-3f,
            0x1.13b2aap-3f, 0x1.2ecf9ep-3f, 0x1.5eb3ecp-3f, 0x1.1194a2p-3f, 0x1.2c9106p-3f, 0x1.5c734p-3f,
            0x1.0f88fep-3f, 0x1.2a6p-3f, 0x1.5a3658p-3f, 0x1.0d8f0ap-3f, 0x1.283bfep-3f, 0x1.57fd8ep-3f,
            0x1.0b950cp-3f, 0x1.260ef8p-3f, 0x1.55acaap-3f,
        };
        float wide[75]{}, edge[75]{};
        p.xyz_in = point;
        p.fast_spatial = false;
        spk::scan(paper, p, point, 5, 5, wide);
        p.fast_spatial = true;
        spk::scan(paper, p, point, 5, 5, edge);
        const int centre = 3 * 12;
        double error = 0;
        for (int i = 0; i < 75; ++i)
            error = std::max(error, std::abs(double(edge[i]) - wide[i]));
        std::printf("     edge EDR sign: red %.8g vs %.8g, peak %.8g\n",
                    edge[centre], wide[centre], error);
        check(error <= 1e-6, "edge EDR retains the sign of near-zero unsharp luminance");
        // Place the same point exactly on the first committed row of the
        // second window. Its two top taps must read the previous core.
        constexpr int rows = 12, seam = 7, stride = 5 * 3;
        float canvas[rows * stride], full[rows * stride], cropped[rows * stride];
        for (int i = 0; i < rows * stride; ++i) canvas[i] = point[i % 75];
        p.xyz_in = canvas;
        p.fast_spatial = false;
        spk::scan(paper, p, canvas, 5, rows, full);
        p.fast_spatial = true;
        for (int y0 : {0, seam - 2}) {
            p.xyz_in = canvas + y0 * stride;
            const int y1 = y0 == 0 ? seam + 2 : rows;
            spk::scan(paper, p, p.xyz_in, 5, y1 - y0, cropped);
            for (int i = (y0 == 0 ? 0 : seam) * stride; i < (y0 == 0 ? seam : rows) * stride; ++i)
                error = std::max(error, std::abs(double(full[i]) - cropped[i - y0 * stride]));
        }
        check(error <= 1e-6, "edge EDR at rolling FIR band boundary");
        p.xyz_in = point;
        for (int ww : {2, 3}) for (int hh : {2, 3}) {
            p.fast_spatial = false;
            spk::scan(paper, p, point, ww, hh, wide);
            p.fast_spatial = true;
            spk::scan(paper, p, point, ww, hh, edge);
            for (int i = 0; i < 3 * ww * hh; ++i) {
                if (!std::isfinite(edge[i]) || std::abs(wide[i] - edge[i]) > 1e-6)
                    check(false, "two-pixel reflect boundary in streaming edge EDR");
            }
        }
    }

    // The glare generator is a function of the full band's counter, not a
    // re-seeded window. Exercise a clipped end and an interior pyramid crop.
    p.glare_active = true;
    p.glare_percent = 2;
    p.glare_roughness = .4f;
    p.glare_seed = 913;
    p.unsharp_sigma = 0;
    for (float blur : {0.f, 1.5f, 5.5f}) {
        p.glare_blur = blur;
        p.glare_frame_rows = 0;
        p.glare_row0 = 0;
        p.xyz_in = xyz.data();
        spk::scan(paper, p, xyz.data(), w, h, ref.data());
        for (int first : {0, 33, h - 53}) {
            const int offset = first * w * 3;
            p.glare_frame_rows = h;
            p.glare_row0 = first;
            p.xyz_in = xyz.data() + offset;
            spk::scan(paper, p, p.xyz_in, w, 53, fast.data());
            check(std::equal(fast.begin(), fast.begin() + 53 * w * 3, ref.begin() + offset),
                  "glare crop preserves seed and filter phase");
        }
    }
}

// Section B uses native defaults (0 EV headroom, Portra Endura). The app
// restores 4 EV on clipped highlights, making errors in broad back reflection
// visible far beyond the bright core. Keep the halo, disable only noise.
void check_cinestill_halo(spk_engine* eng, const std::vector<float>& img, bool night) {
    spk_params p{};
    spk_default_params(&p);
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    p.disable_buffer_memos = 1;
    p.extended_dynamic_range = 1;
    p.grain_active = p.glare_active = p.print_glare_active = 0;
    if (night) {
        p.exposure_compensation_ev = 0.3f;
        p.halation_boost_ev = 0.6f;
        p.halation_boost_range = 0.35f;
        p.halation_protect_ev = 3.5f;
        p.scanner_unsharp[0] = 0.55f;
    }
    auto frame = [&](int fast, float headroom) {
        p.fast_render = fast;
        p.halation_headroom_ev = headroom;
        spk_image in{const_cast<float*>(img.data()), kW, kH, SPK_CS_PROPHOTO}, out{};
        const auto status = spk_simulate(eng, &in, &p, &out);
        std::vector<float> result;
        if (status == SPK_OK && out.data && out.width == kW && out.height == kH)
            result.assign(out.data, out.data + img.size());
        else
            check(false, "G 800T render at full dimensions");
        if (out.data) spk_image_free(&out);
        return result;
    };
    const auto ref = frame(0, 4.0f), fast = frame(1, 4.0f), zero = frame(1, 0.0f);
    if (ref.empty() || fast.empty() || zero.empty()) return;
    const auto stats = de_stats(ref, fast);
    // Sample an annulus outside the white blob at (0.30, 0.40), r=0.02.
    // Pixel-wise absolute error prevents opposite-sign lobes cancelling.
    double error = 0.0, lift = 0.0;
    int n = 0;
    for (int y = 0; y < kH; ++y) {
        for (int x = 0; x < kW; ++x) {
            const double dx = double(x) / kW - 0.30, dy = double(y) / kH - 0.40;
            const double r2 = dx * dx + dy * dy;
            if (r2 < 0.06 * 0.06 || r2 >= 0.08 * 0.08) continue;
            const int red = 3 * (y * kW + x);
            error += std::abs(fast[red] - ref[red]);
            lift += fast[red] - zero[red];
            ++n;
        }
    }
    std::printf("G 800T/2383 %s dE00 mean=%.6f p99=%.6f max=%.6f halo red MAE=%.6f lift=%.6f\n",
                night ? "Night" : "stock", stats.mean, stats.p99, stats.max, error / n, lift / n);
    check(!stats.nonfinite && stats.mean <= 0.02 && stats.p99 <= 0.10,
          "G 800T 4 EV Fast vs Exact colour");
    check(error / n <= 0.005 && lift / n > 0.07,
          "G 800T outer red halo matches Exact and retains the headroom response");
    if (night) {
        // 133-row margin, forced small budget: the old 4 bands can be
        // covered by 2 without growing the largest context-inclusive window.
        spk_set_band_render_limits(1, 380LL * kW);
        // Two distinct schedules share that partition. A fitting 64-bit frame
        // already has the global maximum from its shared exposure; a memory-
        // capped fallback must collect it explicitly, once and only once.
        const auto before = spk_band_render_bands();
        const auto prepasses = spk_band_boost_prepasses();
        const auto compact = frame(1, 4.0f);
        const auto shared_count = spk::stage_timing_snapshot().edge.shared;
        const auto shared_passes = spk_band_boost_prepasses() - prepasses;
        check(spk_band_render_bands() - before == 2 &&
                  shared_count == (sizeof(size_t) >= 8 ? 1u : 0u) &&
                  shared_passes == (sizeof(size_t) >= 8 ? 0u : 1u),
              "H Fast reclaims the outside margins without recomputing a shared maximum");
        const auto old_bands = spk_band_render_bands();
        const auto old_passes = spk_band_boost_prepasses();
        spk_set_whole_frame_pixel_limit(1);
        const auto narrow = frame(1, 4.0f);
        spk_set_whole_frame_pixel_limit(0);
        check(!spk::stage_timing_snapshot().edge.shared &&
                  spk_band_render_bands() - old_bands == 2 &&
                  spk_band_boost_prepasses() - old_passes == 1,
              "H capped memory reclaims both margins with exactly one maximum pass");
        if (!narrow.empty() && !compact.empty()) {
            const auto d = de_stats(narrow, compact);
            std::printf("H 800T capped vs shared mean=%.6f p99=%.6f max=%.6f\n",
                        d.mean, d.p99, d.max);
            check(!d.nonfinite && d.mean <= 0.02 && d.p99 <= 0.10,
                  "H memory cap preserves Fast colour");
        }
        if (!compact.empty()) {
            const auto d = de_stats(fast, compact);
            std::printf("H 800T whole vs Fast bands mean=%.6f p99=%.6f max=%.6f\n",
                        d.mean, d.p99, d.max);
            check(!d.nonfinite && d.mean <= 0.02 && d.p99 <= 0.10,
                  "H Fast edge bands preserve colour at full size");
        }
        uint64_t cancel_at = spk_band_render_bands() + 1;
        spk_image in{const_cast<float*>(img.data()), kW, kH, SPK_CS_PROPHOTO}, out{};
        const auto cancelled = spk_simulate_cancellable(eng, &in, &p, &out,
            [](void* stop) -> int {
                return spk_band_render_bands() >= *static_cast<const uint64_t*>(stop);
            }, &cancel_at);
        check(cancelled == SPK_ERR_CANCELLED && !out.data &&
                  spk_band_render_bands() == cancel_at,
              "H cancel between edge bands returns no partial output");
        if (out.data) spk_image_free(&out);
        const auto exact_before = spk_band_render_bands();
        const auto exact_banded = frame(0, 4.0f);
        check(!exact_banded.empty() && spk_band_render_bands() - exact_before == 4,
              "H Exact keeps its previous band and seed layout");
        // C=M. A full-size identity crop forces the original
        // layout and exposure schedule but sees exactly the same input pixels.
        p.grain_active = p.glare_active = p.print_glare_active = 1;
        p.film_format_mm = 38;
        p.crop_size[0] = p.crop_size[1] = 1.0f;
        p.crop = 1;
        spk_set_band_render_limits(1, 330LL * kW);
        const auto original = frame(1, 4.0f);
        p.crop = 0;
        const auto first = spk_band_render_bands();
        const auto shared = frame(1, 4.0f);
        if (!shared.empty() && !original.empty()) {
            const auto d = de_stats(original, shared);
            std::printf("J nested exposure mean=%.7f p99=%.7f max=%.7f\n",
                        d.mean, d.p99, d.max);
            check(!d.nonfinite && d.mean <= 0.02 && d.p99 <= 0.10,
                  "J shared Fast exposure preserves original grain and glare");
        }
        check(spk_band_render_bands() - first == 5 && shared == frame(1, 4.0f),
              "J same band layout and deterministic seeds");
        cancel_at = spk_band_render_bands() + 1;
        const auto stop = spk_simulate_cancellable(eng, &in, &p, &out,
            [](void* until) -> int {
                return spk_band_render_bands() >= *static_cast<uint64_t*>(until);
            }, &cancel_at);
        check(stop == SPK_ERR_CANCELLED && !out.data && spk_band_render_bands() == cancel_at,
              "J cancel after the first core does not publish partial output");
        if (out.data) spk_image_free(&out);
        spk_set_band_render_limits(0, 0);
    }
}

// A signed red fringe can have negative blue even after the black notch
// is removed. At the Adobe power function only, a rescued negative must
// encode as zero, without swallowing unrelated out-of-domain samples.
// Width 67 forces the recovery bits to straddle rows and the last word.
bool reflection_adobe(const char* assets) {
    auto paper = spk::load_profile_file(std::string(assets) + "/profiles/kodak_2383.json");
    auto viewing = spk::require_viewing_illuminant(paper.viewing_illuminant);
    const double identity[][9] = {{}, {1.,0.,0., 0.,1.,0., 0.,0.,1.}};
    viewing.xyz_to_rgb = identity;
    paper.resolved_viewing_illuminant = &viewing;
    spk::ScanningParams p;
    p.scan_film = false;
    p.output_color_space = SPK_CS_ADOBE_RGB;
    p.unsharp_sigma = p.unsharp_amount = 0.7f;
    p.output_cctf_encoding = true;
    p.reflection_weight = 1.;
    constexpr int n = 67;
    std::vector<float> grid(n*n*3, 1.f), out(grid.size());
    for (int i = 0; i < n*n; ++i) {
        const int x = i % n;
        if (x >= 29 && x != n-2) {
            grid[i*3] = .12307f;
            grid[i*3+1] = .00979f;
            grid[i*3+2] = -.00139f;
        }
    }
    p.xyz_in = grid.data();
    for (bool fast : {false, true}) {
        p.fast_spatial = fast;
        for (bool edr : {false, true}) {
            p.edr = edr ? &paper.edr_tone_map : nullptr;
            spk::scan(paper, p, grid.data(), n, n, out.data());
            for (int y = 0; y < n; ++y) {
                const auto* row = out.data() + 3*y*n;
                for (int x : {29, n-1}) {
                    const float* v = row + x*3;
                    if (!(v[0] > .05f && v[0] <= 1.f && v[1] >= 0.f && v[1] <= 1.f && v[2] == 0.f)) {
                        std::printf("K Adobe fast=%d edr=%d at %d,%d: %.5g %.5g %.5g\n",
                                    fast, edr, x, y, v[0], v[1], v[2]);
                        return false;
                    }
                }
                // The unlit negative blue follows the existing parity oracle.
                if (!std::isnan(row[40*3+2])) return false;
            }
        }
    }
    return true;
}

// In the five-row physical-edge tail, a 2px tap beyond the frame must
// not reflect onto an off-axis lamp for one orientation but not the other.
// Inject known linear triples in place of the XYZ transform; keep the real
// 2383 EDR table and scanner. Exercise both rims and worker stripe edges.
bool reflection_axes(const char* assets) {
    auto paper = spk::load_profile_file(std::string(assets) + "/profiles/kodak_2383.json");
    auto viewing = spk::require_viewing_illuminant(paper.viewing_illuminant);
    const double identity[][9] = {{1.,0.,0., 0.,1.,0., 0.,0.,1.}};
    viewing.xyz_to_rgb = identity;
    paper.resolved_viewing_illuminant = &viewing;
    spk::ScanningParams p;
    p.scan_film = false;
    p.unsharp_sigma = p.unsharp_amount = 0.7f;
    p.fast_spatial = true;
    p.output_cctf_encoding = false;
    p.deferred_edge_cctf = true;
    p.edr = &paper.edr_tone_map;
    p.reflection_weight = 1.;
    constexpr int n = 67;
    std::vector<float> grid(n*n*3, .072f), out(grid.size()), copy(grid), rotated(grid);
    for (int y : {0, 32, n-1}) {
        const int a = (y*n+2)*3;
        const int b = ((y == n-1 ? y-1 : y+1)*n+4)*3;
        grid[a] = .045f; grid[a+1] = .006f; grid[a+2] = .004f;
        grid[b] = grid[b+1] = grid[b+2] = 1.f;
    }
    const auto flip = [](int i) { return (i%n)*n + i/n; };
    for (int i=0; i<n*n; ++i)
        for (int c=0; c<3; ++c) copy[flip(i)*3+c] = grid[i*3+c];
    const auto before = spk::edge_work().deferred;
    p.xyz_in = grid.data();
    spk::scan(paper, p, grid.data(), n, n, out.data());
    p.xyz_in = copy.data();
    spk::scan(paper, p, copy.data(), n, n, rotated.data());
    if (spk::edge_work().deferred != before + 2) return false;
    for (int i=0; i<n*n; ++i) {
        for (int c=0; c<3; ++c) {
            const float a = out[i*3+c], b = rotated[flip(i)*3+c];
            if (!std::isfinite(a) || !std::isfinite(b) || std::abs(a-b) > 1.e-6f) {
                std::printf("K axis (%d,%d) channel %d: %.8g vs %.8g\n", i%n, i/n, c, a, b);
                return false;
            }
        }
    }
    return out[(n+4)*3] > .5f;
}

// A frame average hides a one-pixel black ring. Inspect the first three
// *dark-side* samples of a known linear-light edge, not a downscaled tile.
// In 800T / 2383 the scanner sent sample 1 to zero while sample 2 was
// still red (~77/255). The same defect can occur at 4 EV under lower light.
void check_reflection_edge(spk_engine* eng) {
    constexpr int cx = 246, cy = kH / 2, radius = 31;
    const size_t rim = (static_cast<size_t>(cy) * kW + cx + radius + 1) * 3;
    std::vector<float> rgb(static_cast<size_t>(kW) * kH * 3, .003f);
    spk_image in{rgb.data(), kW, kH, SPK_CS_PROPHOTO};
    auto lamp = [&](float level) {
        for (int y = -radius; y <= radius; ++y)
            for (int x = -radius; x <= radius; ++x)
                if (x*x + y*y <= radius*radius)
                    for (int c = 0; c < 3; ++c)
                        rgb[3*((cy + y)*kW + cx + x) + c] = level;
    };
    spk_params p{};
    spk_default_params(&p);
    p.film_profile = "cinestill_800t";
    p.print_profile = "kodak_2383";
    p.auto_exposure = p.input_cctf_decoding = 0;
    p.exposure_compensation_ev = 0.f;
    p.extended_dynamic_range = p.output_cctf_encoding = 1;
    p.output_color_space = SPK_CS_SRGB;
    p.gpu_export = SPK_GPU_EXPORT_OFF;
    p.gpu_preview = 0;
    p.preview_max_size = kW;
    p.disable_buffer_memos = 1;
    p.grain_active = p.glare_active = p.print_glare_active = 0;
    p.halation_active = 1;
    p.halation_boost_ev = .6f;
    p.halation_boost_range = .35f;
    p.halation_protect_ev = 3.5f;
    auto response = [&](int route, float ev, float amount) {
        p.fast_render = route != 0;
        p.halation_headroom_ev = ev;
        p.halation_halation_amount = amount;
        spk_image out{};
        const auto rc = route == 2 ? spk_simulate_preview(eng, &in, &p, &out)
                                   : spk_simulate(eng, &in, &p, &out);
        std::vector<float> samples;
        if (rc == SPK_OK && out.data && out.width == kW && out.height == kH) {
            samples.assign(out.data + rim, out.data + rim + 9);
        } else {
            check(false, "K complete scan response at the requested resolution");
        }
        if (out.data) spk_image_free(&out);
        return samples;
    };
    lamp(1.f);
    for (int route = 0; route < 3; ++route) {
        const auto a = response(route, 0.f, 1.f);
        if (a.empty()) return;
        std::printf("     K 800T route %d: %.1f %.1f %.1f\n",
                    route, a[0]*255, a[3]*255, a[6]*255);
        check(a[0] > .25f && a[0] < .55f && a[0] + .01f > a[3] && a[3] + .01f > a[6] &&
                  a[3] - .5f*(a[4] + a[5]) > .16f, "K no dark seam; red shoulder survives");
    }
    // At low strength an absolute threshold can move a dark contour one
    // pixel rather than fixing it. Require a visible fade and no second dip.
    const auto faint = response(1, 0.f, .20f);
    const auto soft = response(1, 0.f, .36f);
    if (faint.empty() || soft.empty()) return;
    check(faint[0] > .06f && faint[0] < soft[0] && soft[0] < .32f,
          "K low-strength reflection fades before the unsharp threshold");
    check(soft[3] > .055f && soft[0] > soft[3] && soft[3] > soft[6],
          "K no second dark tap on a weak 800T edge");
    const auto high = response(1, 4.f, 1.f);
    const auto zero = response(1, 0.f, 0.f);
    if (high.empty() || zero.empty()) return;
    check(zero == response(1, 4.f, 0.f), "K zero reflection disables highlight headroom");
    check(high[0] > .75f && high[0] < .98f && high[3] > .65f && zero[3] < .03f,
          "K headroom still brightens a clipped lamp");
    lamp(.2f);
    const auto dim = response(1, 4.f, .25f);
    if (dim.empty()) return;
    check(dim[3] > .055f && dim[0] > dim[3] && dim[3] > dim[6],
          "K no second dark tap at low strength and 4 EV");
    const auto low = response(1, 4.f, 1.f);
    if (!low.empty()) {
        std::printf("     K 800T 4EV, low source: %.1f %.1f %.1f\n",
                    low[0]*255, low[3]*255, low[6]*255);
        check(low[0] >= low[3] - .03f && low[3] > .28f, "K no 4 EV low-source red reversal");
    }

    // A real coloured edge can trigger the same scanner undershoot with
    // reflection OFF. The first slider step must not resurrect it at full
    // brightness. Linear sRGB (1, .125, 0) * .22 in the ProPhoto input.
    for (size_t i = 0; i < rgb.size(); i += 3) {
        rgb[i]     = .22f * (.5290825f + .125f * .3303437f);
        rgb[i + 1] = .22f * (.0982640f + .125f * .8734031f);
        rgb[i + 2] = .22f * (.0167029f + .125f * .1176946f);
    }
    lamp(1.f);
    const auto taps_close = [](const std::vector<float>& a, const std::vector<float>& b) {
        if (a.size() != 9 || b.size() != a.size()) return false;
        for (size_t i = 0; i < a.size(); ++i)
            if (!(std::abs(a[i] - b[i]) < .016f)) return false;
        return true;
    };
    const auto off = response(1, 0.f, 0.f);
    check(taps_close(off, response(1, 0.f, .01f)), "K no orange flash at 1% reflection");
    p.halation_halation_spatial_scale = 0.f;
    const auto small = response(1, 0.f, 1.f);
    p.halation_halation_spatial_scale = .01f;
    check(taps_close(small, response(1, 0.f, 1.f)), "K no orange flash at 1% size");
}
#endif

bool reference_toolchain() {
    // -ffast-math -fno-finite-math-only leaves __NO_MATH_ERRNO__ set and
    // __FINITE_MATH_ONLY__ == 0 (it does not define __FAST_MATH__).
#if defined(__clang__) && defined(_LIBCPP_VERSION) && defined(__NO_MATH_ERRNO__) && \
    __FINITE_MATH_ONLY__ == 0 && __clang_major__ == 19 && defined(__OPTIMIZE__) && \
    defined(__aarch64__)
    return true;
#else
    return false;
#endif
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::fprintf(stderr, "usage: %s <asset_dir> [exact_fnv_golden_hex]\n", argv[0]);
        return 2;
    }
    spk_engine* eng = nullptr;
    if (spk_engine_create(argv[1], &eng) != SPK_OK) { std::printf("FAIL engine create\n"); return 1; }
    const std::vector<float> img = synthetic_frame();

    // ---- A. Exact route identity ----
    std::vector<float> ex = render(eng, img, "kodak_portra_400", 0, true, true);
    std::vector<float> ex2 = render(eng, img, "kodak_portra_400", 0, true, true);
    if (ex.empty() || ex2.empty()) { spk_engine_destroy(eng); return 1; }
    check(ex == ex2, "A exact route repeat byte-identical");
    char hex[17];
    std::snprintf(hex, sizeof hex, "%016llx", static_cast<unsigned long long>(fnv1a64(ex)));
    std::printf("     exact portra_400 %dx%d fnv1a64=%s\n", kW, kH, hex);
    const char* golden = argc > 2 ? argv[2] : (reference_toolchain() ? kExactGoldenRefToolchain : nullptr);
    if (golden) check(std::strcmp(golden, hex) == 0, "A exact route digest == v1.1.0 golden");
    else std::printf("SKIP A exact digest golden (not the reference toolchain; pass argv[2] to enforce)\n");

#ifdef SPK_TEST_V110_BASELINE
    spk_engine_destroy(eng);
    std::printf("baseline build: digest only\n");
    return g_fail ? 1 : 0;
#endif
    // ---- B. Grain off: Fast vs Exact colour ----
    struct Case { const char* film; double mean_max, p99_max; };
    const Case cases[] = {{"kodak_portra_400", kPortraMeanMax, kPortraP99Max},
                          {"cinestill_800t", kCinestillMeanMax, kCinestillP99Max}};
    for (const Case& c : cases) {
        std::vector<float> e = render(eng, img, c.film, 0, false, false);
        std::vector<float> f = render(eng, img, c.film, 1, false, false);
        if (e.empty() || f.empty()) continue;
        DeStats s = de_stats(e, f);
        std::printf("     %s grain off: dE2000 mean=%.4f p99=%.4f max=%.3f nonfinite=%zu\n", c.film,
                    s.mean, s.p99, s.max, s.nonfinite);
        char what[160];
        std::snprintf(what, sizeof what, "B %s dE mean %.4f <= %.3f", c.film, s.mean, c.mean_max);
        check(s.mean <= c.mean_max, what);
        std::snprintf(what, sizeof what, "B %s dE p99 %.4f <= %.3f", c.film, s.p99, c.p99_max);
        check(s.p99 <= c.p99_max, what);
        check(s.nonfinite == 0, "B no non-finite output");
        check(e != f, "B fast route actually engaged (output differs from exact)");
    }

    // ---- C. Grain on: noise statistics ----
    for (const char* film : {"kodak_portra_400", "cinestill_800t"}) {
        std::vector<float> e = render(eng, img, film, 0, true, false);
        std::vector<float> f = render(eng, img, film, 1, true, false);
        if (e.empty() || f.empty()) continue;
        double ratio[3], bde;
        noise_stats(e, f, ratio, &bde);
        std::printf("     %s grain on: noise std ratio fast/exact = %.4f %.4f %.4f, block8 dE mean=%.4f\n",
                    film, ratio[0], ratio[1], ratio[2], bde);
        char what[160];
        for (int ch = 0; ch < 3; ++ch) {
            std::snprintf(what, sizeof what, "C %s noise std ratio ch%d %.4f within 1+-%.2f", film, ch,
                          ratio[ch], kNoiseRatioTol);
            check(std::fabs(ratio[ch] - 1.0) <= kNoiseRatioTol, what);
        }
        std::snprintf(what, sizeof what, "C %s block-mean dE %.4f <= %.2f", film, bde, kBlockMeanDeMax);
        check(bde <= kBlockMeanDeMax, what);
        // ---- D. Fast determinism ----
        if (std::strcmp(film, "kodak_portra_400") == 0) {
            std::vector<float> f2 = render(eng, img, film, 1, true, false);
            check(f == f2, "D fast route repeat byte-identical");
        }
    }

#if !defined(SPK_ENABLE_VULKAN) && !defined(SPK_TEST_V110_BASELINE)
    // ---- E. Full exports when the app requests a GPU but none is usable ----
    // Keep a strict control and exercise the two JNI modes separately. The
    // default Fast print LUT also selects the Fast glare field in both runs.
    check(ex == render(eng, img, "kodak_portra_400", 0, true, true, SPK_GPU_EXPORT_CPU_NOISE),
          "E no Vulkan: Exact with CPU noise matches strict CPU");
    const auto fast_cpu = render(eng, img, "kodak_portra_400", 1, true, true);
    check(!fast_cpu.empty() &&
              fast_cpu == render(eng, img, "kodak_portra_400", 1, true, true,
                                 SPK_GPU_EXPORT_FAST_NOISE),
          "E no Vulkan: app Fast export uses CPU Fast including grain");
    char marks[1536]{}, json[2048]{};
    check(spk_stage_timings(marks, sizeof(marks)) > 0 &&
              std::strstr(marks, "fast_film=exp1/dev1/grain1") &&
              std::strstr(marks, "first:backend:gpu-unavailable"),
          "E app fallback reports the actual Fast stages and backend refusal");
    const int used = spk_stage_timings_json(json, sizeof(json));
    check(used > 0 && used < static_cast<int>(sizeof(json)) && json[used - 1] == '}' &&
              std::strstr(json, "\"film_route\":{") && std::strstr(json, "\"fast_grain\":1") &&
              std::strstr(json, "\"reason\":\"gpu-unavailable\""),
          "E app fallback telemetry fits a legacy stage JSON buffer");
    const auto no_grain = render(eng, img, "kodak_portra_400", 1, false, false);
    check(spk_stage_timings(marks, sizeof(marks)) > 0 &&
              std::strstr(marks, "fast_film=exp1/dev1/grain0") &&
              !std::strstr(marks, "gpu-unavailable"),
          "E route counters reset; disabled grain records zero GPU errors");
    check(!no_grain.empty() &&
              no_grain == render(eng, img, "kodak_portra_400", 1, false, false,
                                 SPK_GPU_EXPORT_CPU_NOISE),
          "E no Vulkan: Fast with CPU noise retains Fast expose and develop");
#endif
#ifndef SPK_TEST_V110_BASELINE
    check_edr_scan(argv[1], "kodak_supra_endura", 0.7f);
    check_edr_scan(argv[1], "kodak_2383", 0.7f);   // CineStill stock selection
    check_edr_scan(argv[1], "kodak_2383", 0.55f);  // CineStill Night preset
    check_cinestill_halo(eng, img, false);
    check_cinestill_halo(eng, img, true);
    check_reflection_edge(eng);
    check(reflection_adobe(argv[1]), "K Adobe power domain is bounded only for recovered scanner rims");
    check(reflection_axes(argv[1]), "K scanner rim support agrees on transpose, including frame and stripe boundaries");
    check_positive_scan(argv[1], "kodak_ektachrome_100", true);
    check_positive_scan(argv[1], "fujifilm_provia_100f", false);
    check_positive_scan(argv[1], "fujifilm_velvia_100", false);
    check_positive_scan(argv[1], "kodak_kodachrome_64", false);
#endif
    spk_engine_destroy(eng);
    std::printf(g_fail ? "FAILED (%d)\n" : "ALL OK\n", g_fail);
    return g_fail ? 1 : 0;
}

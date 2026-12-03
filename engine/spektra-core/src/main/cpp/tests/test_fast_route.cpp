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
                          int fast, bool grain, bool glare) {
    spk_image in{const_cast<float*>(img.data()), kW, kH, 0};
    spk_params p{};
    p.film_profile = film;
    p.print_profile = "kodak_portra_endura";
    spk_default_params(&p);
    p.disable_buffer_memos = 1;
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

    spk_engine_destroy(eng);
    std::printf(g_fail ? "FAILED (%d)\n" : "ALL OK\n", g_fail);
    return g_fail ? 1 : 0;
}

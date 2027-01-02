/*
 * Argentroom for Android — native engine: auto-exposure metering stage.
 * Copyright (C) 2026 Argentroom Android contributors. GPLv3.
 *
 * Port of spektrafilm (GPLv3) by Andrea Volpato — film modeling powered by
 * argentroom. See autoexposure.h for the parity contract.
 */
#include "runtime/stages/autoexposure.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstring>
#include <vector>

#include "kernels/parallel.h"
#include "runtime/stages/crop_resize.h"  // build_gaussian_kernel (shared AA kernel)

namespace spk {
namespace {

// Luminance Y for one RGB pixel = the Y (index-1) row of
// colour.RGB_to_XYZ(cs, apply_cctf_decoding=False). For ProPhoto/sRGB the
// transform with illuminant=None applies NO chromatic adaptation (the source
// and target whitepoint are equal), so it reduces to a single dot product with
// the matrix's Y row. Values baked from colour-science 0.4.x
// (cs.matrix_RGB_to_XYZ[1]).
//
// ProPhoto RGB (D50):  [0.288, 0.7119, 0.0001]
// sRGB (D65, BT.709):  [0.21263900587151036, 0.7151686787677559,
//                       0.07219231536073371]
struct YRow { double r, g, b; };

YRow y_row(AeColorSpace cs) {
    switch (cs) {
        case AeColorSpace::kProPhotoRGB:
            return {0.288, 0.7119, 0.0001};
        case AeColorSpace::kSRGB:
        default:
            return {0.21263900587151036, 0.7151686787677559,
                    0.07219231536073371};
    }
}

// colour.cctf_decoding inverse EOTF (only used when apply_cctf_decoding=True,
// which the engine never sets by default). sRGB uses the IEC 61966-2-1 piecewise
// curve; ProPhoto RGB (ROMM) uses its 1.8 gamma with a linear toe.
double cctf_decode(AeColorSpace cs, double v) {
    if (cs == AeColorSpace::kSRGB) {
        return v <= 0.04045 ? v / 12.92 : std::pow((v + 0.055) / 1.055, 2.4);
    }
    // ProPhoto RGB (ROMM RGB): Et = 16 * Es is the break (Es = 1/512).
    const double Et = 16.0 / 512.0;
    return v < Et ? v / 16.0 : std::pow(v, 1.8);
}

// Per-pixel luminance buffer Y (length w*h, row-major).
std::vector<double> luminance_y(const double* image, int w, int h,
                                AeColorSpace cs, bool apply_cctf_decoding) {
    const YRow yr = y_row(cs);
    const size_t n = static_cast<size_t>(w) * h;
    std::vector<double> Y(n);
    for (size_t i = 0; i < n; ++i) {
        double r = image[i * 3 + 0];
        double g = image[i * 3 + 1];
        double b = image[i * 3 + 2];
        if (apply_cctf_decoding) {
            r = cctf_decode(cs, r);
            g = cctf_decode(cs, g);
            b = cctf_decode(cs, b);
        }
        Y[i] = yr.r * r + yr.g * g + yr.b * b;
    }
    return Y;
}

// _normalized_coords: x over width, y over height; the LONG edge spans
// [-0.5, 0.5]. norm_shape = shape[0:2] / max(shape[0:2]); note shape is (H, W)
// so norm_shape[0] scales y (rows) and norm_shape[1] scales x (cols).
void normalized_coords(int w, int h, std::vector<double>* x,
                       std::vector<double>* y) {
    const double m = static_cast<double>(std::max(h, w));
    const double ny = static_cast<double>(h) / m;  // norm_shape[0]
    const double nx = static_cast<double>(w) / m;  // norm_shape[1]
    x->resize(w);
    y->resize(h);
    for (int i = 0; i < w; ++i)
        (*x)[i] = (static_cast<double>(i) / static_cast<double>(w) - 0.5) * nx;
    for (int j = 0; j < h; ++j)
        (*y)[j] = (static_cast<double>(j) / static_cast<double>(h) - 0.5) * ny;
}

const double kMidgray = 0.184;
const double kPi = 3.141592653589793;

// np.median of a copied buffer: sort, average the two middle elements for even
// length (numpy's exact midpoint rule), middle element for odd.
double np_median(std::vector<double> v) {
    const size_t n = v.size();
    if (n == 0) return 0.0;
    std::sort(v.begin(), v.end());
    if (n & 1) return v[n / 2];
    return 0.5 * (v[n / 2 - 1] + v[n / 2]);
}

}  // namespace

bool ae_method_is_silverphase(AeMethod m) {
    return m == AeMethod::kBalanced || m == AeMethod::kCenter ||
           m == AeMethod::kProtectHighlights || m == AeMethod::kProtectShadows;
}

namespace {

// Silverphase pipeline.cpp, RFC-015 section 2.3's constants.
constexpr double kProtectHighlightsStops = 2.5;
constexpr double kProtectShadowsStops = 3.5;
constexpr double kProtectHighlightsClampEv = 3.0;   // EV_h >= EV_b - 3
constexpr double kProtectShadowsClampEv = 2.0;      // EV_s <= EV_b + 2
constexpr double kMeterFloor = 0.184 / 4096.0;      // 12 stops under mid-grey

// Silverphase Pipeline::exposure_evs_from, for one intent. `raw` is the Y of
// the meter frame (sh rows x sw cols, row-major).
double silverphase_intent_ev(const std::vector<double>& raw, int sw, int sh,
                             AeMethod method) {
    const size_t n = raw.size();
    if (n == 0) return 0.0;  // the reference's all-black answer
    std::vector<double> y(n);
    for (size_t i = 0; i < n; ++i) y[i] = std::max(raw[i], kMeterFloor);
    // P(q): 0-based rank k = (q10 * (n - 1)) / 1000 in exact integer division.
    std::vector<double> sorted = y;
    auto rank = [&](int q10) {
        const size_t k = (static_cast<size_t>(q10) * (n - 1)) / 1000u;
        std::nth_element(sorted.begin(), sorted.begin() + static_cast<long>(k), sorted.end());
        return sorted[k];
    };
    const double p1 = rank(10), p5 = rank(50), p99 = rank(990), p995 = rank(995);

    double ln_sum = 0.0;
    size_t count = 0;
    for (size_t i = 0; i < n; ++i)
        if (y[i] >= p1 && y[i] <= p99) { ln_sum += std::log(y[i]); ++count; }
    const double balanced = -std::log2(std::exp(ln_sum / static_cast<double>(count)) / kMidgray);
    if (method == AeMethod::kBalanced) return balanced;

    if (method == AeMethod::kCenter) {
        const double m_edge = static_cast<double>(std::max(sh, sw));
        const double norm_h = static_cast<double>(sh) / m_edge;
        const double norm_w = static_cast<double>(sw) / m_edge;
        constexpr double sigma = 0.2;
        std::vector<double> xs(static_cast<size_t>(sw)), ys(static_cast<size_t>(sh));
        for (int j = 0; j < sw; ++j)
            xs[static_cast<size_t>(j)] = (static_cast<double>(j) / static_cast<double>(sw) - 0.5) * norm_w;
        for (int i = 0; i < sh; ++i)
            ys[static_cast<size_t>(i)] = (static_cast<double>(i) / static_cast<double>(sh) - 0.5) * norm_h;
        double mass = 0.0, weighted = 0.0;
        for (int i = 0; i < sh; ++i)
            for (int j = 0; j < sw; ++j) {
                const double v = y[static_cast<size_t>(i) * static_cast<size_t>(sw) + static_cast<size_t>(j)];
                if (v < p1 || v > p99) continue;
                const double xj = xs[static_cast<size_t>(j)], yi = ys[static_cast<size_t>(i)];
                const double w = std::exp(-(xj * xj + yi * yi) / (2.0 * sigma * sigma));
                mass += w;
                weighted += std::log(v) * w;
            }
        return -std::log2(std::exp(weighted / mass) / kMidgray);
    }
    // The protect modes are bounds on balanced, not meters of their own; their
    // percentiles are over every sample (never trimmed, never centre-weighted).
    if (method == AeMethod::kProtectHighlights) {
        return std::clamp(std::log2(kMidgray * std::pow(2.0, kProtectHighlightsStops) / p995),
                          balanced - kProtectHighlightsClampEv, balanced);
    }
    return std::clamp(std::log2(kMidgray * std::pow(2.0, -kProtectShadowsStops) / p5),
                      balanced, balanced + kProtectShadowsClampEv);
}

/** New opt-in meter; do not change the historic 5x5 arithmetic matrix.
 * Divide the complete anti-aliased scene meter into approximately square
 * zones, retain every edge pixel, and combine the middle 60% of local
 * log-luminance distributions. Small isolated bright areas cannot dominate
 * the frame as in arithmetic metering; broad high-key/low-key scenes are not
 * silently classified as a person. A bounded percentile headroom guard
 * prevents a bright point from causing unlimited expansion. No ML/semantic
 * inference, no vendor matrix claim and no change to the spectral film. */
double adaptive_matrix_ev(const std::vector<double>& raw, int sw, int sh) {
    if (sw <= 0 || sh <= 0 || raw.empty() ||
        raw.size() != static_cast<size_t>(sw)*sh) return 0.0;
    const double floor = kMidgray / 4096.0;
    std::vector<double> stops(raw.size());
    bool energy=false;
    for(size_t i=0;i<raw.size();++i) {
        if(!std::isfinite(raw[i])) return 0.0;
        energy|=raw[i]>floor;
        stops[i]=std::log2(std::max(floor,raw[i]));
    }
    if(!energy)return 0.0;
    std::vector<double> global=stops;
    std::sort(global.begin(),global.end());
    const auto quantile=[](const std::vector<double>& sorted, double q) {
        return sorted[static_cast<size_t>(std::clamp(q,0.0,1.0)*(sorted.size()-1))];
    };
    const double mid=quantile(global,.5),lo=quantile(global,.05),
                 hi=quantile(global,.95),peak=quantile(global,.995);
    const double brightFraction=double(global.end()-std::upper_bound(global.begin(),global.end(),mid+2.0))/global.size();
    const double darkFraction=double(std::lower_bound(global.begin(),global.end(),mid-3.0)-global.begin())/global.size();
    const int longest=std::max(sw,sh);
    const int cols=std::clamp(static_cast<int>(std::lround(7.0*sw/longest)),1,sw);
    const int rows=std::clamp(static_cast<int>(std::lround(7.0*sh/longest)),1,sh);
    double total=0.0,mass=0.0;
    for(int row=0;row<rows;++row)for(int col=0;col<cols;++col){
        const int y0=row*sh/rows,y1=(row+1)*sh/rows,x0=col*sw/cols,x1=(col+1)*sw/cols;
        std::vector<double> zone;
        zone.reserve(static_cast<size_t>(y1-y0)*(x1-x0));
        for(int y=y0;y<y1;++y)for(int x=x0;x<x1;++x)
            zone.push_back(stops[static_cast<size_t>(y)*sw+x]);
        std::sort(zone.begin(),zone.end());
        const size_t a=static_cast<size_t>(.2*(zone.size()-1)),
                     b=static_cast<size_t>(.8*(zone.size()-1));
        double mean=0;
        for(size_t i=a;i<=b;++i)mean+=zone[i];
        mean/=double(b-a+1);
        const double zx=(double(x0+x1)/sw)-1.0,zy=(double(y0+y1)/sh)-1.0;
        const double center=.65+.35*std::exp(-(zx*zx+zy*zy));
        const double texture=.80+.40*std::clamp((quantile(zone,.85)-quantile(zone,.15))/2.5,0.0,1.0);
        const double zmed=quantile(zone,.5);
        // Only suppress extreme zones when they are a scene minority.
        // Edge weights remain positive and the result is scale invariant.
        double isolated=1.0;
        if(brightFraction<.30) isolated*=1.0-.75*std::clamp((zmed-mid-1.5)/2.0,0.0,1.0);
        if(darkFraction<.20) isolated*=1.0-.60*std::clamp((mid-zmed-2.5)/2.0,0.0,1.0);
        const double weight=zone.size()*center*texture*isolated;
        total+=mean*weight;mass+=weight;
    }
    if(!(mass>0.0))return 0.0;
    double ev=std::log2(kMidgray)-total/mass;
    // Physical film has its own shoulder; preserve a limited high-light
    // margin rather than clipping at an SDR code or chasing a single lamp.
    if(hi-lo>=3.5) {
        const double cap=std::log2(kMidgray)+3.5-peak;
        ev=std::clamp(cap,ev-1.5,ev);
    }
    // Store this new meter in the same finite FP32 EV representation as a
    // source-local locked point, so preview/export pre-metering agrees.
    return static_cast<float>(std::clamp(ev,-6.0,6.0));
}

}  // namespace

bool ae_method_from_string(const char* s, AeMethod* out) {
    if (!s) return false;
    struct M { const char* name; AeMethod v; };
    static const M table[] = {
        {"center_weighted", AeMethod::kCenterWeighted},
        {"average", AeMethod::kAverage},
        {"median", AeMethod::kMedian},
        {"partial", AeMethod::kPartial},
        {"matrix", AeMethod::kMatrix},
        {"multi_zone", AeMethod::kMultiZone},
        {"highlight_weighted", AeMethod::kHighlightWeighted},
        {"balanced", AeMethod::kBalanced},
        {"center", AeMethod::kCenter},
        {"protect_highlights", AeMethod::kProtectHighlights},
        {"protect_shadows", AeMethod::kProtectShadows},
        {"adaptive_matrix", AeMethod::kAdaptiveMatrix},
    };
    for (const M& m : table) {
        if (std::strcmp(s, m.name) == 0) { *out = m.v; return true; }
    }
    return false;
}

double measure_autoexposure_ev(const double* image, int w, int h,
                               AeColorSpace cs, bool apply_cctf_decoding,
                               AeMethod method, bool known_method) {
    std::vector<double> Y = luminance_y(image, w, h, cs, apply_cctf_decoding);
    const size_t n = Y.size();

    double exposure;

    if (known_method && method == AeMethod::kAdaptiveMatrix)
        return adaptive_matrix_ev(Y,w,h);
    if (known_method && ae_method_is_silverphase(method)) {
        double ev = silverphase_intent_ev(Y, w, h, method);
        if (std::isinf(ev) || std::isnan(ev)) ev = 0.0;
        return ev;
    }

    if (!known_method) {
        // The Python `else` branch: exposure = 1.0 (-> ev = 0).
        exposure = 1.0;
    } else if (method == AeMethod::kAverage) {
        double s = 0.0;
        for (double v : Y) s += v;
        exposure = (s / static_cast<double>(n)) / kMidgray;
    } else if (method == AeMethod::kMedian) {
        exposure = np_median(Y) / kMidgray;
    } else if (method == AeMethod::kCenterWeighted) {
        std::vector<double> x, y;
        normalized_coords(w, h, &x, &y);
        const double sigma = 0.2;
        const double inv2s2 = 1.0 / (2.0 * sigma * sigma);
        // mask = exp(-(x^2 + y^2)/(2 sigma^2)); mask /= sum(mask);
        // exposure = sum(Y * mask) / 0.184.
        std::vector<double> mask(n);
        double mask_sum = 0.0;
        for (int j = 0; j < h; ++j) {
            const double yy = y[j] * y[j];
            for (int i = 0; i < w; ++i) {
                double mval = std::exp(-(x[i] * x[i] + yy) * inv2s2);
                mask[static_cast<size_t>(j) * w + i] = mval;
                mask_sum += mval;
            }
        }
        double acc = 0.0;
        for (size_t i = 0; i < n; ++i) acc += Y[i] * (mask[i] / mask_sum);
        exposure = acc / kMidgray;
    } else if (method == AeMethod::kPartial) {
        std::vector<double> x, y;
        normalized_coords(w, h, &x, &y);
        double s = 0.0;
        size_t cnt = 0;
        for (int j = 0; j < h; ++j) {
            const double yy = y[j] * y[j];
            for (int i = 0; i < w; ++i) {
                double radius = std::sqrt(x[i] * x[i] + yy);
                if (radius < 0.15) { s += Y[static_cast<size_t>(j) * w + i]; ++cnt; }
            }
        }
        if (cnt == 0) {  // mask.sum()==0 -> mask = all True
            s = 0.0;
            for (double v : Y) s += v;
            cnt = n;
        }
        exposure = (s / static_cast<double>(cnt)) / kMidgray;
    } else if (method == AeMethod::kMatrix) {
        const int n_rows = 5, n_cols = 5;
        const int cell_h = h / n_rows;
        const int cell_w = w / n_cols;
        std::vector<double> zone_means, zone_weights;
        for (int r = 0; r < n_rows; ++r) {
            for (int c = 0; c < n_cols; ++c) {
                const int ys = r * cell_h, ye = (r + 1) * cell_h;
                const int xs = c * cell_w, xe = (c + 1) * cell_w;
                if ((ye - ys) <= 0 || (xe - xs) <= 0) continue;  // cell.size==0
                double s = 0.0;
                size_t cnt = 0;
                for (int jj = ys; jj < ye; ++jj)
                    for (int ii = xs; ii < xe; ++ii) {
                        s += Y[static_cast<size_t>(jj) * w + ii];
                        ++cnt;
                    }
                zone_means.push_back(s / static_cast<double>(cnt));
                double dy = (static_cast<double>(r) - (n_rows - 1) / 2.0) /
                            ((n_rows - 1) / 2.0);
                double dx = (static_cast<double>(c) - (n_cols - 1) / 2.0) /
                            ((n_cols - 1) / 2.0);
                double dist = std::sqrt(dx * dx + dy * dy) / std::sqrt(2.0);
                zone_weights.push_back(0.5 * (1.0 + std::cos(kPi * dist)));
            }
        }
        double wsum = 0.0;
        for (double wv : zone_weights) wsum += wv;
        double dot = 0.0;
        for (size_t i = 0; i < zone_weights.size(); ++i)
            dot += (zone_weights[i] / wsum) * zone_means[i];
        exposure = dot / kMidgray;
    } else if (method == AeMethod::kMultiZone) {
        std::vector<double> x, y;
        normalized_coords(w, h, &x, &y);
        const double ring_bounds[3][2] = {{0.00, 0.05}, {0.05, 0.25},
                                          {0.25, 0.50}};
        const double ring_w[3] = {0.50, 0.30, 0.20};
        double weighted_sum = 0.0, weight_total = 0.0;
        for (int rb = 0; rb < 3; ++rb) {
            double s = 0.0;
            size_t cnt = 0;
            for (int j = 0; j < h; ++j) {
                const double yy = y[j] * y[j];
                for (int i = 0; i < w; ++i) {
                    double radius = std::sqrt(x[i] * x[i] + yy);
                    if (radius >= ring_bounds[rb][0] &&
                        radius < ring_bounds[rb][1]) {
                        s += Y[static_cast<size_t>(j) * w + i];
                        ++cnt;
                    }
                }
            }
            if (cnt == 0) continue;
            weighted_sum += ring_w[rb] * (s / static_cast<double>(cnt));
            weight_total += ring_w[rb];
        }
        double e;
        if (weight_total > 0.0) {
            e = weighted_sum / weight_total;
        } else {
            double s = 0.0;
            for (double v : Y) s += v;
            e = s / static_cast<double>(n);
        }
        exposure = e / kMidgray;
    } else {  // kHighlightWeighted
        // weights = Y^2; if sum < 1e-12 -> weights = ones. exposure =
        // sum(Y * weights) / sum(weights) / 0.184.
        double total = 0.0;
        for (double v : Y) total += v * v;
        double acc;
        if (total < 1e-12) {
            double s = 0.0;
            for (double v : Y) s += v;  // sum(Y * 1)
            acc = s / static_cast<double>(n);  // total = n
        } else {
            double s = 0.0;
            for (double v : Y) s += v * (v * v);
            acc = s / total;
        }
        exposure = acc / kMidgray;
    }

    double ev = -std::log2(exposure);
    if (std::isinf(ev)) ev = 0.0;  // np.isinf guard (matches the oracle)
    return ev;
}

namespace {

// Shared body for the float64 and float32 sources. Every pixel read goes
// through static_cast<double>: an identity for T=double, and the EXACT
// float->double widening for T=float — so the float32 path produces the same
// preview doubles the float64 copy would have held, and the metered EV is
// byte-identical (EXPORT_FASTPATH item 4: metering straight off the caller's
// float32 frame instead of a full-resolution float64 copy).
template <typename T>
void small_preview_impl(const T* in, int w, int h, int max_size,
                        std::vector<double>* out, int* out_w, int* out_h) {
    const int longest = std::max(w, h);
    if (longest <= max_size) {
        const size_t n = static_cast<size_t>(w) * h * 3;
        out->resize(n);
        for (size_t i = 0; i < n; ++i) (*out)[i] = static_cast<double>(in[i]);
        *out_w = w;
        *out_h = h;
        return;
    }
    // skimage.transform.rescale(image, scale, channel_axis=2, order=0):
    // scipy.ndimage.zoom(order=0, mode='mirror', grid_mode=True). output_shape =
    // round(scale * shape) (round-half-to-even); the input coordinate for output
    // index o is (o + 0.5)/zoom - 0.5 with zoom = out/in, rounded to nearest
    // (mirror boundary). For nearest, the value is the source sample at the
    // rounded coordinate.
    //
    // ANTI-ALIASING. The image is float and an output dimension shrinks, so
    // skimage leaves anti_aliasing at its default (None) which resolves to True
    // (skimage 0.26): scipy.ndimage.gaussian_filter (sigma = max(0,(in/out-1)/2)
    // per spatial axis, mode='mirror', truncate=4.0) runs BEFORE the nearest
    // resample. Without it the metered EV diverges from the oracle on every real
    // (>256px) import. We evaluate that separable gaussian FUSED at each sampled
    // source location, reusing build_gaussian_kernel (the exact kernel the
    // order=3 crop_resize stage uses), rather than materialising a full blurred
    // copy — so a full-resolution export does not allocate a second w*h*3 buffer.
    // Gated by tests/test_small_preview_aa.cpp against a skimage golden.
    const double scale = static_cast<double>(max_size) / static_cast<double>(longest);
    int ow = static_cast<int>(std::nearbyint(scale * static_cast<double>(w)));
    int oh = static_cast<int>(std::nearbyint(scale * static_cast<double>(h)));
    ow = std::max(ow, 1);
    oh = std::max(oh, 1);
    out->assign(static_cast<size_t>(ow) * oh * 3, 0.0);
    const double zoom_x = static_cast<double>(ow) / static_cast<double>(w);
    const double zoom_y = static_cast<double>(oh) / static_cast<double>(h);
    auto mirror_index = [](long long idx, int n) -> int {
        if (n == 1) return 0;
        const long long period = 2 * (static_cast<long long>(n) - 1);
        long long m = idx % period;
        if (m < 0) m += period;
        if (m >= n) m = period - m;
        return static_cast<int>(m);
    };
    // Per-axis anti-aliasing gaussian kernels. sigma = max(0,(in/out - 1)/2);
    // build_gaussian_kernel returns radius 0 + empty for sigma <= 0, which we
    // treat as the identity kernel {1.0} so an axis that does not shrink is a
    // strict passthrough (matching the crop_resize "rad==0 -> skip" behaviour).
    std::vector<double> ker_x, ker_y;
    int rad_x = build_gaussian_kernel(
        std::max(0.0, (static_cast<double>(w) / static_cast<double>(ow) - 1.0) / 2.0), &ker_x);
    int rad_y = build_gaussian_kernel(
        std::max(0.0, (static_cast<double>(h) / static_cast<double>(oh) - 1.0) / 2.0), &ker_y);
    if (rad_x == 0) ker_x.assign(1, 1.0);
    if (rad_y == 0) ker_y.assign(1, 1.0);
    // R6 (lossless): the mirrored tap indices are precomputed once per output
    // column/row instead of two modulo walks per tap, and output rows run in
    // parallel. Every output still accumulates the same taps in the same order
    // (kx ascending inside ky ascending), so each value is bit-identical; output
    // rows are independent, so the split cannot change a byte either.
    const int tx = 2 * rad_x + 1, ty = 2 * rad_y + 1;
    std::vector<int> col_idx(static_cast<size_t>(ow) * tx), row_idx(static_cast<size_t>(oh) * ty);
    for (int ox = 0; ox < ow; ++ox) {
        double xx = (static_cast<double>(ox) + 0.5) / zoom_x - 0.5;
        int sx = mirror_index(static_cast<long long>(std::nearbyint(xx)), w);
        for (int kx = -rad_x; kx <= rad_x; ++kx)
            col_idx[static_cast<size_t>(ox) * tx + (kx + rad_x)] =
                mirror_index(static_cast<long long>(sx) + kx, w);
    }
    for (int oy = 0; oy < oh; ++oy) {
        double yy = (static_cast<double>(oy) + 0.5) / zoom_y - 0.5;
        int sy = mirror_index(static_cast<long long>(std::nearbyint(yy)), h);
        for (int ky = -rad_y; ky <= rad_y; ++ky)
            row_idx[static_cast<size_t>(oy) * ty + (ky + rad_y)] =
                mirror_index(static_cast<long long>(sy) + ky, h);
    }
    double* const outp = out->data();
    spk::parallel_for_weighted(0, oh, static_cast<long long>(ow) * tx * ty, [&](int lo, int hi) {
    for (int oy = lo; oy < hi; ++oy) {
        const int* ry = row_idx.data() + static_cast<size_t>(oy) * ty;
        for (int ox = 0; ox < ow; ++ox) {
            const int* cx = col_idx.data() + static_cast<size_t>(ox) * tx;
            // Separable gaussian at (sy, sx): inner x-pass per kernel row, then
            // the y-pass — the same accumulation order as the order=3 stage's
            // full-image prefilter, so the result tracks the oracle's
            // gaussian_filter(...)-then-resize to fp round-off.
            double acc0 = 0.0, acc1 = 0.0, acc2 = 0.0;
#if defined(__clang__)
#pragma clang loop vectorize(disable) interleave(disable)
#endif
            for (int ky = 0; ky < ty; ++ky) {
                const size_t rowbase = static_cast<size_t>(ry[ky]) * w;
                double in0 = 0.0, in1 = 0.0, in2 = 0.0;
                // Keep the scalar, in-order accumulation (no reduction
                // vectorisation under -ffast-math): bit-identity is the contract.
#if defined(__clang__)
#pragma clang loop vectorize(disable) interleave(disable)
#endif
                for (int kx = 0; kx < tx; ++kx) {
                    const double wx = ker_x[static_cast<size_t>(kx)];
                    const size_t si = (rowbase + cx[kx]) * 3;
                    in0 += wx * static_cast<double>(in[si + 0]);
                    in1 += wx * static_cast<double>(in[si + 1]);
                    in2 += wx * static_cast<double>(in[si + 2]);
                }
                const double wy = ker_y[static_cast<size_t>(ky)];
                acc0 += wy * in0;
                acc1 += wy * in1;
                acc2 += wy * in2;
            }
            const size_t di = (static_cast<size_t>(oy) * ow + ox) * 3;
            outp[di + 0] = acc0;
            outp[di + 1] = acc1;
            outp[di + 2] = acc2;
        }
    }
    });
    *out_w = ow;
    *out_h = oh;
}

}  // namespace

namespace {

// Silverphase engine.cpp downscale(): per axis (rows, then columns) a Gaussian
// anti-alias FIR, sigma = max(0, (in/out - 1) / 2), radius int(4 sigma + 0.5),
// scipy 'mirror' edges (spk_sep_fir_acc, mirror = 1); then a bilinear zoom with
// Silverphase's own sample_axis mapping and mirrored ends
// (spk_zoom_bilinear_mirror). Output size = trunc(len * 1600 / long edge).
// The two FIR passes are evaluated fused at the four taps each output pixel
// reads, in float64, so no full-resolution copy is made; Y (the luminance row
// `yr`, of the decoded value when a CCTF decode is requested) is linear, so the
// blur of Y equals Y of the blurred RGB. A frame within the long edge is
// metered as is (Silverphase's `longest <= max_size` branch).
template <typename T>
void silverphase_meter_y(const T* in, int w, int h, const double yr[3], bool decode,
                         AeColorSpace cs, std::vector<double>* y_out, int* ow_out,
                         int* oh_out) {
    auto px = [&](size_t i, int c) {
        double v = static_cast<double>(in[i * 3 + static_cast<size_t>(c)]);
        return decode ? cctf_decode(cs, v) : v;
    };
    const int longest = std::max(w, h);
    if (longest <= kSilverphaseMeterLongEdge) {
        const size_t n = static_cast<size_t>(w) * static_cast<size_t>(h);
        y_out->resize(n);
        for (size_t i = 0; i < n; ++i)
            (*y_out)[i] = yr[0] * px(i, 0) + yr[1] * px(i, 1) + yr[2] * px(i, 2);
        *ow_out = w;
        *oh_out = h;
        return;
    }
    const double scale = static_cast<double>(kSilverphaseMeterLongEdge) / static_cast<double>(longest);
    const int oh = std::max(1, static_cast<int>(static_cast<double>(h) * scale));
    const int ow = std::max(1, static_cast<int>(static_cast<double>(w) * scale));
    auto kernel = [](double factor, std::vector<double>* k) {
        const double sigma = std::max(0.0, (factor - 1.0) / 2.0);
        const int radius = static_cast<int>(4.0 * sigma + 0.5);
        if (sigma <= 0.0 || radius == 0) { k->assign(1, 1.0); return 0; }
        k->assign(static_cast<size_t>(2 * radius + 1), 0.0);
        double total = 0.0;
        for (int i = 0; i <= 2 * radius; ++i) {
            const double x = static_cast<double>(i - radius);
            (*k)[static_cast<size_t>(i)] = std::exp(-0.5 * (x / sigma) * (x / sigma));
            total += (*k)[static_cast<size_t>(i)];
        }
        for (double& v : *k) v /= total;
        return radius;
    };
    std::vector<double> ky, kx;
    const int ry = kernel(static_cast<double>(h) / static_cast<double>(oh), &ky);
    const int rx = kernel(static_cast<double>(w) / static_cast<double>(ow), &kx);
    auto mirror = [](int i, int n) {
        if (n <= 1) return 0;
        const int period = 2 * (n - 1);
        if (i < 0) i = -i;
        if (i >= period) i = i % period;
        if (i >= n) i = period - i;
        return i;
    };
    auto sample_axis = [](int o, int in_len, int out_len, int* i0, int* i1, double* t) {
        long long num = static_cast<long long>(2 * o + 1) * in_len - out_len;
        const long long den = 2LL * out_len;
        const long long top = den * static_cast<long long>(in_len - 1);
        if (num > top) num = 2 * top - num;
        if (num < 0) num = -num;
        const long long base = num / den;
        *t = static_cast<double>(num - base * den) / static_cast<double>(den);
        *i0 = static_cast<int>(base);
        *i1 = std::min(static_cast<int>(base) + 1, in_len - 1);
    };
    // Blurred Y at source (sy, sx): the row FIR, then the column FIR.
    auto blurred_y = [&](int sy, int sx) {
        double acc = 0.0;
        for (int b = -rx; b <= rx; ++b) {
            const int xx = mirror(sx + b, w);
            double col = 0.0;
            for (int a = -ry; a <= ry; ++a) {
                const int yy = mirror(sy + a, h);
                const size_t i = static_cast<size_t>(yy) * static_cast<size_t>(w) + static_cast<size_t>(xx);
                col += ky[static_cast<size_t>(a + ry)] *
                       (yr[0] * px(i, 0) + yr[1] * px(i, 1) + yr[2] * px(i, 2));
            }
            acc += kx[static_cast<size_t>(b + rx)] * col;
        }
        return acc;
    };
    y_out->assign(static_cast<size_t>(ow) * static_cast<size_t>(oh), 0.0);
    // The row count (<=1600) is below parallel_for's default 8192-item
    // threshold, but every row performs four complete FIR evaluations per
    // output pixel. Schedule by that real workload, not the number of rows.
    // Each pixel keeps the exact same evaluation and summation order.
    parallel_for_weighted(0, oh, 4LL * ow * (2 * ry + 1) * (2 * rx + 1), [&](int lo, int hi) {
        for (int oy = lo; oy < hi; ++oy) {
            int ya, yb;
            double ty;
            sample_axis(oy, h, oh, &ya, &yb, &ty);
            for (int ox = 0; ox < ow; ++ox) {
                int xa, xb;
                double tx;
                sample_axis(ox, w, ow, &xa, &xb, &tx);
                const double a = blurred_y(ya, xa), b = blurred_y(ya, xb);
                const double d = blurred_y(yb, xa), e = blurred_y(yb, xb);
                const double top = a + tx * (b - a);
                const double bot = d + tx * (e - d);
                (*y_out)[static_cast<size_t>(oy) * static_cast<size_t>(ow) + static_cast<size_t>(ox)] =
                    top + ty * (bot - top);
            }
        }
    });
    *ow_out = ow;
    *oh_out = oh;
}

// The Silverphase intents' whole meter: their own frame, their own statistic.
template <typename T>
double measure_silverphase_intent(const T* image, int w, int h, AeColorSpace cs,
                                  bool apply_cctf_decoding, AeMethod method) {
    const YRow r = y_row(cs);
    const double yr[3] = {r.r, r.g, r.b};
    std::vector<double> Y;
    int mw = 0, mh = 0;
    silverphase_meter_y(image, w, h, yr, apply_cctf_decoding, cs, &Y, &mw, &mh);
    double ev = silverphase_intent_ev(Y, mw, mh, method);
    if (std::isinf(ev) || std::isnan(ev)) ev = 0.0;
    return ev;
}

}  // namespace

void small_preview(const double* in, int w, int h, int max_size,
                   std::vector<double>* out, int* out_w, int* out_h) {
    small_preview_impl(in, w, h, max_size, out, out_w, out_h);
}

double apply_auto_exposure(double* image, int w, int h, AeColorSpace cs,
                           bool apply_cctf_decoding, AeMethod method,
                           bool known_method, int preview_max_size) {
    double ev;
    if (known_method && ae_method_is_silverphase(method)) {
        ev = measure_silverphase_intent(image, w, h, cs, apply_cctf_decoding, method);
    } else {
        std::vector<double> prev;
        int pw = 0, ph = 0;
        small_preview(image, w, h, preview_max_size, &prev, &pw, &ph);
        ev = measure_autoexposure_ev(prev.data(), pw, ph, cs, apply_cctf_decoding,
                                     method, known_method);
    }
    const double gain = std::pow(2.0, ev);
    const size_t n = static_cast<size_t>(w) * h * 3;
    // Full-resolution f64 gain, 37.5 M elements at 12.5 MP, previously serial.
    // Each element is scaled independently, so chunking cannot change a value.
    spk::parallel_for(0, static_cast<int>(n), [&](int lo, int hi) {
        for (int i = lo; i < hi; ++i) image[i] *= gain;
    });
    return ev;
}

double measure_auto_exposure_ev_f32(const float* image, int w, int h,
                                    AeColorSpace cs, bool apply_cctf_decoding,
                                    AeMethod method, bool known_method,
                                    int preview_max_size) {
    if (known_method && ae_method_is_silverphase(method))
        return measure_silverphase_intent(image, w, h, cs, apply_cctf_decoding, method);
    std::vector<double> prev;
    int pw = 0, ph = 0;
    small_preview_impl(image, w, h, preview_max_size, &prev, &pw, &ph);
    return measure_autoexposure_ev(prev.data(), pw, ph, cs, apply_cctf_decoding,
                                   method, known_method);
}

}  // namespace spk

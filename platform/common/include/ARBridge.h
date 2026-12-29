/* Argentroom portable native photo-development bridge. GPL-3.0-or-later.
 * A deliberately small C ABI shared by native Apple and HarmonyOS clients. */
#ifndef ARGENTROOM_AR_BRIDGE_H
#define ARGENTROOM_AR_BRIDGE_H
#include <stdint.h>
#include "ARToneCurve.h"
#include "ARDevelopment.h"
#include <stddef.h>
#include "ARCameraProject.h"
#ifdef __cplusplus
extern "C" {
#endif
typedef struct ARContext ARContext;
typedef struct ARCancel ARCancel;
typedef struct ARLinearRaw ARLinearRaw;

enum {
    AR_ROUTE_LEGACY_AUTO=0, AR_ROUTE_PRINT=1, AR_ROUTE_DIRECT_SCAN=2, AR_ROUTE_DI=3
};
typedef struct {
    const char* film_id;        /* exact bundled profile identifier */
    const char* print_id;       /* NULL/empty uses film target print; slides scan directly */
    float film_ev;              /* negative exposure in stops */
    float print_ev;             /* paper exposure adjustment in stops */
    float halation_amount;      /* 0..4 */
    float headroom_ev;          /* 0..8; only stock-compatible halation uses it */
    int32_t fast;               /* 1 Fast / 0 Exact, CPU */
    int32_t grain;
    int32_t auto_exposure;
    float camera_highlights;     /* scene-linear gain, neutral 0, -100..100 */
    float camera_shadows;
    float camera_whites;
    float camera_blacks;
    // Empty disables film edge and preserves existing recipes byte-for-byte.
    // Real physical overscan, upright source fit, no implicit crop.
    const char* frame_format;
    float frame_fog;             /* 0..4 */
    float frame_leaks;           /* 0..4 */
    // The same crop coordinates as Android: center uses the corresponding
    // source axis, size uses the longest source edge, upright source space.
    int32_t crop_active;
    float crop_center_x,crop_center_y,crop_size_x,crop_size_y;
    // Optical print highlight expansion, as in Android's physical paper
    // model. Legacy native recipes leave it zero; not display HDR.
    int32_t print_extended_range;
    // Explicit native presentation routes; zero preserves the previous
    // automatic positive direct scan / negative print behavior.
    int32_t output_route;
    int32_t digital_blue_compensation;
    /* Creative display controls after real spectral development; zero is
     * a strict no-op. Saturation/vibrance -100..100, gamut softness 0..100. */
    float grade_saturation,grade_vibrance,grade_gamut;
    /* Non-photographic execution budget; 0 auto ≤3, 1 serial fallback. */
    int32_t grade_worker_limit;
    /* Relative creative WB in actual linear ProPhoto, before exposure
     * metering and optical simulation. 0/0 leaves all old paths unchanged. */
    float creative_temperature,creative_tint;
    /* Clockwise manual turn after EXIF/LibRaw upright decode and before
     * metering/crop/film. 0,90,180,270 only; default 0 is the old path. */
    int32_t manual_rotation;
    /* Shared physical engine scan-stage tone curve, not a post-render
     * approximating filter. Original defaults remain inactive. */
    ARToneCurve tone_curve;
    int32_t film_development_seconds,print_development_seconds;
    // Additive source ABI; rebuild native clients together with the core.
    // Legacy model 0 leaves the stored lens value optically inert. Zero
    // gamma is the historic aggregate-init sentinel for unity.
    float enlarger_lens_blur_um,film_gamma,print_gamma;
    int32_t lens_blur_model,print_midgray_model;
} AROptions;

typedef struct {
    uint8_t* rgba;
    int32_t width;
    int32_t height;
    size_t byte_count;
} ARImage;

/* Actual encoded display-preview histogram, never sensor RAW clipping.
 * 64 bins per channel and encoded Rec.709-like luma; counts include any
 * printed scene edge. A bounded sample is used only above max_samples. */
typedef struct {
    uint32_t red[64],green[64],blue[64],luma[64];
    uint32_t samples,near_black,near_white,any_high_channel;
} ARDisplayHistogram;
int32_t ar_display_histogram(const uint8_t* rgba,size_t byte_count,int32_t width,int32_t height,
                            uint32_t max_samples,ARDisplayHistogram* histogram);

/* Context owns an engine and its immutable bundled assets. Use one context per
 * serialized render service. Destroy only after all its renders have completed. */
ARContext* ar_create(const char* assets_directory);
void ar_destroy(ARContext* context);
void ar_default_options(AROptions* options);
/* Exact shared engine crop box for UI/reference presentation. */
int32_t ar_crop_rect(int32_t width,int32_t height,float cx,float cy,float sx,float sy,
                     int32_t* x,int32_t* y,int32_t* crop_width,int32_t* crop_height);

ARCancel* ar_cancel_create(void);
void ar_cancel_request(ARCancel* cancel);
void ar_cancel_destroy(ARCancel* cancel);

/* Opaque sRGB RGBA8 input from platform's colour-managed image decoder.
 * The caller must flatten transparent pixels first. Returned RGBA8 is encoded
 * sRGB and owned by ARImage; ar_image_free releases it. Returns zero on success,
 * seven for cancellation, or the core's actual error code. No pixel fallback. */
int32_t ar_render(ARContext* context, const uint8_t* rgba, size_t byte_count,
                 int32_t width, int32_t height, const AROptions* options,
                 ARCancel* cancel, ARImage* output);
/* Compact opaque extended-linear sRGB D65 RGBA32F in place to packed
 * linear ROMM D50 RGB32F. Native endian. Caller owns aligned storage.
 * Supply exactly 4*pixel_count floats. Discard on error (partial writes). */
int32_t ar_pack_linear_romm(float* rgba, size_t float_count);
/* Borrow tightly packed, finite linear ROMM RGB floats for this call only.
 * Output ownership, encoding and cancellation match ar_render. */
int32_t ar_render_linear_romm(ARContext* context, const float* rgb, size_t float_count,
                              int32_t width, int32_t height, const AROptions* options,
                              ARCancel* cancel, ARImage* output);
/* Only a disposable exclusive linear source, never a retained reference
 * or cached input. Caller retains allocation ownership but must discard
 * it after this call; a selected creative WB transforms it in place. */
int32_t ar_render_linear_romm_disposable(ARContext* context,float* rgb,size_t count,int32_t w,int32_t h,
                                        const AROptions* options,ARCancel* cancel,ARImage* out);
/* Prepare only a fresh private linear RGB buffer for several proofs
 * sharing the same creative WB. Render the prepared buffer with zero
 * creative WB to avoid a second application; discard on error. */
int32_t ar_prepare_linear_romm_creative(float* rgb,size_t count,float temperature,float tint,ARCancel* cancel);
/* Exclusive dedicated proof source, not a retained editor/reference
 * buffer. Reorders coordinates once; the caller must remember the new
 * dimensions, pass zero rotation on subsequent borrows and discard on
 * cancellation or failure. No pixel resampling. */
int32_t ar_prepare_linear_romm_rotation(float* rgb,size_t count,int32_t width,int32_t height,
                                        int32_t degrees,ARCancel* cancel);
/* Colour-managed sRGB8 JPEG fallback. Same ownership as ar_render. */
int32_t ar_render_jpeg_srgb(ARContext* context, const uint8_t* rgba, size_t byte_count,
                            int32_t width, int32_t height, const AROptions* options,
                            ARCancel* cancel, ARImage* output);
/* Known standard encoded JPEG pixel coordinates, NOT an arbitrary ICC guess.
 * 1 = sRGB, 2 = Display P3, 3 = Adobe RGB (1998). The platform must obtain the
 * actual colourspace of its decoded bytes. No early clipping to sRGB. */
int32_t ar_render_jpeg_color(ARContext* context, const uint8_t* rgba, size_t byte_count,
                             int32_t width, int32_t height, int32_t encoding,
                             const AROptions* options, ARCancel* cancel, ARImage* output);
typedef struct {
    int32_t width, height;       /* actual decoded dimensions before pixel ceiling */
    int32_t effective_bits, processed_bits;
    int32_t pixel_layout, packing;
    int32_t compression;
    int32_t half_size_requested, subsample_step;
    int32_t decode_status, libraw_code;
    int32_t stored_bits,linearized_maximum,linearization_distinct_values;
} ARRawInfo;
typedef struct {
    int32_t preview;            /* half-size proxy; never used for an export */
    int32_t pixel_ceiling;      /* output maximum pixels; never enlarged */
    int32_t edge_ceiling;       /* proxy edge ceiling */
    int32_t white_balance;      /* 0 AsShot, 1 Daylight, 2 Tungsten, 3 Custom, 4 experimental calibrated DNG */
    double temperature_k, tint;
    uint64_t admitted_bytes;    /* caller measured budget, zero = conservative native baseline */
    // If present, preview/export limits describe real retained crop pixels,
    // with separate finite full-frame source ceilings.
    int32_t crop_active;
    float crop_size_x,crop_size_y;

} ARRawOptions;
int32_t ar_raw_available(void);
/* Immutable decoded linear buffer. Reuse the same proxy across recipe changes;
 * destroy only once all its synchronous render operations have finished. */
int32_t ar_decode_raw_fd(int32_t source_fd, int32_t scratch_fd, const ARRawOptions* options,
                         ARCancel* cancel, ARRawInfo* info, ARLinearRaw** output);
void ar_linear_raw_destroy(ARLinearRaw* raw);
/* Actual retained FP32 proxy pixel count after the ceiling/resample, distinct
 * from ARRawInfo's original decoded dimensions. Zero if unavailable. */
uint64_t ar_linear_raw_pixel_count(const ARLinearRaw* raw);
/* Exclusive fresh RAW: applies the creative transform at most once. The
 * prepared proxy is read-only afterward and may only develop a matching
 * creative WB. It cannot serve as an unaltered original comparison. */
int32_t ar_prepare_linear_raw_creative(ARLinearRaw* raw,const AROptions* options,ARCancel* cancel);
/* Exclusive dedicated proof source, retained in the requested upright
 * rotation. Matching recipe borrows only; it cannot act as original
 * reference or be turned a second time. */
int32_t ar_prepare_linear_raw_rotation(ARLinearRaw* raw,int32_t degrees,ARCancel* cancel);
/* Consume decoded disposable storage, even on cancellation/error. The
 * owning shell remains the caller's and must be destroyed once. */
int32_t ar_render_linear_raw_consuming(ARContext* context,ARLinearRaw* raw,const AROptions* options,
                                      ARCancel* cancel,ARImage* output);
int32_t ar_render_linear_raw(ARContext* context,const ARLinearRaw* raw,const AROptions* options,
                            ARCancel* cancel,ARImage* output);
/* Colour-managed SDR reference to the actual decoded scene-linear pixels,
 * not an embedded JPEG or camera-rendered original. */
int32_t ar_linear_raw_reference(const ARLinearRaw* raw,ARCancel* cancel,ARImage* output);
/* Same input-reference transform over only the actual cropped coordinates;
 * no full-frame RGBA allocation merely to display a small selected region. */
int32_t ar_linear_raw_reference_crop(const ARLinearRaw* raw,const AROptions* crop,
                                     ARCancel* cancel,ARImage* output);
void ar_default_raw_options(ARRawOptions* options);
/* Actual linear ProPhoto RAW decode, without a JPEG/8-bit intermediary.
 * Both descriptors remain caller-owned. Open a fresh source_fd for each call
 * (its read offset is consumed). scratch_fd must be a private empty, unlinked
 * writable regular file; decoder snapshots into its own private read mapping.
 * Requires a film recipe. No display-referred path is used.
 * Failure is typed and never falls back to an embedded thumbnail. */
int32_t ar_render_raw_fd(ARContext* context, int32_t source_fd, int32_t scratch_fd,
                        const ARRawOptions* raw_options, const AROptions* options,
                        ARCancel* cancel, ARRawInfo* info, ARImage* output);
/* Native SDR source reference: same upright manual turn and selected crop
 * as development, copied directly from the real input pixels. */
int32_t ar_reference_rgba(const uint8_t* rgba,size_t bytes,int32_t width,int32_t height,
                          const AROptions* geometry,ARCancel* cancel,ARImage* output);
void ar_image_free(ARImage* image);
const char* ar_last_error(void);
#ifdef __cplusplus
}
#endif
#endif

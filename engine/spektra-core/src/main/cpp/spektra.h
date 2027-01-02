/*
 * Argentroom for Android — native engine C API.
 * Copyright (C) 2026 Argentroom Android contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later
 * version. See <https://www.gnu.org/licenses/>.
 *
 * Port of spektrafilm (GPLv3) by Andrea Volpato — film modeling powered by spektrafilm.
 *
 * --------------------------------------------------------------------------------
 * This header is the stable contract between the JVM/JNI layer and the native
 * engine. It mirrors argentroom's public surface: simulate(image, params) and the
 * RuntimePhotoParams tree. The engine behind it is fully implemented and
 * parity-gated (39 host gates, .github/workflows/ci.yml `engine-parity`).
 * --------------------------------------------------------------------------------
 */
#ifndef SPEKTRA_H
#define SPEKTRA_H

#include <cstdint>
#include <cstddef>

#ifdef __cplusplus
extern "C" {
#endif

/* Spectral working shape, matching argentroom/config.py exactly:
 * SpectralShape(380, 780, 5) -> 81 samples at 5 nm. */
#define SPK_SPECTRAL_MIN_NM 380
#define SPK_SPECTRAL_MAX_NM 780
#define SPK_SPECTRAL_STEP_NM 5
#define SPK_SPECTRAL_SAMPLES 81

/* Max control points per tone-curve channel (master / R / G / B). 16 matches the
 * Lightroom point-curve cap and keeps spk_params a fixed-size POD across JNI. */
#define SPK_TONE_MAX_PTS 16

typedef enum {
    SPK_OK = 0,
    SPK_ERR_BAD_ARGS = 1,
    SPK_ERR_PROFILE_NOT_FOUND = 2,
    SPK_ERR_ASSET_IO = 3,
    SPK_ERR_OOM = 4,
    SPK_ERR_INTERNAL = 5,
    SPK_ERR_PROFILE_INVALID = 6,
    SPK_ERR_CANCELLED = 7,
} spk_status;

/* Cooperative cancellation callback used by the additive cancellable entry
 * points below. Return non-zero to stop at the next deterministic stage/row
 * boundary. The callback is invoked synchronously on the calling thread. */
typedef int (*spk_cancel_check)(void* user_data);

/* RGB→spectral upsampling method (settings.rgb_to_raw_method). */
typedef enum { SPK_RGB2RAW_HANATOS2025 = 0, SPK_RGB2RAW_MALLETT2019 = 1 } spk_rgb2raw;

/* White-balance mode for RAW import (mirrors the GUI 'import raw' modes). */
typedef enum {
    SPK_WB_AS_SHOT = 0, SPK_WB_DAYLIGHT = 1, SPK_WB_TUNGSTEN = 2, SPK_WB_CUSTOM = 3
} spk_wb_mode;

/* Optical diffusion-filter family (DiffusionFilterParams.filterFamily). Zero is
 * the ABI/missing-getter sentinel and retains the historical Black Pro-Mist
 * behavior for callers that do not populate the appended tail. The non-zero
 * values map to native DiffusionFamily ordinal + 1. */
typedef enum {
    SPK_DIFFUSION_DEFAULT = 0,
    SPK_DIFFUSION_GLIMMERGLASS = 1,
    SPK_DIFFUSION_BLACK_PRO_MIST = 2,
    SPK_DIFFUSION_PRO_MIST = 3,
    SPK_DIFFUSION_CINEBLOOM = 4,
} spk_diffusion_family;

/* Opaque engine handle. Holds asset manager, profile catalog, and LUT caches. */
typedef struct spk_engine spk_engine;

/* A linear, scene-referred image buffer (planar interleaved RGB, row-major). */
typedef struct {
    float*   data;       /* length = width*height*3, linear (gamma 1.0) */
    int32_t  width;
    int32_t  height;
    int32_t  color_space; /* spk_color_space of `data` (e.g. linear ProPhoto/ACES) */
} spk_image;

/* Output color spaces (io.output_color_space). */
typedef enum {
    SPK_CS_SRGB = 0, SPK_CS_ADOBE_RGB = 1, SPK_CS_PROPHOTO = 2,
    SPK_CS_REC2020 = 3, SPK_CS_ACES2065_1 = 4, SPK_CS_LINEAR_SRGB = 5
} spk_color_space;

typedef enum {
    SPK_GPU_EXPORT_OFF = 0,
    SPK_GPU_EXPORT_FAST_NOISE = 1, /* Retains the legacy opt-in C API behavior. */
    SPK_GPU_EXPORT_CPU_NOISE = 2
} spk_gpu_export_mode;

/*
 * Flat parameter struct mirroring RuntimePhotoParams (see SpektraParams.kt and
 * argentroom/runtime/params_schema.py). Kept flat (no nested allocations) so it
 * marshals trivially across JNI. This is the full honoured surface — every field
 * below is consumed by the engine unless its own doc says otherwise. Profiles are
 * passed by name and resolved from bundled assets.
 */
typedef struct {
    const char* film_profile;   /* e.g. "kodak_portra_400" */
    const char* print_profile;  /* e.g. "kodak_portra_endura" */

    /* camera */
    float exposure_compensation_ev;
    int32_t auto_exposure;        /* bool */
    float lens_blur_um;
    float film_format_mm;
    /* auto-exposure metering pattern (CameraParams.auto_exposure_method). Only
     * consumed when auto_exposure != 0. NULL => the schema default
     * "center_weighted". Allowed: "center_weighted" (default), "average",
     * "median", "partial", "matrix", "multi_zone", "highlight_weighted", plus
     * Silverphase's RFC-015 intents "balanced", "center", "protect_highlights",
     * "protect_shadows", plus the opt-in adaptive_matrix (metered on the original
     * scene before preview downsampling). Silverphase's intents use a 1600 px preview, as its session
     * meter is). An unrecognised string reproduces the oracle's else-branch
     * (EV = 0). */
    const char* auto_exposure_method;

    /* enlarger */
    float y_filter_shift, m_filter_shift;
    float preflash_exposure;
    int32_t normalize_print_exposure; /* bool */

    /* film rendering toggles */
    float density_curve_gamma;
    int32_t grain_active;             /* bool */
    int32_t halation_active;          /* bool */
    int32_t dir_couplers_active;      /* bool */
    int32_t glare_active;             /* bool */

    /* io / settings */
    int32_t scan_film;                /* bool: skip print, scan negative directly */
    spk_color_space output_color_space;
    int32_t output_cctf_encoding;     /* bool */
    spk_rgb2raw rgb_to_raw_method;
    int32_t preview_max_size;         /* downscale target for simulate_preview */

    /* ====================================================================
     * Full RuntimePhotoParams surface (appended; existing fields/offsets above
     * are unchanged so the marshalled prefix stays compatible). Every field is
     * initialised to its physical default by the JNI marshaller (and by
     * spk_default_params for host tests) so a default-constructed SpektraParams
     * reproduces the goldens byte-for-byte. RGB triples are fixed-size [3]
     * arrays; Pairs are [2] arrays.
     * ==================================================================== */

    /* --- camera (extended) --- */
    float camera_filter_uv[3];        /* (strength, center_nm, sigma_nm) */
    float camera_filter_ir[3];        /* (strength, center_nm, sigma_nm) */
    /* camera diffusion filter (Black Pro-Mist family) */
    int32_t camera_diffusion_active;  /* bool */
    float camera_diffusion_strength;
    float camera_diffusion_spatial_scale;
    float camera_diffusion_halo_warmth;
    float camera_diffusion_core_intensity;
    float camera_diffusion_core_size;
    float camera_diffusion_halo_intensity;
    float camera_diffusion_halo_size;
    float camera_diffusion_bloom_intensity;
    float camera_diffusion_bloom_size;

    /* --- enlarger (extended) --- */
    float print_exposure;
    int32_t print_exposure_compensation;  /* bool */
    float y_filter_neutral, m_filter_neutral, c_filter_neutral;
    /* Equivalent negative-plane Gaussian sigma in micrometres, 0..20.
     * Spatial projection of transmitted light before paper development.
     * Zero is the unchanged historical pipeline. */
    float enlarger_lens_blur;
    float preflash_y_filter_shift, preflash_m_filter_shift;
    /* enlarger diffusion filter */
    int32_t enlarger_diffusion_active;    /* bool */
    float enlarger_diffusion_strength;
    float enlarger_diffusion_spatial_scale;
    float enlarger_diffusion_halo_warmth;
    float enlarger_diffusion_core_intensity;
    float enlarger_diffusion_core_size;
    float enlarger_diffusion_halo_intensity;
    float enlarger_diffusion_halo_size;
    float enlarger_diffusion_bloom_intensity;
    float enlarger_diffusion_bloom_size;

    /* --- scanner --- */
    float scanner_lens_blur;
    float scanner_unsharp[2];          /* (sigma, amount) */
    int32_t scanner_white_correction;  /* bool */
    int32_t scanner_black_correction;  /* bool */
    float scanner_white_level;
    float scanner_black_level;

    /* --- film rendering: grain --- */
    int32_t grain_sublayers_active;    /* bool */
    float grain_particle_area_um2;
    float grain_particle_scale[3];
    float grain_particle_scale_layers[3];
    float grain_density_min[3];
    float grain_uniformity[3];
    float grain_blur;
    float grain_blur_dye_clouds_um;
    float grain_micro_structure[2];    /* (blur_um, sigma_nm) */
    int32_t grain_n_sub_layers;

    /* --- film rendering: halation --- */
    float halation_scatter_amount;
    float halation_scatter_spatial_scale;
    float halation_halation_amount;
    float halation_halation_spatial_scale;
    float halation_scatter_core_um[3];
    float halation_scatter_tail_um[3];
    float halation_scatter_tail_weight[3];
    float halation_boost_ev;
    float halation_boost_range;
    float halation_protect_ev;
    float halation_strength[3];
    float halation_first_sigma_um[3];
    int32_t halation_n_bounces;
    float halation_bounce_decay;
    int32_t halation_renormalize;      /* bool */

    /* --- film rendering: DIR couplers --- */
    float dir_amount;
    float dir_inhibition_samelayer;
    float dir_inhibition_interlayer;
    float dir_gamma_samelayer_rgb[3];
    float dir_gamma_interlayer_r_to_gb[2];
    float dir_gamma_interlayer_g_to_rb[2];
    float dir_gamma_interlayer_b_to_rg[2];
    float dir_diffusion_size_um;
    float dir_diffusion_tail_um;
    float dir_diffusion_tail_weight;

    /* --- film/print rendering: glare --- */
    float glare_percent;
    float glare_roughness;
    float glare_blur;
    int32_t print_glare_active;        /* bool (print_render.glare.active) */
    float print_glare_percent;
    float print_glare_roughness;
    float print_glare_blur;
    float print_density_curve_gamma;

    /* --- print rendering: s023 density-curve morph (opt-in, default off) ---
     * print_render.density_curves_morph. When print_morph_active is false (the
     * default) the print develop uses the stored density_curves table and the
     * output is byte-identical to the parity goldens. */
    int32_t print_morph_active;        /* bool */
    float print_morph_gamma_factor;
    float print_morph_gamma_factor_fast;
    float print_morph_gamma_factor_slow;
    float print_morph_gamma_factor_red;
    float print_morph_gamma_factor_green;
    float print_morph_gamma_factor_blue;
    float print_morph_developer_exhaustion;  /* [0,1] */

    /* --- io (extended) --- */
    int32_t input_cctf_decoding;       /* bool */
    int32_t crop;                      /* bool */
    float crop_center[2];
    float crop_size[2];
    float upscale_factor;

    /* --- settings (extended) --- */
    int32_t apply_hanatos_window;      /* bool */
    int32_t apply_hanatos_surface;     /* bool */
    float spectral_gaussian_blur;
    /* OPT-IN 3D-LUT acceleration of the spectral density->log_xyz transforms.
     * Both default 0/false (spk_default_params) so the default engine path is the
     * direct, bit-exact spectral evaluation and never constructs a LUT.
     *   use_scanner_lut: WIRED. Gates the scanner LUT in scan() for BOTH the
     *     scan_film route (run_scan) and the print-scan route (run_print). When
     *     on, density_cmy->log_xyz is PCHIP-interpolated through a per-channel 3D
     *     LUT built at lut_resolution (NOT bit-exact by design). Error is
     *     profile/domain dependent: at LUT17 the locked D50 fixture is <=5e-5,
     *     while K75P 2383/2393 are about 0.0040/0.0073 vs direct. Each mode is
     *     independently oracle-gated by tests/test_scanner_lut_e2e.cpp.
     *   use_enlarger_lut: WIRED (opt-in, default off). LUT-accelerates the enlarger
     *     expose on the print route (printing.cpp::print_expose), mirroring the
     *     oracle's spectral_compute_enlarger: cmy film density ->
     *     _film_cmy_to_print_log_raw is PCHIP-interpolated through a per-channel 3D
     *     LUT built at lut_resolution over [-grain.density_min, nanmax(film density
     *     curves)]. Within ~5e-5 of the direct path (NOT bit-exact by design); the
     *     default (off) path is byte-identical. Gated by
     *     tests/test_enlarger_lut_e2e.cpp. */
    int32_t use_enlarger_lut;          /* bool (wired: opt-in enlarger LUT) */
    int32_t use_scanner_lut;           /* bool (wired: opt-in scanner LUT) */
    int32_t lut_resolution;            /* LUT steps/axis; clamped to [2,192] */
    int32_t neutral_print_filters_from_database; /* bool */

    /* GPU preview fast-path (GPU M1, #146; preview-only per the #149 law
     * revision — export always renders on the CPU path).
     *   gpu_preview: WIRED (user toggle, Settings > "GPU preview"). Default 0.
     *     Consulted ONLY by spk_simulate_preview, which forwards it into
     *     allow_gpu_scan; spk_simulate (export) and spk_simulate_tap ignore it,
     *     so the bit-exact parity surface is untouched. When the preview frame
     *     is eligible, scan() runs density->RGB through the Vulkan fp32 kernel
     *     (~2e-6 vs the CPU chain per the PR #145 device probe) after a
     *     one-time on-device self-check; any failure falls back to the CPU for
     *     that frame (see runtime/stages/scanning.h ScanningParams::allow_gpu).
     *   allow_gpu_scan: INTERNAL. Set by spk_simulate_preview from gpu_preview;
     *     every other caller leaves it 0 (spk_default_params zeroes it, the JNI
     *     marshaller never writes it, and spk_simulate_tap / spk_bake_cube_lut
     *     hard-zero it defensively). spk_simulate honours it because the preview
     *     entry funnels through it — direct C callers must keep it 0. */
    int32_t gpu_preview;               /* bool (wired: preview-only GPU offload toggle) */
    /* EXPERIMENTAL GPU export (GPU M4 seed, #149 option B). Default 0. When set,
     * spk_simulate (export) routes the scan stage through the GPU under the SAME
     * one-time on-device self-check as the preview path — "oracle-verified on
     * your device": the CPU engine stays the ground truth and the automatic
     * per-frame fallback. Full-res exports are dispatched in slices (the host
     * handles > 4.19M px). spk_simulate_tap / spk_bake_cube_lut still force the
     * CPU path. Off by default, so a plain export is byte-identical to today. */
    int32_t gpu_export;                /* spk_gpu_export_mode (default OFF). */
    int32_t allow_gpu_scan;            /* INTERNAL: preview/export entry latch, keep 0 */

    /* --- gamut compression (opt-in; both default to the byte-identical sentinel) ---
     * Ordinals mirror model/gamut_compression.h's enum classes EXACTLY:
     *   output_gamut_compress  (OutputGamutCompress): 0 = kLegacyClip (DEFAULT; the
     *     engine's existing final np.clip in scanning, byte-identical to every golden),
     *     1 = kOff (NOTE: currently behaves exactly like kLegacyClip — the final
     *     clip is unconditional in scan(); a true no-clip mode is an open item),
     *     2 = kAcesRgc (ACES RGC v1.3 knee in the linear output space),
     *     3 = kOklch and 4 = kOklrab (IMPLEMENTED, each with its own CI gate:
     *     test_gamut_out_oklch / test_gamut_out_oklrab),
     *     5..6 = kJzazbz / kCam16ucs (perceptual chroma + lightness knees).
     *   input_gamut_compress   (InputGamutCompress): 0 = kOff (DEFAULT; the filming
     *     tc_lut is built exactly as before, byte-identical), 1 = kXy (radial-to-locus
     *     chromaticity bake into the tc_lut), 2 = kOklch (reserved / not yet ported),
     *     3 = kStockObserver (XY plus a stock-specific exposure fit on colour films
     *     with the adaptation window, no custom surface and no spectral blur),
     *     4 = kCat16Xy (CAT16 D55 alignment and spectral-locus compression).
     * The Reinhard knee uses the oracle production default (0, 1, 6) baked into
     * ScanningParams / build_filming_tc_lut and is not (yet) user-exposed. The default
     * (0/0) keeps the whole render + export path bit-exact with every existing golden;
     * output_gamut_compress is consumed in scan() (both routes), input_gamut_compress
     * is folded into the filming tc_lut + both film-density cache keys. */
    int32_t output_gamut_compress;
    int32_t input_gamut_compress;

    /* --- tone curve (NEW, optional; applied to final display RGB) ---
     * A Lightroom-style point curve on the output RGB, per channel. Control points
     * are (x,y) in [0,1] with x strictly increasing; a master curve applies to all
     * channels and per-R/G/B curves apply first. Default OFF / identity:
     * tone_curve_active = 0 and all counts 0 => strict no-op, so the parity goldens
     * (which carry no curve) stay bit-exact. A count < 2 for any curve is identity. */
    int32_t tone_curve_active;         /* bool; 0 => stage skipped entirely */
    int32_t tone_curve_master_n;       /* master control-point count (0..SPK_TONE_MAX_PTS) */
    float   tone_curve_master_x[SPK_TONE_MAX_PTS];
    float   tone_curve_master_y[SPK_TONE_MAX_PTS];
    int32_t tone_curve_rgb_n[3];       /* per-channel R,G,B point counts */
    float   tone_curve_rgb_x[3][SPK_TONE_MAX_PTS];
    float   tone_curve_rgb_y[3][SPK_TONE_MAX_PTS];

    /* --- runtime render control (NOT a photographic parameter) ---
     * Opt-out of the engine's full-buffer render memos (both film-density
     * slots + the print-density slot) for a ONE-SHOT render. The memo keys
     * FNV-hash the ENTIRE input buffer (float64 rgb / float32 film density) —
     * hundreds of ms at 12 MP, plus two full-size result copies held in the
     * engine — pure overhead for a render whose key can never be re-used
     * (export, magnifier crop). The memos are transparent perf artifacts
     * (byte-identical hit or miss), so this flag CANNOT change output pixels;
     * it also leaves any warm slot untouched rather than evicting it.
     * Default 0: memos stay active — previews and every existing caller are
     * unchanged. Does not affect the tc_lut cache or the spectral 3D-LUT memo
     * (their keys are cheap).
     * NOTE this flag is also the gate for the DIRECT float32 filming path
     * (EXPORT_FASTPATH item 4): when it is set and the geometry is a no-op,
     * filming reads the caller's float32 frame via expose_f32_gain and the
     * float64 image is never materialized — byte-identical by construction
     * (f32→f64 widening is exact) and gated by the same scenario G
     * (direct-vs-materialized memcmp, AE-on and spatial-on included). */
    int32_t disable_buffer_memos;

    /* --- additive selector fields (ABI-stable tail) ---
     * These fields were previously exposed by Kotlin but never reached native.
     * They live at the tail so the original flat-struct prefix remains stable. */
    const char* enlarger_illuminant;    /* e.g. "TH-KG3" */
    const char* input_color_space;      /* only "ProPhoto RGB" is supported */
    int32_t camera_diffusion_family;    /* spk_diffusion_family */
    int32_t enlarger_diffusion_family;  /* spk_diffusion_family */

    /* --- scene latitude mapping (opt-in, Android-only; NOT an oracle stage) ---
     * model/scene_latitude.h. A smooth highlight/shadow knee in stops from the
     * metered mid-grey, applied to the scene-linear RGB right before the film
     * is exposed. scene_latitude_active = 0 (the default) or both rooms 0 runs
     * nothing, so every golden stays byte-identical. Idea from SpektraLab
     * RFC-023 (GPL-3.0-or-later); independent implementation. */
    int32_t scene_latitude_active;          /* bool */
    float scene_latitude_highlight_knee;    /* stops above mid-grey, default 1 */
    float scene_latitude_highlight_room;    /* stops, 0 = side off, default 2.5 */
    float scene_latitude_shadow_knee;       /* stops, default -2 */
    float scene_latitude_shadow_room;       /* stops, 0 = side off, default 0 */
    float scene_latitude_rolloff;           /* knee order [1,4], default 2 */
    float scene_latitude_max_lift;          /* shadow lift bound, stops, default 4 */
    /* Explicit padding so the struct ends on its 8-byte (LP64) alignment with no
     * implicit tail padding: params_manifest.h asserts the last named field ends
     * exactly at sizeof(spk_params). Always 0; never read. */
    int32_t reserved_tail_pad0;

    /* --- date-back imprint (opt-in, Android-only; NOT an oracle stage) ---
     * model/date_stamp.h. Seven-segment LED digits exposed ONTO the negative in
     * filming.expose() (after scene latitude), so they develop, halate and grain
     * with the picture. date_stamp_active = 0 (the default) runs nothing. Idea
     * from SpektraLab RFC-031 (GPL-3.0-or-later); independent implementation. */
    const char* date_stamp_text;        /* digits, space, ' - . : /; NULL = none */
    int32_t date_stamp_active;          /* bool */
    int32_t date_stamp_corner;          /* 0 BR, 1 BL, 2 TR, 3 TL */
    float date_stamp_height;            /* digit height, fraction of short edge */
    float date_stamp_margin;            /* inset, fraction of short edge */
    float date_stamp_exposure_ev;       /* LED brightness, stops above mid-grey */
    float date_stamp_color[3];          /* LED colour, linear ProPhoto */

    /* --- virtual contrast mask (opt-in, Android-only; NOT an oracle stage) ---
     * model/contrast_mask.h. An unsharp mask of the print exposure, as a darkroom
     * contrast mask sandwiched with the negative: large bright and dark areas of
     * the print move toward mid-grey, local contrast stays. Print route only.
     * contrast_mask_active = 0 (the default) runs nothing. Idea from SpektraLab
     * RFC-024 (GPL-3.0-or-later); independent implementation. */
    int32_t contrast_mask_active;       /* bool */
    float contrast_mask_highlights;     /* stops, 0..3: print highlights darkened */
    float contrast_mask_shadows;        /* stops, 0..3: print shadows lightened */
    float contrast_mask_core;           /* stops around mid-grey left alone, 0..3 */
    float contrast_mask_scale;          /* blur sigma, fraction of long edge */
    /* Explicit tail pad so the last named field ends at sizeof(spk_params) on
     * LP64 (pointer alignment) and 32-bit alike. Always 0; never read. */
    int32_t reserved_tail_pad1;

    /* --- Silverphase stages (ports of silverphase-v1.2.5, GPL) ---
     * camera_filter: lens Wratten filter id, NULL or "" = none, else one of
     *   "w8","w11","w12","w15","w21","w25","w47","w58" (model/camera_filters.h).
     *   Applied to the film sensitivity in the tc_lut build (filming.cpp).
     * camera_tone_*: Silverphase camera tone, -100..100 each, default 0 (off):
     *   a per-pixel scene-linear gain before the tc lookup.
     * grain_amount: grain strength 0..2, default 1 (the model as is; <= 0 = no
     *   grain): (1-a)*density + a*grained density.
     * halation_headroom_ev: CineStill highlight headroom 0..8, default 0 (off;
     *   Silverphase ships 4, the app UI raises it); only a
     *   film with no anti-halation layer (profile antihalation "no") with
     *   halation active and halation_amount > 0 is affected.
     * Placed so the tail ends on its own alignment (pointer first, then six
     * 4-byte fields: 32 bytes on LP64, 28 on ILP32) with no implicit padding. */
    const char* camera_filter;
    float camera_tone_highlights;
    float camera_tone_shadows;
    float camera_tone_whites;
    float camera_tone_blacks;
    float grain_amount;
    float halation_headroom_ev;

    /* --- Silverphase stages, wave 2 (ports of silverphase-v1.2.5, GPL) ---
     * antihalation_mode: Silverphase film_render.halation.antihalation_mode.
     *   NULL / "" / "profile" = the film profile's own antihalation tag (the
     *   default, byte-identical); "strong" / "weak" = that preset's strengths;
     *   "none" = no anti-halation layer (strengths 0.30/0.10/0.015, and NOT the
     *   CineStill back-reflection headroom, which only a film's own "no" tag
     *   engages). An unknown id reads as "profile".
     * digital_intermediate: Silverphase io.digital_intermediate (RFC-028).
     *   0 = off (default). 1 = the DI replaces the print: the developed negative
     *   is read in printing density (the film's target paper, else
     *   print_profile, under its enlarger lamp) with the base removed, reversed
     *   on the film's own neutral curve, mapped to ProPhoto RGB and written as
     *   Cineon log, then shown through the shipped "DI view" (Cineon -> ProPhoto
     *   RGB) and encoded in output_color_space like any render. 2 = the same,
     *   but the Cineon codes themselves are the output (the DI master file;
     *   no view, no CCTF, no tone curve). scan_film wins over it, and a
     *   positive film ignores it (both as in Silverphase).
     * extended_dynamic_range: Silverphase print_render.edr_enabled ("Highlight
     *   Expansion"). 0 = off (default). 1 = the print paper's measured
     *   edr_tone_map (native print Y -> expanded Y, identity between toe and
     *   shoulder) is applied to the linear print scan right before the output
     *   encode. Print route only; a paper without a table (the silver paper) is
     *   left unchanged.
     * digital_intermediate_route: INTERNAL, set only by the engine itself
     *   (callers leave it 0): marks a parameter block that has already been
     *   routed onto the DI path.
     * digital_intermediate_blue_compensation: Silverphase io.digital_
     *   intermediate_blue_compensation (iOS preference "diBlueCompensation",
     *   default off): with the DI, the fitted Oklab hue rotation / chroma scale
     *   inside the blue window (hue 280 +- 55 deg, faded in over chroma
     *   0.02..0.08). 0 = off (default).
     * (Layout: a pointer first, then four 4-byte fields: 24 bytes on LP64, 20
     *   on ILP32, no implicit padding.) */
    const char* antihalation_mode;
    int32_t digital_intermediate;
    int32_t extended_dynamic_range;
    int32_t digital_intermediate_route;
    int32_t digital_intermediate_blue_compensation;
    /* Silverphase film rebate and date-back, additive ABI tail. */
    const char* overscan_format;
    const char* overscan_mode;
    const char* overscan_gate;
    const char* overscan_holes;
    const char* overscan_carrier;
    const char* overscan_edge_text;
    const char* date_imprint_text;
    const char* date_imprint_data_text;
    const char* date_imprint_placement;
    const char* date_imprint_style;
    const char* date_imprint_corner;
    int32_t overscan_active;
    int32_t overscan_camera_seed;
    int32_t overscan_frame_seed;
    int32_t overscan_frame_number;
    float overscan_fog;
    float overscan_leaks;
    float overscan_f_number;
    int32_t date_imprint_active;
    float date_imprint_ev;
    float date_imprint_size;
    float date_imprint_inset_x;
    float date_imprint_inset_y;
    /* R6 FAST ROUTE (additive ABI tail). 0 (the memset default) = the Exact route:
     * every stage runs the reference arithmetic and the output is byte-identical to
     * v1.1.0. 1 = Fast route: the same model with measured approximations where they
     * are invisible at 16-bit output (docs/PERF_R6_REPORT.md):
     *   - print_expose + print_develop + the scan density->XYZ integral are fused into
     *     one 65^3 tetrahedral LUT of log2 XYZ (runtime/fast_print_lut.h);
     *   - halation, in-emulsion scatter and the DIR-coupler diffusion run their
     *     Gaussians in f32 on a downsampled pyramid when sigma is large
     *     (kernels/fast_blur.h);
     *   - grain draws a moment-matched Gaussian per channel from a counter-based
     *     hash (exact Poisson below a small mean) instead of nine mt19937 Poisson
     *     draws (model/fast_grain.h) -- a different noise realisation with the same
     *     mean and variance, like fast_export_noise;
     *   - the scanner lens blur / unsharp run on an f32 plane.
     * Each piece falls back to the exact code when an option it does not model is on.
     * The app sets it unless Settings > "Exact export" is on. */
    int32_t fast_render;
    /* Consumes the former explicit zero tail pad, preserving the ABI size
     * and all field offsets. Legacy callers set zero and retain fixed gate crop.
     * Nonzero fits an upright single exposure into the selected film's gate
     * dimensions without trimming the source composition. */
    int32_t overscan_preserve_composition;
    /* Additive tail, rebuilt with every native client. A source-local EV
     * anchor, applied at the existing AE stage (before crop and film).
     * Zero preserves all historic meter behavior. */
    int32_t auto_exposure_locked;
    float auto_exposure_lock_ev;
    /* 0 = historic paper-gamma midgray reference; 1 = the actual film's
     * density-curve gamma. Existing recipes/other native clients keep 0 until
     * explicit migration. The paper gamma still develops the paper itself.
     * Additive ABI tail: all native clients must be rebuilt. */
    int32_t print_midgray_reference_model;
    int32_t print_midgray_reference_reserved; /* zero, explicit alignment */
} spk_params;

/* Initialise `p` to the physical defaults that mirror a default-constructed
 * Kotlin SpektraParams (so default params reproduce the goldens). film/print
 * profile pointers are left untouched (caller sets them). Used by host tests;
 * the JNI marshaller writes the same defaults before reading the jobject. */
void spk_default_params(spk_params* p);

/* Lifecycle ------------------------------------------------------------------- */

/* Create an engine reading bundled assets from a filesystem directory. `asset_dir`
 * is the on-device path where bundled assets (profiles/, luts/, filters/, icc/)
 * were extracted; must be non-NULL. To read assets straight from the APK without
 * extraction, use spk_engine_create_asset_manager instead. */
spk_status spk_engine_create(const char* asset_dir, spk_engine** out);

/* Create an engine that reads its bundled assets directly from the APK via
 * Android's AAssetManager (no on-device extraction needed). `aasset_manager` is a
 * `void*` that must be an `AAssetManager*` (obtained on the JNI side via
 * `AAssetManager_fromJava`). Asset paths are resolved relative to `assets/spektra/`
 * inside the APK. The AAssetManager (and the Java AssetManager backing it) MUST
 * outlive the engine — the caller is responsible for keeping it alive.
 *
 * Only available on Android; on a non-Android host this returns SPK_ERR_BAD_ARGS
 * (host parity tests use the filesystem path via spk_engine_create). */
spk_status spk_engine_create_asset_manager(void* aasset_manager, spk_engine** out);

void       spk_engine_destroy(spk_engine*);

/* Profile catalog: returns a newline-separated, NUL-terminated list of available
 * film/print profile ids into `buf` (caller-provided). Sets `*needed` to required size. */
spk_status spk_engine_list_profiles(spk_engine*, char* buf, size_t buf_len, size_t* needed);

/* Stable shipping diagnostics for the bounded filming tc_lut memo. Writes one
 * NUL-terminated `spk.tc_lut_cache.v1` JSON object and returns bytes excluding
 * NUL. `cap` must be at least 2048; invalid arguments or insufficient capacity
 * clear the buffer (when possible) and return 0. `cache_held_bytes` counts nodes
 * retained by the cache; process MemoryDomain::Cache may be higher while a
 * render still leases an already-evicted node. Cache admission is post-build
 * residency accounting, not admission-before-builder-allocation. */
int spk_engine_tc_lut_cache_stats_json(spk_engine*, char* buf, int cap);

/* Simulation ------------------------------------------------------------------ */

/* Full pipeline: RGB → negative → (print) → scan. `out` is allocated by the engine
 * (display-referred RGB in params.output_color_space); free with spk_image_free. */
spk_status spk_simulate(spk_engine*, const spk_image* in, const spk_params*, spk_image* out);
/* Exact physical rebate canvas geometry, without image allocation or rendering.
 * Input is already upright and prepared (no crop/upscale/DI). The caller
 * uses this to admit only safe output sizes before starting a real render. */
spk_status spk_query_film_edge_canvas(spk_engine*, const spk_params*, int32_t width,
                                      int32_t height, int32_t* output_width, int32_t* output_height);

/* Additive cancellable form. Existing spk_simulate callers keep the exact same
 * ABI and numerical path by using a null callback internally. On cancellation
 * `out` remains empty and owns no allocation. */
spk_status spk_simulate_cancellable(spk_engine*, const spk_image* in,
                                    const spk_params*, spk_image* out,
                                    spk_cancel_check, void* cancel_user_data);

/* Band rendering limits (testing and diagnostics). spk_simulate renders a one-shot
 * frame larger than `min_pixels` as horizontal bands of about `band_pixels`
 * (margins included), so its working set follows the band instead of the frame.
 * Values <= 0 restore the defaults (16 MiP and 12 MiP). Process-wide. */
void spk_set_band_render_limits(int64_t min_pixels, int64_t band_pixels);
/* Largest frame, in pixels, that spk_simulate may render whole (not in bands).
 * A larger frame whose settings rule banding out -- engine rescale or a
 * non-one-shot render -- fails with SPK_ERR_OOM instead. Above it the camera
 * and enlarger diffusion filters render in bands with their
 * near/far split (model/diffusion.h, close to but not bit-exact with the whole
 * filter); at or below it, they render whole. 0 (the default) means no limit.
 * Process-wide. */
void spk_set_whole_frame_pixel_limit(int64_t max_pixels);
/* Bands rendered by spk_simulate since the process started (diagnostics). */
uint64_t spk_band_render_bands(void);
/* C05: progress of the export render in flight (or the last one), 0..1. Only a
 * render the JNI layer brackets as an export publishes it; it never decreases
 * within one render and reads 1 once that render returned successfully.
 * `serial` (optional) receives a counter bumped when an export render starts. */
float spk_export_progress(uint64_t* serial);
/* Highlight-boost frame-maximum pre-passes run by banded renders (diagnostics). */
uint64_t spk_band_boost_prepasses(void);
/* Contrast-mask frame-grid pre-passes run by banded renders (diagnostics). */
uint64_t spk_band_mask_prepasses(void);
/* Banded print-route renders whose mask or enlarger pre-pass stored the film
 * density once for the later passes to reuse (diagnostics). */
uint64_t spk_band_film_reuse_passes(void);
/* Film-density reuse across band passes: 1 (default) on, 0 off (tests compare
 * the two). Process-wide. */
void spk_set_band_film_reuse(int enabled);
/* Opt-in (default 0): reuse film density for a plain wide film margin. Faster on
 * very large exports but not bit-identical to the default path. */
void spk_set_band_wide_margin_reuse(int enabled);
/* Banded print-route renders whose film-side pass stored the GPU print
 * integral for the later passes to reuse, and renders that had to redo that
 * pass because a band's integral did not run on the GPU (diagnostics). */
uint64_t spk_band_print_raw_passes(void);
uint64_t spk_band_print_raw_fallbacks(void);
/* Print-integral reuse across band passes: 1 (default) on, 0 off (tests compare
 * the two). Process-wide. */
void spk_set_band_print_raw_reuse(int enabled);
/* Test hook: report band (band_plus_one - 1)'s stored print integral as not run
 * on the GPU, forcing the fallback; 0 turns it off. */
void spk_test_set_print_raw_fault_band(int band_plus_one);
/* Diffusion-filter (camera or enlarger) coarse-frame pre-passes run by banded
 * renders (diagnostics). */
uint64_t spk_band_diffusion_prepasses(void);

/* Downscaled fast path (to params.preview_max_size) for interactive tuning. */
spk_status spk_simulate_preview(spk_engine*, const spk_image* in, const spk_params*, spk_image* out);
spk_status spk_simulate_preview_cancellable(spk_engine*, const spk_image* in,
                                            const spk_params*, spk_image* out,
                                            spk_cancel_check,
                                            void* cancel_user_data);

/* GPU scan self-check state (diagnostics): 0 = not yet run, 1 = passed,
 * 2 = failed (GPU preview disabled for this process). Meaningful only when the
 * library was built with SPK_ENABLE_VULKAN and gpu_preview was enabled. */
int spk_gpu_scan_state(void);

/* Frames actually rendered through a GPU kernel this process (0 = the GPU scan
 * path never engaged). With spk_gpu_scan_state this makes the toggle externally
 * verifiable: state 1 + frames > 0 = active; state 1 + frames 0 = passed but no
 * eligible frame yet; state 0 = never attempted. */
uint64_t spk_gpu_scan_frames(void);

/* EXPERIMENTAL GPU PRINT-EXPOSE offload (perf lab, first rung of full-chain
 * GPU): the print route's 81-band spectral integral runs on the GPU, reusing
 * the same validated linear kernel as the scan offload with a different fold of
 * the per-band constants. Governed by the SAME allow_gpu_scan latch, so the
 * existing preview/export toggles cover it with no new switch.
 *
 * State: 0 = the one-time on-device self-check has not run, 1 = passed, 2 =
 * failed (CPU integral permanent for this process). */
int spk_gpu_print_state(void);

/* Frames whose print-expose integral actually ran on the GPU. 0 with state == 1
 * means eligible but never engaged. Together with spk_gpu_print_state this makes
 * the print offload externally observable, exactly like the scan one. */
uint64_t spk_gpu_print_frames(void);

/* Frames whose halation/scatter pass ran on the GPU (issue #206; only the
 * gpu_export route can raise it). */
uint64_t spk_gpu_halation_frames(void);

/* Pin the render pool to the device's big cores (perf-lab, issue #117).
 *
 * A fork-join is only as fast as its slowest chunk, so one worker parked on an
 * efficiency core sets the pace for the whole map no matter how many big cores
 * sit idle. Pinning the pool to the cores whose cpuinfo_max_freq is within
 * SPK_BIG_CORE_RATIO (default 0.80) of the fastest measured 1.51x on the
 * default-ON spatial path on an SM-S948W, with the output checksum unchanged.
 *
 * This exists because the gate was an env var and an Android app cannot set its
 * own pre-main environment, so the win was unreachable from the shipping build.
 *
 * mode: 1 = on, 0 = off, -1 = defer to SPK_BIG_CORES (the default; every
 * existing host and CI invocation behaves exactly as before).
 *
 * Safe between renders, including mid-session — see kernels/parallel.h. Output
 * is unaffected by construction: affinity changes only WHERE a chunk runs and
 * how many workers split it, and every worker count is byte-identical. */
void spk_set_big_cores(int mode);

/* Persistent render worker pool (issue #182): 1 = on, 0 = off (per-call
 * threads), -1 = defer to SPK_PARALLEL_POOL (unset = on). Output is
 * unaffected by construction: chunk boundaries do not depend on who runs them. */
void spk_set_parallel_pool(int mode);
/* Threads the pool owns, 0 when off or never used. */
int spk_parallel_pool_workers(void);
/* Pooled chunks per worker (1 = the per-call boundaries); 0 = env/default. */
void spk_set_parallel_chunks_per_worker(int n);

/* Cores currently classified as big, or 0 when pinning is off, detection failed,
 * or the mask would cover every core (pinning to all cores is not pinning). Lets
 * the caller report whether the setting actually did anything on this device. */
int spk_big_core_count(void);

/* Release the GPU context's grow-only buffers and pipelines (#269). Call after a
 * full-resolution export so its staging memory stops counting against the
 * process memory budget. Output-neutral: everything is rebuilt lazily on the
 * next GPU call. Returns 1 if anything was released, 0 if there was no GPU
 * context (or Vulkan is compiled out, or a resident frame is open). */
int spk_gpu_release_resources(void);
/* Normal post-render trim: all tracked GPU buffers released, pipelines stay warm.
 * On a failure to reset idle commands automatically uses the full release path. */
int spk_gpu_trim_idle_buffers(void);

/* Raw CPU topology for device-capability heuristics (issue #299), independent
 * of the pinning policy and with no side effects on rendering. Writes up to
 * `n` values into `out`: [0] online cores, [1] big cores (complete EAS capacity
 * >= 0.72 * maximum, frequency fallback), [2] fastest core max kHz,
 * [3] sum of all cores' max kHz, [4] allowed cores of caller, [5] classification
 * (unknown=0, frequency=1, EAS=2). Existing 4-value callers remain valid.
 * 0 = unknown where appropriate.
 * Returns the number of values written. */
int spk_cpu_topology(long long* out, int n);

/* Per-stage/per-filter wall-clock breakdown of the last COMPLETE render on the
 * CURRENT CALLER THREAD, formatted as "stage=ms other=ms ..." (non-zero stages
 * only) into `buf` (capacity `cap`); returns bytes written. Call this on the
 * same thread immediately after a render entry point. An in-flight render never
 * exposes a partial set. DIAGNOSTIC — reading the clock never changes output.
 * The app logs this once per render (#146/#152/#163). */
int spk_stage_timings(char* buf, int cap);

/* Unique process-local id of that same completed render. The Android Perfetto
 * section is named `spk.render.<kind>#<id>`, and the JSON below exposes the id
 * as both render_id and trace_id for deterministic correlation. Returns 0 before
 * the caller thread has completed a render. */
uint64_t spk_stage_timing_render_id(void);

/* Stable release-benchmark schema (`spk.stage_timings.v1`) for the current
 * caller thread's last completed render. Includes render/trace id, render kind,
 * native success/error outcome and status, wall/top-level totals, diffusion FFT
 * fallbacks, every stage (including zero-valued gated-off effects), and the
 * nested scan relationships. `cap` must be at least 2048; a smaller buffer is
 * cleared and returns 0 rather than exposing truncated/invalid JSON. Returns
 * bytes written, excluding NUL. App cancellation/supersession is a separate
 * keyed `spk.render_outcome.v1` event because it may be known on another thread. */
int spk_stage_timings_json(char* buf, int cap);

/* DIAGNOSTIC. Number of times this render's diffusion stage chose the FFT path
 * and fft_convolve_same REFUSED it (an allocation failure at the chosen
 * transform size, in practice), so the direct O(w*h*ks^2) loop ran instead.
 *
 * That fallback is correct but can be ~100x slower and is otherwise INVISIBLE:
 * no error, no log, just a slow render. Any measurement of the diffusion stage
 * -- above all one that raises SPK_DIFFUSION_FFT_MAX -- must read this, because
 * "the bigger transform did not help" and "the bigger transform never ran"
 * produce identical timings.
 *
 * Current-thread and monotonic; spk_diffusion_reset_fft_fallbacks() zeroes the
 * caller thread's count, so a caller can scope it to one render. */
uint64_t spk_diffusion_fft_fallbacks(void);
void spk_diffusion_reset_fft_fallbacks(void);

void spk_image_free(spk_image*);

/* Debug taps (mirror DebugParams) for the golden-vector parity harness: dump an
 * intermediate buffer by name ("film_log_raw" | "film_density_cmy" | "print_density_cmy"). */
spk_status spk_simulate_tap(spk_engine*, const spk_image* in, const spk_params*,
                            const char* tap_name, spk_image* out);

const char* spk_status_str(spk_status);

/* Detail for the most recent status-returning C API call on this caller thread.
 * Empty when that call produced no specific detail. The pointer remains valid
 * until the next status-returning API call on the same thread. */
const char* spk_last_error_message(void);

/* LUT baking ------------------------------------------------------------------ */

/*
 * Bake the current film look into a 3D `.cube` LUT (Adobe/Resolve format).
 *
 * Builds an identity RGB lattice of size `lut_size` (default 33; clamped to
 * [2,256]) spanning the unit cube [0,1]^3, runs each lattice point through the
 * exact same per-pixel pipeline that spk_simulate uses (scan_film or print route,
 * per params->scan_film), and writes the results as a text `.cube`.
 *
 * INPUT DOMAIN of the LUT: linear ProPhoto RGB in [0,1] (the engine's working
 * space; the lattice axes are the linear input fed to the filming expose). This
 * is documented in the emitted `.cube` header comments.
 * OUTPUT DOMAIN: display-referred RGB in params->output_color_space, with CCTF per
 * params->output_cctf_encoding — identical to spk_simulate's output.
 *
 * EXCLUDED EFFECTS: spatial/stochastic effects cannot be captured by a 3D LUT and
 * are FORCED OFF for baking regardless of the params: grain, halation (with its
 * in-emulsion scatter), camera/enlarger diffusion and lens blur, glare, DIR-coupler spatial
 * diffusion, and scanner unsharp. The pointwise color science is kept: spectral
 * upsampling, density curves, pointwise DIR couplers, printing, scanning, and the
 * output color-space transform. This is also noted in the `.cube` header.
 *
 * AUTO-EXPOSURE IS FORCED OFF, AND THE CALLER MUST SUPPLY THE GAIN. A pointwise
 * LUT cannot carry auto-exposure: AE meters the whole image to derive one global
 * gain, and the bake's input is a synthetic identity lattice, not an image. The
 * emitted LUT is therefore the pure pointwise transform at UNITY GAIN, and a
 * caller feeding it real pixels must apply the exposure gain to those pixels
 * BEFORE the lookup or the scene lands in the wrong region of the film's density
 * curve (dark, with lifted shadows — the toe). Baking with AE left on meters the
 * lattice and bakes a meaningless gain; that was a real bug, fixed 2026-08.
 *
 * The `.cube` text (LUT_3D_SIZE N, TITLE, DOMAIN_MIN/MAX, N^3 RGB triples in
 * blue-fastest / red-slowest order) is written NUL-terminated into `out_text`.
 * `*needed` is always set to the required buffer size (including the NUL). A
 * null `out_text` with non-null `needed` is a successful sizing query. A
 * non-null buffer whose `out_cap` is too small returns SPK_ERR_BAD_ARGS so the
 * caller can resize and retry (the bake still runs to size it).
 */
/*
 * INPUT SHAPER (`shaper`): 0 = none, 1 = sRGB transfer.
 *
 * With no shaper the lattice is spaced EVENLY IN LINEAR LIGHT, which spends almost all
 * of its resolution on highlights: at size 17 with the engine's 0.184 midgray, only
 * about three lattice points fall below mid-grey, so the film curve's toe — where most
 * of a photograph lives — is approximated by straight lines between three samples.
 *
 * With shaper 1 the lattice is spaced evenly in sRGB-ENCODED space instead (the entries
 * are shaper^-1(i/(n-1))), putting roughly eight points below mid-grey at the same size.
 * A caller MUST then apply the same transfer to its pixels before looking up.
 *
 * Shaper 0 is the default for a reason: a `.cube` file carries no shaper metadata, so a
 * LUT exported for other software has to stay in the linear domain it advertises. Shaper
 * 1 is for this app's own GPU preview, where both ends are under our control.
 */
spk_status spk_bake_cube_lut(spk_engine*, const spk_params*, int lut_size,
                             int32_t shaper,
                             char* out_text, size_t out_cap, size_t* needed);
spk_status spk_bake_cube_lut_cancellable(spk_engine*, const spk_params*,
                                         int lut_size, int32_t shaper,
                                         char* out_text, size_t out_cap,
                                         size_t* needed, spk_cancel_check,
                                         void* cancel_user_data);

/*
 * Meter `in` and return the auto-exposure compensation in EV that a render of the
 * SAME image with the SAME params would apply, WITHOUT rendering anything. The
 * corresponding linear gain is 2**ev. Returns 0.0 EV (unity gain) when
 * params->auto_exposure is off, or when the metering method string is
 * unrecognised — both matching the render path exactly.
 *
 * WHY THIS EXISTS. spk_bake_cube_lut emits a pointwise LUT at unity gain, because
 * a 3D LUT cannot carry auto-exposure (AE is a function of the whole image; the
 * bake's input is a synthetic lattice). Anything applying that LUT to real pixels
 * must therefore supply the gain itself, and it has to be the SAME gain the
 * engine would use or the LUT preview misreports brightness. This entry point is
 * how a caller gets that number instead of reimplementing the metering and
 * drifting from it: internally it runs spk::apply_auto_exposure — the identical
 * function preprocess_geometry calls — on a scratch copy and returns its EV.
 *
 * The metering itself always runs on a max-256 nearest downscale (small_preview),
 * so feeding a proxy rather than the full-resolution image changes the result
 * only marginally — which is what makes a viewfinder-metered gain usable for a
 * full-resolution capture of the same scene.
 *
 * PURE READ: no engine state is mutated and `in` is not modified. Additive — no
 * existing code path changed, so the parity goldens are untouched by construction.
 */
spk_status spk_meter_exposure_ev(spk_engine*, const spk_image* in,
                                 const spk_params*, double* out_ev);
spk_status spk_meter_exposure_ev_cancellable(spk_engine*, const spk_image* in,
                                             const spk_params*, double* out_ev,
                                             spk_cancel_check,
                                             void* cancel_user_data);

/* Read-only scene placement distribution from the supplied decoded proxy and
 * current meter EV. The resulting 130 doubles are 128 fractions on [-16,+16]
 * stops, valid sample count and placement-active flag. A cancellation/error
 * never publishes a partially filled array. No film/print render is made. */
#define SPK_SCENE_LATITUDE_OBSERVATION_VALUES 130
spk_status spk_scene_latitude_observation(spk_engine*, const spk_image*, const spk_params*,
                                         double meter_ev, double* out_values,
                                         spk_cancel_check, void*);

#ifdef __cplusplus
} /* extern "C" */
#endif
#endif /* SPEKTRA_H */

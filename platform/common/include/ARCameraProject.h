/* Native projection of an Android camera-project v1 manifest.
 * SPDX-License-Identifier: GPL-3.0-or-later
 * The caller MUST separately stream-verify both SHA-256 checks, exact original
 * length, file signature and final EOF before associating any edit with a
 * source. This API parses only the bounded JSON; it never opens a path. */
#ifndef ARGENTROOM_CAMERA_PROJECT_H
#define ARGENTROOM_CAMERA_PROJECT_H
#include <stdint.h>
#include "ARToneCurve.h"
#include "ARDevelopment.h"
#include <stddef.h>
#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    char source_name[129];
    char source_sha256[65];
    uint64_t source_bytes;
    int32_t is_raw;
    int32_t recipe_state; /* 0 original only, 1 reset, 2 edited */
    int32_t rotation; /* manual clockwise relative to original metadata */
    char film_id[101];
    char print_id[101];
    double film_ev, paper_ev, highlights, shadows, whites, blacks;
    double halation, headroom;
    int32_t auto_exposure, grain;
    int32_t raw_white_balance;
    double raw_temperature, raw_tint;
    char frame_format[101];
    double frame_fog,frame_leaks;
    /* All full Android recipes must be preserved separately. The portable
     * native subset must not be advertised as identical to their render. */
    int32_t crop_active;
    double crop_center_x,crop_center_y,crop_size_x,crop_size_y;
    int32_t has_unmapped_geometry,has_unmapped_masks,has_unmapped_stamp;
    int32_t print_extended_range;
    /* Original raw flags, including a dormant DI flag under scan. */
    int32_t scan_film,digital_intermediate,di_blue;
    double grade_saturation,grade_vibrance,grade_gamut;
    int32_t has_unmapped_display_look,has_unmapped_curve;
    double creative_temperature,creative_tint;
    int32_t has_unmapped_stock_balance;
    int32_t tone_curve_known;
    ARToneCurve tone_curve;
    int32_t development_known,has_unmapped_development;
    int32_t film_development_seconds,print_development_seconds;
    int32_t optics_known,has_unmapped_optics;
    double enlarger_lens_blur_um,film_gamma,print_gamma;
    int32_t lens_blur_model,print_midgray_model;
} ARCameraProjectInfo;

/* Validates schema/version, exact bounded source identity and the currently
 * supported mapping to native controls. Unrecognized advanced fields remain
 * present in the caller's original manifest (not silently reconstructed).
 * Returns 0 for validity; no publication or image decode is performed. */
int32_t ar_camera_project_manifest(const uint8_t* bytes,size_t length,ARCameraProjectInfo* output);
/* Pure catalog query; empty paper resolves the real target print. 1 =
 * active optical expansion table, 0 = dormant/not available, -1 invalid. */
int32_t ar_camera_project_print_edr_available(const char* film,const char* paper);
/* Explicit historical positive print may also use its actual paper table. */
int32_t ar_camera_project_print_edr_available_for_route(const char* film,const char* paper,int32_t route);
/* AR_ROUTE enum in ARBridge.h. Returns -1 for an unknown film/flag. */
int32_t ar_camera_project_effective_route(const char* film,int32_t scan,int32_t di);
int32_t ar_camera_project_default_route(const char* film);
/* The actual active material family, including implicit target print. */
int32_t ar_camera_project_development_available(const char* film,const char* paper,int32_t route,int32_t family);
/* Explicit, limited reverse mapping of existing Android-origin edited
 * recipes. Callers MUST already verify the original manifest and source
 * receipt; this only edits bounded JSON tokens and keeps untouched bytes. */
enum {
    AR_PROJECT_EDIT_FILM_EV=1u<<0, AR_PROJECT_EDIT_PAPER_EV=1u<<1,
    AR_PROJECT_EDIT_HIGHLIGHTS=1u<<2, AR_PROJECT_EDIT_SHADOWS=1u<<3,
    AR_PROJECT_EDIT_WHITES=1u<<4, AR_PROJECT_EDIT_BLACKS=1u<<5,
    AR_PROJECT_EDIT_HALATION=1u<<6, AR_PROJECT_EDIT_HEADROOM=1u<<7,
    AR_PROJECT_EDIT_GRAIN=1u<<8, AR_PROJECT_EDIT_AUTO_EXPOSURE=1u<<9,
    AR_PROJECT_EDIT_RAW_WB=1u<<10, AR_PROJECT_EDIT_CROP=1u<<11,
    AR_PROJECT_EDIT_MATERIALS=1u<<12, AR_PROJECT_EDIT_FRAME=1u<<13,
    AR_PROJECT_EDIT_PRINT_EDR=1u<<14,
    AR_PROJECT_EDIT_ROUTE=1u<<15, AR_PROJECT_EDIT_DI_BLUE=1u<<16,
    AR_PROJECT_EDIT_SATURATION=1u<<17, AR_PROJECT_EDIT_VIBRANCE=1u<<18,
    AR_PROJECT_EDIT_GAMUT=1u<<19,
    AR_PROJECT_EDIT_CREATIVE_TEMP=1u<<20, AR_PROJECT_EDIT_CREATIVE_TINT=1u<<21,
    AR_PROJECT_EDIT_ROTATION=1u<<22,
    AR_PROJECT_EDIT_TONE_CURVE=1u<<23,
    AR_PROJECT_EDIT_FILM_DEVELOPMENT=1u<<24, AR_PROJECT_EDIT_PRINT_DEVELOPMENT=1u<<25,
    AR_PROJECT_EDIT_ENLARGER_LENS=1u<<26, AR_PROJECT_EDIT_MIDGRAY=1u<<27,
    AR_PROJECT_EDIT_FILM_GAMMA=1u<<28, AR_PROJECT_EDIT_PRINT_GAMMA=1u<<29,
    AR_PROJECT_EDIT_ALL=(1u<<30)-1
};
typedef struct {
    uint32_t mask;
    double film_ev,paper_ev,highlights,shadows,whites,blacks,halation,headroom;
    int32_t grain,auto_exposure;
    double raw_temperature,raw_tint;
    int32_t crop_active;
    double crop_center_x,crop_center_y,crop_size_x,crop_size_y;
    /* Valid for the matching bit only. Empty paper means native default;
     * an empty frame is explicit disable, never a missing selection. */
    const char* film_id;
    const char* print_id;
    const char* frame_format;
    double frame_fog,frame_leaks;
    /* A material change with active EDR requires proof the current native
     * recipe actually represents that control. Zero known preserves legacy
     * clients; an explicit EDR edit uses print_extended_range itself. */
    int32_t material_edr_known,print_extended_range;
    /* Current native effective route (0 = legacy auto). Explicit ROUTE
     * edits require a nonzero AR_ROUTE; never overwrite dormant flags. */
    int32_t output_route,di_blue;
    int32_t grade_known;
    double grade_saturation,grade_vibrance,grade_gamut;
    int32_t creative_wb_known;
    double creative_temperature,creative_tint;
    int32_t manual_rotation;
    int32_t tone_curve_known;
    ARToneCurve tone_curve;
    int32_t development_known;
    int32_t film_development_seconds,print_development_seconds;
    int32_t optics_known;
    double enlarger_lens_blur_um,film_gamma,print_gamma;
    int32_t lens_blur_model,print_midgray_model;
} ARProjectEdits;
typedef struct { uint8_t* bytes;size_t length; } AREditedManifest;
/* 0 success, 1 invalid/no supported edit, 2 allocation failure. Caller owns
 * returned allocation and must use the paired free. */
int32_t ar_camera_project_edit_manifest(const uint8_t* original,size_t length,const ARProjectEdits* edits,AREditedManifest* output);
void ar_camera_project_edited_manifest_free(AREditedManifest* output);

#ifdef __cplusplus
}
#endif
#endif

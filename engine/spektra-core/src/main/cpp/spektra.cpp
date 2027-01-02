/*
 * Argentroom for Android — native engine entry (capstone wiring).
 * GPLv3. Port of spektrafilm (GPLv3) — film modeling powered by spektrafilm.
 *
 * Implements the C API for the scan_film route by orchestrating the already-ported,
 * bit-exact stages:
 *   spk_simulate(scan_film) :
 *     load film profile -> build_filming_tc_lut -> expose -> develop(+couplers)
 *     -> scan -> display RGB (output_color_space, CCTF per params).
 *
 * The print (enlarger) route works for ANY (film, paper) pair: the neutral
 * dichroic CC values are resolved natively from neutral_print_filters.json and
 * the midgray exposure factor is computed natively (runtime/print_digest).
 *
 * Honoured spk_params for the scan_film parity case (scan_portra defaults):
 *   - film_profile          -> profile JSON loaded from <asset_dir>/profiles/<id>.json
 *   - scan_film             -> selects this route (false => print route, implemented + parity-gated)
 *   - exposure_compensation_ev -> FilmingParams.exposure_compensation_ev
 *   - density_curve_gamma   -> FilmingParams.density_curve_gamma (broadcast to CMY)
 *   - output_color_space    -> ScanningParams.output_color_space (all six spaces:
 *                              sRGB, Adobe RGB, ProPhoto, Rec.2020, ACES2065-1,
 *                              linear sRGB; per-space XYZ->RGB matrix + CCTF).
 *   - output_cctf_encoding  -> ScanningParams.output_cctf_encoding
 *   - preview_max_size      -> used by spk_simulate_preview for the downscale target.
 *
 * Honoured stochastic/spatial toggles (historical note — today the FULL
 * spk_params surface is honoured; every effect self-gates on its own params,
 * auto-exposure is fully wired with its own golden, and the deterministic
 * parity goldens simply run with the stochastic stages off):
 *   - halation_active -> in-emulsion scatter + halation (per-effect gating for
 *     the rest since E1).
 *   - grain_active    -> stochastic AgX particle grain (model/grain.cpp).
 */
#include "spektra.h"
#include "runtime/memo_content_digest.h"
#include "model/halation_psf.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fstream>
#include <map>
#include <memory>
#include <mutex>
#include <limits>
#include <new>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

#ifdef __ANDROID__
#include <android/asset_manager.h>
#include <android/log.h>
#include <sys/system_properties.h>
#endif

#include "io/npy_lut.h"
#include "gpu/vulkan_compute.h"
#include "kernels/float_buffer.h"
#include "kernels/lut3d_cache.h"  // spk_engine holds the spectral 3D-LUT memo by value
#include "kernels/parallel.h"     // spk_set_big_cores -> parallel_set_big_cores
#include "model/film_reference.h"
#include "model/color_output.h"
#include "model/density_curves.h"
#include "model/contrast_mask.h"
#include "model/diffusion.h"
#include "model/color_filters.h"
#include "model/spectral.h"
#include "profiles/json_min.h"
#include "profiles/profile.h"
#include "model/camera_filters.h"
#include "model/digital_intermediate.h"
#include "model/fast_grain.h"
#include "model/overscan.h"
#include "runtime/band_partition.h"
#include "runtime/band_carry.h"
#include "runtime/color_reference.h"
#include "runtime/params.h"
#include "runtime/print_digest.h"
#include "runtime/fast_print_lut.h"
#include "runtime/memory_budget.h"
#include "runtime/stage_timer.h"
#include "runtime/tc_lut_cache.h"
#include "runtime/stages/autoexposure.h"
#include "runtime/stages/crop_resize.h"
#include "runtime/stages/filming.h"
#include "runtime/stages/printing.h"
#include "runtime/stages/scanning.h"

#if defined(SPK_SPECTRAL_REFERENCE_TEST) && !defined(__ANDROID__)
// Only linked by tools/quality/spectral_probe.cpp. Replace the *exposure*
// input to the real development/printing/scanning stages with a known
// reflectance integral. Never compiled into Android or the ordinary library.
extern bool spk_test_spectral_exposure(float* data, size_t count);
#endif

namespace {

// Status detail is caller-thread-local so concurrent preview/export calls cannot
// overwrite each other's diagnostics. A fixed buffer keeps the error path
// allocation-free and gives the public pointer a simple lifetime contract.
thread_local char g_last_error_message[512] = {};

void clear_last_error_message() noexcept { g_last_error_message[0] = '\0'; }

void set_last_error_message(const char* message) noexcept {
    if (!message) {
        clear_last_error_message();
        return;
    }
    std::strncpy(g_last_error_message, message,
                 sizeof(g_last_error_message) - 1);
    g_last_error_message[sizeof(g_last_error_message) - 1] = '\0';
}

// Build the scanning-stage tone curve from the flat spk_params control points.
// Inactive (the default) => an inactive set whose apply() is a strict no-op. Point
// counts are clamped to [0, SPK_TONE_MAX_PTS]; a count < 2 yields an identity curve.
spk::ToneCurveSet build_tone_curve_set(const spk_params* p) {
    spk::ToneCurveSet set;
    if (p->tone_curve_active == 0) { set.active = false; return set; }
    set.active = true;
    auto clampN = [](int n) {
        if (n < 0) return 0;
        return n > SPK_TONE_MAX_PTS ? SPK_TONE_MAX_PTS : n;
    };
    set.master = spk::build_tone_curve_1d(p->tone_curve_master_x, p->tone_curve_master_y,
                                          clampN(p->tone_curve_master_n));
    for (int c = 0; c < 3; ++c) {
        set.rgb[c] = spk::build_tone_curve_1d(p->tone_curve_rgb_x[c], p->tone_curve_rgb_y[c],
                                              clampN(p->tone_curve_rgb_n[c]));
    }
    return set;
}

// D55 standard illuminant (colour SDS_ILLUMINANTS['D55']) aligned to the
// 380..780 @5nm working shape, normalised by mean — the film reference
// illuminant for the bundled negative profiles. Baked at full double precision
// from the Python oracle, identical to tests/test_filming.cpp.
const double kD55Illuminant[SPK_SPECTRAL_SAMPLES] = {
    0.3792826592081565,0.41130471283820924,0.4433384066186183,0.5763969653409493,
    0.7094555240632804,0.7537113757177554,0.7979788675225865,0.8155671347108852,
    0.8331670420495402,0.8118539267472403,0.7905291712945844,0.8934979413460009,
    0.996455071247061,1.0685541625536938,1.1406532538603265,1.1550288395502992,
    1.169404425240272,1.1662033838923025,1.1630023425443328,1.1794498749977185,
    1.1958974074511046,1.1687758571210345,1.141642666640608,1.1567865022540935,
    1.1719303378675792,1.172023459070429,1.1721049401229227,1.167984326896809,
    1.1638637136706955,1.1884360710727462,1.213020068625153,1.2007513501496623,
    1.1884826316741712,1.1935228167784289,1.1985630018826865,1.1812890187540066,
    1.1640150356253267,1.1478119463294223,1.1316088570335177,1.134705137028281,
    1.1378130571734006,1.1010418221979967,1.0642822273729489,1.0816726120051912,
    1.0990513564870772,1.1032534507656848,1.107443904893936,1.1020894357300595,
    1.096734966566183,1.0747816429942894,1.0528283194223955,1.0637817009076298,
    1.0747350823928643,1.054504501073696,1.0342739197545279,1.0427945098153053,
    1.0513034597257263,1.0724419727726824,1.0935921259699946,1.0703467457085567,
    1.047101365447119,0.9872826327663333,0.9274522599351918,0.945855337648428,
    0.9642700555120207,0.9759334861689865,0.9875969168259522,0.9025656184735221,
    0.8175459602714483,0.8703107618363444,0.9230755634012404,0.9562034313151373,
    0.989331299229034,0.9130184734934376,0.8366940076074848,0.72561205275776,
    0.6145184577576788,0.7491600769284603,0.883801696099242,0.8598811871171415,
    0.8359723182853972};

const double* film_reference(const spk::Profile& film) {
    return spk::uses_tungsten_film_reference(film) ? spk::kTungstenFilmIlluminant
                                                   : kD55Illuminant;
}

std::string join_path(const std::string& a, const std::string& b) {
    if (a.empty()) return b;
    if (a.back() == '/') return a + b;
    return a + "/" + b;
}

bool ends_with(const std::string& s, const std::string& suf) {
    return s.size() >= suf.size() &&
           s.compare(s.size() - suf.size(), suf.size(), suf) == 0;
}

}  // namespace

// Relative (to the spektra/ asset root) paths of the bundled assets. The
// filesystem mode joins these onto asset_dir; the AAssetManager mode passes them
// (prefixed by asset_base) to AAssetManager_open.
namespace {
constexpr char kSpectraLutRel[] = "luts/spectral_upsampling/irradiance_xy_tc.npy";
constexpr char kDeltaSpectraLutRel[] = "luts/spectral_upsampling/irradiance_xy_tc.spkdelta";
constexpr char kNeutralFiltersRel[] = "filters/neutral_print_filters.json";
}  // namespace

// Engine: holds asset paths and lazily caches the spectra LUT (shared across calls).
//
// Two asset-I/O modes, both reading the SAME relative paths (relative to the
// spektra/ asset root, e.g. "profiles/foo.json"):
//   - Filesystem mode (default, used by the host parity tests): assets live under
//     `asset_dir` on disk; spk_read_asset() opens asset_dir/<rel> with ifstream.
//     This path is byte-for-byte the historical behavior and is the parity gate.
//   - AAssetManager mode (Android only): assets live in the APK; spk_read_asset()
//     opens <asset_base>/<rel> via AAssetManager_open. Selected only when the
//     engine is created with spk_engine_create_asset_manager.
struct spk_engine {
    std::string asset_dir;        // root containing profiles/ and luts/ (FS mode)
    std::string profiles_dir;     // <asset_dir>/profiles (FS mode)

#ifdef __ANDROID__
    // AAssetManager mode (null in filesystem mode). Not owned: the Java
    // AssetManager (and thus this pointer) must outlive the engine — the Kotlin
    // side keeps it referenced (see SpektraEngine). When non-null, spk_read_asset
    // and spk_engine_list_profiles take the AAsset path instead of the FS path.
    AAssetManager* asset_mgr = nullptr;
    // Subdir inside the APK assets/ where the bundled tree lives (the app stores
    // its assets under assets/spektra/...), prepended to every relative path for
    // the AAsset case. AAssetManager paths are relative to assets/.
    std::string asset_base = "spektra";
    bool use_asset_mgr() const { return asset_mgr != nullptr; }
#else
    bool use_asset_mgr() const { return false; }
#endif

    std::mutex lut_mutex;
    std::mutex cube_bake_mutex;
    bool lut_loaded = false;
    spk::SpectraTable spectra_lut;

    // Per-render setup caches (PERF). Every simulate() otherwise re-parses the
    // film/print profile JSON and rebuilds the filming tc_lut from scratch, even
    // on an interactive slider drag that changed nothing about the profile.
    // profile_cache is keyed purely by the profile id (immutable bundled asset —
    // can never go stale). tc_lut_cache is keyed by engine_tc_lut()'s composite
    // key: film id PLUS every build input that IS a live param — spectral
    // Gaussian blur, the hanatos window/surface toggles, the camera UV/IR
    // band-pass triples, and input_gamut_compress (see engine_tc_lut below; a
    // key that dropped any of these would serve stale tc_luts across a settings
    // change). The 28 bare/default profile keys are pinned behind their own
    // count+byte ceilings. Parameterized keys use an 8 MiB byte-budgeted LRU,
    // so continuous blur / UV / IR slider motion cannot grow native residency.
    // Shared leases keep an evicted LUT alive only for renders already reading
    // it. Cache allocations also reserve the process MemoryDomain::Cache budget.
    std::mutex cache_mutex;
    std::map<std::string, std::shared_ptr<const spk::Profile>> profile_cache;  // immutable leases
    spk::TcLutCache tc_lut_cache;

    // FILM-DENSITY (film_density_cmy) memo, one slot PER ROUTE (PERF). Unlike
    // profile_cache/tc_lut_cache above — which are keyed by an IMMUTABLE
    // bundled-asset id and so can never go stale — these single-slot caches are
    // keyed by a CONTENT+PARAM DIGEST (compute_film_cache_key): a 64-bit FNV-1a
    // hash folding the post-preprocess expose-input buffer (image content +
    // auto-exposure + crop/rescale results) plus every filming-side input param,
    // INCLUDING the deterministic spatial shape params (halation/scatter, DIR
    // diffusion, camera diffusion, lens blur, resize pixel size, bw exposure
    // correction). The key is therefore NOT an id; it is a fingerprint of the
    // exact inputs to expose()+develop(). With grain OFF that pair is a PURE
    // deterministic function of those inputs (the spatial effects are fixed
    // convolutions), making the memo byte-identical to a fresh expose+develop (a
    // memo, not an approximation). It lets a downstream-only edit (printing/
    // scanning/tone-curve params) reuse filming and skip expose+develop. Grain
    // (stochastic) and debug-tap renders always bypass. Two slots — the print
    // route and the scan route fold different inputs (bw exposure correction) and
    // route A/B-ing must not thrash a shared slot. Guarded by film_cache_mutex.
    // Published densities are immutable. A render retains a lease while reading;
    // even an evicted entry stays charged against Cache until its last reader.
    struct DensityPayload {
        spk::memory::MemoryReservation charge;
        spk::FloatBuffer data;  // storage is destroyed before the charge
        mutable std::once_flag digest_once;
        mutable spk::memo::Digest digest{};
        spk::memo::Digest content_digest() const;
    };
    using DensityLease = std::shared_ptr<const DensityPayload>;
    struct FilmCacheEntry {
        int width = 0;
        int height = 0;
        DensityLease payload;
    };
    struct FilmMemoSlot {
        spk::memo::Digest key{}; // empty until the explicit valid flag
        bool valid = false;    // guards the all-zero-key edge case
        FilmCacheEntry entry;
        uint64_t hits = 0;     // host-test observability (NOT public ABI)
        uint64_t misses = 0;
    };
    enum FilmMemoRoute { kMemoPrint = 0, kMemoScan = 1 };
    std::mutex film_cache_mutex;
    FilmMemoSlot film_memo[2];

    // SPECTRAL 3D-LUT memo (PERF), shared by the opt-in scanner LUT (scan()) and
    // the opt-in enlarger LUT (print_expose()). Both are pure functions of the
    // profile spectra, the enlarger/scan constants, the domain bounds and the step
    // count, but were rebuilt from scratch on EVERY call — and
    // spk_simulate_preview forces BOTH on, so every interactive frame paid two
    // steps^3 sweeps of 81-band spectral integrals (plus their O(steps^3) PCHIP
    // prepare) to reproduce a LUT that had not changed. Unlike the buffer memos
    // above this one is keyed by RAW KEY BYTES compared exactly, not by a hash:
    // each stage assembles a key from every value its sample function and grid
    // construction consume (see the fold lists at the two call sites), so a hit
    // returns a LUT byte-identical to rebuilding and no param change can silently
    // reuse a stale one. Bounded LRU — several keyed inputs (the filtered
    // illuminant, the midgray factor, grain.density_min) are live user params, so
    // an unbounded map would grow with slider travel. Thread-safe on its own.
    spk::Lut3DCache lut_cache;

    // PRINT-DENSITY (print_expose + print_develop) memo, keyed by the
    // film_density_cmy buffer CONTENT + every printing-stage input
    // (compute_print_density_key). Content-hashing makes it correct
    // independently of the film memo (grain or a film bypass included: both
    // print stages are deterministic functions of film bytes + params). Lets an
    // output-only edit (scanner / output space / tone curve / glare) rerun
    // scan() alone. The entry buffer holds print_density_cmy. Same mutex.
    FilmMemoSlot print_density_memo;

    // Prepared immutable f32 tables for the resident filming -> printing -> scan
    // operation (#148). The cache compares every table byte and shape exactly;
    // the nonzero generation is an opaque identity token for the lower-level GPU
    // static-table cache, never a content digest. A shared_ptr lets a render keep
    // the table storage alive after dropping this mutex and throughout the GPU
    // submit/wait. Only one bounded latest-table entry is retained per engine.
    struct PointwisePreparedTables {
        uint64_t generation = 0;
        uint32_t tc_edge = 0;
        uint32_t film_curve_points = 0;
        uint32_t print_curve_points = 0;
        std::vector<float> tc_lut;
        std::vector<float> develop_axis;
        std::vector<float> develop_curve;
        std::vector<float> dir_axis;
        std::vector<float> dir_curve;
        std::vector<float> print_dye;
        std::vector<float> print_illuminant_sensitivity;
        std::vector<float> paper_axis;
        std::vector<float> paper_curve;
        std::vector<float> scan_dye;
        std::vector<float> scan_illuminant_cmf;
    };
    std::mutex pointwise_cache_mutex;
    std::shared_ptr<const PointwisePreparedTables> pointwise_prepared;
    uint64_t pointwise_cache_hits = 0;
    uint64_t pointwise_cache_misses = 0;

    struct PointwiseCapabilityKey {
        uint32_t revision = 0;
        uint32_t source_flags = 0;
        uint64_t generation = 0;
        uint64_t input_gain_bits = 0;
        float values[22]{};  // film scalar/matrix + print scalars + scan matrix
    };
    std::mutex pointwise_capability_mutex;
    bool pointwise_capability_valid = false;
    bool pointwise_capability_passed = false;
    PointwiseCapabilityKey pointwise_capability_key;
};

// Host-only accessors for the print-route film_density_cmy cache counters. The host
// parity tests compile spektra.cpp directly into their binary and read these to
// assert the cache actually engaged, WITHOUT touching spektra.h / the public ABI /
// JNI. Gated on HOST builds or the explicit standalone-device-test macro, so
// they never enter the shipped library.
// libspektra.so; not declared in any header — tests forward-declare them. The host
// parity job (engine-parity) builds with the host g++ toolchain, so __ANDROID__ is
// undefined and these are available there without needing an extra -D flag.
#if !defined(__ANDROID__) || defined(SPK_POINTWISE_TEST_HOOKS)
thread_local int g_spk_test_pointwise_fault = 0;
thread_local double g_spk_test_pointwise_direct_gain = 1.0;
thread_local size_t g_spk_test_last_asset_max_bytes = 0;
thread_local size_t g_spk_test_last_asset_bytes_allocated = 0;

void spk_test_pointwise_set_fault(int fault) {
    g_spk_test_pointwise_fault = fault;
}
double spk_test_pointwise_direct_gain(void) {
    return g_spk_test_pointwise_direct_gain;
}
size_t spk_test_last_asset_max_bytes(void) {
    return g_spk_test_last_asset_max_bytes;
}
size_t spk_test_last_asset_bytes_allocated(void) {
    return g_spk_test_last_asset_bytes_allocated;
}
uint64_t spk_test_film_cache_hits(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->film_cache_mutex);
    return eng->film_memo[spk_engine::kMemoPrint].hits;
}
uint64_t spk_test_film_cache_misses(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->film_cache_mutex);
    return eng->film_memo[spk_engine::kMemoPrint].misses;
}
uint64_t spk_test_scan_film_cache_hits(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->film_cache_mutex);
    return eng->film_memo[spk_engine::kMemoScan].hits;
}
uint64_t spk_test_scan_film_cache_misses(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->film_cache_mutex);
    return eng->film_memo[spk_engine::kMemoScan].misses;
}
uint64_t spk_test_print_density_cache_hits(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->film_cache_mutex);
    return eng->print_density_memo.hits;
}
uint64_t spk_test_print_density_cache_misses(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->film_cache_mutex);
    return eng->print_density_memo.misses;
}
// Spectral 3D-LUT memo counters (scanner + enlarger share the cache; the kind tag
// in each key keeps the two apart). tests/test_lut_cache_e2e.cpp reads these to
// assert the memo engages AND that a hit renders byte-identically to a rebuild.
uint64_t spk_test_lut_cache_hits(spk_engine* eng) {
    return eng ? eng->lut_cache.hits() : 0;
}
uint64_t spk_test_lut_cache_misses(spk_engine* eng) {
    return eng ? eng->lut_cache.misses() : 0;
}
uint64_t spk_test_tc_lut_cache_hits(spk_engine* eng) {
    return eng ? eng->tc_lut_cache.stats().hits : 0;
}
uint64_t spk_test_tc_lut_cache_misses(spk_engine* eng) {
    return eng ? eng->tc_lut_cache.stats().misses : 0;
}
uint64_t spk_test_tc_lut_cache_evictions(spk_engine* eng) {
    return eng ? eng->tc_lut_cache.stats().evictions : 0;
}
size_t spk_test_tc_lut_cache_dynamic_bytes(spk_engine* eng) {
    return eng ? eng->tc_lut_cache.stats().dynamic_bytes : 0;
}
void spk_test_tc_lut_cache_set_dynamic_budget(spk_engine* eng, size_t bytes) {
    if (eng) eng->tc_lut_cache.set_dynamic_byte_budget(bytes);
}
uint64_t spk_test_pointwise_cache_hits(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->pointwise_cache_mutex);
    return eng->pointwise_cache_hits;
}
uint64_t spk_test_pointwise_cache_misses(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->pointwise_cache_mutex);
    return eng->pointwise_cache_misses;
}
uint64_t spk_test_pointwise_cache_generation(spk_engine* eng) {
    if (!eng) return 0;
    std::lock_guard<std::mutex> g(eng->pointwise_cache_mutex);
    return eng->pointwise_prepared ? eng->pointwise_prepared->generation : 0;
}
#endif

// Read a bundled asset by its path relative to the spektra/ asset root (e.g.
// "profiles/kodak_portra_400.json") into `out`. Returns false on open failure.
// In AAssetManager mode (Android) it opens via AAssetManager_open; otherwise it
// reads asset_dir/<rel_path> with std::ifstream (the historical, parity-gated
// behavior). Open/size/I/O failures return false; vector allocation may throw.
enum class AssetReadFailure : uint8_t {
    kNone = 0,
    kNotFound,
    kTooLarge,
    kIo,
};

static bool spk_read_asset(spk_engine* eng, const std::string& rel_path,
                           std::vector<char>& out,
                           size_t max_bytes = std::numeric_limits<size_t>::max(),
                           AssetReadFailure* failure = nullptr) {
    if (failure) *failure = AssetReadFailure::kNone;
    const auto reject = [failure](AssetReadFailure reason) noexcept {
        if (failure) *failure = reason;
        return false;
    };
#if !defined(__ANDROID__) || defined(SPK_POINTWISE_TEST_HOOKS)
    g_spk_test_last_asset_max_bytes = max_bytes;
    g_spk_test_last_asset_bytes_allocated = 0;
#endif
    if (!eng) return reject(AssetReadFailure::kIo);
#ifdef __ANDROID__
    if (eng->use_asset_mgr()) {
        std::string full = eng->asset_base.empty()
                               ? rel_path
                               : eng->asset_base + "/" + rel_path;
        std::unique_ptr<AAsset, decltype(&AAsset_close)> a(
            AAssetManager_open(eng->asset_mgr, full.c_str(),
                               AASSET_MODE_BUFFER),
            &AAsset_close);
        if (!a) return reject(AssetReadFailure::kNotFound);
        const off_t len = AAsset_getLength(a.get());
        if (len < 0) {
            return reject(AssetReadFailure::kIo);
        }
        if (static_cast<uintmax_t>(len) > max_bytes ||
            static_cast<uintmax_t>(len) > std::numeric_limits<size_t>::max() ||
            static_cast<uintmax_t>(len) >
                static_cast<uintmax_t>(std::numeric_limits<int>::max())) {
            return reject(AssetReadFailure::kTooLarge);
        }
        const size_t size = static_cast<size_t>(len);
        out.resize(size);
#if !defined(__ANDROID__) || defined(SPK_POINTWISE_TEST_HOOKS)
        g_spk_test_last_asset_bytes_allocated = size;
#endif
        bool ok = true;
        if (size > 0) {
            const int read = AAsset_read(a.get(), out.data(), size);
            ok = read >= 0 && static_cast<size_t>(read) == size;
        }
        return ok ? true : reject(AssetReadFailure::kIo);
    }
#endif
    // Filesystem mode: read asset_dir/<rel_path> — historical ifstream behavior.
    std::string path = eng->asset_dir;
    if (!path.empty() && path.back() != '/') path += '/';
    path += rel_path;
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in) return reject(AssetReadFailure::kNotFound);
    std::streamsize size = in.tellg();
    if (size < 0) return reject(AssetReadFailure::kIo);
    const uintmax_t unsigned_size = static_cast<uintmax_t>(size);
    if (unsigned_size > max_bytes ||
        unsigned_size > std::numeric_limits<size_t>::max()) {
        return reject(AssetReadFailure::kTooLarge);
    }
    in.seekg(0, std::ios::beg);
    out.resize(static_cast<size_t>(size));
#if !defined(__ANDROID__) || defined(SPK_POINTWISE_TEST_HOOKS)
    g_spk_test_last_asset_bytes_allocated = static_cast<size_t>(size);
#endif
    if (size > 0 && !in.read(out.data(), size))
        return reject(AssetReadFailure::kIo);
    return true;
}

// Lazily load + cache the Hanatos2025 spectra LUT (shared across calls), reading
// it through spk_read_asset so it works in both filesystem and AAssetManager
// modes. Throws std::runtime_error if the asset can't be read or parsed.
static const spk::SpectraTable& engine_spectra(spk_engine* eng) {
    std::lock_guard<std::mutex> g(eng->lut_mutex);
    if (!eng->lut_loaded) {
        std::vector<char> buf;
        size_t offset = 0;
        AssetReadFailure packed_failure;
        const bool packed = spk_read_asset(eng, kDeltaSpectraLutRel, buf,
                                          spk::kDeltaSpectraBytes, &packed_failure);
        if (packed) {
            offset = spk::restore_delta_spectra(buf, kDeltaSpectraLutRel);
        } else {
            // Only an absent compact asset can fall back. A malformed or
            // truncated one is not silently treated as another model.
            if (packed_failure != AssetReadFailure::kNotFound)
                throw std::runtime_error("spektra: cannot read compact spectra LUT asset");
            if (!spk_read_asset(eng, kSpectraLutRel, buf,
                            spk::kMaxNpyFileBytes))
                throw std::runtime_error("spektra: cannot read spectra LUT asset");
        }
        eng->spectra_lut = spk::parse_spectra_npy(offset ? buf.data() + offset : buf.data(), buf.size() - offset,
                                              packed ? kDeltaSpectraLutRel : kSpectraLutRel);
        if (eng->spectra_lut.shape != std::vector<int>({192, 192, 81}) ||
            eng->spectra_lut.size() != 2'985'984u) {
            eng->spectra_lut = {};
            throw std::runtime_error("spektra: spectra LUT shape must be 192x192x81");
        }
        eng->lut_loaded = true;
    }
    return eng->spectra_lut;
}

class ProfileAssetNotFound final : public std::runtime_error {
 public:
    using std::runtime_error::runtime_error;
};

class ProfileInvalid final : public std::runtime_error {
 public:
    using std::runtime_error::runtime_error;
};

// Canonical catalogue entries live in profiles/. Secondary development
// times are private render variants, never additional films in listProfiles.
// Their separate ids also keep the current immutable caches failure-safe.
static bool is_timed_profile(const std::string& id) {
    return id == "lab_double_x_240s" || id == "lab_double_x_300s" ||
           id == "lab_double_x_540s" || id == "lab_double_x_720s" ||
           id == "lab_print_2302_120s" || id == "lab_print_2302_210s" ||
           id == "lab_print_2302_420s" || id == "lab_print_2302_540s";
}

// Load a film/print profile by id (e.g. "kodak_portra_400") through spk_read_asset.
// Asset absence and invalid content stay distinct so the additive C status and
// JNI diagnostic do not collapse a rejected viewing-illuminant ID into "not found".
static std::shared_ptr<const spk::Profile> load_engine_profile(spk_engine* eng, const std::string& id) {
    {
        std::lock_guard<std::mutex> g(eng->cache_mutex);
        auto it = eng->profile_cache.find(id);
        if (it != eng->profile_cache.end()) return it->second;
    }
    std::vector<char> buf;
    const std::string rel = (is_timed_profile(id) ? "processes/" : "profiles/") + id + ".json";
    AssetReadFailure read_failure = AssetReadFailure::kNone;
    if (!spk_read_asset(eng, rel, buf, spk::json::kMaxInputBytes,
                        &read_failure)) {
        if (read_failure == AssetReadFailure::kTooLarge) {
            throw ProfileInvalid("profile '" + id +
                                 "': JSON input exceeds 1 MiB limit");
        }
        throw ProfileAssetNotFound("spektra: cannot read profile asset " + rel);
    }
    spk::Profile parsed;
    try {
        parsed = spk::load_profile_string(std::string(buf.data(), buf.size()));
    } catch (const std::bad_alloc&) {
        throw;
    } catch (const std::exception& e) {
        throw ProfileInvalid("profile '" + id + "': " + e.what());
    }
    auto lease = std::make_shared<const spk::Profile>(std::move(parsed));
    std::lock_guard<std::mutex> g(eng->cache_mutex);
    // Insert if still absent (another thread may have raced us). Sharing the
    // immutable profile avoids a deep vector copy under the hot cache lock.
    return eng->profile_cache.emplace(id, std::move(lease)).first->second;
}

// Cached filming tc_lut, keyed by (film id, spectral_gaussian_blur, apply_window,
// apply_surface, camera UV/IR band-pass triples, input_gamut_compress) — every
// live param the build consumes. For the DEFAULT values the key is just the film
// id and the cached LUT is byte-identical to rebuilding it (build_filming_tc_lut
// is a pure function of film profile, the immutable spectra LUT, the D55
// constant, and those inputs). A non-default value gets its own LRU slot so
// distinct adaptations never collide. The returned shared lease keeps the
// immutable LUT alive across concurrent eviction. Throws on build failure
// (caller maps to SPK_ERR_ASSET_IO, as the inline build did).
static spk::TcLutCache::Lease engine_tc_lut(
        spk_engine* eng, const std::string& film_id,
        const spk::Profile& film, float spectral_gaussian_blur,
        bool apply_window, bool apply_surface, const float* filter_uv,
        const float* filter_ir,
        spk::InputGamutCompress input_gamut_compress =
            spk::InputGamutCompress::kOff,
        const char* camera_filter = nullptr) {
    // Compose a key that folds the blur sigma's exact IEEE-754 bytes plus the
    // window/surface toggles and the camera UV/IR band-pass so distinct adaptations
    // (or float jitter) never alias. The DEFAULT (blur==0, window on, surface off,
    // band-pass amplitudes 0) keeps the bare film-id key, preserving the existing
    // cache behaviour for the default path.
    const bool band_pass_on =
        filter_uv != nullptr && filter_ir != nullptr &&
        (filter_uv[0] > 0.0f || filter_ir[0] > 0.0f);
    const bool gamut_in_on =
        input_gamut_compress != spk::InputGamutCompress::kOff;
    // Silverphase camera colour filter: only a known id changes the LUT (an
    // unknown one is ignored by the build), so only a known id joins the key.
    const spk::CameraFilter* cam_filter = spk::find_camera_filter(camera_filter);
    const bool parameterized =
        spectral_gaussian_blur > 0.0f || !apply_window || apply_surface ||
        band_pass_on || gamut_in_on || cam_filter != nullptr;
    std::string key = film_id;
    if (parameterized) {
        key.push_back('|');
        const unsigned char* b =
            reinterpret_cast<const unsigned char*>(&spectral_gaussian_blur);
        for (size_t i = 0; i < sizeof(float); ++i) {
            key.push_back(static_cast<char>(b[i]));
        }
        key.push_back(apply_window ? 'W' : 'w');
        key.push_back(apply_surface ? 'S' : 's');
        // Fold the band-pass triples' exact bytes only when active, so the default
        // (off) key is unchanged.
        if (band_pass_on) {
            key.push_back('B');
            const unsigned char* fu =
                reinterpret_cast<const unsigned char*>(filter_uv);
            const unsigned char* fr =
                reinterpret_cast<const unsigned char*>(filter_ir);
            for (size_t i = 0; i < 3 * sizeof(float); ++i)
                key.push_back(static_cast<char>(fu[i]));
            for (size_t i = 0; i < 3 * sizeof(float); ++i)
                key.push_back(static_cast<char>(fr[i]));
        }
        // Fold the input gamut-compression mode only when active, so the default
        // (kOff) key is byte-identical to the pre-feature film-id key.
        if (gamut_in_on) {
            key.push_back('G');
            const int32_t gmode = static_cast<int32_t>(input_gamut_compress);
            const unsigned char* gb =
                reinterpret_cast<const unsigned char*>(&gmode);
            for (size_t i = 0; i < sizeof(int32_t); ++i)
                key.push_back(static_cast<char>(gb[i]));
        }
        // Fold the camera colour filter id only when one is set, so the
        // no-filter key is byte-identical to the pre-feature key.
        if (cam_filter) {
            key.push_back('F');
            key.append(cam_filter->name);
            key.push_back('\0');
        }
    }
    return eng->tc_lut_cache.get_or_build(key, !parameterized, [&] {
        return spk::build_filming_tc_lut(
            film, engine_spectra(eng), film_reference(film),
            spectral_gaussian_blur, apply_window, apply_surface, filter_uv,
            filter_ir, input_gamut_compress, 0.0, 1.0, 6.0,
            cam_filter ? cam_filter->name : nullptr);
    });
}

spk::memo::Digest spk_engine::DensityPayload::content_digest() const {
    // No hash until a print-density key actually needs it (e.g. not Fast or
    // direct scan). Only immutable payload bytes are ever memoized.
    std::call_once(digest_once, [this] {
        digest = spk::memo::content(data.data(), data.size() * sizeof(float));
    });
    return digest;
}

// Move the computed allocation into an immutable cache lease. Failure to admit
// cache storage cannot make rendering fail: the local buffer remains untouched.
static spk_engine::DensityLease publish_density(
        spk_engine* eng, spk_engine::FilmMemoSlot& slot,
        spk::memo::Digest key, int width, int height, spk::FloatBuffer& data,
        spk::memory::MemoryStage stage) {
    spk_engine::DensityLease lease;
    auto charge = spk::memory::process_memory_budget().try_reserve(
        uint64_t(data.capacity()) * sizeof(float),
        spk::memory::MemoryDomain::Cache, stage);
    if (charge) {
        try {
            auto owner = std::make_shared<spk_engine::DensityPayload>();
            owner->charge = std::move(charge);
            owner->data.swap(data);
            lease = std::move(owner);
        } catch (const std::bad_alloc&) {
            // Essential render data has not moved if owner allocation fails.
        }
    }
    spk_engine::DensityLease retired;
    {
        std::lock_guard<std::mutex> g(eng->film_cache_mutex);
        if (lease) {
            retired = std::exchange(slot.entry.payload, lease);
            slot.entry.width = width;
            slot.entry.height = height;
            slot.key = key;
            slot.valid = true;
        }
        ++slot.misses;
    }
    // Release the replaced buffer and its charge *outside* the cache mutex.
    return lease;
}

// Compute the film_density_cmy memo key (shared by BOTH routes). The key is a
// complete content/parameter fingerprint folding EVERY input that the filming
// step (expose + develop, grain-OFF) consumes. This is an in-memory memo key,
// not a collision-free proof or an external file identity:
//   - the POST-preprocess `rgb` float64 buffer (the actual expose() input): this
//     already folds in image content + auto-exposure + crop/rescale geometry,
//   - width, height, input color_space,
//   - film_profile string bytes,
//   - exposure_compensation_ev, density_curve_gamma (the FILM gamma, not print gamma),
//     rgb_to_raw_method, spectral_gaussian_blur (blurs the filming tc_lut),
//   - the DIR pointwise params (active, amount, inhibition same/inter-layer),
//   - the DETERMINISTIC SPATIAL SHAPE params (Option A): the halation/scatter
//     user set, the DIR diffusion trio, the camera-diffusion filter set, the
//     camera lens blur, plus the two caller-supplied locals `resize_pixel_size_um`
//     (µm->px conversion for every spatial kernel) and `bw_exposure_correction`
//     (multiplies raw inside expose on the scan route; print passes 1.0) — so a
//     spatial-ON render memoizes too and any shape edit changes the key,
//   - DEFENSIVELY: the geometry params (crop, crop_center, crop_size, upscale_factor,
//     film_format_mm) and the branch toggles (grain/halation/glare/diffusion) — so a
//     future change that begins to influence filming can never silently reuse a
//     stale entry.
// IMPORTANT: the rgb buffer is the post-preprocess expose input, so geometry params
// are already reflected in it; folding them too is belt-and-suspenders, not required.
static spk::memo::Digest compute_film_cache_key(const std::vector<double>& rgb, int width,
                                       int height, int input_color_space,
                                       const spk_params* p,
                                       double resize_pixel_size_um,
                                       double bw_exposure_correction) {
    // 1) The expose input buffer (content + AE + crop/rescale already baked in).
    spk::memo::Builder h(spk::memo::content(rgb.data(),rgb.size()*sizeof(double)));
    // 2) Geometry / domain scalars.
    h.fold(&width, sizeof(width));
    h.fold(&height, sizeof(height));
    h.fold(&input_color_space, sizeof(input_color_space));
    // 3) Film profile id bytes (NULL-safe).
    h.text(p->film_profile);
    // 4) Filming pointwise params that change film_density_cmy.
    h.fold(&p->exposure_compensation_ev, sizeof(p->exposure_compensation_ev));
    h.fold(&p->density_curve_gamma, sizeof(p->density_curve_gamma));
    int32_t rgb2raw = static_cast<int32_t>(p->rgb_to_raw_method);
    h.fold(&rgb2raw, sizeof(rgb2raw));
    // Spectral-domain blur of the filming tc_lut changes film_density_cmy, so it
    // MUST be part of the print-route memo key (blur defaults to 0 -> no-op, key
    // unchanged from before for the default path).
    h.fold(&p->spectral_gaussian_blur, sizeof(p->spectral_gaussian_blur));
    // hanatos2025 window/surface adaptation toggles also change the filming tc_lut
    // (and therefore film_density_cmy), so they MUST be part of the print-route memo
    // key — otherwise toggling them returns a stale cached film_density_cmy. The
    // DEFAULTS (window=1, surface=0) keep the key unchanged from before for the
    // default path... but fold them ALWAYS so the digest is honest.
    h.fold(&p->apply_hanatos_window, sizeof(p->apply_hanatos_window));
    h.fold(&p->apply_hanatos_surface, sizeof(p->apply_hanatos_surface));
    // Camera UV/IR band-pass cut filter also modifies the filming tc_lut (and thus
    // film_density_cmy) on the print route, so it MUST be part of the memo key.
    // Defaults (amp 0/0) keep the key unchanged for the default path; fold ALWAYS
    // so the digest is honest.
    h.fold(p->camera_filter_uv, sizeof(p->camera_filter_uv));
    h.fold(p->camera_filter_ir, sizeof(p->camera_filter_ir));
    // Input gamut compression bakes a radial-to-locus chromaticity remap into the
    // filming tc_lut (build_filming_tc_lut), so it changes film_density_cmy and MUST
    // be part of the print-route memo key — otherwise toggling it returns a stale
    // cached negative. Default kOff (0) keeps the key unchanged for the default path;
    // fold ALWAYS so the digest is honest (parity-transparent: a key change only ever
    // forces a one-time recompute to the correct value).
    h.fold(&p->input_gamut_compress, sizeof(p->input_gamut_compress));
    // Highlight boost (numba_boost_hightlights.boost_highlights) runs in expose()
    // BEFORE the log10, so it changes film_density_cmy and MUST be part of the
    // print-route memo key — otherwise a boost edit returns a stale cached negative.
    // boost_ev defaults to 0 (a strict no-op); fold all three ALWAYS so the digest is
    // honest. (Adding to the hash only forces a one-time recompute; the cached value
    // is always the correct recompute, so this is parity-transparent.)
    h.fold(&p->halation_boost_ev, sizeof(p->halation_boost_ev));
    h.fold(&p->halation_boost_range, sizeof(p->halation_boost_range));
    h.fold(&p->halation_protect_ev, sizeof(p->halation_protect_ev));
    // Scene latitude scales the expose input per pixel BEFORE the tc lookup, so
    // it changes film_density_cmy and MUST be in the key. Default off; fold ALWAYS
    // so the digest is honest (a key change only forces a one-time recompute).
    h.fold(&p->scene_latitude_active, sizeof(p->scene_latitude_active));
    h.fold(&p->scene_latitude_highlight_knee,
                sizeof(p->scene_latitude_highlight_knee));
    h.fold(&p->scene_latitude_highlight_room,
                sizeof(p->scene_latitude_highlight_room));
    h.fold(&p->scene_latitude_shadow_knee,
                sizeof(p->scene_latitude_shadow_knee));
    h.fold(&p->scene_latitude_shadow_room,
                sizeof(p->scene_latitude_shadow_room));
    h.fold(&p->scene_latitude_rolloff, sizeof(p->scene_latitude_rolloff));
    h.fold(&p->scene_latitude_max_lift, sizeof(p->scene_latitude_max_lift));
    // Silverphase stages. Camera tone scales the expose input per pixel before
    // the tc lookup; the camera colour filter changes the tc_lut; the CineStill
    // headroom scales the irradiance; grain amount mixes the grained density
    // (grain bypasses this memo, folded for honesty). All change
    // film_density_cmy, so all are in the key (a key change only forces a
    // one-time recompute).
    {
        const uint64_t n = p->camera_filter ? std::strlen(p->camera_filter) : 0;
        h.fold(&n, sizeof(n));
        if (n) h.fold(p->camera_filter, static_cast<size_t>(n));
        h.fold(&p->camera_tone_highlights, sizeof(p->camera_tone_highlights));
        h.fold(&p->camera_tone_shadows, sizeof(p->camera_tone_shadows));
        h.fold(&p->camera_tone_whites, sizeof(p->camera_tone_whites));
        h.fold(&p->camera_tone_blacks, sizeof(p->camera_tone_blacks));
        h.fold(&p->grain_amount, sizeof(p->grain_amount));
        h.fold(&p->halation_headroom_ev, sizeof(p->halation_headroom_ev));
        // Silverphase antihalation_mode: picks the halation preset strengths.
        const uint64_t am = p->antihalation_mode ? std::strlen(p->antihalation_mode) : 0;
        h.fold(&am, sizeof(am));
        if (am) h.fold(p->antihalation_mode, static_cast<size_t>(am));
    }
    // Date-back imprint: adds light per pixel BEFORE the tc lookup, so it too
    // changes film_density_cmy. Text is folded with its length (NULL folds as
    // length 0, same as "" -- both draw nothing).
    {
        h.fold(&p->date_stamp_active, sizeof(p->date_stamp_active));
        const uint64_t n = p->date_stamp_text ? std::strlen(p->date_stamp_text) : 0;
        h.fold(&n, sizeof(n));
        if (n) h.fold(p->date_stamp_text, static_cast<size_t>(n));
        h.fold(&p->date_stamp_corner, sizeof(p->date_stamp_corner));
        h.fold(&p->date_stamp_height, sizeof(p->date_stamp_height));
        h.fold(&p->date_stamp_margin, sizeof(p->date_stamp_margin));
        h.fold(&p->date_stamp_exposure_ev, sizeof(p->date_stamp_exposure_ev));
        h.fold(p->date_stamp_color, sizeof(p->date_stamp_color));
    }
    // 5) DIR-coupler pointwise params.
    h.fold(&p->dir_couplers_active, sizeof(p->dir_couplers_active));
    h.fold(&p->dir_amount, sizeof(p->dir_amount));
    h.fold(&p->dir_inhibition_samelayer, sizeof(p->dir_inhibition_samelayer));
    h.fold(&p->dir_inhibition_interlayer, sizeof(p->dir_inhibition_interlayer));
    // 6) Deterministic spatial shape params (Option A). Every field a spatial
    //    kernel reads must be here, or a shape-only edit would alias a stale
    //    entry (the key-completeness scenarios in test_simulate_e2e assert this
    //    per param). Folding a field that is currently inert only forces a
    //    one-time recompute — parity-transparent.
    //    DIR diffusion trio (spatial inhibitor diffusion in develop):
    h.fold(&p->dir_diffusion_size_um, sizeof(p->dir_diffusion_size_um));
    h.fold(&p->dir_diffusion_tail_um, sizeof(p->dir_diffusion_tail_um));
    h.fold(&p->dir_diffusion_tail_weight, sizeof(p->dir_diffusion_tail_weight));
    //    Halation/scatter user set (apply_user_halation, minus the boost trio
    //    already folded above):
    h.fold(&p->halation_scatter_amount, sizeof(p->halation_scatter_amount));
    h.fold(&p->halation_scatter_spatial_scale,
                sizeof(p->halation_scatter_spatial_scale));
    h.fold(p->halation_scatter_core_um, sizeof(p->halation_scatter_core_um));
    h.fold(p->halation_scatter_tail_um, sizeof(p->halation_scatter_tail_um));
    h.fold(p->halation_scatter_tail_weight,
                sizeof(p->halation_scatter_tail_weight));
    h.fold(&p->halation_halation_amount, sizeof(p->halation_halation_amount));
    h.fold(&p->halation_halation_spatial_scale,
                sizeof(p->halation_halation_spatial_scale));
    h.fold(&p->halation_n_bounces, sizeof(p->halation_n_bounces));
    h.fold(&p->halation_bounce_decay, sizeof(p->halation_bounce_decay));
    h.fold(&p->halation_renormalize, sizeof(p->halation_renormalize));
    //    Camera optical diffusion filter (9 shape fields; active folded below):
    h.fold(&p->camera_diffusion_strength, sizeof(p->camera_diffusion_strength));
    h.fold(&p->camera_diffusion_family,
                sizeof(p->camera_diffusion_family));
    h.fold(&p->camera_diffusion_spatial_scale,
                sizeof(p->camera_diffusion_spatial_scale));
    h.fold(&p->camera_diffusion_halo_warmth,
                sizeof(p->camera_diffusion_halo_warmth));
    h.fold(&p->camera_diffusion_core_intensity,
                sizeof(p->camera_diffusion_core_intensity));
    h.fold(&p->camera_diffusion_core_size, sizeof(p->camera_diffusion_core_size));
    h.fold(&p->camera_diffusion_halo_intensity,
                sizeof(p->camera_diffusion_halo_intensity));
    h.fold(&p->camera_diffusion_halo_size, sizeof(p->camera_diffusion_halo_size));
    h.fold(&p->camera_diffusion_bloom_intensity,
                sizeof(p->camera_diffusion_bloom_intensity));
    h.fold(&p->camera_diffusion_bloom_size,
                sizeof(p->camera_diffusion_bloom_size));
    //    Caller-supplied locals: the µm->px scale every spatial kernel divides by,
    //    and the scan-route bw exposure correction applied inside expose().
    h.fold(&resize_pixel_size_um, sizeof(resize_pixel_size_um));
    h.fold(&bw_exposure_correction, sizeof(bw_exposure_correction));
    // 7) DEFENSIVE: geometry params (already folded via `rgb`, repeated for safety)
    //    + the branch toggles. If any of these ever start influencing the filming
    //    output differently, the key changes and the memo can't go stale.
    h.fold(&p->crop, sizeof(p->crop));
    h.fold(p->crop_center, sizeof(p->crop_center));
    h.fold(p->crop_size, sizeof(p->crop_size));
    h.fold(&p->upscale_factor, sizeof(p->upscale_factor));
    h.fold(&p->film_format_mm, sizeof(p->film_format_mm));
    h.fold(&p->grain_active, sizeof(p->grain_active));
    h.fold(&p->halation_active, sizeof(p->halation_active));
    h.fold(&p->glare_active, sizeof(p->glare_active));
    h.fold(&p->camera_diffusion_active, sizeof(p->camera_diffusion_active));
    h.fold(&p->lens_blur_um, sizeof(p->lens_blur_um));
    h.fold(&p->auto_exposure, sizeof(p->auto_exposure));
    // R6: the Fast route's film side (f32 pyramid blurs, fast grain) differs from
    // the Exact one, so the two never share a memo slot. Folded only when set, so
    // every Exact-route key is unchanged.
    if (p->fast_render != 0) h.fold(&p->fast_render, sizeof(p->fast_render));
    return h.finish();
}

// Compute the print-density (print_expose + print_develop) memo key. Keyed by
// the film_density_cmy buffer CONTENT — not by how it was produced — so this
// memo is correct independently of the film memo's key completeness (grain, a
// film-memo bypass, anything: identical film bytes + identical printing inputs
// => byte-identical print_density_cmy, both stages being deterministic). Folds
// every input the printing stage consumes AFTER film density exists:
// profiles (enlarger illuminant/paper curves + the film-derived midgray), the
// dichroic neutral CC + shifts, print gamma/exposure/midgray toggles, the s023
// morph set, the preflash trio, the enlarger LUT settings, the enlarger
// diffusion filter (+ the µm->px scale), and the print-route b/w correction
// inputs (they set pparams.bw_exposure_correction inside print_expose).
static spk::memo::Digest compute_print_density_key(spk::memo::Digest content_digest,
                                          int width, int height,
                                          const spk_params* p,
                                          double resize_pixel_size_um) {
    spk::memo::Builder h(content_digest); // full immutable density digest
    h.fold(&width, sizeof(width));
    h.fold(&height, sizeof(height));
    h.text(p->film_profile);
    h.text(p->print_profile);
    h.text(p->enlarger_illuminant);
    // tc_lut shape (engine_tc_lut key inputs): the midgray exposure factor inside
    // print_expose is computed FROM the tc_lut directly — not through the film
    // bytes — so these film-side params are genuine printing-stage inputs and
    // must not alias across the content hash.
    h.fold(&p->spectral_gaussian_blur, sizeof(p->spectral_gaussian_blur));
    h.fold(&p->apply_hanatos_window, sizeof(p->apply_hanatos_window));
    h.fold(&p->apply_hanatos_surface, sizeof(p->apply_hanatos_surface));
    h.fold(p->camera_filter_uv, sizeof(p->camera_filter_uv));
    h.fold(p->camera_filter_ir, sizeof(p->camera_filter_ir));
    h.fold(&p->input_gamut_compress, sizeof(p->input_gamut_compress));
    // Dichroic neutral CC (database flag + explicit values) + user shifts.
    h.fold(&p->neutral_print_filters_from_database,
                sizeof(p->neutral_print_filters_from_database));
    h.fold(&p->c_filter_neutral, sizeof(p->c_filter_neutral));
    h.fold(&p->m_filter_neutral, sizeof(p->m_filter_neutral));
    h.fold(&p->y_filter_neutral, sizeof(p->y_filter_neutral));
    h.fold(&p->m_filter_shift, sizeof(p->m_filter_shift));
    h.fold(&p->y_filter_shift, sizeof(p->y_filter_shift));
    // Print gamma / exposure / midgray balance. The reference is calculated
    // independently of the already-developed film pixels, so identical film
    // byte digests (e.g. a clipped frame) cannot stand in for its gamma.
    h.fold(&p->print_density_curve_gamma, sizeof(p->print_density_curve_gamma));
    if (p->print_midgray_reference_model == 1) {
        h.fold(&p->print_midgray_reference_model,
               sizeof(p->print_midgray_reference_model));
        h.fold(&p->density_curve_gamma, sizeof(p->density_curve_gamma));
    }
    h.fold(&p->exposure_compensation_ev, sizeof(p->exposure_compensation_ev));
    h.fold(&p->normalize_print_exposure, sizeof(p->normalize_print_exposure));
    h.fold(&p->print_exposure_compensation,
                sizeof(p->print_exposure_compensation));
    h.fold(&p->print_exposure, sizeof(p->print_exposure));
    // s023 print density-curve morph (consumed in print_develop).
    h.fold(&p->print_morph_active, sizeof(p->print_morph_active));
    h.fold(&p->print_morph_gamma_factor, sizeof(p->print_morph_gamma_factor));
    h.fold(&p->print_morph_gamma_factor_fast,
                sizeof(p->print_morph_gamma_factor_fast));
    h.fold(&p->print_morph_gamma_factor_slow,
                sizeof(p->print_morph_gamma_factor_slow));
    h.fold(&p->print_morph_gamma_factor_red,
                sizeof(p->print_morph_gamma_factor_red));
    h.fold(&p->print_morph_gamma_factor_green,
                sizeof(p->print_morph_gamma_factor_green));
    h.fold(&p->print_morph_gamma_factor_blue,
                sizeof(p->print_morph_gamma_factor_blue));
    h.fold(&p->print_morph_developer_exhaustion,
                sizeof(p->print_morph_developer_exhaustion));
    // Enlarger preflash.
    h.fold(&p->preflash_exposure, sizeof(p->preflash_exposure));
    h.fold(&p->preflash_m_filter_shift, sizeof(p->preflash_m_filter_shift));
    h.fold(&p->preflash_y_filter_shift, sizeof(p->preflash_y_filter_shift));
    // Opt-in enlarger 3D-LUT acceleration (changes the print_expose path).
    h.fold(&p->use_enlarger_lut, sizeof(p->use_enlarger_lut));
    h.fold(&p->lut_resolution, sizeof(p->lut_resolution));
    h.fold(p->grain_density_min, sizeof(p->grain_density_min));
    // Enlarger optical diffusion filter (print_expose spatial pass) + µm->px.
    h.fold(&p->enlarger_lens_blur, sizeof(p->enlarger_lens_blur));
    h.fold(&p->enlarger_diffusion_active, sizeof(p->enlarger_diffusion_active));
    h.fold(&p->enlarger_diffusion_family,
                sizeof(p->enlarger_diffusion_family));
    h.fold(&p->enlarger_diffusion_strength,
                sizeof(p->enlarger_diffusion_strength));
    h.fold(&p->enlarger_diffusion_spatial_scale,
                sizeof(p->enlarger_diffusion_spatial_scale));
    h.fold(&p->enlarger_diffusion_halo_warmth,
                sizeof(p->enlarger_diffusion_halo_warmth));
    h.fold(&p->enlarger_diffusion_core_intensity,
                sizeof(p->enlarger_diffusion_core_intensity));
    h.fold(&p->enlarger_diffusion_core_size,
                sizeof(p->enlarger_diffusion_core_size));
    h.fold(&p->enlarger_diffusion_halo_intensity,
                sizeof(p->enlarger_diffusion_halo_intensity));
    h.fold(&p->enlarger_diffusion_halo_size,
                sizeof(p->enlarger_diffusion_halo_size));
    h.fold(&p->enlarger_diffusion_bloom_intensity,
                sizeof(p->enlarger_diffusion_bloom_intensity));
    h.fold(&p->enlarger_diffusion_bloom_size,
                sizeof(p->enlarger_diffusion_bloom_size));
    h.fold(&resize_pixel_size_um, sizeof(resize_pixel_size_um));
    // Print-route b/w correction inputs (drive pparams.bw_exposure_correction).
    h.fold(&p->scanner_white_correction, sizeof(p->scanner_white_correction));
    h.fold(&p->scanner_black_correction, sizeof(p->scanner_black_correction));
    h.fold(&p->scanner_white_level, sizeof(p->scanner_white_level));
    h.fold(&p->scanner_black_level, sizeof(p->scanner_black_level));
    // Opt-in virtual contrast mask (print_expose).
    h.fold(&p->contrast_mask_active, sizeof(p->contrast_mask_active));
    h.fold(&p->contrast_mask_highlights, sizeof(p->contrast_mask_highlights));
    h.fold(&p->contrast_mask_shadows, sizeof(p->contrast_mask_shadows));
    h.fold(&p->contrast_mask_core, sizeof(p->contrast_mask_core));
    h.fold(&p->contrast_mask_scale, sizeof(p->contrast_mask_scale));
    return h.finish();
}

namespace {

// Final RGB is the only float plane that crosses the public C ABI. Give it
// malloc/free ownership from allocation onward, so the existing spk_image
// contract can take that allocation directly. Do not change internal vector
// allocators or the band frame's separate, already-adopted allocation.
class FrameOutput final {
public:
    FrameOutput() = default;
    ~FrameOutput() { std::free(data_); }
    FrameOutput(const FrameOutput&) = delete;
    FrameOutput& operator=(const FrameOutput&) = delete;
    FrameOutput(FrameOutput&& other) noexcept
        : data_(std::exchange(other.data_, nullptr)),
          size_(std::exchange(other.size_, 0)),
          capacity_(std::exchange(other.capacity_, 0)) {}
    FrameOutput& operator=(FrameOutput&& other) noexcept {
        if (this != &other) {
            std::free(data_);
            data_ = std::exchange(other.data_, nullptr);
            size_ = std::exchange(other.size_, 0);
            capacity_ = std::exchange(other.capacity_, 0);
        }
        return *this;
    }
    void resize(size_t count) {
        if (count > std::numeric_limits<size_t>::max() / sizeof(float))
            throw std::bad_alloc();
        if (count > capacity_) {
            // realloc failure retains the original allocation. No pointer
            // escapes until complete output has passed the normal checks.
            auto* next = static_cast<float*>(std::realloc(data_, count * sizeof(float)));
            if (!next) throw std::bad_alloc();
            data_ = next;
            capacity_ = count;
        }
#if defined(SPK_POISON_UNINIT)
        if (count > size_)
            std::fill(data_ + size_, data_ + count, std::numeric_limits<float>::quiet_NaN());
#endif
        size_ = count;
    }
    void clear() noexcept { std::free(data_); data_ = nullptr; size_ = capacity_ = 0; }
    float* data() noexcept { return data_; }
    const float* data() const noexcept { return data_; }
    size_t size() const noexcept { return size_; }
    float& operator[](size_t i) noexcept { return data_[i]; }
    const float& operator[](size_t i) const noexcept { return data_[i]; }
    float* release() noexcept {
        size_ = capacity_ = 0;
        return std::exchange(data_, nullptr);
    }
private:
    float* data_ = nullptr;
    size_t size_ = 0;
    size_t capacity_ = 0;
};

// Apply the user-controllable DIR-coupler params from spk_params onto the
// digested struct. The per-channel gamma matrices stay film-specific (baked by
// digest_filming_params, mirroring _apply_film_specifics which overwrites them
// regardless of user input), so they are NOT taken from spk_params. The
// diffusion trio is copied unconditionally, matching the oracle's per-effect
// self-gating: diffusion_size_um <= 0 delegates to the pointwise path
// (model/couplers.cpp), so a zero size is a strict no-op. All values default to
// the schema defaults, so default params are bit-exact.
void apply_user_dir_couplers(spk::DirCouplersParams& dc, const spk_params* p) {
    dc.active = (p->dir_couplers_active != 0);
    dc.amount = p->dir_amount;
    dc.inhibition_samelayer = p->dir_inhibition_samelayer;
    dc.inhibition_interlayer = p->dir_inhibition_interlayer;
    dc.diffusion_size_um = p->dir_diffusion_size_um;
    dc.diffusion_tail_um = p->dir_diffusion_tail_um;
    dc.diffusion_tail_weight = p->dir_diffusion_tail_weight;
}

// Apply the user-controllable halation params from spk_params. The preset-driven
// fields (halation_first_sigma_um and halation_strength) stay baked by
// digest_halation_params (mirroring _apply_halation_preset, which overwrites them
// from the film's use/antihalation tags regardless of user input). Everything
// else (scatter geometry, amounts, boost/protect, bounce model) is user-driven.
void apply_user_scene_latitude(spk::SceneLatitudeParams& sl, const spk_params* p) {
    sl.active = p->scene_latitude_active != 0;
    sl.highlight_knee = p->scene_latitude_highlight_knee;
    sl.highlight_room = p->scene_latitude_highlight_room;
    sl.shadow_knee = p->scene_latitude_shadow_knee;
    sl.shadow_room = p->scene_latitude_shadow_room;
    sl.rolloff = p->scene_latitude_rolloff;
    sl.max_lift = p->scene_latitude_max_lift;
}

// Silverphase camera tone (runtime/params.h CameraToneParams). All four 0 (the
// default) leaves the stage un-engaged, so it never runs.
void apply_user_camera_tone(spk::CameraToneParams& t, const spk_params* p) {
    auto clamp100 = [](float v) -> double {
        if (!std::isfinite(v)) return 0.0;
        return v < -100.0f ? -100.0 : (v > 100.0f ? 100.0 : static_cast<double>(v));
    };
    t.highlights = clamp100(p->camera_tone_highlights);
    t.shadows = clamp100(p->camera_tone_shadows);
    t.whites = clamp100(p->camera_tone_whites);
    t.blacks = clamp100(p->camera_tone_blacks);
}

void apply_user_date_stamp(spk::DateStampParams& d, const spk_params* p) {
    d.active = p->date_stamp_active != 0;
    d.text = p->date_stamp_text ? p->date_stamp_text : "";
    d.corner = p->date_stamp_corner;
    d.height = p->date_stamp_height;
    d.margin = p->date_stamp_margin;
    d.exposure_ev = p->date_stamp_exposure_ev;
    for (int c = 0; c < 3; ++c) d.color[c] = p->date_stamp_color[c];
}

// Silverphase core/params.cpp apply_halation_preset, with its
// film_render.halation.antihalation_mode: "profile" (or NULL / "" / an unknown
// id) takes the film's own tag -- the unchanged digest, byte-identical --,
// "strong" / "weak" take that preset, "none" the no-layer strengths
// (0.30, 0.10, 0.015). Only the film's OWN "no" tag is a back-reflecting base:
// an override never engages the CineStill headroom (own_no in Silverphase).
// A profile-"no" film (cinestill_800t) takes Silverphase's fitted
// back-reflection PSF (model/halation_psf.h, strengths 0.30/0.03/0.003).
void digest_user_halation_preset(spk::FilmingParams& fparams, const spk::Profile& film,
                                 const spk_params* p) {
    const char* mode = p->antihalation_mode;
    const bool strong = mode && std::strcmp(mode, "strong") == 0;
    const bool weak = mode && std::strcmp(mode, "weak") == 0;
    const bool none = mode && std::strcmp(mode, "none") == 0;
    if (!strong && !weak && !none) {
        spk::digest_halation_params(fparams, film.use.c_str(), film.antihalation.c_str(), true);
        return;
    }
    spk::digest_halation_params(fparams, film.use.c_str(), none ? "no" : mode, true);
    if (none && fparams.halation.back_reflection) {
        // An override to "none" is argentroom's no-backing Gaussian preset,
        // never the fitted back-reflection PSF (Silverphase: ah == "no" &&
        // !own_no -> 0.30, 0.10, 0.015).
        fparams.halation.halation_strength[0] = 0.30;
        fparams.halation.halation_strength[1] = 0.10;
        fparams.halation.halation_strength[2] = 0.015;
    }
    fparams.halation.back_reflection = false;
}

double scanned_reflection_weight(const spk::HalationParams& h) {
    if (!h.active || !h.back_reflection ||
        !(h.halation_amount > 0. && h.halation_spatial_scale > 0.)) return 0.;
    // A saturated red surface can already be present beside a lamp when
    // the reflection is OFF. A Boolean switch would suddenly reveal its
    // sharpened shadow at 1% strength. Fade over the first quarter of a
    // unit in both controls, with a fourth-order start before the display
    // transfer. Normal settings (including the full default) remain at 1.
    const double t = std::min(1., 4. * std::min(h.halation_amount, h.halation_spatial_scale));
    const double k = t * t * (3. - 2. * t);
    return k * k;
}

void apply_user_halation(spk::HalationParams& h, const spk_params* p) {
    h.boost_ev = p->halation_boost_ev;
    h.boost_range = p->halation_boost_range;
    h.protect_ev = p->halation_protect_ev;
    h.scatter_amount = p->halation_scatter_amount;
    h.scatter_spatial_scale = p->halation_scatter_spatial_scale;
    h.scatter_core_um[0] = p->halation_scatter_core_um[0];
    h.scatter_core_um[1] = p->halation_scatter_core_um[1];
    h.scatter_core_um[2] = p->halation_scatter_core_um[2];
    h.scatter_tail_um[0] = p->halation_scatter_tail_um[0];
    h.scatter_tail_um[1] = p->halation_scatter_tail_um[1];
    h.scatter_tail_um[2] = p->halation_scatter_tail_um[2];
    h.scatter_tail_weight[0] = p->halation_scatter_tail_weight[0];
    h.scatter_tail_weight[1] = p->halation_scatter_tail_weight[1];
    h.scatter_tail_weight[2] = p->halation_scatter_tail_weight[2];
    h.halation_amount = p->halation_halation_amount;
    h.halation_spatial_scale = p->halation_halation_spatial_scale;
    h.halation_n_bounces = p->halation_n_bounces;
    h.halation_bounce_decay = p->halation_bounce_decay;
    h.halation_renormalize = (p->halation_renormalize != 0);
    // Silverphase CineStill headroom (0..8 EV on the wire); from/to stay at the
    // Silverphase defaults 1.5 / 2.5 EV over mid-grey. back_reflection is set
    // by digest_halation_params from the profile.
    const float hev = p->halation_headroom_ev;
    const double requested_headroom_ev = std::isfinite(hev)
        ? std::clamp(static_cast<double>(hev), 0.0, 8.0) : 0.0;
    // Previously any nonzero amount (even 0.000001) enabled the full
    // *direct* highlight headroom, abruptly exposing the core before the
    // reflected-light contribution appeared. Zero spatial radius also used
    // to retain this boost. Use the existing scanned reflection's C1
    // turn-on, on the exponent, so disabling either control is continuous.
    // At normal amount/radius >= 0.25, the weight is exactly one: every
    // historical normal/default headroom exposure is bit-for-bit unchanged.
    h.headroom_ev = requested_headroom_ev * scanned_reflection_weight(h);
}

void apply_fast_route_flags(spk::FilmingParams& fp, const spk_params* p,
                            bool compact_bands = false) {
    const bool fast = p->fast_render != 0;
    fp.halation.fast = fast;
    fp.dir_couplers.fast = fast;
    fp.grain.fast_model = fast;

    // The app requests GPU export even when there is no Vulkan compute device.
    // The R6 fused CPU kernels check these latches BEFORE any GPU dispatch can
    // refuse: leaving them set selects staged exposure/develop and allocates
    // nine floats per pixel for the old grain path. Use Fast for a missing
    // backend and for selected wide bands on an available device.
    // In a wide band the device develops, diffuses and samples the entire
    // overlap. The compact Fast path bounds all three to the print window.
    // Commit to one grain realization for the frame, before any GPU attempt.
    if (fast && p->gpu_export != SPK_GPU_EXPORT_OFF && p->allow_gpu_scan &&
        (compact_bands || !spk::gpu::available())) {
        if (!compact_bands) spk::note_gpu_film_route("backend", false, "gpu-unavailable");
        fp.allow_gpu_filming = false;
        fp.allow_gpu_halation = false;
        fp.dir_couplers.allow_gpu_diffusion = false;
        fp.grain.allow_gpu_sampler = false;
    }
}

// Apply the full user grain params from spk_params onto the digested struct.
// density_max_curves / density_max_layers stay film-derived (filled by develop()
// from the profile's density curves). All other fields are user-driven and equal
// the schema defaults for a default-constructed SpektraParams.
void apply_user_grain(spk::GrainParams& g, const spk_params* p) {
    g.sublayers_active = (p->grain_sublayers_active != 0);
    g.agx_particle_area_um2 = p->grain_particle_area_um2;
    g.agx_particle_scale[0] = p->grain_particle_scale[0];
    g.agx_particle_scale[1] = p->grain_particle_scale[1];
    g.agx_particle_scale[2] = p->grain_particle_scale[2];
    g.agx_particle_scale_layers[0] = p->grain_particle_scale_layers[0];
    g.agx_particle_scale_layers[1] = p->grain_particle_scale_layers[1];
    g.agx_particle_scale_layers[2] = p->grain_particle_scale_layers[2];
    g.density_min[0] = p->grain_density_min[0];
    g.density_min[1] = p->grain_density_min[1];
    g.density_min[2] = p->grain_density_min[2];
    g.uniformity[0] = p->grain_uniformity[0];
    g.uniformity[1] = p->grain_uniformity[1];
    g.uniformity[2] = p->grain_uniformity[2];
    g.blur = p->grain_blur;
    g.blur_dye_clouds_um = p->grain_blur_dye_clouds_um;
    g.micro_structure[0] = p->grain_micro_structure[0];
    g.micro_structure[1] = p->grain_micro_structure[1];
    g.n_sub_layers = p->grain_n_sub_layers > 0 ? p->grain_n_sub_layers : 1;
    // Silverphase grain strength, 0..2 on the wire.
    const float ga = p->grain_amount;
    g.amount = std::isfinite(ga) ? std::clamp(static_cast<double>(ga), 0.0, 2.0) : 1.0;
}

// Apply the camera/enlarger optical diffusion-filter params from spk_params onto
// the digested struct. The family selector is validated at each route entry and
// then copied into the native model. active defaults to 0, so default params
// leave the diffusion filter inactive (a strict no-op). `is_camera` selects the
// camera (filming) vs enlarger (printing) field group.
void apply_user_diffusion_filter(spk::DiffusionFilterParams& d,
                                 const spk_params* p, bool is_camera) {
    if (is_camera) {
        const int32_t family = p->camera_diffusion_family;
        d.family = family == SPK_DIFFUSION_DEFAULT
                       ? spk::DiffusionFamily::kBlackProMist
                       : static_cast<spk::DiffusionFamily>(family - 1);
        d.active = (p->camera_diffusion_active != 0);
        d.strength = p->camera_diffusion_strength;
        d.spatial_scale = p->camera_diffusion_spatial_scale;
        d.halo_warmth = p->camera_diffusion_halo_warmth;
        d.core_intensity = p->camera_diffusion_core_intensity;
        d.core_size = p->camera_diffusion_core_size;
        d.halo_intensity = p->camera_diffusion_halo_intensity;
        d.halo_size = p->camera_diffusion_halo_size;
        d.bloom_intensity = p->camera_diffusion_bloom_intensity;
        d.bloom_size = p->camera_diffusion_bloom_size;
    } else {
        const int32_t family = p->enlarger_diffusion_family;
        d.family = family == SPK_DIFFUSION_DEFAULT
                       ? spk::DiffusionFamily::kBlackProMist
                       : static_cast<spk::DiffusionFamily>(family - 1);
        d.active = (p->enlarger_diffusion_active != 0);
        d.strength = p->enlarger_diffusion_strength;
        d.spatial_scale = p->enlarger_diffusion_spatial_scale;
        d.halo_warmth = p->enlarger_diffusion_halo_warmth;
        d.core_intensity = p->enlarger_diffusion_core_intensity;
        d.core_size = p->enlarger_diffusion_core_size;
        d.halo_intensity = p->enlarger_diffusion_halo_intensity;
        d.halo_size = p->enlarger_diffusion_halo_size;
        d.bloom_intensity = p->enlarger_diffusion_bloom_intensity;
        d.bloom_size = p->enlarger_diffusion_bloom_size;
    }
}

// Build the crop/resize params from spk_params (mirrors IOParams' crop fields).
spk::CropResizeParams build_crop_resize(const spk_params* p) {
    spk::CropResizeParams cr;
    cr.crop = (p->crop != 0);
    cr.crop_center[0] = static_cast<double>(p->crop_center[0]);
    cr.crop_center[1] = static_cast<double>(p->crop_center[1]);
    cr.crop_size[0] = static_cast<double>(p->crop_size[0]);
    cr.crop_size[1] = static_cast<double>(p->crop_size[1]);
    cr.upscale_factor = p->upscale_factor != 0.0f
                            ? static_cast<double>(p->upscale_factor) : 1.0;
    return cr;
}

// Promote the incoming float32 RGB to float64 and apply pipeline._preprocess:
//   image = np.double(image[..., 0:3])
//   image = self._filming_stage.auto_exposure(image)   # metering + global gain
//   image = self._resize_service.crop_and_rescale(image)
// This runs BEFORE the filming stage. With default *parity* params (auto-exposure
// off, crop off, upscale 1.0) it is a pure passthrough that leaves width/height
// and pixel_size_um unchanged, so the existing goldens stay byte-identical.
//
// AUTO-EXPOSURE: when p->auto_exposure is set, FilmingStage.auto_exposure meters
// the luminance of small_preview(image) (a max-256 nearest downscale of the
// ORIGINAL, pre-crop image) under the chosen metering pattern, computes
// ev = -log2(metered/0.184), and scales the FULL-resolution float64 image by
// 2**ev — a single global gain applied before crop/rescale, exactly like the
// oracle. input_color_space is ProPhoto RGB (the engine's input space) and
// cctf decoding follows io.input_cctf_decoding (default off).
//
// `pixel_size_um` is computed here as film_format_mm*1000/max(h,w) on the
// ORIGINAL geometry (matching ResizingService, which sets it from the incoming
// shape before crop) and then divided by upscale_factor when a rescale runs.
// Result of the geometry preprocess, handed to the filming stage. Two forms:
//   - materialized: `rgb` holds the float64 image (crop/rescale ran, or the
//     film-density memo is active and its key must hash the buffer bytes);
//   - direct: `direct` is set and filming reads the caller's FLOAT32 pixels
//     through expose_f32_gain with `gain` (= 2^ae_ev, 1.0 when AE is off)
//     folded into each load. Value-identical to materializing: float->double
//     widening is exact and the gain multiply is the same double op
//     apply_auto_exposure performed in place, in the same order — gated by
//     test_simulate_e2e scenario G (flag-on vs flag-off byte identity).
// The direct form skips the ~288 MB (12 MP) float64 image entirely
// (EXPORT_FASTPATH item 4); it engages only for one-shot renders
// (disable_buffer_memos, where no memo key ever needs the bytes) with no-op
// geometry (crop off, upscale 1.0 — anything else must materialize to run the
// crop/rescale math).
struct PreprocessedInput {
    std::vector<double> rgb;  // materialized float64 image (empty when direct)
    bool direct = false;
    double gain = 1.0;
};

// ONE predicate for both halves of one invariant, because they are not
// independent: the direct form leaves `pin.rgb` EMPTY, and every buffer memo
// keys off those bytes. The existing comments spell the coupling out -- "the
// direct form requires disable_buffer_memos != 0" and "use_scan_film_cache
// requires disable_buffer_memos == 0" -- and if the two ever disagreed the memo
// would hash an empty buffer, collide with every other empty-buffer render, and
// serve a WRONG CACHED IMAGE. Silent, and worse than a crash.
//
// A GPU export is a one-shot render by definition: `gpu_export` is set by
// spk_simulate for an export, and the memo it would build is never read back.
// Folding it in here removes the whole-frame float32 -> float64 widening that
// preprocess otherwise performs purely to have bytes to hash -- 61 ms and a
// 288 MB allocation at 12.5 MP, for a cache used once. The direct form is
// documented as value-identical (float->double widening is exact and the gain
// multiply is the same double op in the same order) and is gated by
// test_simulate_e2e scenario G's flag-on vs flag-off byte identity.
inline bool one_shot_render(const spk_params* p) noexcept {
    return p->disable_buffer_memos != 0 || p->gpu_export != 0;
}

// One horizontal band of a frame too large to render whole (see
// spk_simulate_cancellable and plan_band_render). The band is rendered as its
// own image -- its rows plus a margin above and below wide enough to hold every
// spatial effect's reach -- with everything that would otherwise be derived from
// the band pinned to the FRAME: the pixel size (from the frame's long edge), the
// auto-exposure gain (metered on the whole frame), the date-back position, and a
// per-band salt on the stochastic seeds so grain and glare do not repeat band
// after band.
struct BandFrame {
    spk::OverscanBand edge;
    spk::FastGrainFrame* grain_frame = nullptr;
    bool compact_film = false;  // decided once, never from a clipped end band
    int frame_width = 0;
    int frame_height = 0;
    int y0 = 0;           // first frame row of this band, margin included
    int index = 0;        // band number, salts the grain and glare seeds
    double pixel_size_um = 0.0;
    double gain = 1.0;    // whole-frame auto-exposure gain (1 when AE is off)
    // Highlight boost: the frame's brightest pre-boost value (0 = boost off), and,
    // on the pre-pass that measures it, where this band reports its own maximum.
    // A measuring render stops right after expose and produces no pixels.
    double boost_frame_max = 0.0;
    double* boost_max_out = nullptr;
    // CineStill highlight headroom: the frame's post-boost maximum (0 = derive
    // from the band, i.e. not banded or headroom off), from the same pre-pass.
    double headroom_frame_max = 0.0;
    // Contrast mask (print route): pass 1 adds the band's core rows -- band-local
    // [core_begin, core_end) -- to the frame's cell sums and stops after the
    // print exposure; pass 2 applies the finished frame grid.
    int core_begin = 0, core_end = 0;
    spk::ContrastMaskAccum* mask_accum = nullptr;
    const spk::ContrastMaskGrid* mask_grid = nullptr;
    // Camera diffusion filter above the whole-frame capacity (diffusion.h's
    // near/far split). With camera_far_accumulate, the band feeds its rows to the
    // coarse frame and stops after expose; otherwise it filters with the field.
    spk::DiffusionFarField* camera_far = nullptr;
    bool camera_far_accumulate = false;
    // The same for the enlarger diffusion filter (print route). Its pre-pass
    // renders each band with margins up to the print exposure and feeds the core
    // rows [core_begin, core_end).
    spk::DiffusionFarField* enlarger_far = nullptr;
    bool enlarger_far_accumulate = false;
    // Film-density reuse (print route). The film side (expose + develop: camera
    // diffusion, halation, DIR couplers, grain) is identical in every pass after
    // the pre-passes, so one pass stores its core rows in a frame-sized plane and
    // the later passes read their rows back instead of recomputing them.
    // film_store: write this band's core rows at frame row y0 + core_begin.
    // film_only: stop after storing (no print or scan).
    // film_in_top/film_in_rest: the band's film density is the first
    // film_in_top_rows rows from film_in_top, then the rest from film_in_rest.
    float* film_store = nullptr;
    bool film_only = false;
    const float* film_in_top = nullptr;
    int film_in_top_rows = 0;
    const float* film_in_rest = nullptr;
    // A Fast print can share a single pre-grain exposure. These
    // pointers are disjoint in time. shared_log_in borrows contiguous rows
    // of the private frame through the last read in develop().
    float* shared_log_out = nullptr;
    const float* shared_log_in = nullptr;
    // Only populated for a plain rectangular crop using private shared
    // exposure. The caller still owns the untouched, full-width input.
    // Both pointers above null → band_rows resumes its normal staging.
    struct { int x = 0, y = 0, width = 0, height = 0; } source_slice;
    // Pre-grain exposure only; valid for the first two nested CPU bands.
    // Both use y0=0. No ownership escapes run_banded or crosses frames.
    spk::FloatBuffer* prefix_log = nullptr;
    int prefix_rows = 0;
    // Print-raw reuse (print route, GPU print integral). print_raw_store: the
    // pass that stores film density also runs the print integral on its core
    // rows and writes the GPU output over the same frame rows; a band whose
    // integral did not run on the GPU sets *print_raw_failed instead.
    // print_raw_in: the film_in_* rows hold that output, not film density.
    float* print_raw_store = nullptr;
    bool* print_raw_failed = nullptr;
    bool print_raw_in = false;
};

// Test hook: band index + 1 whose stored print integral is reported as not run
// on the GPU (0 = off), to exercise the fallback.
std::atomic<int> g_print_raw_fault_band{0};

// Seed salt per band. Grain seeds are seed_base[c] + sublayer*10 + seed_offset,
// so a step of 1000 never lands on another channel's or sublayer's seed.
constexpr int kBandGrainSeedStep = 1000;

// Fixed gain is consumed exactly at the existing auto-exposure stage. No
// creative/manual exposure field is changed or reordered.
bool valid_auto_meter_lock(const spk_params* p) {
    if(p->auto_exposure==0)return true;
    if(p->auto_exposure_locked==0)
        return !p->auto_exposure_method||std::strcmp(p->auto_exposure_method,"spot_point")!=0;
    return p->auto_exposure_locked == 1 && p->auto_exposure_method &&
        (std::strcmp(p->auto_exposure_method,"adaptive_matrix")==0||
         std::strcmp(p->auto_exposure_method,"spot_point")==0) &&
        std::isfinite(p->auto_exposure_lock_ev) && std::abs(p->auto_exposure_lock_ev) <= 6.0f;
}
bool meter_is_locked(const spk_params* p) {
    return p->auto_exposure != 0 && p->auto_exposure_locked == 1;
}

void preprocess_geometry(const spk_image* in, const spk_params* p,
                         PreprocessedInput* out, int* width, int* height,
                         double* pixel_size_um,
                         const BandFrame* band = nullptr) {
    const int w = in->width, h = in->height;
    if (band) {
        // Banded renders are one-shot with no-op geometry (plan_band_render
        // checks both), so this is the direct form with the frame's numbers.
        out->direct = true;
        out->gain = band->gain;
        *width = band->source_slice.width ? band->source_slice.width : w;
        *height = band->source_slice.width ? band->source_slice.height : h;
        *pixel_size_um = band->pixel_size_um;
        return;
    }
    const double fmm = p->film_format_mm > 0.0f ? p->film_format_mm : 35.0;
    const int longest = w > h ? w : h;
    *pixel_size_um = fmm * 1000.0 / static_cast<double>(longest);

    // Method resolution shared by both forms (NULL => schema default).
    spk::AeMethod method = spk::AeMethod::kCenterWeighted;
    bool known = true;
    if (p->auto_exposure != 0 && p->auto_exposure_method != nullptr) {
        known = spk::ae_method_from_string(p->auto_exposure_method, &method);
    }

    // upscale 0 normalizes to 1.0 in build_crop_resize, so both values mean
    // "no rescale" — keep this gate aligned with that mapping.
    const bool geometry_noop =
        (p->crop == 0) &&
        (p->upscale_factor == 1.0f || p->upscale_factor == 0.0f);
    if (geometry_noop && one_shot_render(p)) {
        // Direct form: meter straight off the float32 frame (byte-identical EV —
        // see measure_auto_exposure_ev_f32) and let filming fold the gain into
        // each pixel load. No float64 image is ever built.
        out->direct = true;
        out->gain = 1.0;
        if (p->auto_exposure != 0) {
            const double ev = meter_is_locked(p) ? p->auto_exposure_lock_ev : spk::measure_auto_exposure_ev_f32(
                in->data, w, h, spk::AeColorSpace::kProPhotoRGB,
                /*apply_cctf_decoding=*/p->input_cctf_decoding != 0, method,
                known);
            spk::note_applied_film_meter(ev);
            out->gain = std::pow(2.0, ev);
        }
        *width = w;
        *height = h;
        return;  // pixel_size_um unchanged: no rescale ran
    }

    // Exact crop-only ROI: meter on the whole original as before, then
    // widen and gain only the pixels the existing crop_box will retain.
    // The downstream film memo still sees the complete materialized f64
    // crop; all geometry, physical pixel size and seed semantics are fixed.
    // Resampling, banded and un-cropped paths remain unchanged.
    if (p->crop != 0 && (p->upscale_factor == 1.0f || p->upscale_factor == 0.0f)) {
        const spk::CropResizeParams cr = build_crop_resize(p);
        const bool apply_gain = p->auto_exposure != 0;
        double gain = 1.0;
        if (apply_gain) {
            const double ev = meter_is_locked(p) ? double(p->auto_exposure_lock_ev) :
                spk::measure_auto_exposure_ev_f32(in->data, w, h, spk::AeColorSpace::kProPhotoRGB,
                    /*apply_cctf_decoding=*/p->input_cctf_decoding != 0, method, known);
            spk::note_applied_film_meter(ev);
            gain = std::pow(2.0, ev);
        }
        spk::crop_promote_f32(in->data, w, h, cr.crop_center, cr.crop_size, apply_gain, gain,
                              &out->rgb, width, height);
        return; // original physical film pixel size: no rescale
    }

    std::vector<double> src(static_cast<size_t>(w) * h * 3);
    {
        // Whole-frame f32 -> f64 materialisation: 37.5 M elements at 12.5 MP,
        // and it was on one core inside the preprocess stage. Per-element map
        // with disjoint writes, so deterministic chunks are byte-identical.
        double* dst = src.data();
        const float* srcf = in->data;
        spk::parallel_for(0, static_cast<int>(src.size()), [&](int lo, int hi) {
            for (int i = lo; i < hi; ++i) dst[i] = static_cast<double>(srcf[i]);
        });
    }

    // Auto-exposure (pipeline._preprocess -> FilmingStage.auto_exposure). Runs on
    // the original geometry, BEFORE crop_and_rescale. No-op when off.
    if (p->auto_exposure != 0 && meter_is_locked(p)) {
        spk::note_applied_film_meter(p->auto_exposure_lock_ev);
        const double gain=std::pow(2.0,double(p->auto_exposure_lock_ev));
        spk::parallel_for(0,static_cast<int>(src.size()),[&](int lo,int hi){
            for(int i=lo;i<hi;++i)src[i]*=gain;
        });
    } else if (p->auto_exposure != 0) {
        const double applied_ev = spk::apply_auto_exposure(src.data(), w, h,
                                 spk::AeColorSpace::kProPhotoRGB,
                                 /*apply_cctf_decoding=*/p->input_cctf_decoding != 0,
                                 method, known);
        spk::note_applied_film_meter(applied_ev);
    }

    if (geometry_noop) {
        // crop_and_rescale would be a pure copy here — move instead (identical
        // bytes; the copy briefly doubled full-res float64 residency,
        // EXPORT_FASTPATH item 4).
        out->rgb = std::move(src);
        *width = w;
        *height = h;
        return;
    }
    spk::CropResizeParams cr = build_crop_resize(p);
    spk::crop_and_rescale(src.data(), w, h, cr, &out->rgb, width, height,
                          pixel_size_um);
}

inline bool cancellation_requested(spk_cancel_check cancel,
                                   void* cancel_user_data) noexcept {
    return spk::parallel_cancellation_poll(cancel, cancel_user_data);
}

bool valid_diffusion_family(int32_t family) noexcept {
    return family >= SPK_DIFFUSION_DEFAULT &&
           family <= SPK_DIFFUSION_CINEBLOOM;
}

bool supported_input_color_space(const char* value) noexcept {
    return value == nullptr || value[0] == '\0' ||
           std::strcmp(value, "ProPhoto RGB") == 0;
}

bool valid_rgb_shape(const spk_image* image) noexcept {
    if (!image || !image->data || image->width <= 0 || image->height <= 0) {
        return false;
    }
    const auto pixels = static_cast<std::uint64_t>(image->width) *
                        static_cast<std::uint64_t>(image->height);
    return pixels <= static_cast<std::uint64_t>(
                         std::numeric_limits<int>::max()) &&
           pixels <= static_cast<std::uint64_t>(
                          std::numeric_limits<std::size_t>::max() / 3u);
}

// Validate every caller-controlled geometry value before crop_resize performs
// floating-point-to-integer casts or allocates a derived frame. The crop math
// mirrors crop_image's NumPy round/slice semantics closely enough to prove that
// both intermediate and final extents are non-empty and representable. The
// final byte cap is the same one enforced by the direct-ByteBuffer JNI seam.
bool valid_preprocess_geometry(const spk_image* image,
                               const spk_params* params) noexcept {
    if (!valid_rgb_shape(image) || !params) return false;

    const float raw_factor = params->upscale_factor;
    if (!std::isfinite(raw_factor) || raw_factor < 0.0f) return false;
    const double factor = raw_factor == 0.0f
                              ? 1.0
                              : static_cast<double>(raw_factor);

    std::int64_t crop_w = image->width;
    std::int64_t crop_h = image->height;
    if (params->crop != 0) {
        for (int axis = 0; axis < 2; ++axis) {
            const float center = params->crop_center[axis];
            const float size = params->crop_size[axis];
            if (!std::isfinite(center) || center < 0.0f || center > 1.0f ||
                !std::isfinite(size) || size <= 0.0f || size > 1.0f) {
                return false;
            }
        }

        const double h = static_cast<double>(image->height);
        const double w = static_cast<double>(image->width);
        const double longest = std::max(h, w);
        // center/size are (x,y); crop_image flips them to (row,column).
        const std::int64_t center_row = static_cast<std::int64_t>(
            std::nearbyint(h * params->crop_center[1]));
        const std::int64_t center_col = static_cast<std::int64_t>(
            std::nearbyint(w * params->crop_center[0]));
        const std::int64_t size_rows = static_cast<std::int64_t>(
            std::nearbyint(longest * params->crop_size[1]));
        const std::int64_t size_cols = static_cast<std::int64_t>(
            std::nearbyint(longest * params->crop_size[0]));
        if (size_rows <= 0 || size_cols <= 0) return false;
        // Same short-side clip as crop_image (upstream PR #71).
        const std::int64_t clipped_rows = std::min<std::int64_t>(size_rows, image->height);
        const std::int64_t clipped_cols = std::min<std::int64_t>(size_cols, image->width);

        std::int64_t row0 = static_cast<std::int64_t>(
            std::nearbyint(static_cast<double>(center_row) - clipped_rows / 2.0));
        std::int64_t col0 = static_cast<std::int64_t>(
            std::nearbyint(static_cast<double>(center_col) - clipped_cols / 2.0));
        if (row0 < 0) row0 = 0;
        if (col0 < 0) col0 = 0;
        if (row0 + clipped_rows > image->height) row0 = image->height - clipped_rows;
        if (col0 + clipped_cols > image->width) col0 = image->width - clipped_cols;

        const auto slice_extent = [](std::int64_t start, std::int64_t size,
                                     std::int64_t dimension) noexcept {
            std::int64_t stop = start + size;
            if (start < 0) start += dimension;
            if (stop < 0) stop += dimension;
            start = std::max<std::int64_t>(0, std::min(start, dimension));
            stop = std::max<std::int64_t>(0, std::min(stop, dimension));
            return stop > start ? stop - start : std::int64_t{0};
        };
        crop_h = slice_extent(row0, clipped_rows, image->height);
        crop_w = slice_extent(col0, clipped_cols, image->width);
        if (crop_w <= 0 || crop_h <= 0) return false;
    }

    const double rounded_w = std::nearbyint(factor * static_cast<double>(crop_w));
    const double rounded_h = std::nearbyint(factor * static_cast<double>(crop_h));
    if (!std::isfinite(rounded_w) || !std::isfinite(rounded_h) ||
        rounded_w > static_cast<double>(std::numeric_limits<int>::max()) ||
        rounded_h > static_cast<double>(std::numeric_limits<int>::max())) {
        return false;
    }
    const std::uint64_t out_w = static_cast<std::uint64_t>(
        std::max(1.0, rounded_w));
    const std::uint64_t out_h = static_cast<std::uint64_t>(
        std::max(1.0, rounded_h));
    if (out_h != 0 && out_w > std::numeric_limits<std::uint64_t>::max() / out_h) {
        return false;
    }
    const std::uint64_t pixels = out_w * out_h;
    constexpr std::uint64_t kRgbF32BytesPerPixel = 3u * sizeof(float);
    return pixels <= static_cast<std::uint64_t>(
                         std::numeric_limits<int>::max()) &&
           pixels <= static_cast<std::uint64_t>(INT32_MAX) /
                         kRgbF32BytesPerPixel &&
           pixels <= static_cast<std::uint64_t>(
                         std::numeric_limits<std::size_t>::max() / 3u);
}

struct PointwiseDynamicParameters {
    float film_exposure_multiplier = 1.0f;
    float film_coupler_shift = 0.0f;
    float film_coupler_matrix[9]{};
    float print_midgray = 1.0f;
    float print_exposure_multiplier = 1.0f;
    float scan_xyz_to_rgb[9]{};
};

bool pointwise_checked_float(double value, float* out) noexcept {
    if (!out || !std::isfinite(value)) return false;
    const float converted = static_cast<float>(value);
    if (!std::isfinite(converted)) return false;
    *out = converted;
    return true;
}

bool pointwise_finite(const std::vector<float>& values) noexcept {
    for (float value : values)
        if (!std::isfinite(value)) return false;
    return true;
}

bool pointwise_strict_axis(const std::vector<float>& axis,
                           uint32_t points) noexcept {
    if (points < 2 || axis.size() != static_cast<size_t>(points) * 3u ||
        !pointwise_finite(axis)) {
        return false;
    }
    for (uint32_t row = 1; row < points; ++row)
        for (uint32_t channel = 0; channel < 3; ++channel)
            if (!(axis[static_cast<size_t>(row - 1u) * 3u + channel] <
                  axis[static_cast<size_t>(row) * 3u + channel])) {
                return false;
            }
    return true;
}

bool pointwise_same_bytes(const std::vector<float>& a,
                          const std::vector<float>& b) noexcept {
    return a.size() == b.size() &&
           (a.empty() ||
            std::memcmp(a.data(), b.data(), a.size() * sizeof(float)) == 0);
}

bool pointwise_same_tables(
    const spk_engine::PointwisePreparedTables& a,
    const spk_engine::PointwisePreparedTables& b) noexcept {
    return a.tc_edge == b.tc_edge &&
           a.film_curve_points == b.film_curve_points &&
           a.print_curve_points == b.print_curve_points &&
           pointwise_same_bytes(a.tc_lut, b.tc_lut) &&
           pointwise_same_bytes(a.develop_axis, b.develop_axis) &&
           pointwise_same_bytes(a.develop_curve, b.develop_curve) &&
           pointwise_same_bytes(a.dir_axis, b.dir_axis) &&
           pointwise_same_bytes(a.dir_curve, b.dir_curve) &&
           pointwise_same_bytes(a.print_dye, b.print_dye) &&
           pointwise_same_bytes(a.print_illuminant_sensitivity,
                                b.print_illuminant_sensitivity) &&
           pointwise_same_bytes(a.paper_axis, b.paper_axis) &&
           pointwise_same_bytes(a.paper_curve, b.paper_curve) &&
           pointwise_same_bytes(a.scan_dye, b.scan_dye) &&
           pointwise_same_bytes(a.scan_illuminant_cmf,
                                b.scan_illuminant_cmf);
}

// The lower-level Vulkan table cache is process-global, so opaque generations
// must be unique across every engine instance and engine recreation. Zero is a
// permanent exhausted sentinel: after UINT64_MAX no token is ever reused.
std::atomic<uint64_t> g_pointwise_next_generation{1};

uint64_t allocate_pointwise_generation() noexcept {
    uint64_t current =
        g_pointwise_next_generation.load(std::memory_order_relaxed);
    while (current != 0) {
        const uint64_t next =
            current == std::numeric_limits<uint64_t>::max() ? 0 : current + 1;
        if (g_pointwise_next_generation.compare_exchange_weak(
                current, next, std::memory_order_relaxed,
                std::memory_order_relaxed)) {
            return current;
        }
    }
    return 0;
}

std::shared_ptr<const spk_engine::PointwisePreparedTables>
cache_pointwise_tables(spk_engine* eng,
                       spk_engine::PointwisePreparedTables candidate,
                       bool* cache_hit) {
    auto fresh = std::make_shared<spk_engine::PointwisePreparedTables>(
        std::move(candidate));
    std::lock_guard<std::mutex> lock(eng->pointwise_cache_mutex);
    if (eng->pointwise_prepared &&
        pointwise_same_tables(*eng->pointwise_prepared, *fresh)) {
        ++eng->pointwise_cache_hits;
        if (cache_hit) *cache_hit = true;
        return eng->pointwise_prepared;
    }
    fresh->generation = allocate_pointwise_generation();
    if (fresh->generation == 0) return {};
    eng->pointwise_prepared = fresh;
    ++eng->pointwise_cache_misses;
    if (cache_hit) *cache_hit = false;
    return fresh;
}

bool build_pointwise_tables(
    const spk::Profile& film, const spk::Profile& paper,
    const spk::NdArray& tc_lut, const spk::FilmingParams& fparams,
    const spk::PrintingParams& pparams,
    const spk::ViewingIlluminant& viewing,
    spk_engine::PointwisePreparedTables* tables,
    PointwiseDynamicParameters* dynamic) {
    constexpr int kBands = 81;
    constexpr int kMaxTcEdge = 1024;
    constexpr int kMaxCurvePoints = 65536;
    if (!tables || !dynamic || film.n_samples != kBands ||
        paper.n_samples != kBands || film.n_density_pts < 2 ||
        paper.n_density_pts < 2 || film.n_density_pts > kMaxCurvePoints ||
        paper.n_density_pts > kMaxCurvePoints ||
        film.channel_density.size() != static_cast<size_t>(kBands) * 3u ||
        film.base_density.size() != static_cast<size_t>(kBands) ||
        film.log_exposure.size() != static_cast<size_t>(film.n_density_pts) ||
        film.density_curves.size() !=
            static_cast<size_t>(film.n_density_pts) * 3u ||
        paper.channel_density.size() != static_cast<size_t>(kBands) * 3u ||
        paper.base_density.size() != static_cast<size_t>(kBands) ||
        paper.log_sensitivity.size() != static_cast<size_t>(kBands) * 3u ||
        paper.log_exposure.size() != static_cast<size_t>(paper.n_density_pts) ||
        paper.density_curves.size() !=
            static_cast<size_t>(paper.n_density_pts) * 3u ||
        !viewing.spectrum || !viewing.xyz_to_rgb ||
        !std::isfinite(viewing.normalization) || viewing.normalization == 0.0 ||
        tc_lut.shape.size() != 3 || tc_lut.shape[0] < 2 ||
        tc_lut.shape[0] > kMaxTcEdge || tc_lut.shape[1] != tc_lut.shape[0] ||
        tc_lut.shape[2] != 3) {
        return false;
    }
    const int edge = tc_lut.shape[0];
    const size_t tc_count = static_cast<size_t>(edge) * edge * 3u;
    if (tc_lut.data.size() != tc_count) return false;

    tables->tc_edge = static_cast<uint32_t>(edge);
    tables->film_curve_points = static_cast<uint32_t>(film.n_density_pts);
    tables->print_curve_points = static_cast<uint32_t>(paper.n_density_pts);
    tables->tc_lut.resize(tc_count);
    for (size_t i = 0; i < tc_count; ++i)
        if (!pointwise_checked_float(tc_lut.data[i], &tables->tc_lut[i]))
            return false;

    const int film_points = film.n_density_pts;
    const size_t film_curve_count = static_cast<size_t>(film_points) * 3u;
    tables->develop_curve.resize(film_curve_count);
    spk::normalize_density_curves(film.density_curves.data(), film_points,
                                  tables->develop_curve.data());
    tables->develop_axis.resize(film_curve_count);
    for (int row = 0; row < film_points; ++row) {
        if (!std::isfinite(film.log_exposure[static_cast<size_t>(row)]))
            return false;
        for (int channel = 0; channel < 3; ++channel) {
            const float gamma = fparams.density_curve_gamma[channel];
            if (!std::isfinite(gamma) || gamma == 0.0f) return false;
            tables->develop_axis[static_cast<size_t>(row) * 3u + channel] =
                film.log_exposure[static_cast<size_t>(row)] / gamma;
        }
    }
    if (!pointwise_finite(tables->develop_curve) ||
        !pointwise_strict_axis(tables->develop_axis,
                               tables->film_curve_points)) {
        return false;
    }

    double matrix[9]{};
    if (fparams.dir_couplers.active)
        spk::compute_dir_couplers_matrix(fparams.dir_couplers, matrix);
    for (int i = 0; i < 9; ++i)
        if (!pointwise_checked_float(matrix[i],
                                     &dynamic->film_coupler_matrix[i]))
            return false;
    if (!pointwise_checked_float(
            fparams.dir_couplers.active
                ? fparams.dir_couplers.high_exposure_couplers_shift
                : 0.0,
            &dynamic->film_coupler_shift)) {
        return false;
    }
    tables->dir_axis = tables->develop_axis;
    tables->dir_curve.resize(film_curve_count);
    if (!fparams.dir_couplers.active) {
        tables->dir_curve = tables->develop_curve;
    } else {
        std::vector<double> exposure(static_cast<size_t>(film_points));
        std::vector<double> shifted(static_cast<size_t>(film_points));
        std::vector<double> values(static_cast<size_t>(film_points));
        std::vector<double> interpolated(static_cast<size_t>(film_points));
        for (int row = 0; row < film_points; ++row)
            exposure[static_cast<size_t>(row)] =
                static_cast<double>(film.log_exposure[static_cast<size_t>(row)]);
        for (int channel = 0; channel < 3; ++channel) {
            for (int row = 0; row < film_points; ++row) {
                double amount = 0.0;
                for (int donor = 0; donor < 3; ++donor)
                    amount += static_cast<double>(tables->develop_curve[
                                  static_cast<size_t>(row) * 3u + donor]) *
                              matrix[donor * 3 + channel];
                shifted[static_cast<size_t>(row)] =
                    exposure[static_cast<size_t>(row)] - amount;
                values[static_cast<size_t>(row)] =
                    static_cast<double>(tables->develop_curve[
                        static_cast<size_t>(row) * 3u + channel]);
            }
            spk::np_interp_array(exposure.data(), film_points, shifted.data(),
                                 values.data(), film_points,
                                 interpolated.data());
            for (int row = 0; row < film_points; ++row)
                if (!pointwise_checked_float(
                        interpolated[static_cast<size_t>(row)],
                        &tables->dir_curve[static_cast<size_t>(row) * 3u +
                                           channel])) {
                    return false;
                }
        }
    }
    if (!pointwise_finite(tables->dir_curve) ||
        !pointwise_strict_axis(tables->dir_axis,
                               tables->film_curve_points)) {
        return false;
    }

    std::vector<double> sensitivity(static_cast<size_t>(kBands) * 3u);
    for (int band = 0; band < kBands; ++band)
        for (int channel = 0; channel < 3; ++channel) {
            double value = std::pow(
                10.0, static_cast<double>(paper.log_sensitivity[
                          static_cast<size_t>(band) * 3u + channel]));
            if (std::isnan(value)) value = 0.0;
            if (!std::isfinite(value)) return false;
            sensitivity[static_cast<size_t>(band) * 3u + channel] = value;
        }

    tables->print_dye.assign(static_cast<size_t>(kBands) * 3u, 0.0f);
    tables->print_illuminant_sensitivity.assign(
        static_cast<size_t>(kBands) * 3u, 0.0f);
    for (int band = 0; band < kBands; ++band) {
        const float* density =
            film.channel_density.data() + static_cast<size_t>(band) * 3u;
        const float base = film.base_density[static_cast<size_t>(band)];
        const double illuminant = pparams.filtered_illuminant[band];
        if (std::isnan(base) || std::isnan(illuminant) ||
            std::isnan(density[0]) || std::isnan(density[1]) ||
            std::isnan(density[2])) {
            continue;  // sanctioned spectral NaN band: the CPU zeros its light
        }
        if (!std::isfinite(base) || !std::isfinite(illuminant)) return false;
        const double weight =
            std::pow(10.0, -static_cast<double>(base)) * illuminant;
        if (!std::isfinite(weight)) return false;
        for (int channel = 0; channel < 3; ++channel) {
            if (!std::isfinite(density[channel])) return false;
            tables->print_dye[static_cast<size_t>(band) * 3u + channel] =
                density[channel];
            if (!pointwise_checked_float(
                    weight * sensitivity[static_cast<size_t>(band) * 3u +
                                         channel],
                    &tables->print_illuminant_sensitivity[
                        static_cast<size_t>(band) * 3u + channel])) {
                return false;
            }
        }
    }

    const int paper_points = paper.n_density_pts;
    const size_t paper_curve_count = static_cast<size_t>(paper_points) * 3u;
    tables->paper_curve.assign(paper.density_curves.begin(),
                               paper.density_curves.end());
    tables->paper_axis.resize(paper_curve_count);
    for (int row = 0; row < paper_points; ++row) {
        if (!std::isfinite(paper.log_exposure[static_cast<size_t>(row)]))
            return false;
        for (int channel = 0; channel < 3; ++channel) {
            const float gamma = pparams.density_curve_gamma[channel];
            if (!std::isfinite(gamma) || gamma == 0.0f) return false;
            tables->paper_axis[static_cast<size_t>(row) * 3u + channel] =
                paper.log_exposure[static_cast<size_t>(row)] / gamma;
        }
    }
    if (!pointwise_finite(tables->paper_curve) ||
        !pointwise_strict_axis(tables->paper_axis,
                               tables->print_curve_points)) {
        return false;
    }

    tables->scan_dye.assign(static_cast<size_t>(kBands) * 3u, 0.0f);
    tables->scan_illuminant_cmf.assign(static_cast<size_t>(kBands) * 3u,
                                       0.0f);
    const double inverse_normalization = 1.0 / viewing.normalization;
    for (int band = 0; band < kBands; ++band) {
        const float* density =
            paper.channel_density.data() + static_cast<size_t>(band) * 3u;
        const float base = paper.base_density[static_cast<size_t>(band)];
        if (std::isnan(base) || std::isnan(density[0]) ||
            std::isnan(density[1]) || std::isnan(density[2])) {
            continue;  // sanctioned spectral NaN band
        }
        const double illuminant =
            static_cast<double>(viewing.spectrum[band]);
        if (!std::isfinite(base) || !std::isfinite(illuminant)) return false;
        const double weight = std::pow(10.0, -static_cast<double>(base)) *
                              illuminant * inverse_normalization;
        if (!std::isfinite(weight)) return false;
        for (int channel = 0; channel < 3; ++channel) {
            if (!std::isfinite(density[channel]) ||
                !std::isfinite(spk::kCieCmf1931[band][channel])) {
                return false;
            }
            tables->scan_dye[static_cast<size_t>(band) * 3u + channel] =
                density[channel];
            if (!pointwise_checked_float(
                    weight * static_cast<double>(
                                 spk::kCieCmf1931[band][channel]),
                    &tables->scan_illuminant_cmf[
                        static_cast<size_t>(band) * 3u + channel])) {
                return false;
            }
        }
    }

    for (int row = 0; row < 3; ++row)
        for (int column = 0; column < 3; ++column) {
            double value = 0.0;
            for (int inner = 0; inner < 3; ++inner)
                value += spk::kRGB_to_RGB_CCTF[SPK_CS_SRGB]
                                                    [row * 3 + inner] *
                         viewing.xyz_to_rgb[SPK_CS_SRGB]
                                           [inner * 3 + column];
            if (!pointwise_checked_float(
                    value, &dynamic->scan_xyz_to_rgb[row * 3 + column])) {
                return false;
            }
        }
    return pointwise_checked_float(pparams.exposure_factor_midgray,
                                   &dynamic->print_midgray) &&
           pointwise_checked_float(
               pparams.print_exposure * pparams.bw_exposure_correction,
               &dynamic->print_exposure_multiplier) &&
           pointwise_finite(tables->print_dye) &&
           pointwise_finite(tables->print_illuminant_sensitivity) &&
           pointwise_finite(tables->scan_dye) &&
           pointwise_finite(tables->scan_illuminant_cmf);
}

spk::ScanningParams build_print_scanning_params(
    spk_engine* eng, const spk_params* p, bool print_stochastic,
    const spk::ColorCorrection& bw_corr) {
    spk::ScanningParams params;
    params.scan_film = false;
    params.allow_gpu = (p->allow_gpu_scan != 0);
    // The print route never set this, and the scan_film route (below) always
    // did. That asymmetry was invisible while nothing read it on this route --
    // it only chose the CPU glare generator -- but gpu/glare.comp rides it, so
    // the GPU glare field silently never engaged on the DEFAULT route. An
    // end-to-end export split is what found it: glare_field measured 384.9 ms on
    // the Fast GPU route against 353.3 on the CPU one, i.e. slightly worse, and
    // the fail-closed design meant nothing said why until SPK_GPU_DEBUG existed.
    // Same expression as the scan_film site, so #180's export-only scoping is
    // unchanged.
    params.fast_sampler = (p->gpu_export == SPK_GPU_EXPORT_FAST_NOISE && p->allow_gpu_scan != 0);
    params.output_color_space = p->output_color_space;
    params.output_cctf_encoding = (p->output_cctf_encoding != 0);
    params.output_gamut_compress =
        static_cast<spk::OutputGamutCompress>(p->output_gamut_compress);
    if (print_stochastic && p->print_glare_active != 0) {
        params.glare_active = true;
        params.glare_percent = p->print_glare_percent;
        params.glare_roughness = p->print_glare_roughness;
        params.glare_blur = p->print_glare_blur;
    }
    params.lens_blur = static_cast<double>(p->scanner_lens_blur);
    params.unsharp_sigma = p->scanner_unsharp[0];
    params.unsharp_amount = p->scanner_unsharp[1];
    if (p->use_scanner_lut != 0) {
        params.use_lut = true;
        params.lut_resolution = p->lut_resolution;
        params.lut_cache = &eng->lut_cache;
    }
    params.tone_curve = build_tone_curve_set(p);
    if (bw_corr.active) {
        params.bw_xyz_correction = true;
        params.bw_xyz_m = bw_corr.m;
        params.bw_xyz_q = bw_corr.q;
    }
    return params;
}

const char* pointwise_route_ineligibility(
    const spk_params* p, const spk::Profile& film,
    const spk::Profile& paper, const spk::NdArray& tc_lut,
    const spk::FilmingParams& fparams,
    const spk::PrintingParams& pparams,
    const spk::ScanningParams& sparams, FrameOutput* final_rgb,
    std::vector<float>* tap_log_raw,
    std::vector<float>* tap_film_density_cmy,
    std::vector<float>* tap_print_density_cmy, int npix) noexcept {
    if (p->allow_gpu_scan == 0) return "not_requested";
    if (!final_rgb) return "no_final_output";
    if (tap_log_raw || tap_film_density_cmy || tap_print_density_cmy)
        return "debug_tap";
    if (npix <= 0 || static_cast<uint64_t>(npix) > UINT32_MAX)
        return "invalid_dimensions";
    if (p->rgb_to_raw_method != SPK_RGB2RAW_HANATOS2025)
        return "rgb_to_raw_method";
    if (!film.is_negative()) return "film_not_negative";
    if (fparams.tungsten_reference) return "film_reference";
    if (film.n_samples != 81 || paper.n_samples != 81)
        return "profile_spectral_shape";
    if (tc_lut.shape.size() != 3 || tc_lut.shape[0] < 2 ||
        tc_lut.shape[0] != tc_lut.shape[1] || tc_lut.shape[2] != 3)
        return "tc_lut_shape";
    if (!std::isfinite(fparams.dir_couplers.diffusion_size_um) ||
        fparams.dir_couplers.diffusion_size_um > 0.0)
        return "dir_diffusion";
    if (fparams.grain.active) return "grain";
    if (fparams.halation.active) return "halation";
    if (fparams.halation.boost_ev > 0.0) return "highlight_boost";
    if (fparams.scene_latitude.engaged()) return "scene_latitude";
    if (fparams.camera_tone.engaged()) return "camera_tone";
    if (fparams.date_stamp.engaged()) return "date_stamp";
    if (fparams.overscan) return "film_edge";
    if (fparams.diffusion_filter.active) return "camera_diffusion";
    if (fparams.lens_blur_um > 0.0) return "camera_lens_blur";
    if (fparams.bw_exposure_correction != 1.0)
        return "film_bw_correction";
    if (pparams.diffusion_filter.active) return "print_diffusion";
    if (pparams.lens_blur_sigma_px > 0.0) return "enlarger_lens_blur";
    if (pparams.morph.active) return "print_morph";
    if (pparams.preflash_exposure > 0.0) return "preflash";
    if (pparams.contrast_mask.engaged()) return "contrast_mask";
    if (sparams.edr) return "edr";  // the resident chain's encode has no EDR
    if (pparams.bw_exposure_correction != 1.0 ||
        sparams.bw_xyz_correction)
        return "scan_bw_correction";
    if (sparams.scan_film) return "scan_film";
    if (sparams.glare_active && sparams.glare_percent > 0.0f)
        return "scan_glare";
    if (sparams.output_gamut_compress !=
        spk::OutputGamutCompress::kLegacyClip)
        return "output_gamut";
    if (sparams.lens_blur > 0.0 ||
        (sparams.unsharp_sigma > 0.0 && sparams.unsharp_amount > 0.0))
        return "scan_spatial";
    if (sparams.output_color_space != SPK_CS_SRGB ||
        !sparams.output_cctf_encoding)
        return "output_encoding";
    return nullptr;
}

void note_pointwise_diagnostics(
    bool requested, bool attempted, const char* reason,
    const spk::gpu::PointwiseChainDiagnostics& diagnostics = {}) {
    spk::stage_timing_note_gpu_pointwise(
        requested, attempted, diagnostics.engaged,
        reason ? reason : spk::gpu::pointwise_fallback_reason_name(
                              diagnostics.fallback_reason),
        diagnostics.dispatches, diagnostics.input_uploads,
        diagnostics.final_readbacks, diagnostics.interstage_host_bytes,
        diagnostics.pipeline_creates, diagnostics.buffer_allocations,
        diagnostics.static_upload_bytes);
}

bool pointwise_test_fault(int fault) noexcept {
#if !defined(__ANDROID__) || defined(SPK_POINTWISE_TEST_HOOKS)
    return g_spk_test_pointwise_fault == fault;
#else
    (void)fault;
    return false;
#endif
}

spk_engine::PointwiseCapabilityKey make_pointwise_capability_key(
    uint64_t generation, const PointwiseDynamicParameters& dynamic,
    bool direct, double input_gain) noexcept {
    // Bump whenever the embedded lattice/oracle contract changes. The shader
    // binaries and driver/device are bound by the lifetime of this process.
    constexpr uint32_t kSelfTestRevision = 1;
    spk_engine::PointwiseCapabilityKey key;
    key.revision = kSelfTestRevision;
    key.source_flags = direct ? 1u : 0u;
    key.generation = generation;
    std::memcpy(&key.input_gain_bits, &input_gain, sizeof(input_gain));
    size_t offset = 0;
    key.values[offset++] = dynamic.film_exposure_multiplier;
    key.values[offset++] = dynamic.film_coupler_shift;
    for (float value : dynamic.film_coupler_matrix)
        key.values[offset++] = value;
    key.values[offset++] = dynamic.print_midgray;
    key.values[offset++] = dynamic.print_exposure_multiplier;
    for (float value : dynamic.scan_xyz_to_rgb)
        key.values[offset++] = value;
    return key;
}

bool same_pointwise_capability_key(
    const spk_engine::PointwiseCapabilityKey& a,
    const spk_engine::PointwiseCapabilityKey& b) noexcept {
    return a.revision == b.revision &&
           a.source_flags == b.source_flags &&
           a.generation == b.generation &&
           a.input_gain_bits == b.input_gain_bits &&
           std::memcmp(a.values, b.values, sizeof(a.values)) == 0;
}

// -2 = cache lock failure, -1 = no cached verdict, 0 = failed, 1 = passed.
// The mutex protects only the tiny verdict copy and is never held while waiting
// for the GPU. Catch lock failures internally because this is a fail-closed
// acceleration seam and must never terminate a noexcept-adjacent C API call.
int cached_pointwise_capability(
    spk_engine* eng,
    const spk_engine::PointwiseCapabilityKey& key) noexcept {
    try {
        std::lock_guard<std::mutex> lock(eng->pointwise_capability_mutex);
        if (!eng->pointwise_capability_valid ||
            !same_pointwise_capability_key(eng->pointwise_capability_key, key)) {
            return -1;
        }
        return eng->pointwise_capability_passed ? 1 : 0;
    } catch (...) {
        return -2;
    }
}

bool store_pointwise_capability(
    spk_engine* eng, const spk_engine::PointwiseCapabilityKey& key,
    bool passed) noexcept {
    try {
        std::lock_guard<std::mutex> lock(eng->pointwise_capability_mutex);
        eng->pointwise_capability_key = key;
        eng->pointwise_capability_passed = passed;
        eng->pointwise_capability_valid = true;
        return true;
    } catch (...) {
        return false;
    }
}

enum class PointwiseSelfTestOutcome : uint8_t {
    passed,
    failed,
    cancelled,
};

struct PointwiseSelfTestResult {
    PointwiseSelfTestOutcome outcome = PointwiseSelfTestOutcome::failed;
    double duration_ms = 0.0;
    uint32_t chain_runs = 0;
    spk::gpu::PointwiseChainDiagnostics totals{};
};

void add_pointwise_self_test_diagnostics(
    PointwiseSelfTestResult* result,
    const spk::gpu::PointwiseChainDiagnostics& diagnostics) noexcept {
    result->totals.dispatches += diagnostics.dispatches;
    result->totals.input_uploads += diagnostics.input_uploads;
    result->totals.final_readbacks += diagnostics.final_readbacks;
    result->totals.interstage_host_bytes += diagnostics.interstage_host_bytes;
    result->totals.pipeline_creates += diagnostics.pipeline_creates;
    result->totals.buffer_allocations += diagnostics.buffer_allocations;
    result->totals.static_upload_bytes += diagnostics.static_upload_bytes;
    if (diagnostics.fallback_reason !=
        spk::gpu::PointwiseFallbackReason::none) {
        result->totals.fallback_reason = diagnostics.fallback_reason;
    }
}

PointwiseSelfTestResult run_pointwise_capability_check(
    const spk::gpu::PointwiseChainRequest& live_request,
    const spk::Profile& film, const spk::Profile& paper,
    const spk::NdArray& tc_lut,
    const spk::FilmingParams& fparams,
    const spk::PrintingParams& pparams,
    const spk::ScanningParams& sparams, bool direct, double direct_gain,
    spk_cancel_check cancel, void* cancel_user_data) {
    constexpr uint32_t kPixels = 8u * 8u * 8u;
    constexpr size_t kComponents = static_cast<size_t>(kPixels) * 3u;
    static constexpr float kKnots[8] = {
        -0.125f, 0.0f, 0.01f, 0.18f, 0.5f, 1.0f, 2.0f, 4.0f};
    PointwiseSelfTestResult result;
    const auto started = std::chrono::steady_clock::now();
    const auto finish = [&result, started](PointwiseSelfTestOutcome outcome) {
        result.outcome = outcome;
        result.duration_ms =
            std::chrono::duration<double, std::milli>(
                std::chrono::steady_clock::now() - started)
                .count();
        return result;
    };

    std::array<float, kComponents> input{};
    size_t pixel = 0;
    for (float r : kKnots)
        for (float g : kKnots)
            for (float b : kKnots) {
                input[pixel * 3u + 0u] = r;
                input[pixel * 3u + 1u] = g;
                input[pixel * 3u + 2u] = b;
                ++pixel;
            }

    spk::gpu::PointwiseChainRequest request = live_request;
    request.input_rgb = input.data();
    request.input_component_count = kComponents;
    request.pixel_count = kPixels;
    std::array<float, kComponents> first{};
    std::array<float, kComponents> repeat{};
    for (uint32_t run = 0; run < 3; ++run) {
        if (cancellation_requested(cancel, cancel_user_data))
            return finish(PointwiseSelfTestOutcome::cancelled);
        float* destination = run == 0 ? first.data() : repeat.data();
        spk::gpu::PointwiseChainOutput output{destination, kComponents};
        spk::gpu::PointwiseChainDiagnostics diagnostics{};
        ++result.chain_runs;
        if (!spk::gpu::render_pointwise_chain(request, &output,
                                              &diagnostics)) {
            add_pointwise_self_test_diagnostics(&result, diagnostics);
            return finish(PointwiseSelfTestOutcome::failed);
        }
        add_pointwise_self_test_diagnostics(&result, diagnostics);
        if (run != 0 &&
            std::memcmp(first.data(), repeat.data(), sizeof(first)) != 0) {
            return finish(PointwiseSelfTestOutcome::failed);
        }
        if (cancellation_requested(cancel, cancel_user_data))
            return finish(PointwiseSelfTestOutcome::cancelled);
    }

    const double gain = direct ? direct_gain : 1.0;
    if (!std::isfinite(gain))
        return finish(PointwiseSelfTestOutcome::failed);
    std::array<float, kComponents> film_log{};
    std::array<float, kComponents> film_density{};
    std::array<float, kComponents> print_log{};
    std::array<float, kComponents> print_density{};
    std::array<float, kComponents> cpu_rgb{};
    try {
        spk::ScopedStageTimingSuppression suppress_product_stage_slots;
        // Use only the direct CPU stages. expose_f32_gain with gain=1 exactly
        // represents the already-materialized source; the direct source folds
        // its measured gain once, matching the live GPU request.
        spk::expose_f32_gain(input.data(), gain, static_cast<int>(kPixels), 1,
                             fparams, tc_lut, film_log.data());
        spk::develop(film_log.data(), static_cast<int>(kPixels), 1, film,
                     fparams, film_density.data());
        spk::PrintingParams cpu_print = pparams;
        cpu_print.allow_gpu = false;
        cpu_print.use_enlarger_lut = false;
        cpu_print.lut_cache = nullptr;
        spk::print_expose(film, paper, cpu_print, film_density.data(),
                          static_cast<int>(kPixels), 1, print_log.data());
        spk::print_develop(paper, cpu_print, print_log.data(),
                           static_cast<int>(kPixels), print_density.data());
        spk::ScanningParams cpu_scan = sparams;
        cpu_scan.allow_gpu = false;
        cpu_scan.use_lut = false;
        cpu_scan.lut_cache = nullptr;
        cpu_scan.tone_curve.active = false;
        spk::scan(paper, cpu_scan, print_density.data(),
                  static_cast<int>(kPixels), 1, cpu_rgb.data());
    } catch (const spk::ParallelCancelled&) {
        return finish(PointwiseSelfTestOutcome::cancelled);
    } catch (...) {
        return finish(PointwiseSelfTestOutcome::failed);
    }
    if (cancellation_requested(cancel, cancel_user_data))
        return finish(PointwiseSelfTestOutcome::cancelled);

    double max_abs = 0.0;
    double squared = 0.0;
    for (size_t i = 0; i < kComponents; ++i) {
        if (!std::isfinite(first[i]) || !std::isfinite(cpu_rgb[i])) {
            return finish(PointwiseSelfTestOutcome::failed);
        }
        const double difference = std::fabs(
            static_cast<double>(first[i]) -
            static_cast<double>(cpu_rgb[i]));
        max_abs = std::max(max_abs, difference);
        squared += difference * difference;
    }
    const double rms = std::sqrt(squared / static_cast<double>(kComponents));
    if (max_abs > 1e-4 || rms > 1e-5)
        return finish(PointwiseSelfTestOutcome::failed);
    return finish(PointwiseSelfTestOutcome::passed);
}

void note_pointwise_self_test(
    const char* state,
    const PointwiseSelfTestResult* result = nullptr) noexcept {
    const spk::gpu::PointwiseChainDiagnostics empty{};
    const spk::gpu::PointwiseChainDiagnostics& totals =
        result ? result->totals : empty;
    spk::stage_timing_note_gpu_pointwise_self_test(
        state, result ? result->duration_ms : 0.0,
        result ? result->chain_runs : 0, totals.dispatches,
        totals.input_uploads, totals.final_readbacks,
        totals.interstage_host_bytes, totals.pipeline_creates,
        totals.buffer_allocations, totals.static_upload_bytes);
}

// Silverphase's Digital Intermediate, after the film half of run_scan_film:
// build its constants (the target paper's printing density, the neutral wedge
// through THIS film chain, the colour fit) and render `density_cmy` into
// `final_rgb` -- the DI view in output_color_space, or with
// digital_intermediate == 2 the Cineon master codes.
spk_status render_digital_intermediate(spk_engine* eng, const spk_params* p,
                                       const spk::Profile& film, const spk::NdArray& tc_lut,
                                       const float* density_cmy, int npix,
                                       FrameOutput* final_rgb) {
    // RFC-028: printing density is the film's own paper's; a film that names
    // none falls back to the session's paper (Silverphase params.cpp di_paper).
    const std::string paper_id = !film.target_print.empty()
                                     ? film.target_print
                                     : std::string(p->print_profile ? p->print_profile : "");
    if (paper_id.empty()) {
        set_last_error_message("digital intermediate: no paper defines printing density");
        return SPK_ERR_BAD_ARGS;
    }
    std::shared_ptr<const spk::Profile> paper_lease;
    try {
        paper_lease = load_engine_profile(eng, paper_id);
    } catch (const std::bad_alloc&) {
        return SPK_ERR_OOM;
    } catch (const ProfileAssetNotFound&) {
        return SPK_ERR_PROFILE_NOT_FOUND;
    } catch (const ProfileInvalid& e) {
        set_last_error_message(e.what());
        return SPK_ERR_PROFILE_INVALID;
    }
    const spk::Profile& paper = *paper_lease;
    const double* lamp = spk::enlarger_illuminant(paper.reference_illuminant.c_str());
    if (!lamp || paper.log_sensitivity.empty()) {
        set_last_error_message("digital intermediate: the paper has no enlarger lamp / sensitivity");
        return SPK_ERR_PROFILE_INVALID;
    }
    // The film eye the tc_lut was built with (same inputs as engine_tc_lut).
    std::vector<double> weights;
    spk::filming_sensitivity_weights(film, film_reference(film), p->apply_hanatos_window != 0,
                                     p->camera_filter_uv, p->camera_filter_ir, p->camera_filter,
                                     &weights);
    // The flat-field film chain (Silverphase's FilmHost): this render's tc_lut,
    // film gamma and pointwise DIR couplers; no exposure offset, metering,
    // latitude, tone, imprint, halation, boost, blur, diffusion or grain -- on
    // a uniform patch every spatial effect is the identity and grain is a
    // zero-mean realisation.
    spk::FilmingParams wp = spk::digest_filming_params(
        film.is_negative(), /*spatial_effects=*/false,
        !film.stock.empty() ? film.stock.c_str() : p->film_profile);
    const float g = p->density_curve_gamma != 0.0f ? p->density_curve_gamma : 1.0f;
    wp.density_curve_gamma[0] = wp.density_curve_gamma[1] = wp.density_curve_gamma[2] = g;
    apply_user_dir_couplers(wp.dir_couplers, p);
    wp.dir_couplers.diffusion_size_um = 0.0;
    wp.dir_couplers.allow_gpu_diffusion = false;
    wp.grain.active = false;
    wp.halation.active = false;
    wp.halation.boost_ev = 0.0;
    wp.tungsten_reference = spk::uses_tungsten_film_reference(film);
    wp.allow_gpu_filming = false;
    wp.allow_gpu_halation = false;
    spk::DiInputs in;
    in.film = &film;
    in.paper = &paper;
    in.paper_lamp = lamp;
    in.film_reference = film_reference(film);
    in.weights = &weights;
    in.spectra_lut = &engine_spectra(eng);
    in.wedge = [&](const std::vector<double>& rgb, std::vector<float>* cmy) {
        const int n = static_cast<int>(rgb.size() / 3);
        std::vector<float> log_raw(static_cast<size_t>(n) * 3);
        spk::expose(rgb.data(), n, 1, wp, tc_lut, log_raw.data());
        cmy->assign(static_cast<size_t>(n) * 3, 0.0f);
        spk::develop(log_raw.data(), n, 1, film, wp, cmy->data());
        return true;
    };
    spk::DiConstants k;
    std::string error;
    { spk::ScopedStage _t(spk::STG_SCAN);
      if (!spk::di_constants(in, &k, &error)) {
          set_last_error_message(error.c_str());
          return SPK_ERR_PROFILE_INVALID;
      }
      double live[3];
      spk::di_live_offsets(p->print_exposure, p->m_filter_shift, p->y_filter_shift,
                           film.is_monochrome(), live);
      const spk::ToneCurveSet tone = build_tone_curve_set(p);
      final_rgb->resize(static_cast<size_t>(npix) * 3);
      spk::di_render(k, live, density_cmy, npix, /*master=*/p->digital_intermediate == 2,
                     /*blue_compensation=*/p->digital_intermediate_blue_compensation != 0,
                     p->output_color_space, p->output_cctf_encoding != 0, &tone,
                     final_rgb->data()); }
    return SPK_OK;
}

// Silverphase's DI is a scan route of its own (scan_film wins over it, a positive
// has no mask to reverse): put a DI request on the scan_film route, marked by the
// INTERNAL digital_intermediate_route, with the stages Silverphase's process
// contract switches off for a DI (ProcessContract.swift: scene latitude, the
// enlarger diffusion, glare; the contrast mask has no print to act on). Every
// other parameter block is returned unchanged, so a default render is untouched.
// Idempotent: an already routed block is returned as is.
const spk_params* route_digital_intermediate(spk_engine* eng, const spk_params* p,
                                             spk_params* storage) {
    if (!p || p->digital_intermediate == 0 || p->digital_intermediate_route != 0 ||
        p->scan_film != 0 || !p->film_profile) {
        return p;
    }
    bool negative = false;
    try {
        negative = load_engine_profile(eng, p->film_profile)->is_negative();
    } catch (const std::bad_alloc&) {
        throw;
    } catch (const std::exception&) {
        return p;  // the route itself reports the profile error
    }
    if (!negative) return p;
    *storage = *p;
    storage->scan_film = 1;
    storage->digital_intermediate_route = 1;
    storage->scene_latitude_active = 0;
    storage->enlarger_diffusion_active = 0;
    storage->contrast_mask_active = 0;
    storage->print_glare_active = 0;
    return storage;
}

std::atomic<int64_t> g_whole_frame_pixel_limit{0};

spk_status setup_film_edge(const spk_params* p, const spk::Profile& film,
                           const spk::Profile& scanned, spk::OverscanPlan& plan,
                           int& width, int& height, double& pixel_size_um) {
    std::string error;
    if (!spk::prepare_overscan(*p, film, scanned, film_reference(film), width, height,
                               pixel_size_um, plan, error)) {
        set_last_error_message(error.c_str());
        return SPK_ERR_BAD_ARGS;
    }
    if (!plan.params) return SPK_OK;
    const int64_t limit = g_whole_frame_pixel_limit.load(std::memory_order_relaxed);
    const auto& layout = plan.layout;
    if (limit > 0 && int64_t(layout.canvas_w) * layout.canvas_h > limit) {
        set_last_error_message("film-edge canvas too large to render whole on this device");
        return SPK_ERR_OOM;
    }
    width = int(layout.canvas_w);
    height = int(layout.canvas_h);
    pixel_size_um = layout.px * 1000.0;
    return SPK_OK;
}

// Run the scan_film pipeline, producing display RGB plus the intermediate taps.
// `tap_*` pointers, when non-null, receive the corresponding intermediate.
spk_status run_scan_film(spk_engine* eng, const spk_image* in, const spk_params* p,
                         FrameOutput* final_rgb,
                         std::vector<float>* tap_log_raw,
                         std::vector<float>* tap_density_cmy,
                         int* out_w = nullptr, int* out_h = nullptr,
                         spk_cancel_check cancel = nullptr,
                         void* cancel_user_data = nullptr,
                         const BandFrame* band = nullptr) try {
    if (!eng || !p || !valid_preprocess_geometry(in, p)) {
        return SPK_ERR_BAD_ARGS;
    }
    if (!p->film_profile) return SPK_ERR_BAD_ARGS;
    if (!supported_input_color_space(p->input_color_space) ||
        !valid_diffusion_family(p->camera_diffusion_family) ||
        !valid_diffusion_family(p->enlarger_diffusion_family)) {
        return SPK_ERR_BAD_ARGS;
    }
    spk::ParallelCancellationScope cancellation_scope(cancel, cancel_user_data);
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 0) Geometry preprocess (pipeline._preprocess -> crop_and_rescale). Runs
    //    BEFORE filming, mirroring Python ordering. Default params (crop off,
    //    upscale 1.0) leave the image, geometry and pixel_size_um unchanged.
    //    One-shot renders with no-op geometry come back in the DIRECT form
    //    (filming reads the caller's float32 frame; see PreprocessedInput).
    PreprocessedInput pin;
    int width = 0, height = 0;
    double resize_pixel_size_um = 0.0;
    { spk::ScopedStage _t(spk::STG_PREPROCESS);
      preprocess_geometry(in, p, &pin, &width, &height, &resize_pixel_size_um,
                          band); }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
    const int source_width = width;
    const int source_height = height;

    // 1) Load the film profile.
    std::shared_ptr<const spk::Profile> film_lease;
    try {
        film_lease = load_engine_profile(eng, p->film_profile);
    } catch (const std::bad_alloc&) {
        return SPK_ERR_OOM;
    } catch (const ProfileAssetNotFound&) {
        return SPK_ERR_PROFILE_NOT_FOUND;
    } catch (const ProfileInvalid& e) {
        set_last_error_message(e.what());
        return SPK_ERR_PROFILE_INVALID;
    }
    const spk::Profile& film = *film_lease;
    // The adaptation window is optional (0 or 4 params, enforced by the
    // parser); build_filming_tc_lut skips it when absent.
    if (film.log_sensitivity.empty() || film.log_exposure.empty() ||
        (!film.window_params.empty() && film.window_params.size() != 4)) {
        return SPK_ERR_INTERNAL;  // profile lacks filming fields
    }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    spk::OverscanPlan whole_edge;
    if (!band) {
        const auto status = setup_film_edge(p, film, film, whole_edge,
                                            width, height, resize_pixel_size_um);
        if (status != SPK_OK) return status;
    }
    const auto& film_edge = band && band->edge.plan ? *band->edge.plan : whole_edge;
    if (band && band->edge.plan) {
        width = int(film_edge.layout.canvas_w);
        height = band->edge.rows;
    }
    const int npix = width * height;
    if (out_w) *out_w = width;
    if (out_h) *out_h = height;

    // 2) Digested filming params (auto-exposure off; stochastic/grain off).
    //    Spatial effects are PER-EFFECT gated, exactly like the oracle: absent
    //    the deactivate_spatial_effects debug switch (no C-API equivalent —
    //    callers express it by zeroing the per-effect fields), each effect runs
    //    off its own params and a ZERO value is inert (params_builder.py +
    //    per-effect self-gates, oracle c1d0e44). halation_active gates ONLY the
    //    halation/scatter block, mirroring oracle HalationParams.active.
    const bool halation_on = (p->halation_active != 0);
    const bool grain = (p->grain_active != 0);
    spk::FilmingParams fparams = spk::digest_filming_params(
        film.is_negative(), /*spatial_effects=*/true,
        !film.stock.empty() ? film.stock.c_str() : p->film_profile);
    fparams.tungsten_reference = spk::uses_tungsten_film_reference(film);
    fparams.exposure_compensation_ev = p->exposure_compensation_ev;
    apply_user_scene_latitude(fparams.scene_latitude, p);
    apply_user_camera_tone(fparams.camera_tone, p);
    apply_user_date_stamp(fparams.date_stamp, p);
    if (film_edge.params) {
        fparams.overscan = &film_edge;
        fparams.overscan_band = band ? &band->edge : nullptr;
        // Existing recipes can still use the original legacy date-back.
        // The Silverphase panel exposes the new model instead.
        if (p->date_imprint_active) fparams.date_stamp.active = false;
    }
    if (band) {
        fparams.date_stamp.frame_width = band->frame_width;
        fparams.date_stamp.frame_height = band->frame_height;
        fparams.date_stamp.frame_y0 = band->y0;
    }
    const float g = p->density_curve_gamma != 0.0f ? p->density_curve_gamma : 1.0f;
    fparams.density_curve_gamma[0] = g;
    fparams.density_curve_gamma[1] = g;
    fparams.density_curve_gamma[2] = g;
    // DIR-coupler user params (amount / inhibition / diffusion); the per-channel
    // gamma matrices stay film-specific (baked by the digest). diffusion_size_um
    // <= 0 self-gates to the pointwise path.
    apply_user_dir_couplers(fparams.dir_couplers, p);
    // Camera optical diffusion filter — self-gated on camera_diffusion_active
    // (plus strength/scale inside apply_diffusion_filter_um), matching the
    // oracle's gate on diffusion_filter.active alone.
    apply_user_diffusion_filter(fparams.diffusion_filter, p, /*is_camera=*/true);
    if (band && band->camera_far) {
        fparams.diffusion_filter.band_far = band->camera_far;
        fparams.diffusion_filter.band_accumulate = band->camera_far_accumulate;
        fparams.diffusion_filter.band_frame_y0 = band->y0;
    }
    // Camera lens blur (camera.lens_blur_um) — applied in expose() between the
    // diffusion filter and halation; self-gated on lens_blur_um > 0. Default
    // 0.0 µm => strict no-op, so default params stay bit-exact.
    fparams.lens_blur_um = static_cast<double>(p->lens_blur_um);
    // pixel_size_um drives the spatial kernels and the grain blur. It comes from
    // the resize service (film_format_mm*1000/max(orig h,w), then /=
    // upscale_factor), computed in preprocess_geometry above. Inert while every
    // spatial effect self-gates off.
    fparams.pixel_size_um = resize_pixel_size_um;
    // The Fast GPU route. ONE latch, three consumers, so that extending it is a
    // single edit and the grain-sampler consequence below is visible rather than
    // incidental.
    //
    // This used to additionally require `gpu_export != 0`, which meant the two
    // spatial GPU kernels that already exist -- halation/scatter and the DIR
    // diffusion that reuses it -- were unreachable from the interactive path even
    // with the user's GPU toggle on. Owner direction (2026-09-10) is that the app
    // should run on the GPU, so the latch is now the route flag itself.
    //
    // `allow_gpu_scan` is INTERNAL and set in exactly two places: spk_simulate
    // when the user asked for gpu_export, and spk_simulate_preview when the user's
    // gpu_preview toggle is on. Tap and bake clear it unconditionally
    // (`tp.allow_gpu_scan = 0`, `bp.allow_gpu_scan = 0`), so those stay Strict
    // Exact, and a default render -- where neither toggle is set -- is
    // byte-identical to before this change. That is what keeps the 44 goldens green.
    const bool fast_gpu_route = (p->allow_gpu_scan != 0);
    fparams.allow_gpu_halation = fast_gpu_route;
    // The diffusion FFT convolution (#216). Same latch as halation and for the
    // same reason: it is the SAME operator the CPU runs, in f32, so it belongs
    // with the tolerance-bounded routes and not with fast_sampler's
    // different-realisation export-only one. It is NOT allow_gpu_diffusion_filter
    // -- that latch carries the Gaussian-mixture SURROGATE, whose measured error
    // is 18-37%, and the two must never share a flag.
    fparams.allow_gpu_diffusion_fft = fast_gpu_route;
    // The pointwise filming halves (#218), same latch again: same operator,
    // f32 instead of f64, tolerance-bounded and never parity evidence.
    fparams.allow_gpu_filming = fast_gpu_route;
    fparams.dir_couplers.allow_gpu_diffusion = fast_gpu_route;
    // The grain sampler does NOT ride that latch, and the difference is the whole
    // point of separating them.
    //
    // The two flags above choose a different IMPLEMENTATION of the same arithmetic:
    // GPU halation is tolerance-bounded against the CPU pass at ~2.1e-7, so moving
    // the preview onto it leaves the preview essentially where it was.
    //
    // fast_sampler chooses a different RNG REALISATION (owner decision #180) -- same
    // distribution, different noise. On a preview that is not a small error, it is a
    // different image: measured 5.109e-03 from the export against the CPU LUT
    // preview's 3.415e-04. Riding it on the wider latch therefore made the GPU
    // preview WORSE than the CPU preview and tripped test_gpu_host's
    // "within 1e-4 of export or beats the CPU preview" gate.
    //
    // So it stays export-only, exactly as #180 scoped it.
    fparams.grain.fast_sampler = (p->gpu_export == SPK_GPU_EXPORT_FAST_NOISE && p->allow_gpu_scan != 0);
    // The GPU particle sampler (#214) rides the SAME latch, and for the same
    // reason rather than by analogy: it also chooses a different RNG realisation
    // of the same distribution, so #180's scoping decision covers it exactly.
    // Putting it on the wider Fast GPU latch would repeat the preview mistake
    // described above, and putting it on `allow_gpu_halation` would repeat
    // 6abde78 -- that flag means "same arithmetic, different implementation",
    // which this is not.
    //
    // On device (Adreno 840, tools/gpu_probe/probe_grain_main.cpp) the sampler
    // measures 1170.3 -> 58.6 ms at 12.5 MP and 173.2 -> 8.7 ms at 1080p, both
    // ~20x, with the per-particle dye-cloud blur carried in the shader. It
    // refuses to the CPU on anything it cannot reproduce exactly.
    fparams.grain.allow_gpu_sampler = fparams.grain.fast_sampler;
    if (grain) {
        // grain_active && stochastic effects on -> AgX particle grain. The
        // density_max_curves are filled inside develop() from the film's
        // normalized density curves.
        spk::digest_grain_params(fparams);
        apply_user_grain(fparams.grain, p);
        if (band) fparams.grain.seed_offset += band->index * kBandGrainSeedStep;
    }
    if (halation_on) {
        digest_user_halation_preset(fparams, film, p);
        // halation user params (everything except the preset-baked sigma/strength).
        apply_user_halation(fparams.halation, p);
    }

    // Highlight boost is NOT a spatial effect: the oracle applies boost_highlights in
    // filming.expose regardless of deactivate_spatial_effects (params_builder.py only
    // zeroes the scatter/halation sigmas, never boost_ev), and apply_highlight_boost
    // gates on boost_ev > 0. Thread the three boost params into fparams.halation
    // UNCONDITIONALLY so the boost is reachable on the spatial-OFF path too (where the
    // block above is skipped). Idempotent when spatial is ON. boost_ev defaults to 0
    // (schema/UI) -> a strict no-op, so default goldens stay bit-exact.
    fparams.halation.boost_ev = p->halation_boost_ev;
    fparams.halation.boost_range = p->halation_boost_range;
    fparams.halation.protect_ev = p->halation_protect_ev;
    if (band) {
        fparams.halation.boost_frame_max = band->boost_frame_max;
        fparams.halation.boost_max_out = band->boost_max_out;
        fparams.halation.headroom_frame_max = band->headroom_frame_max;
        // The headroom grid is attached to the photographed source, not
        // to the current memory strip. Exact and Fast must use the same
        // origin even when the allocator gives them different band heights.
        fparams.halation.headroom_source_y0 = band->edge.plan ? band->edge.source_y : band->y0;
    }
    // R6 Fast route (spk_params.fast_render): the film side's spatial passes and
    // grain take their f32 / moment-matched implementations. All false (exact)
    // unless the caller asked for it.
    apply_fast_route_flags(fparams, p);
    if (band) fparams.grain_frame = band->grain_frame;

    // 3) Build (or reuse the engine-cached) Hanatos2025 filming tc_lut (D55
    //    reference illuminant). Cached by film id — byte-identical to rebuilding
    //    (see engine_tc_lut / the spk_engine cache note).
    spk::TcLutCache::Lease tc_lut_lease;
    try {
        spk::ScopedStage _t(spk::STG_TC_LUT);  // cold-start heavy (#152)
        tc_lut_lease = engine_tc_lut(
            eng, p->film_profile, film, p->spectral_gaussian_blur,
            p->apply_hanatos_window != 0, p->apply_hanatos_surface != 0,
            p->camera_filter_uv, p->camera_filter_ir,
            static_cast<spk::InputGamutCompress>(p->input_gamut_compress),
            p->camera_filter);
    } catch (const std::exception&) {
        return SPK_ERR_ASSET_IO;
    }
    const spk::NdArray& tc_lut = *tc_lut_lease;
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 4) expose(): the image runs as float64 (ProPhoto linear). `rgb` was built
    //    by preprocess_geometry above (crop/rescale applied, float64), matching
    //    the Python pipeline.
    // Scanner BLACK/WHITE correction (scan_film route). Active only when a
    // correction is enabled AND the film is POSITIVE (color_reference.py returns a
    // no-op for negative film + the scan_film negative route). For positive film we
    // measure the reference Y values from the film density curves, build the shared
    // affine (m, q, midgray_corrected), and apply the FILMING exposure correction
    // here + the XYZ correction in scan() below. For negative film everything stays
    // a strict no-op so the default scan goldens are bit-exact.
    spk::ColorCorrection bw_corr;  // inactive by default
    const bool bw_on = (p->scanner_white_correction != 0) ||
                       (p->scanner_black_correction != 0);
    if (bw_on && film.is_positive()) {
        double y_black, y_white;
        spk::measure_scanfilm_references(film, &y_black, &y_white);
        bw_corr = spk::build_color_correction(
            y_black, y_white,
            spk::remove_srgb_cctf(static_cast<double>(p->scanner_black_level)),
            spk::remove_srgb_cctf(static_cast<double>(p->scanner_white_level)),
            p->scanner_black_correction != 0, p->scanner_white_correction != 0);
        fparams.bw_exposure_correction =
            spk::exposure_correction_factor(film, bw_corr, /*filming_positive=*/true);
    }

    // Scan-route film_density_cmy memo (the scan-route twin of the print memo
    // below — see the spk_engine::film_memo comment). With grain off,
    // expose()+develop() is a PURE deterministic function of the folded inputs;
    // the key includes every spatial shape param (Option A) plus this route's
    // bw_exposure_correction (applied to raw inside expose), so spatial-ON
    // renders memoize and a downstream-only edit (scanner/output/tone-curve)
    // skips filming entirely. Taps + grain bypass.
    // Allocated when a path needs it (memo hit leases existing storage; the miss path
    // resizes right before develop, AFTER expose's transients are gone —
    // EXPORT_FASTPATH item 4 keeps it out of the filming peak).
    spk::FloatBuffer density_cmy;
    spk_engine::DensityLease density_lease;
    const size_t out_elems = static_cast<size_t>(npix) * 3;
    const bool scan_tap_bypass =
        (tap_log_raw != nullptr) || (tap_density_cmy != nullptr);
    // Also skipped for one-shot renders (disable_buffer_memos, EXPORT_FASTPATH
    // item 2): no key hash, no lookup, no store — the warm slot stays intact.
    const bool use_scan_film_cache =
        !film_edge.params && !scan_tap_bypass && !grain && !one_shot_render(p);

    bool scan_film_cache_hit = false;
    // Computed ONCE per render (EXPORT_FASTPATH item 2): the key hashes the
    // whole float64 rgb buffer, so the old check-then-store recompute paid
    // that full-buffer hash twice on every miss. Only reachable in the
    // materialized form: use_scan_film_cache requires disable_buffer_memos==0
    // and the direct form requires it != 0, so pin.rgb is always valid here.
    spk::memo::Digest scan_film_key{};
    if (use_scan_film_cache) {
        scan_film_key = compute_film_cache_key(
            pin.rgb, width, height, in->color_space, p, resize_pixel_size_um,
            fparams.bw_exposure_correction);
        std::lock_guard<std::mutex> g(eng->film_cache_mutex);
        auto& slot = eng->film_memo[spk_engine::kMemoScan];
        if (slot.valid && slot.key == scan_film_key &&
            slot.entry.width == width && slot.entry.height == height &&
            slot.entry.payload && slot.entry.payload->data.size() == out_elems) {
            // HIT: take a shared immutable lease; no pixel copy under this lock.
            density_lease = slot.entry.payload;
            ++slot.hits;
            scan_film_cache_hit = true;
        }
        // MISS path is handled after unlocking (we don't compute under the lock).
    }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    if (!scan_film_cache_hit) {
        spk::FloatBuffer log_raw(out_elems);
        if (pin.direct) {
            spk::expose_f32_gain(in->data, pin.gain, source_width, source_height, fparams,
                                 tc_lut, log_raw.data());
        } else {
            spk::expose(pin.rgb.data(), source_width, source_height, fparams, tc_lut,
                        log_raw.data());
        }
        // The highlight-boost and camera-diffusion pre-passes of a banded render
        // end here (BandFrame).
        if (band && (band->boost_max_out || band->camera_far_accumulate)) return SPK_OK;
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
#if defined(SPK_SPECTRAL_REFERENCE_TEST) && !defined(__ANDROID__)
        if (!spk_test_spectral_exposure(log_raw.data(), log_raw.size())) return SPK_ERR_BAD_ARGS;
#endif
        if (tap_log_raw) tap_log_raw->assign(log_raw.begin(), log_raw.end());

        // The float64 image is dead past expose — at 12 MP this releases
        // ~288 MB before develop/scan run (EXPORT_FASTPATH item 4). The memo
        // key was computed above; taps never read it.
        { std::vector<double>().swap(pin.rgb); }

        // 5) develop(): log_raw -> density_cmy (+ DIR couplers, spatial diffusion if on).
        density_cmy.resize(out_elems);
        spk::develop(log_raw.data(), width, height, film, fparams, density_cmy.data(),
                     &log_raw);  // last read inside develop (#300)
        spk::apply_overscan_negative(film_edge, density_cmy.data(), band ? band->y0 : 0, height);
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
        if (use_scan_film_cache) {
            density_lease = publish_density(eng, eng->film_memo[spk_engine::kMemoScan],
                scan_film_key, width, height, density_cmy, spk::memory::MemoryStage::Filming);
        }
    } else {
        { std::vector<double>().swap(pin.rgb); }
    }
    const auto& density_view = density_lease ? density_lease->data : density_cmy;
    if (tap_density_cmy) tap_density_cmy->assign(density_view.begin(), density_view.end());

    if (!final_rgb) return SPK_OK;  // caller only wanted an earlier tap
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 6') Silverphase's Digital Intermediate (RFC-028; model/digital_intermediate.h):
    //     the negative, read in printing density with the base removed, reversed
    //     on its own neutral curve and written as Cineon log -- in place of the
    //     scan. Only parameter blocks route_digital_intermediate() put on this
    //     route reach it (negative film, scan_film off by the caller).
    if (p->digital_intermediate_route != 0) {
        const spk_status st = render_digital_intermediate(
            eng, p, film, tc_lut, density_view.data(), npix, final_rgb);
        if (st != SPK_OK) final_rgb->clear();
        return st;
    }

    // 6) scan(): density_cmy -> display RGB (output_color_space, CCTF per params).
    spk::ScanningParams sparams;
    sparams.scan_film = true;
    if (halation_on) sparams.reflection_weight = scanned_reflection_weight(fparams.halation);
    // The app requests Fast GPU export even on a CPU-only device. Preserve
    // Exact, explicit non-GPU reference renders, preview (gpu_export=0),
    // taps and LUT bakes (allow_gpu_scan=0). scan() still tries GPU first.
    sparams.fast_spatial = p->fast_render != 0 && p->gpu_export != 0 &&
                           p->allow_gpu_scan != 0 && film.is_positive() &&
                           !scan_tap_bypass && !film_edge.layout.valid;
    if (band) sparams.glare_seed = static_cast<uint64_t>(band->index);
    // GPU preview fast-path (#146): set only when spk_simulate_preview latched
    // allow_gpu_scan; scan() re-gates on frame eligibility + the self-check.
    sparams.allow_gpu = (p->allow_gpu_scan != 0);
    sparams.fast_sampler = (p->gpu_export == SPK_GPU_EXPORT_FAST_NOISE && p->allow_gpu_scan != 0);
    sparams.output_color_space = p->output_color_space;
    sparams.output_cctf_encoding = (p->output_cctf_encoding != 0);
    // OPT-IN output gamut compression (scan_film route). Default kLegacyClip (0) keeps
    // scan()'s existing final clip, so the default goldens stay byte-identical; the
    // knee stays at the ScanningParams oracle production default (0,1,6).
    sparams.output_gamut_compress =
        static_cast<spk::OutputGamutCompress>(p->output_gamut_compress);
    // scanner.unsharp_mask = (sigma, amount) + scanner lens_blur (pixels). Each
    // self-gates inside scan() (sigma > 0, amount > 0, blur > 0), exactly the
    // oracle's gates; the deactivate_spatial_effects debug switch is expressed by
    // passing zeros. Threaded unconditionally so the scanner sharpening no longer
    // rides on halation_active.
    sparams.unsharp_sigma = p->scanner_unsharp[0];
    sparams.unsharp_amount = p->scanner_unsharp[1];
    sparams.lens_blur = static_cast<double>(p->scanner_lens_blur);
    // OPT-IN scanner 3D-LUT acceleration (settings.use_scanner_lut, default 0).
    // When off (the default + parity-gate path) scan() never constructs the LUT and
    // is byte-identical to the direct spectral evaluation. When on, scan() routes
    // density_cmy -> log_xyz through the PCHIP 3D LUT at settings.lut_resolution
    // (clamped), mirroring scanning.py::_density_to_rgb(use_lut=use_scanner_lut).
    if (p->use_scanner_lut != 0) {
        sparams.use_lut = true;
        sparams.lut_resolution = p->lut_resolution;
        sparams.lut_cache = &eng->lut_cache;  // memo the build (PERF, byte-identical)
    }
    sparams.tone_curve = build_tone_curve_set(p);
    // Scanner BLACK/WHITE XYZ correction (scan_film route): apply the shared affine
    // (m, q) per pixel in scan(). Inactive (strict no-op) for negative film.
    if (bw_corr.active) {
        sparams.bw_xyz_correction = true;
        sparams.bw_xyz_m = bw_corr.m;
        sparams.bw_xyz_q = bw_corr.q;
    }

    final_rgb->resize(static_cast<size_t>(npix) * 3);
    if (film_edge.layout.valid) sparams.output_cctf_encoding = false;
    spk::scan(film, sparams, density_view.data(), width, height, final_rgb->data());
    if (film_edge.layout.valid)
        spk::apply_overscan_scan_light(film_edge, final_rgb->data(), p->output_cctf_encoding != 0,
                                       band ? band->y0 : 0, height);
    if (cancellation_requested(cancel, cancel_user_data)) {
        final_rgb->clear();
        return SPK_ERR_CANCELLED;
    }
    return SPK_OK;
} catch (const std::bad_alloc&) {
    if (final_rgb) final_rgb->clear();
    if (tap_log_raw) tap_log_raw->clear();
    if (tap_density_cmy) tap_density_cmy->clear();
    return SPK_ERR_OOM;
} catch (const spk::ParallelCancelled&) {
    if (final_rgb) final_rgb->clear();
    if (tap_log_raw) tap_log_raw->clear();
    if (tap_density_cmy) tap_density_cmy->clear();
    return SPK_ERR_CANCELLED;
}

bool band_window_enabled();  // r5 band window switch, defined with the band planner

// Run the negative -> print -> scan route, producing display RGB plus the
// intermediate taps. `tap_*` pointers, when non-null, receive the corresponding
// intermediate. Mirrors pipeline._pipeline_print under the print_portra toggles.
spk_status run_print(spk_engine* eng, const spk_image* in, const spk_params* p,
                     FrameOutput* final_rgb,
                     std::vector<float>* tap_log_raw,
                     std::vector<float>* tap_film_density_cmy,
                     std::vector<float>* tap_print_density_cmy,
                     int* out_w = nullptr, int* out_h = nullptr,
                     spk_cancel_check cancel = nullptr,
                     void* cancel_user_data = nullptr,
                     const BandFrame* band = nullptr) try {
    if (!eng || !p || !valid_preprocess_geometry(in, p)) {
        return SPK_ERR_BAD_ARGS;
    }
    if (!p->film_profile || !p->print_profile) return SPK_ERR_BAD_ARGS;
    if (!supported_input_color_space(p->input_color_space) ||
        !valid_diffusion_family(p->camera_diffusion_family) ||
        !valid_diffusion_family(p->enlarger_diffusion_family)) {
        return SPK_ERR_BAD_ARGS;
    }
    spk::ParallelCancellationScope cancellation_scope(cancel, cancel_user_data);
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 0) Geometry preprocess (crop_and_rescale) BEFORE filming, mirroring the
    //    Python pipeline._preprocess. Default params -> passthrough. The print
    //    route runs spatial/grain off, so pixel_size_um is not consumed here;
    //    only the geometry (width/height) can change. One-shot renders with
    //    no-op geometry come back in the DIRECT form (filming reads the
    //    caller's float32 frame; see PreprocessedInput).
    PreprocessedInput pin;
    int width = 0, height = 0;
    double resize_pixel_size_um = 0.0;
    { spk::ScopedStage _t(spk::STG_PREPROCESS);
      preprocess_geometry(in, p, &pin, &width, &height, &resize_pixel_size_um,
                          band); }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
    const int source_width = width;
    const int source_height = height;

    // 1) Load film + print profiles.
    std::shared_ptr<const spk::Profile> film_lease, print_lease;
    try {
        film_lease = load_engine_profile(eng, p->film_profile);
        print_lease = load_engine_profile(eng, p->print_profile);
    } catch (const std::bad_alloc&) {
        return SPK_ERR_OOM;
    } catch (const ProfileAssetNotFound&) {
        return SPK_ERR_PROFILE_NOT_FOUND;
    } catch (const ProfileInvalid& e) {
        set_last_error_message(e.what());
        return SPK_ERR_PROFILE_INVALID;
    }
    const spk::Profile& film = *film_lease;
    const spk::Profile& prnt = *print_lease;
    // The adaptation window is optional (0 or 4 params, enforced by the
    // parser); build_filming_tc_lut skips it when absent.
    if (film.log_sensitivity.empty() || film.log_exposure.empty() ||
        (!film.window_params.empty() && film.window_params.size() != 4)) {
        return SPK_ERR_INTERNAL;  // film profile lacks filming fields
    }
    if (prnt.log_sensitivity.empty() || prnt.log_exposure.empty() ||
        prnt.density_curves.empty()) {
        return SPK_ERR_INTERNAL;  // print profile lacks printing fields
    }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 2) Build (or reuse the engine-cached) Hanatos2025 filming tc_lut (D55
    //    reference illuminant). Needed both by the filming expose and by the
    //    native midgray digest below. Cached by film id — byte-identical to
    //    rebuilding (see engine_tc_lut / the spk_engine cache note).
    spk::TcLutCache::Lease tc_lut_lease;
    try {
        spk::ScopedStage _t(spk::STG_TC_LUT);  // cold-start heavy (#152)
        tc_lut_lease = engine_tc_lut(
            eng, p->film_profile, film, p->spectral_gaussian_blur,
            p->apply_hanatos_window != 0, p->apply_hanatos_surface != 0,
            p->camera_filter_uv, p->camera_filter_ir,
            static_cast<spk::InputGamutCompress>(p->input_gamut_compress),
            p->camera_filter);
    } catch (const std::exception&) {
        return SPK_ERR_ASSET_IO;
    }
    const spk::NdArray& tc_lut = *tc_lut_lease;
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 3) Native print digest for ANY (film, paper) pair:
    //    (a) neutral dichroic CC resolved from neutral_print_filters.json
    //        ([print_stock][illuminant][film_stock]); missing triples fall back
    //        to the schema defaults {0,0,0}, mirroring params_builder.py.
    //    (b) midgray exposure factor computed natively from the filming midgray
    //        balance + the print sensitivity/filtered illuminant.
    const char* illuminant = p->enlarger_illuminant;
    if (!illuminant || illuminant[0] == '\0') illuminant = "TH-KG3";
    const double* enl = spk::enlarger_illuminant(illuminant);
    if (!enl) {
        set_last_error_message("unsupported enlarger illuminant");
        return SPK_ERR_BAD_ARGS;
    }
    const std::string film_stock  = !film.stock.empty() ? film.stock : p->film_profile;
    const std::string print_stock = !prnt.stock.empty() ? prnt.stock : p->print_profile;
    // Resolver failure is failure-atomic, so initialize the schema fallback
    // before either the asset read or JSON/key lookup can fail.
    double neutral_cc[3] = {0.0, 0.0, 0.0};
    if (p->neutral_print_filters_from_database) {
        // Read neutral_print_filters.json via the asset abstraction (FS or AAsset),
        // then resolve from the in-memory bytes. A missing/unreadable asset yields
        // defaults {0,0,0}, mirroring the Python FileNotFoundError branch.
        spk::ScopedStage _t(spk::STG_PRINT_DIGEST);
        std::vector<char> nf;
        if (spk_read_asset(eng, kNeutralFiltersRel, nf,
                           spk::json::kMaxInputBytes)) {
            if (!pointwise_test_fault(6)) {
                (void)spk::resolve_neutral_cc_string(
                    std::string(nf.data(), nf.size()), print_stock, illuminant,
                    film_stock, neutral_cc);
            }
        } else {
            neutral_cc[0] = neutral_cc[1] = neutral_cc[2] = 0.0;
        }
    } else {
        // Use the schema neutral CC values directly (filter_enlarger_source uses
        // [c_filter_neutral, m_filter_neutral, y_filter_neutral] in CMY order).
        neutral_cc[0] = p->c_filter_neutral;
        neutral_cc[1] = p->m_filter_neutral;
        neutral_cc[2] = p->y_filter_neutral;
    }
    // Preserve the UN-SHIFTED neutral CC for the preflash filtered illuminant,
    // which applies its OWN m/y shifts to the neutral values (NOT the image
    // exposure's m/y shifts) per filter_enlarger_source.preflash_filtered_illuminant.
    const double base_neutral_cc[3] = {neutral_cc[0], neutral_cc[1], neutral_cc[2]};
    // filtered_illuminant CC = [c_neutral, m_neutral + m_shift, y_neutral + y_shift]
    // (filter_enlarger_source.filtered_illuminant). Shifts default to 0, so the
    // resolved neutral CC is used unchanged under the parity defaults.
    neutral_cc[1] += static_cast<double>(p->m_filter_shift);
    neutral_cc[2] += static_cast<double>(p->y_filter_shift);

    // Print density-curve gamma is independent of the film gamma.
    const float pg = p->print_density_curve_gamma != 0.0f ? p->print_density_curve_gamma : 1.0f;
    // Build the filtered illuminant first (color_enlarger with neutral CC), then
    // use it for the native midgray factor.
    spk::PrintingParams pparams = spk::digest_printing_params(
        neutral_cc, enl, /*exposure_factor_midgray=*/1.0, pg);
    { spk::ScopedStage _t(spk::STG_PRINT_DIGEST);
      // The reference models development of the negative, not the paper.
      // Preserve the historical coupling only for old recipes/native clients.
      const float fg = p->density_curve_gamma != 0.0f ? p->density_curve_gamma : 1.0f;
      const float reference_gamma = p->print_midgray_reference_model == 1 ? fg : pg;
      pparams.exposure_factor_midgray = spk::compute_midgray_exposure_factor(
          film, prnt, tc_lut, pparams.filtered_illuminant, reference_gamma,
          static_cast<double>(p->exposure_compensation_ev),
          p->normalize_print_exposure != 0, p->print_exposure_compensation != 0); }
    // enlarger.print_exposure (default 1.0) multiplies the print exposure.
    pparams.print_exposure = p->print_exposure;
    // Same GPU latch scanning uses (INTERNAL — never the raw user flag), so one
    // toggle governs both offloads. print_expose re-gates per frame and falls
    // back to the exact CPU integral on any failure.
    pparams.allow_gpu = (p->allow_gpu_scan != 0);

    // OPT-IN s023 print density-curve morph (print_render.density_curves_morph).
    // Default-off -> print_develop uses the stored density_curves table (the
    // parity-gate path). The morph is downstream of the cached film_density_cmy,
    // so it needs no film-cache-key fold (the cache memoises only film density).
    pparams.morph.active = p->print_morph_active != 0;
    pparams.morph.gamma_factor = p->print_morph_gamma_factor;
    pparams.morph.gamma_factor_fast = p->print_morph_gamma_factor_fast;
    pparams.morph.gamma_factor_slow = p->print_morph_gamma_factor_slow;
    pparams.morph.gamma_factor_red = p->print_morph_gamma_factor_red;
    pparams.morph.gamma_factor_green = p->print_morph_gamma_factor_green;
    pparams.morph.gamma_factor_blue = p->print_morph_gamma_factor_blue;
    pparams.morph.developer_exhaustion = p->print_morph_developer_exhaustion;

    // Enlarger PREFLASH (printing.py::_compute_raw_preflash via
    // filter_enlarger_source.preflash_filtered_illuminant). The preflash flashes
    // the paper through the enlarger with its OWN filter shifts off the neutral CC:
    //   preflash CC = [c_neutral, m_neutral + preflash_m_filter_shift,
    //                  y_neutral + preflash_y_filter_shift]
    // (the image-exposure m/y shifts are NOT applied to the preflash). print_expose
    // then adds raw_preflash * preflash_exposure (a constant per-channel 3-vector,
    // = sum_l 10^-base_density[l] * preflash_illuminant[l] * sens[l,k]) to the print
    // raw, after the midgray factor. preflash_exposure default 0.0 => print_expose's
    // `if preflash_exposure > 0` guard makes it a STRICT no-op.
    pparams.preflash_exposure = static_cast<double>(p->preflash_exposure);
    if (pparams.preflash_exposure > 0.0) {
        double preflash_cc[3] = {
            base_neutral_cc[0],
            base_neutral_cc[1] + static_cast<double>(p->preflash_m_filter_shift),
            base_neutral_cc[2] + static_cast<double>(p->preflash_y_filter_shift),
        };
        spk::color_enlarger(enl, preflash_cc, pparams.preflash_illuminant);
    }
    // OPT-IN enlarger 3D-LUT acceleration (settings.use_enlarger_lut, default 0).
    // When off (the default + parity-gate path) print_expose never builds the LUT
    // and is byte-identical to the direct spectral integral. When on, print_expose
    // routes film density_cmy -> print log_raw through the PCHIP 3D LUT at
    // settings.lut_resolution (clamped), mirroring printing.py::expose
    // (spectral_compute_enlarger, use_lut=use_enlarger_lut). The print-route final
    // scan() still honours use_scanner_lut independently below.
    if (p->use_enlarger_lut != 0) {
        pparams.use_enlarger_lut = true;
        pparams.lut_resolution = p->lut_resolution;
        pparams.lut_cache = &eng->lut_cache;  // memo the build (PERF, byte-identical)
        pparams.grain_density_min[0] = static_cast<double>(p->grain_density_min[0]);
        pparams.grain_density_min[1] = static_cast<double>(p->grain_density_min[1]);
        pparams.grain_density_min[2] = static_cast<double>(p->grain_density_min[2]);
    }
    // Halation/scatter gate for the print route's filming step. halation_active
    // gates ONLY halation (its UI meaning), mirroring run_scan_film; every other
    // spatial effect self-gates on its own params (zero = inert).
    spk::OverscanPlan whole_edge;
    if (!band) {
        const auto status = setup_film_edge(p, film, prnt, whole_edge,
                                            width, height, resize_pixel_size_um);
        if (status != SPK_OK) return status;
    }
    const auto& film_edge = band && band->edge.plan ? *band->edge.plan : whole_edge;
    if (band && band->edge.plan) {
        width = int(film_edge.layout.canvas_w);
        height = band->edge.rows;
    }
    const int npix = width * height;
    if (out_w) *out_w = width;
    if (out_h) *out_h = height;

    const bool print_halation_on = (p->halation_active != 0);
    // Stochastic branch toggle for the print route (mirrors the negative scan:
    // deactivate_stochastic_effects=False enables grain + viewing glare).
    const bool print_stochastic = (p->grain_active != 0);
    // Enlarger optical diffusion filter, applied in print_expose on the float64
    // print irradiance before the final log10. Self-gated on
    // enlarger_diffusion_active (the oracle's only gate — deactivate_spatial_effects
    // is expressed by zeroing .active). Inactive by default -> strict no-op.
    // pixel_size_um from the resize service drives the µm->pixel conversion.
    apply_user_diffusion_filter(pparams.diffusion_filter, p, /*is_camera=*/false);
    pparams.pixel_size_um = resize_pixel_size_um;
    pparams.lens_blur_sigma_px = spk::print_lens_sigma_px(
        p->enlarger_lens_blur, resize_pixel_size_um);
    // Opt-in virtual contrast mask (model/contrast_mask.h). Default-off -> never
    // engaged, so print_expose takes its unchanged single-pass path.
    pparams.contrast_mask.active = p->contrast_mask_active != 0;
    pparams.contrast_mask.highlights = static_cast<double>(p->contrast_mask_highlights);
    pparams.contrast_mask.shadows = static_cast<double>(p->contrast_mask_shadows);
    pparams.contrast_mask.core = static_cast<double>(p->contrast_mask_core);
    pparams.contrast_mask.scale = static_cast<double>(p->contrast_mask_scale);
    if (band) {
        pparams.contrast_mask.frame_width = band->frame_width;
        pparams.contrast_mask.frame_height = band->frame_height;
        pparams.contrast_mask.frame_y0 = band->y0;
        pparams.contrast_mask.core_begin = band->core_begin;
        pparams.contrast_mask.core_end = band->core_end;
        pparams.contrast_mask.accum = band->mask_accum;
        pparams.contrast_mask.grid = band->mask_grid;
        if (band->enlarger_far) {
            pparams.diffusion_filter.band_far = band->enlarger_far;
            pparams.diffusion_filter.band_accumulate = band->enlarger_far_accumulate;
            pparams.diffusion_filter.band_frame_y0 = band->y0;
            pparams.diffusion_filter.band_core_begin = band->core_begin;
            pparams.diffusion_filter.band_core_end = band->core_end;
        }
    }

    // Scanner BLACK/WHITE correction (print route). Active only when a correction is
    // enabled AND the print paper is NEGATIVE (color_reference.py's
    // black_white_printing_exposure_correction computes only for print.type ==
    // 'negative'; the xyz correction is active on the whole print route). The two
    // reference Y values come from develop_simple of the print reference log_raw
    // vectors, which are _film_cmy_to_print_log_raw of the film black/white
    // reference CMY densities (cmy_film_black = -grain.density_min, cmy_film_white =
    // nanmax(film.density_curves)) through the LIVE enlarger params (pparams must be
    // fully built — filtered illuminant, midgray factor, preflash — by here). We
    // then set the PRINTING exposure correction (pparams.bw_exposure_correction,
    // already plumbed into print_expose) + the XYZ correction in the print scan()
    // below. Default-off / non-negative-paper => strict no-op, so the print goldens
    // stay bit-exact.
    spk::ColorCorrection bw_corr;  // inactive by default
    const bool bw_on = (p->scanner_white_correction != 0) ||
                       (p->scanner_black_correction != 0);
    if (bw_on && prnt.is_negative()) {
        // cmy_film_black = -grain.density_min; cmy_film_white = nanmax(film curves).
        double cmy_film_black[3] = {
            -static_cast<double>(p->grain_density_min[0]),
            -static_cast<double>(p->grain_density_min[1]),
            -static_cast<double>(p->grain_density_min[2])};
        double cmy_film_white[3] = {-INFINITY, -INFINITY, -INFINITY};
        for (int n = 0; n < film.n_density_pts; ++n) {
            const float* dc =
                film.density_curves.data() + static_cast<size_t>(n) * 3;
            for (int k = 0; k < 3; ++k) {
                double v = static_cast<double>(dc[k]);
                if (!std::isnan(v) && v > cmy_film_white[k]) cmy_film_white[k] = v;
            }
        }
        double log_raw_black[3], log_raw_white[3];
        spk::print_reference_log_raw(film, prnt, pparams, cmy_film_black,
                                     log_raw_black);
        spk::print_reference_log_raw(film, prnt, pparams, cmy_film_white,
                                     log_raw_white);
        double y_black, y_white;
        spk::measure_print_references(prnt, log_raw_black, log_raw_white, pg,
                                      &y_black, &y_white);
        bw_corr = spk::build_color_correction(
            y_black, y_white,
            spk::remove_srgb_cctf(static_cast<double>(p->scanner_black_level)),
            spk::remove_srgb_cctf(static_cast<double>(p->scanner_white_level)),
            p->scanner_black_correction != 0, p->scanner_white_correction != 0);
        pparams.bw_exposure_correction = spk::exposure_correction_factor(
            prnt, bw_corr, /*filming_positive=*/false);
    }

    // 4) Filming stage (rgb -> film density_cmy), reusing the bit-exact port.
    //    The print route now runs the SAME per-effect-gated filming as the scan
    //    route — the oracle runs one FilmingStage on both routes, so the
    //    negative carries its halation / scatter / DIR diffusion / lens blur /
    //    grain into the print. Each effect self-gates on its own params.
    spk::FilmingParams fparams = spk::digest_filming_params(
        film.is_negative(), /*spatial_effects=*/true,
        !film.stock.empty() ? film.stock.c_str() : p->film_profile);
    fparams.tungsten_reference = spk::uses_tungsten_film_reference(film);
    fparams.exposure_compensation_ev = p->exposure_compensation_ev;
    apply_user_scene_latitude(fparams.scene_latitude, p);
    apply_user_camera_tone(fparams.camera_tone, p);
    apply_user_date_stamp(fparams.date_stamp, p);
    if (film_edge.params) {
        fparams.overscan = &film_edge;
        fparams.overscan_band = band ? &band->edge : nullptr;
        // Existing recipes can still use the original legacy date-back.
        // The Silverphase panel exposes the new model instead.
        if (p->date_imprint_active) fparams.date_stamp.active = false;
    }
    if (band) {
        fparams.date_stamp.frame_width = band->frame_width;
        fparams.date_stamp.frame_height = band->frame_height;
        fparams.date_stamp.frame_y0 = band->y0;
    }
    const float fg = p->density_curve_gamma != 0.0f ? p->density_curve_gamma : 1.0f;
    fparams.density_curve_gamma[0] = fg;
    fparams.density_curve_gamma[1] = fg;
    fparams.density_curve_gamma[2] = fg;
    apply_user_dir_couplers(fparams.dir_couplers, p);
    apply_user_diffusion_filter(fparams.diffusion_filter, p, /*is_camera=*/true);
    if (band && band->camera_far) {
        fparams.diffusion_filter.band_far = band->camera_far;
        fparams.diffusion_filter.band_accumulate = band->camera_far_accumulate;
        fparams.diffusion_filter.band_frame_y0 = band->y0;
    }
    fparams.lens_blur_um = static_cast<double>(p->lens_blur_um);
    fparams.pixel_size_um = resize_pixel_size_um;
    // The Fast GPU route. ONE latch, three consumers, so that extending it is a
    // single edit and the grain-sampler consequence below is visible rather than
    // incidental.
    //
    // This used to additionally require `gpu_export != 0`, which meant the two
    // spatial GPU kernels that already exist -- halation/scatter and the DIR
    // diffusion that reuses it -- were unreachable from the interactive path even
    // with the user's GPU toggle on. Owner direction (2026-09-10) is that the app
    // should run on the GPU, so the latch is now the route flag itself.
    //
    // `allow_gpu_scan` is INTERNAL and set in exactly two places: spk_simulate
    // when the user asked for gpu_export, and spk_simulate_preview when the user's
    // gpu_preview toggle is on. Tap and bake clear it unconditionally
    // (`tp.allow_gpu_scan = 0`, `bp.allow_gpu_scan = 0`), so those stay Strict
    // Exact, and a default render -- where neither toggle is set -- is
    // byte-identical to before this change. That is what keeps the 44 goldens green.
    const bool fast_gpu_route = (p->allow_gpu_scan != 0);
    fparams.allow_gpu_halation = fast_gpu_route;
    // The diffusion FFT convolution (#216). Same latch as halation and for the
    // same reason: it is the SAME operator the CPU runs, in f32, so it belongs
    // with the tolerance-bounded routes and not with fast_sampler's
    // different-realisation export-only one. It is NOT allow_gpu_diffusion_filter
    // -- that latch carries the Gaussian-mixture SURROGATE, whose measured error
    // is 18-37%, and the two must never share a flag.
    fparams.allow_gpu_diffusion_fft = fast_gpu_route;
    // The enlarger diffusion filter is the same operator on the print side.
    pparams.allow_gpu_diffusion_fft = fast_gpu_route;
    // The pointwise filming halves (#218), same latch again: same operator,
    // f32 instead of f64, tolerance-bounded and never parity evidence.
    fparams.allow_gpu_filming = fast_gpu_route;
    fparams.dir_couplers.allow_gpu_diffusion = fast_gpu_route;
    // The grain sampler does NOT ride that latch, and the difference is the whole
    // point of separating them.
    //
    // The two flags above choose a different IMPLEMENTATION of the same arithmetic:
    // GPU halation is tolerance-bounded against the CPU pass at ~2.1e-7, so moving
    // the preview onto it leaves the preview essentially where it was.
    //
    // fast_sampler chooses a different RNG REALISATION (owner decision #180) -- same
    // distribution, different noise. On a preview that is not a small error, it is a
    // different image: measured 5.109e-03 from the export against the CPU LUT
    // preview's 3.415e-04. Riding it on the wider latch therefore made the GPU
    // preview WORSE than the CPU preview and tripped test_gpu_host's
    // "within 1e-4 of export or beats the CPU preview" gate.
    //
    // So it stays export-only, exactly as #180 scoped it.
    fparams.grain.fast_sampler = (p->gpu_export == SPK_GPU_EXPORT_FAST_NOISE && p->allow_gpu_scan != 0);
    // The GPU particle sampler (#214) rides the SAME latch, and for the same
    // reason rather than by analogy: it also chooses a different RNG realisation
    // of the same distribution, so #180's scoping decision covers it exactly.
    // Putting it on the wider Fast GPU latch would repeat the preview mistake
    // described above, and putting it on `allow_gpu_halation` would repeat
    // 6abde78 -- that flag means "same arithmetic, different implementation",
    // which this is not.
    //
    // On device (Adreno 840, tools/gpu_probe/probe_grain_main.cpp) the sampler
    // measures 1170.3 -> 58.6 ms at 12.5 MP and 173.2 -> 8.7 ms at 1080p, both
    // ~20x, with the per-particle dye-cloud blur carried in the shader. It
    // refuses to the CPU on anything it cannot reproduce exactly.
    fparams.grain.allow_gpu_sampler = fparams.grain.fast_sampler;
    if (print_stochastic) {
        // grain_active -> AgX particle grain inside develop(), exactly as the
        // scan route wires it. Deterministic seed; stays serial.
        spk::digest_grain_params(fparams);
        apply_user_grain(fparams.grain, p);
        if (band) fparams.grain.seed_offset += band->index * kBandGrainSeedStep;
    }
    if (print_halation_on) {
        digest_user_halation_preset(fparams, film, p);
        // halation user params (everything except the preset-baked sigma/strength).
        apply_user_halation(fparams.halation, p);
    }
    // Highlight boost is NOT a spatial effect (it runs in filming.expose regardless of
    // deactivate_spatial_effects). The print route's negative-filming runs spatial-OFF,
    // so thread the boost params in directly; apply_highlight_boost gates on
    // boost_ev > 0. Folded into compute_film_cache_key, so a boost edit busts the
    // film-density memo. boost_ev defaults to 0 -> a strict no-op.
    fparams.halation.boost_ev = p->halation_boost_ev;
    fparams.halation.boost_range = p->halation_boost_range;
    fparams.halation.protect_ev = p->halation_protect_ev;
    if (band) {
        fparams.halation.boost_frame_max = band->boost_frame_max;
        fparams.halation.boost_max_out = band->boost_max_out;
        fparams.halation.headroom_frame_max = band->headroom_frame_max;
        // The headroom grid is attached to the photographed source, not
        // to the current memory strip. Exact and Fast must use the same
        // origin even when the allocator gives them different band heights.
        fparams.halation.headroom_source_y0 = band->edge.plan ? band->edge.source_y : band->y0;
    }
    // R6 Fast route (spk_params.fast_render): the film side's spatial passes and
    // grain take their f32 / moment-matched implementations. All false (exact)
    // unless the caller asked for it.
    apply_fast_route_flags(fparams, p, band && band->compact_film);
    if (band) fparams.grain_frame = band->grain_frame;
    if (band && band->shared_log_out) {
        // A pre-grain pass only: never run for camera diffusion, lens blur,
        // a legacy date stamp or a tap. run_banded owns the private output.
        if (!pin.direct || !p->fast_render ||
            fparams.diffusion_filter.active || fparams.lens_blur_um > 0.0 ||
            fparams.date_stamp.engaged() || fparams.bw_exposure_correction != 1.0 ||
            band->y0 || height != band->frame_height || width != band->frame_width)
            return SPK_ERR_INTERNAL;
        fparams.packed_exposure = true;
        const auto& slice = band->source_slice;
        const size_t first = size_t(slice.y) * in->width + slice.x;
        const int padding = slice.width ? in->width - slice.width : 0;
        spk::expose_f32_gain(in->data + 3 * first, pin.gain, source_width, source_height,
                             fparams, tc_lut, band->shared_log_out, padding);
        return cancellation_requested(cancel, cancel_user_data) ? SPK_ERR_CANCELLED : SPK_OK;
    }
    // Build scan settings before the film memo so the conservative resident
    // route can prove that its three shaders cover the whole requested frame.
    // The same object is reused unchanged by the CPU fallback below.
    spk::ScanningParams sparams = build_print_scanning_params(
        eng, p, print_stochastic, bw_corr);
    if (print_halation_on) sparams.reflection_weight = scanned_reflection_weight(fparams.halation);
    if (band) sparams.glare_seed = static_cast<uint64_t>(band->index);
    // Silverphase Highlight Expansion: the paper's own measured table, never a
    // borrowed one -- a silver paper (no table, Silverphase gates it off) and a
    // paper without a table render unchanged. `prnt` outlives every scan().
    if (p->extended_dynamic_range != 0 && !prnt.is_monochrome() &&
        prnt.edr_tone_map.available()) {
        sparams.edr = &prnt.edr_tone_map;
    }

    // r5 BAND WINDOW (exact). A plain band of a banded export keeps only its core
    // rows, and everything after the film's wide-margin effects (halation, DIR
    // couplers, the camera blurs) reaches only a few rows: the grain sampler and
    // its FIR blurs, the print exposure and development (per pixel), and scan()
    // (per pixel, viewing glare drawn over the WHOLE band and read through its row
    // window, then FIR lens blur / unsharp). So those run on the core plus that
    // reach instead of on the core plus the film's margin -- ~3x fewer rows at
    // 8192x6144 -- and every core row is computed from the very operands the full
    // band would have used. Anything with a frame- or band-wide dependency on the
    // print side (contrast mask, enlarger diffusion, an IIR-class scanner blur,
    // a pre-pass, film reuse) keeps the full band. A physical gate is safe for
    // Fast print: film presence and backlight are pointwise at absolute canvas
    // coordinates. The camera-end gate itself still gets the full film context.
    const bool window_edge = p->fast_render && band && band->edge.plan && film_edge.layout.valid;
    int win0 = 0, win1 = height;
    bool band_window = false;
    if (band && band_window_enabled() && final_rgb && !tap_log_raw &&
        !tap_film_density_cmy && !tap_print_density_cmy &&
        (window_edge || (!film_edge.params && !band->edge.plan)) &&
        !band->boost_max_out && !band->camera_far_accumulate &&
        !band->mask_accum && !band->enlarger_far && !band->film_store &&
        !band->film_in_rest && !band->print_raw_store && !band->print_raw_in &&
        !band->film_only && !pparams.contrast_mask.engaged() &&
        !pparams.diffusion_filter.active && pparams.lens_blur_sigma_px == 0.0 &&
        band->core_begin >= 0 &&
        band->core_end <= height && band->core_begin < band->core_end) {
        const int reach = spk::scan_window_reach_rows(sparams);
        if (reach >= 0) {
            win0 = std::max(0, band->core_begin - reach - 2);
            win1 = std::min(height, band->core_end + reach + 2);
            band_window = (win1 - win0) < height;
        }
    }
    if (band_window && (fparams.grain.active || fparams.dir_couplers.fast)) {
        fparams.grain.need_row_begin = win0;
        fparams.grain.need_row_end = win1;
    }
    const bool band_film_reuse =
        band && (band->film_in_rest != nullptr || band->film_store != nullptr);
    const char* pointwise_ineligible =
        band_film_reuse
            ? "band_film_reuse"
            : pointwise_route_ineligibility(
                  p, film, prnt, tc_lut, fparams, pparams, sparams, final_rgb,
                  tap_log_raw, tap_film_density_cmy, tap_print_density_cmy, npix);
    if (pointwise_ineligible) {
        note_pointwise_diagnostics(p->allow_gpu_scan != 0, false,
                                   pointwise_ineligible);
    } else {
        // Any failure after full-chain eligibility disables both legacy partial
        // GPU stages for this same CPU fallback frame.
        bool pointwise_failed = false;
        const char* preparation_failure = nullptr;
        if (pointwise_test_fault(2) ||
            cancellation_requested(cancel, cancel_user_data)) {
            note_pointwise_diagnostics(true, false, "cancelled_before_prepare");
            return SPK_ERR_CANCELLED;
        }

        bool pointwise_gpu_available = false;
        try {
            pointwise_gpu_available = spk::gpu::available();
        } catch (...) {
            pointwise_gpu_available = false;
        }
        if (!pointwise_gpu_available) {
            note_pointwise_diagnostics(true, false, "unavailable");
            pointwise_failed = true;
        } else {
          std::shared_ptr<const spk_engine::PointwisePreparedTables> prepared;
          PointwiseDynamicParameters dynamic;
          std::vector<float> materialized_input;
          const float* pointwise_input = nullptr;
          try {
            const spk::ViewingIlluminant* viewing =
                prnt.resolved_viewing_illuminant;
            if (!viewing) {
                viewing = &spk::require_viewing_illuminant(
                    prnt.viewing_illuminant);
            }
            spk_engine::PointwisePreparedTables candidate;
            if (!build_pointwise_tables(film, prnt, tc_lut, fparams, pparams,
                                        *viewing, &candidate, &dynamic)) {
                preparation_failure = "table_validation";
            } else {
                bool cache_hit = false;
                prepared = cache_pointwise_tables(eng, std::move(candidate),
                                                   &cache_hit);
                (void)cache_hit;
                if (!prepared) preparation_failure = "generation_exhausted";
            }

            double exposure_multiplier =
                std::pow(2.0, fparams.exposure_compensation_ev);
            if (pin.direct) exposure_multiplier *= pin.gain;
            if (!preparation_failure &&
                !pointwise_checked_float(
                    exposure_multiplier,
                    &dynamic.film_exposure_multiplier)) {
                preparation_failure = "exposure_validation";
            }

          } catch (const std::bad_alloc&) {
            preparation_failure = "allocation_failed";
          } catch (const std::exception&) {
            preparation_failure = "table_validation";
          }

          if (preparation_failure) {
            note_pointwise_diagnostics(true, false, preparation_failure);
            pointwise_failed = true;
          } else if (pointwise_test_fault(3) ||
                     cancellation_requested(cancel, cancel_user_data)) {
            note_pointwise_diagnostics(true, false,
                                       "cancelled_before_dispatch");
            return SPK_ERR_CANCELLED;
          } else {
            const size_t component_count = static_cast<size_t>(npix) * 3u;
            spk::gpu::PointwiseChainRequest request{};
            request.input_rgb = pointwise_input;
            request.input_component_count = component_count;
            request.pixel_count = static_cast<uint32_t>(npix);
            request.static_table_key = prepared->generation;
            request.film.tc_lut = {prepared->tc_lut.data(),
                                   prepared->tc_lut.size()};
            request.film.tc_edge = prepared->tc_edge;
            request.film.develop_axis = {prepared->develop_axis.data(),
                                         prepared->develop_axis.size()};
            request.film.develop_curve = {prepared->develop_curve.data(),
                                          prepared->develop_curve.size()};
            request.film.dir_axis = {prepared->dir_axis.data(),
                                     prepared->dir_axis.size()};
            request.film.dir_curve = {prepared->dir_curve.data(),
                                      prepared->dir_curve.size()};
            request.film.curve_points = prepared->film_curve_points;
            request.film.exposure_multiplier =
                dynamic.film_exposure_multiplier;
            request.film.coupler_shift = dynamic.film_coupler_shift;
            std::memcpy(request.film.coupler_matrix,
                        dynamic.film_coupler_matrix,
                        sizeof(request.film.coupler_matrix));
            request.print.dye = {prepared->print_dye.data(),
                                 prepared->print_dye.size()};
            request.print.illuminant_sensitivity = {
                prepared->print_illuminant_sensitivity.data(),
                prepared->print_illuminant_sensitivity.size()};
            request.print.paper_axis = {prepared->paper_axis.data(),
                                        prepared->paper_axis.size()};
            request.print.paper_curve = {prepared->paper_curve.data(),
                                         prepared->paper_curve.size()};
            request.print.curve_points = prepared->print_curve_points;
            request.print.midgray = dynamic.print_midgray;
            request.print.exposure_multiplier =
                dynamic.print_exposure_multiplier;
            request.scan.dye = {prepared->scan_dye.data(),
                                prepared->scan_dye.size()};
            request.scan.illuminant_cmf = {
                prepared->scan_illuminant_cmf.data(),
                prepared->scan_illuminant_cmf.size()};
            std::memcpy(request.scan.xyz_to_rgb, dynamic.scan_xyz_to_rgb,
                        sizeof(request.scan.xyz_to_rgb));

            // Full-frame conversion/scratch are deferred until the tiny keyed
            // capability verdict passes. Cached device failures therefore do
            // not allocate or touch live image planes.
            FrameOutput scratch;
            bool capability_passed = false;
            if (!pointwise_failed) {
                const double source_gain = pin.direct ? pin.gain : 1.0;
#if !defined(__ANDROID__) || defined(SPK_POINTWISE_TEST_HOOKS)
                g_spk_test_pointwise_direct_gain = source_gain;
#endif
                const spk_engine::PointwiseCapabilityKey capability_key =
                    make_pointwise_capability_key(
                        prepared->generation, dynamic, pin.direct, source_gain);
                const int cached_capability =
                    cached_pointwise_capability(eng, capability_key);
                if (cached_capability == -2) {
                    note_pointwise_self_test("not_run");
                    note_pointwise_diagnostics(
                        true, false, "capability_cache_failed");
                    pointwise_failed = true;
                } else if (cached_capability > 0) {
                    note_pointwise_self_test("cached_pass");
                    capability_passed = true;
                } else if (cached_capability == 0) {
                    // Failed verdicts are retained to avoid repeatedly running
                    // known-bad device/shader configurations. `not_run` is the
                    // truthful state for this render; the route reason carries
                    // the cached failure disposition.
                    note_pointwise_self_test("not_run");
                    note_pointwise_diagnostics(
                        true, false, "capability_check_failed_cached");
                    pointwise_failed = true;
                } else {
                    const PointwiseSelfTestResult self_test =
                        run_pointwise_capability_check(
                            request, film, prnt, tc_lut, fparams, pparams,
                            sparams, pin.direct, source_gain, cancel,
                            cancel_user_data);
                    if (self_test.outcome ==
                        PointwiseSelfTestOutcome::cancelled) {
                        // Cancellation is not a numeric/device verdict and must
                        // never poison this exact keyed configuration.
                        note_pointwise_self_test("ran_fail", &self_test);
                        note_pointwise_diagnostics(
                            true, false, "cancelled_during_self_test");
                        return SPK_ERR_CANCELLED;
                    }
                    capability_passed =
                        self_test.outcome == PointwiseSelfTestOutcome::passed;
                    note_pointwise_self_test(
                        capability_passed ? "ran_pass" : "ran_fail",
                        &self_test);
                    const bool capability_stored =
                        store_pointwise_capability(
                            eng, capability_key, capability_passed);
                    if (!capability_stored) {
                        capability_passed = false;
                        note_pointwise_diagnostics(
                            true, false, "capability_cache_failed");
                        pointwise_failed = true;
                    } else if (!capability_passed) {
                        note_pointwise_diagnostics(
                            true, false, "capability_check_failed");
                        pointwise_failed = true;
                    }
                }
            }

            if (capability_passed && !pointwise_failed) {
                const char* live_input_failure = nullptr;
                try {
                    if (pin.direct) {
                        for (size_t i = 0; i < component_count; ++i) {
                            if (!std::isfinite(in->data[i])) {
                                live_input_failure = "input_nonfinite";
                                break;
                            }
                        }
                        pointwise_input = in->data;
                    } else if (pin.rgb.size() != component_count) {
                        live_input_failure = "input_shape";
                    } else {
                        materialized_input.resize(component_count);
                        for (size_t i = 0; i < component_count; ++i) {
                            if (!pointwise_checked_float(
                                    pin.rgb[i], &materialized_input[i])) {
                                live_input_failure = "input_nonfinite";
                                break;
                            }
                        }
                        pointwise_input = materialized_input.data();
                    }
                    if (!live_input_failure) {
                        if (pointwise_test_fault(1)) throw std::bad_alloc();
                        scratch.resize(component_count);
                    }
                } catch (const std::bad_alloc&) {
                    live_input_failure = "allocation_failed";
                }
                if (live_input_failure) {
                    note_pointwise_diagnostics(true, false,
                                               live_input_failure);
                    capability_passed = false;
                    pointwise_failed = true;
                } else {
                    request.input_rgb = pointwise_input;
                }
            }

            if (capability_passed && !pointwise_failed) {
                if (cancellation_requested(cancel, cancel_user_data)) {
                    note_pointwise_diagnostics(
                        true, false, "cancelled_before_dispatch");
                    return SPK_ERR_CANCELLED;
                }
                spk::gpu::PointwiseChainOutput output{scratch.data(),
                                                      scratch.size()};
                spk::gpu::PointwiseChainDiagnostics diagnostics{};
                bool rendered = false;
                if (pointwise_test_fault(5)) {
                    diagnostics.fallback_reason =
                        spk::gpu::PointwiseFallbackReason::dispatch_failed;
                } else {
                    rendered = spk::gpu::render_pointwise_chain(
                        request, &output, &diagnostics);
                }
                // Poll immediately after the GPU returns: neither the tone
                // post-pass nor a CPU fallback may begin for a cancelled frame.
                if (pointwise_test_fault(4) ||
                    cancellation_requested(cancel, cancel_user_data)) {
                    diagnostics.engaged = false;
                    note_pointwise_diagnostics(
                        true, true, "cancelled_after_dispatch", diagnostics);
                    return SPK_ERR_CANCELLED;
                }
                if (!rendered) {
                    note_pointwise_diagnostics(true, true, nullptr,
                                               diagnostics);
                    pointwise_failed = true;
                } else {
                    bool finite = true;
                    bool cancelled_after_dispatch = false;
                    for (size_t i = 0; i < scratch.size(); ++i) {
                        if ((i & 4095u) == 0u &&
                            cancellation_requested(cancel, cancel_user_data)) {
                            cancelled_after_dispatch = true;
                            break;
                        }
                        finite &= std::isfinite(scratch[i]);
                    }
                    if (finite && !cancelled_after_dispatch &&
                        sparams.tone_curve.active) {
                        for (size_t i = 0; i < scratch.size(); ++i) {
                            if ((i & 4095u) == 0u &&
                                cancellation_requested(cancel,
                                                       cancel_user_data)) {
                                cancelled_after_dispatch = true;
                                break;
                            }
                            scratch[i] = sparams.tone_curve.apply(
                                static_cast<int>(i % 3u), scratch[i]);
                            finite &= std::isfinite(scratch[i]);
                        }
                    }
                    if (cancelled_after_dispatch ||
                        cancellation_requested(cancel, cancel_user_data)) {
                        diagnostics.engaged = false;
                        note_pointwise_diagnostics(
                            true, true, "cancelled_after_dispatch",
                            diagnostics);
                        return SPK_ERR_CANCELLED;
                    }
                    if (!finite) {
                        diagnostics.engaged = false;
                        note_pointwise_diagnostics(
                            true, true, "nonfinite_output", diagnostics);
                        pointwise_failed = true;
                    } else {
                        note_pointwise_diagnostics(true, true, "none",
                                                   diagnostics);
                        *final_rgb = std::move(scratch);
                        return SPK_OK;
                    }
                }
            }
          }
        }
        if (pointwise_failed) {
            pparams.allow_gpu = false;
            sparams.allow_gpu = false;
        }
    }

    // `pin` (the preprocessed input — materialized float64 or the direct
    // float32 form) was built by preprocess_geometry above.

    // Print-route film_density_cmy memo. With grain off, expose()+develop() is a
    // PURE deterministic function of (rgb, width, height, color_space, filming
    // params) — the deterministic spatial effects are fixed convolutions, and the
    // key folds every spatial shape param (Option A) so spatial-ON renders
    // memoize too. Everything downstream runs unchanged on every call, so the
    // cache is transparent and bit-exact.
    //
    // Cache is BYPASSED (always recompute) when:
    //   (a) a debug tap (log_raw / film_density_cmy) is requested — keeps the tap
    //       path byte-identical and avoids caching tap-only renders, OR
    //   (b) grain is on (stochastic), OR
    //   (c) the caller opted out for a one-shot render (disable_buffer_memos,
    //       EXPORT_FASTPATH item 2): no key hash, no lookup, no store — and the
    //       warm slot stays intact.
    // Allocated when a path needs it (memo hit leases existing storage; the miss path
    // resizes right before develop, AFTER expose's transients are gone —
    // EXPORT_FASTPATH item 4 keeps it out of the filming peak).
    spk::FloatBuffer film_density_cmy;
    spk_engine::DensityLease film_density_lease;
    const size_t out_elems = static_cast<size_t>(npix) * 3;
    const bool tap_bypass = (tap_log_raw != nullptr) || (tap_film_density_cmy != nullptr);
    const bool use_film_cache =
        !film_edge.params && !tap_bypass && !print_stochastic && !one_shot_render(p);

    bool film_cache_hit = false;
    // Computed ONCE per render (EXPORT_FASTPATH item 2): the key hashes the
    // whole float64 rgb buffer, so the old check-then-store recompute paid
    // that full-buffer hash twice on every miss. Only reachable in the
    // materialized form: use_film_cache requires disable_buffer_memos==0 and
    // the direct form requires it != 0, so pin.rgb is always valid here.
    spk::memo::Digest film_key{};
    if (use_film_cache) {
        film_key = compute_film_cache_key(pin.rgb, width, height,
                                          in->color_space, p,
                                          resize_pixel_size_um,
                                          /*bw_exposure_correction=*/1.0);
        std::lock_guard<std::mutex> g(eng->film_cache_mutex);
        auto& slot = eng->film_memo[spk_engine::kMemoPrint];
        if (slot.valid && slot.key == film_key &&
            slot.entry.width == width && slot.entry.height == height &&
            slot.entry.payload && slot.entry.payload->data.size() == out_elems) {
            film_density_lease = slot.entry.payload;
            ++slot.hits;
            film_cache_hit = true;
        }
        // MISS path is handled after unlocking (we don't compute under the lock).
    }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    if (band && band->film_in_rest) {
        // Banded film-density reuse: an earlier pass already ran the film side.
        const size_t row_elems = static_cast<size_t>(width) * 3;
        const size_t top_elems =
            static_cast<size_t>(std::max(0, band->film_in_top_rows)) * row_elems;
        if (top_elems > out_elems) return SPK_ERR_INTERNAL;
        film_density_cmy.resize(out_elems);
        if (top_elems > 0) {
            std::memcpy(film_density_cmy.data(), band->film_in_top, top_elems * sizeof(float));
        }
        std::memcpy(film_density_cmy.data() + top_elems, band->film_in_rest,
                    (out_elems - top_elems) * sizeof(float));
        { std::vector<double>().swap(pin.rgb); }
    } else if (!film_cache_hit) {
        const bool prefix = band && band->prefix_log;
        spk::FloatBuffer local_log;
        auto& film_log_raw = prefix ? *band->prefix_log : local_log;
        const float* borrowed = band ? band->shared_log_in : nullptr;
        if (!prefix && !borrowed) film_log_raw.resize(out_elems);
        if (borrowed) {
            if (prefix || tap_log_raw || band->y0 < 0 ||
                height > band->frame_height - band->y0 || width != band->frame_width)
                return SPK_ERR_INTERNAL;
        } else if (prefix) {
            if (!pin.direct || source_width != band->frame_width || band->y0 ||
                source_height != height || band->prefix_rows < height ||
                band->prefix_rows > band->frame_height ||
                (band->index != 0 && band->index != 1))
                return SPK_ERR_INTERNAL;
            // The uncropped source is contiguous, from original frame row 0.
            // Expose once at the exact second band's extent. Both bands
            // develop their original height, grain, seed and print window.
            if (band->index == 0) {
                film_log_raw.resize(size_t(source_width) * band->prefix_rows * 3);
                spk::expose_f32_gain(in->data, pin.gain, source_width, band->prefix_rows,
                                     fparams, tc_lut, film_log_raw.data());
            } else if (film_log_raw.size() != out_elems) {
                return SPK_ERR_INTERNAL;
            }
        } else if (pin.direct) {
            spk::expose_f32_gain(in->data, pin.gain, source_width, source_height, fparams,
                                 tc_lut, film_log_raw.data());
        } else {
            spk::expose(pin.rgb.data(), source_width, source_height, fparams, tc_lut,
                        film_log_raw.data());
        }
        // The highlight-boost and camera-diffusion pre-passes of a banded render
        // end here (BandFrame).
        if (band && (band->boost_max_out || band->camera_far_accumulate)) return SPK_OK;
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
#if defined(SPK_SPECTRAL_REFERENCE_TEST) && !defined(__ANDROID__)
        if (!spk_test_spectral_exposure(film_log_raw.data(), film_log_raw.size())) return SPK_ERR_BAD_ARGS;
#endif
        if (tap_log_raw) tap_log_raw->assign(film_log_raw.begin(), film_log_raw.end());

        // The float64 image is dead past expose — at 12 MP this releases
        // ~288 MB before develop/printing/scan run (EXPORT_FASTPATH item 4).
        // The memo key was computed above; taps never read it.
        { std::vector<double>().swap(pin.rgb); }

        film_density_cmy.resize(out_elems);
        const bool retain_log = borrowed || (prefix && band->index == 0);
        spk::develop(borrowed ? borrowed : film_log_raw.data(), width, height, film, fparams,
                     film_density_cmy.data(), retain_log ? nullptr : &film_log_raw);
        spk::apply_overscan_negative(film_edge,
            film_density_cmy.data() + size_t(win0) * width * 3,
            (band ? band->y0 : 0) + win0, win1 - win0);
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
        if (band && band->film_store) {
            const size_t row_elems = static_cast<size_t>(width) * 3;
            const int rows = band->core_end - band->core_begin;
            if (band->core_begin < 0 || rows < 0 || band->core_end > height) {
                return SPK_ERR_INTERNAL;
            }
            std::memcpy(band->film_store +
                            static_cast<size_t>(band->y0 + band->core_begin) * row_elems,
                        film_density_cmy.data() +
                            static_cast<size_t>(band->core_begin) * row_elems,
                        static_cast<size_t>(rows) * row_elems * sizeof(float));
            if (band->film_only && !band->print_raw_store) return SPK_OK;
        }
        if (use_film_cache) {
            film_density_lease = publish_density(eng, eng->film_memo[spk_engine::kMemoPrint],
                film_key, width, height, film_density_cmy, spk::memory::MemoryStage::Filming);
        }
    } else {
        { std::vector<double>().swap(pin.rgb); }
    }
    const auto& film_view = film_density_lease ? film_density_lease->data : film_density_cmy;
    if (tap_film_density_cmy) {
        tap_film_density_cmy->assign(film_view.begin(), film_view.end());
    }

    // 4) Printing stage (film density -> enlarger expose -> print develop),
    //    memoized on the film_density_cmy CONTENT + every printing input (see
    //    compute_print_density_key). An output-only edit (scanner/output space/
    //    tone curve/glare) therefore reruns scan() alone. Debug-tap renders
    //    bypass, keeping the tap path byte-identical to a plain recompute.
    spk::FloatBuffer print_density_cmy;  // allocated by the path that fills it
    spk_engine::DensityLease print_density_lease;
    // R6 FAST ROUTE: film density -> scan XYZ through the fused LUT
    // (runtime/fast_print_lut.h) instead of print_expose + print_develop + the scan
    // integral. Only where the enlarger side is purely per pixel; anything else
    // (contrast mask, enlarger diffusion, banded print pre-passes, taps) keeps
    // the exact stages below.
    // CPU Fast can split the *same* cached pointwise LUT at its exposure
    // coordinate and place the optical PSF there. An actually available GPU
    // uses the normal partial spectral/scan stages with the same CPU PSF.
    // No extra backend initialization or allocation on the old zero path.
    const bool fast_lens_ok = pparams.lens_blur_sigma_px == 0.0 ||
        (p->fast_render != 0 && (!p->allow_gpu_scan || !spk::gpu::available()));
    const bool fast_print =
        p->fast_render != 0 && final_rgb && !tap_print_density_cmy && !tap_bypass &&
        !pparams.contrast_mask.engaged() && !pparams.diffusion_filter.active &&
        fast_lens_ok &&
        prnt.n_samples == film.n_samples &&
        !(band && (band->mask_accum || band->enlarger_far_accumulate || band->film_only ||
                   band->print_raw_store || band->print_raw_in || band->enlarger_far));
    spk::FloatBuffer fast_xyz;
    if (fast_print) {
        int fr0 = 0, frows = height;
        if (band_window) {
            fr0 = win0;
            frows = win1 - win0;
        }
        const double floor_d[3] = {static_cast<double>(p->grain_density_min[0]),
                                   static_cast<double>(p->grain_density_min[1]),
                                   static_cast<double>(p->grain_density_min[2])};
        std::shared_ptr<const spk::fast::PrintScanLut> lut =
            spk::fast::print_scan_lut(film, prnt, pparams, floor_d);
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
        fast_xyz.resize(static_cast<size_t>(width) * frows * 3);
        { spk::ScopedStage _t(spk::STG_PRINT_EXPOSE);
          spk::edge_work().print += frows;
          const float* source = film_view.data() + static_cast<size_t>(fr0) * width * 3;
          if (pparams.lens_blur_sigma_px > 0.0) {
              spk::fast::apply_print_scan_lut_with_lens(
                  *lut, source, width, frows, pparams.lens_blur_sigma_px, fast_xyz.data());
          } else {
              spk::fast::apply_print_scan_lut(*lut, source, width * frows, fast_xyz.data());
          } }
        { film_density_lease.reset(); spk::FloatBuffer().swap(film_density_cmy); }
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
    }
    // Bypassed for tap renders AND for one-shot renders (disable_buffer_memos,
    // EXPORT_FASTPATH item 2 — the key hashes the whole float32 film buffer).
    const bool pd_bypass = fast_print || tap_bypass || (tap_print_density_cmy != nullptr) ||
                           one_shot_render(p);
    bool pd_hit = false;
    // Computed ONCE per render (item 2): was recomputed on the store leg of
    // every miss, hashing the full film_density_cmy buffer twice.
    spk::memo::Digest pd_key{};
    if (!pd_bypass) {
        const spk::memo::Digest digest = film_density_lease ? film_density_lease->content_digest() :
            spk::memo::content(film_view.data(),film_view.size()*sizeof(float));
        pd_key = compute_print_density_key(digest, width, height, p, resize_pixel_size_um);
        std::lock_guard<std::mutex> g(eng->film_cache_mutex);
        auto& slot = eng->print_density_memo;
        if (slot.valid && slot.key == pd_key &&
            slot.entry.width == width && slot.entry.height == height &&
            slot.entry.payload && slot.entry.payload->data.size() == out_elems) {
            print_density_lease = slot.entry.payload;
            ++slot.hits;
            pd_hit = true;
        }
    }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
    if (fast_print) {
        print_density_cmy.swap(fast_xyz);  // holds scan XYZ; read via sparams.xyz_in
        sparams.xyz_in = print_density_cmy.data();
        sparams.fast_spatial = true;
    } else if (!pd_hit) {
        spk::FloatBuffer print_log_raw(out_elems);
        // A banded pass that stops after the print exposure (mask grid, enlarger
        // far field, print-raw store) uses only its core rows, and everything up
        // to that point is per pixel, so it exposes the core rows alone.
        const bool core_only =
            band && (band->mask_accum || band->enlarger_far_accumulate || band->film_only);
        int pr0 = 0, prows = height;
        if (band_window && !core_only) {
            pr0 = win0;
            prows = win1 - win0;
        }
        if (core_only) {
            pr0 = band->core_begin;
            prows = band->core_end - band->core_begin;
            if (pr0 < 0 || prows <= 0 || band->core_end > height) return SPK_ERR_INTERNAL;
            pparams.contrast_mask.frame_y0 += pr0;
            pparams.contrast_mask.core_begin = 0;
            pparams.contrast_mask.core_end = prows;
            pparams.diffusion_filter.band_frame_y0 += pr0;
            pparams.diffusion_filter.band_core_begin = 0;
            pparams.diffusion_filter.band_core_end = prows;
        }
        const size_t pr_off = static_cast<size_t>(pr0) * width * 3;
        if (band && band->print_raw_in) pparams.gpu_raw_in = film_view.data() + pr_off;
        if (band && band->print_raw_store) {
            if (!core_only) return SPK_ERR_INTERNAL;
            pparams.gpu_raw_out =
                band->print_raw_store + static_cast<size_t>(band->y0) * width * 3 + pr_off;
            pparams.gpu_raw_out_failed = band->print_raw_failed;
            pparams.raw_only = band->film_only;
        }
        spk::edge_work().print += prows;
        spk::print_expose(film, prnt, pparams, film_view.data() + pr_off, width, prows,
                          print_log_raw.data());
        if (band && band->print_raw_failed &&
            g_print_raw_fault_band.load(std::memory_order_relaxed) == band->index + 1) {
            *band->print_raw_failed = true;
        }
        // The contrast-mask pass 1 of a banded render ends here (BandFrame).
        if (core_only) return SPK_OK;
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
        // film_density_cmy's last read was print_expose (the tap copy was taken
        // above; the memo store below uses pd_key only) — at 12 MP this
        // releases ~144 MB before print_develop/scan run (EXPORT_FASTPATH
        // item 4).
        { film_density_lease.reset(); spk::FloatBuffer().swap(film_density_cmy); }
        const int print_npix = width * prows;  // == npix unless band_window
        print_density_cmy.resize(static_cast<size_t>(print_npix) * 3);
        spk::print_develop(prnt, pparams, print_log_raw.data(), print_npix,
                           print_density_cmy.data());
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
        if (!pd_bypass) {
            print_density_lease = publish_density(eng, eng->print_density_memo,
                pd_key, width, height, print_density_cmy, spk::memory::MemoryStage::Printing);
        }
    } else {
        { film_density_lease.reset(); spk::FloatBuffer().swap(film_density_cmy); }
    }
    const auto& print_view = print_density_lease ? print_density_lease->data : print_density_cmy;
    if (tap_print_density_cmy) {
        tap_print_density_cmy->assign(print_view.begin(), print_view.end());
    }

    if (!final_rgb) return SPK_OK;  // caller only wanted an earlier tap
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // 5) Scan the print (D50 viewing illuminant, print profile's dyes).
    // `sparams` was built before the resident route and is reused here.
    // GPU preview fast-path (#146): set only when spk_simulate_preview latched
    // allow_gpu_scan; scan() re-gates on frame eligibility + the self-check.
    // Preserve the explicit false set after a failed full-chain attempt.
    // OPT-IN output gamut compression (print route, same scan() position as scan_film).
    // Default kLegacyClip (0) keeps the existing clip so print goldens stay byte-identical;
    // the knee stays at the ScanningParams oracle production default (0,1,6).
    // Viewing glare on the PRINT route (scanning.py applies glare = print_render.glare
    // here, in XYZ space, before XYZ->RGB). It is STOCHASTIC (per-pixel lognormal via
    // np.random.randn) so an active result is NOT bit-exact vs the oracle (exactly
    // like grain). The oracle's digest_params sets print_render.glare.active = False
    // under deactivate_stochastic_effects=True, i.e. glare is part of the STOCHASTIC
    // branch — the same branch grain belongs to. The print parity goldens were
    // generated with deactivate_stochastic_effects=True, so glare was OFF and the
    // default native print output (glare off) stays bit-exact.
    //
    // We therefore gate native glare on the stochastic branch (proxied by
    // grain_active, the engine's stochastic toggle, mirroring how the oracle ties
    // both grain and glare to deactivate_stochastic_effects) AND print_glare_active.
    // With the parity toggles (grain_active == 0) glare never runs. When a caller
    // turns the stochastic branch on AND enables print glare, the effect is applied
    // at the oracle position but held to a visual (not bit-exact) tolerance.
    // Scanner lens blur + unsharp on the print route (scanning.py runs the same
    // _apply_blur_and_unsharp on both routes). Each self-gates inside scan()
    // (sigma > 0, amount > 0, blur > 0) exactly like the oracle; the
    // deactivate_spatial_effects debug switch is expressed by passing zeros.
    // OPT-IN scanner 3D-LUT acceleration on the print-scan route (same
    // settings.use_scanner_lut gate; scan_film == false so scan() picks the print
    // density-curve domain bounds). Default 0 => never constructed, print goldens
    // stay bit-exact.
    // Scanner BLACK/WHITE XYZ correction (print route): apply the shared affine
    // (m, q) per pixel in scan(). Inactive (strict no-op) by default / when the
    // print paper is not negative.
    final_rgb->resize(static_cast<size_t>(npix) * 3);
    if (film_edge.layout.valid) {
        // Preserve the requested encoding, but apply it exactly once, AFTER
        // scanner light. A genuinely linear output does not request this path.
        sparams.deferred_edge_cctf = sparams.fast_spatial && sparams.output_cctf_encoding;
        sparams.output_cctf_encoding = false;
    }
    if (band_window && print_view.size() == static_cast<size_t>(width) * (win1 - win0) * 3) {
        // The glare field is drawn for the whole band and read through the window.
        sparams.glare_frame_rows = height;
        sparams.glare_row0 = win0;
        // Only the core is copied out by run_banded. Leave the unused
        // FloatBuffer margins untouched instead of faulting in every page.
        spk::scan(prnt, sparams, print_view.data(), width, win1 - win0,
                  final_rgb->data() + static_cast<size_t>(win0) * width * 3);
    } else {
    spk::scan(prnt, sparams, print_view.data(), width, height,
              final_rgb->data());
    }
    if (film_edge.layout.valid) {
        const int first = band_window ? band->core_begin : 0;
        const int last = band_window ? band->core_end : height;
        spk::apply_overscan_scan_light(film_edge, final_rgb->data() + size_t(first) * width * 3,
                                       p->output_cctf_encoding != 0,
                                       (band ? band->y0 : 0) + first, last - first);
    }
    if (cancellation_requested(cancel, cancel_user_data)) {
        final_rgb->clear();
        return SPK_ERR_CANCELLED;
    }
    return SPK_OK;
} catch (const std::bad_alloc&) {
    if (final_rgb) final_rgb->clear();
    if (tap_log_raw) tap_log_raw->clear();
    if (tap_film_density_cmy) tap_film_density_cmy->clear();
    if (tap_print_density_cmy) tap_print_density_cmy->clear();
    return SPK_ERR_OOM;
} catch (const spk::ParallelCancelled&) {
    if (final_rgb) final_rgb->clear();
    if (tap_log_raw) tap_log_raw->clear();
    if (tap_film_density_cmy) tap_film_density_cmy->clear();
    if (tap_print_density_cmy) tap_print_density_cmy->clear();
    return SPK_ERR_CANCELLED;
}

// Transfer an already-complete final RGB allocation into the unchanged C ABI.
// Earlier debug taps still use the generic copy below, since they are vectors.
spk_status fill_out_image(spk_image* out, FrameOutput& data,
                          int width, int height, int color_space) noexcept {
    if (width <= 0 || height <= 0 ||
        static_cast<size_t>(width) > std::numeric_limits<size_t>::max() / 3 /
                                         static_cast<size_t>(height) ||
        data.size() != static_cast<size_t>(width) * height * 3 || !data.data())
        return SPK_ERR_INTERNAL;
    out->data = data.release();
    out->width = width;
    out->height = height;
    out->color_space = color_space;
    return SPK_OK;
}

// Allocate an spk_image and copy a requested intermediate debug tap into it.
template <typename Buffer>
spk_status fill_out_image(spk_image* out, const Buffer& data,
                          int width, int height, int color_space) {
    out->data = static_cast<float*>(std::malloc(data.size() * sizeof(float)));
    if (!out->data) return SPK_ERR_OOM;
    std::memcpy(out->data, data.data(), data.size() * sizeof(float));
    out->width = width;
    out->height = height;
    out->color_space = color_space;
    return SPK_OK;
}

// Simple bilinear downscale of an interleaved-RGB float image to fit within
// `max_size` on the longest edge. Used by spk_simulate_preview. Aspect ratio is
// preserved; if the image already fits, the input is copied unchanged.
void downscale_bilinear(const float* src, int sw, int sh,
                        int dw, int dh, std::vector<float>* dst) {
    dst->assign(static_cast<size_t>(dw) * dh * 3, 0.0f);
    const float sx = sw > 1 ? static_cast<float>(sw - 1) / (dw - 1 > 0 ? dw - 1 : 1) : 0.0f;
    const float sy = sh > 1 ? static_cast<float>(sh - 1) / (dh - 1 > 0 ? dh - 1 : 1) : 0.0f;
    for (int y = 0; y < dh; ++y) {
        float fy = y * sy;
        int y0 = static_cast<int>(fy);
        int y1 = y0 + 1 < sh ? y0 + 1 : y0;
        float wy = fy - y0;
        for (int x = 0; x < dw; ++x) {
            float fx = x * sx;
            int x0 = static_cast<int>(fx);
            int x1 = x0 + 1 < sw ? x0 + 1 : x0;
            float wx = fx - x0;
            for (int c = 0; c < 3; ++c) {
                float v00 = src[(static_cast<size_t>(y0) * sw + x0) * 3 + c];
                float v01 = src[(static_cast<size_t>(y0) * sw + x1) * 3 + c];
                float v10 = src[(static_cast<size_t>(y1) * sw + x0) * 3 + c];
                float v11 = src[(static_cast<size_t>(y1) * sw + x1) * 3 + c];
                float top = v00 + (v01 - v00) * wx;
                float bot = v10 + (v11 - v10) * wx;
                (*dst)[(static_cast<size_t>(y) * dw + x) * 3 + c] = top + (bot - top) * wy;
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Band rendering: bounded memory for very large exports.
//
// A full-resolution render holds several whole-frame buffers at once (the
// float64 irradiance for halation, film and print densities, the scan output,
// spatial scratch): ~74 bytes per pixel on top of the caller's input, measured
// on a 50 MP Samsung DNG on the host (heap 2.9 GiB, RSS 4.1 GiB). That took an
// 11 GB phone down. Above kBandMinPixels a one-shot render therefore runs as
// horizontal bands: each band is its rows plus a margin above and below that
// covers every spatial effect's reach, rendered as its own image with the
// frame's pixel size, auto-exposure gain and date-back position pinned (see
// BandFrame), and only its own rows are kept. The engine's working set then
// follows the band, not the frame.
//
// Output: every spatial filter here is a Gaussian (FIR, or IIR for sigma > 3)
// or a fixed Gaussian mixture, so a row further than the margin from the band
// edge sees the same neighbourhood it would in the whole frame, and differs
// only by the IIR filters' exponentially small edge term. test_band_render
// holds banded output to the parity tolerance against the whole-frame render.
// Grain and glare are stochastic and are re-seeded per band: statistically the
// same field, not the same bytes. The band layout is a function of the frame
// size and the params only -- never of free memory -- so an export renders
// identically on every device.
//
// Effects whose reach is frame-wide fall back to the whole-frame render: the
// highlight boost (normalises to the frame's maximum), the camera and enlarger
// diffusion filters (kernels up to half the frame) and the contrast mask
// (blur sigma is a fraction of the frame's long edge). So does any engine
// crop/rescale, which changes the frame before filming.

constexpr int64_t kBandMinPixelsDefault = 16LL * 1024 * 1024;
constexpr int64_t kBandPixelsDefault = 12LL * 1024 * 1024;
// Margins. A Gaussian with sigma >= 3 px runs as a Young-van Vliet IIR, whose
// band-edge error decays exponentially, not like a Gaussian tail: measured on
// unit-amplitude noise (gaussian_blur_plane / _d, sigma 4..60, worst case),
// the error left d = k sigma inside a band is kIirEdgeError[i] at kIirEdgeK[i].
// Each blur component of weight a, in a stage whose error reaches the output
// amplified by up to g, gets the smallest k with
// a * g * err(k) <= kBandOutputError. FIR blurs (sigma < 3) are exact beyond
// their 3-4 sigma radius. g is kLinearLightGain for blurs on linear light (the
// camera's irradiance, the print exposure, the scanner's output RGB), where a
// highlight many stops over mid grey next to a shadow magnifies an edge error
// on its way through the log and the output curve (measured ~35x with a lamp
// 6 stops over); 1 for blurs in the film's density domain (DIR couplers).
// test_band_render holds each effect alone to the parity bar.
constexpr double kIirEdgeK[] = {3.0, 4.0, 5.0, 6.0, 8.0, 10.0, 12.0};
constexpr double kIirEdgeError[] = {1.7e-3, 1.5e-3, 6.2e-4, 1.1e-4, 7.4e-6, 1.4e-6, 3.0e-8};
constexpr double kBandOutputError = 1e-5;
constexpr double kLinearLightGain = 64.0;
constexpr double kHalationPresetSigmaMaxUm = 65.0;  // runtime/params.cpp: still 65, cine 50
// fast_exponential_filter's fixed n=3 Gaussian mixture (exponential_filter.cpp).
constexpr double kExpMixSigmaRatio[3] = {0.5360, 1.5236, 2.7684};
constexpr double kExpMixAmplitude[3] = {0.1633, 0.6496, 0.1870};

std::atomic<int64_t> g_band_min_pixels{kBandMinPixelsDefault};
std::atomic<int64_t> g_band_pixels{kBandPixelsDefault};
// Largest frame spk_simulate may render whole (0 = no limit). A frame above it
// that cannot be banded is refused with SPK_ERR_OOM instead of being rendered
// with several full-frame buffers live at once. The host keeps no limit; the
// app sets one from what the device survived before banding existed.
std::atomic<uint64_t> g_bands_rendered{0};
std::atomic<uint64_t> g_boost_prepasses{0};
std::atomic<uint64_t> g_mask_prepasses{0};
std::atomic<uint64_t> g_diffusion_prepasses{0};
std::atomic<uint64_t> g_film_reuse_passes{0};
std::atomic<int> g_film_reuse{1};
std::atomic<uint64_t> g_print_raw_passes{0};
std::atomic<uint64_t> g_print_raw_fallbacks{0};
std::atomic<int> g_print_raw_reuse{1};
// C05: film-density reuse for a plain wide film margin (no mask/enlarger pass). It
// cuts an 8192x6144 export from ~373 s to ~224 s on the host, but it is NOT
// bit-identical (4800x3600 A/B: max abs diff 0.0189, 0.1 % of pixels differ), so
// under "no silent approximation" it stays OFF unless a caller opts in.
std::atomic<int> g_wide_margin_reuse{0};

// Export diagnostics, off unless `adb shell setprop debug.spektra.pdump 1`:
// logs the full spk_params (hex) and every band plan, so a phone-only render
// can be replayed on the host with the exact parameters. Read per render; no
// effect on any output.
[[maybe_unused]] bool export_dump_enabled() {
#ifdef __ANDROID__
    char v[PROP_VALUE_MAX] = {0};
    return __system_property_get("debug.spektra.pdump", v) > 0 && v[0] == '1';
#else
    return false;
#endif
}
#ifdef __ANDROID__
// The params half of the debug.spektra.pdump dump: the full spk_params as hex,
// its string fields and the input size.
void dump_export_params(const spk_image* in, const spk_params* p) {
    const unsigned char* pb = reinterpret_cast<const unsigned char*>(p);
    const size_t n = sizeof(spk_params);
    __android_log_print(ANDROID_LOG_INFO, "Spektra",
                        "pdump in=%dx%d cs=%d size=%zu film=%s print=%s ae=%s illum=%s incs=%s date=%s",
                        in->width, in->height, in->color_space, n,
                        p->film_profile ? p->film_profile : "-",
                        p->print_profile ? p->print_profile : "-",
                        p->auto_exposure_method ? p->auto_exposure_method : "-",
                        p->enlarger_illuminant ? p->enlarger_illuminant : "-",
                        p->input_color_space ? p->input_color_space : "-",
                        p->date_stamp_text ? p->date_stamp_text : "-");
    static const char* hx = "0123456789abcdef";
    for (size_t o = 0; o < n; o += 256) {
        char line[520];
        size_t k = 0;
        for (size_t i = o; i < n && i < o + 256; ++i) {
            line[k++] = hx[pb[i] >> 4];
            line[k++] = hx[pb[i] & 15];
        }
        line[k] = 0;
        __android_log_print(ANDROID_LOG_INFO, "Spektra", "pdump %zu %s", o, line);
    }
}
#endif
bool film_reuse_enabled() { return g_film_reuse.load(std::memory_order_relaxed) != 0; }
bool print_raw_reuse_enabled() { return g_print_raw_reuse.load(std::memory_order_relaxed) != 0; }
bool wide_margin_reuse_enabled() { return g_wide_margin_reuse.load(std::memory_order_relaxed) != 0; }
// r5: the exact band window (run_print). On by default; SPK_BAND_WINDOW=0
// restores the full-band print side for A/B.
std::atomic<int> g_band_window{-1};
bool band_window_enabled() {
    int v = g_band_window.load(std::memory_order_relaxed);
    if (v < 0) {
        const char* e = std::getenv("SPK_BAND_WINDOW");
        v = (e && e[0] == '0') ? 0 : 1;
        g_band_window.store(v, std::memory_order_relaxed);
    }
    return v != 0;
}

struct BandPlan {
    bool active = false;
    int core_rows = 0;
    int margin_rows = 0;
    // Reach of the effects after the film (enlarger diffusion near part, print
    // glare, scanner blur/unsharp). With film-density reuse the print passes
    // read stored film rows, so they need only this margin, not margin_rows.
    int print_margin_rows = 0;
    int bands = 0;
    double pixel_size_um = 0.0;
    // The region of the input the bands cover: the crop box when the engine crop
    // is on, else the whole input. Pixel size and auto-exposure still come from
    // the WHOLE input, exactly as preprocess_geometry derives them before it crops.
    int row0 = 0, col0 = 0, width = 0, height = 0;
    int input_width = 0, input_height = 0;
    // The plan's film profile must stay alive until its masks have been baked.
    std::shared_ptr<const spk::Profile> edge_film;
    spk::OverscanPlan edge;
    // Coarse factors of the banded diffusion filters (0 = not banded).
    int camera_far_factor = 0;
    int enlarger_far_factor = 0;
};

// Sigmas a component of weight*gain needs as its band margin (see kIirEdgeK).
double band_margin_sigmas(double sigma_px, double weight_gain) {
    if (sigma_px < 3.0) return 4.5;  // FIR: radius int(truncate*sigma+0.5), truncate <= 4
    const double target = kBandOutputError / weight_gain;
    const int n = static_cast<int>(sizeof(kIirEdgeK) / sizeof(kIirEdgeK[0]));
    if (kIirEdgeError[0] <= target) return kIirEdgeK[0];
    for (int i = 1; i < n; ++i) {
        if (kIirEdgeError[i] <= target) {
            // Log-linear between the two measured points around the target.
            const double l0 = std::log(kIirEdgeError[i - 1]), l1 = std::log(kIirEdgeError[i]);
            const double t = (l0 - std::log(target)) / (l0 - l1);
            return kIirEdgeK[i - 1] + t * (kIirEdgeK[i] - kIirEdgeK[i - 1]);
        }
    }
    return kIirEdgeK[n - 1];
}

// Rows of margin a band needs so no enabled spatial effect's edge term reaches
// the output above kBandOutputError. Conservative: an effect counts when its
// flag is on, whatever its strength; only the faint tails of exponential
// mixtures get a weight below 1.
int band_margin_rows(const spk_params* p, double pixel_size_um, bool back_reflection = false) {
    double reach = 0.0;
    auto take = [&](double sigma_px, double weight, double gain) {
        if (!std::isfinite(sigma_px) || !(sigma_px > 0.0)) return;
        if (!std::isfinite(weight) || !(weight > 0.0)) return;
        reach = std::max(reach, band_margin_sigmas(sigma_px, weight * gain) * sigma_px);
    };
    auto take_exp = [&](double decay_px, double weight, double gain) {
        for (int i = 0; i < 3; ++i) {
            take(decay_px * kExpMixSigmaRatio[i], weight * kExpMixAmplitude[i], gain);
        }
    };
    const double inv = 1.0 / pixel_size_um;
    if (p->halation_active) {
        const double ss = p->halation_scatter_spatial_scale;
        // The halation sigma comes from the film's preset, not from
        // halation_first_sigma_um (apply_user_halation leaves it baked).
        const int n = p->halation_n_bounces > 1 ? p->halation_n_bounces : 1;
        take(kHalationPresetSigmaMaxUm * p->halation_halation_spatial_scale * inv *
                 std::sqrt(static_cast<double>(n)),
             1.0, kLinearLightGain);
        if (back_reflection) {
            // The fitted back-reflection PSF (model/halation_psf.h): each
            // component reaches the output with |weight| x the layer's share
            // b = a / (1 + a) of the renormalised mix.
            const double amount = std::max(0.0, static_cast<double>(p->halation_halation_amount));
            const double d_px = spk::kBackReflectionBaseThicknessUm *
                                p->halation_halation_spatial_scale * std::sqrt(amount) * inv;
            for (int k = 0; k < spk::kBackReflectionComponents; ++k) {
                for (int c = 0; c < 3; ++c) {
                    const double a = spk::kBackReflectionStrength[c] * amount;
                    take(spk::kBackReflectionSigmaOverBase[k][c] * d_px,
                         std::fabs(spk::kBackReflectionWeight[k][c]) * a / (1.0 + a),
                         kLinearLightGain);
                }
            }
        }
        for (int c = 0; c < 3; ++c) {
            const double tw = std::min(std::max<double>(p->halation_scatter_tail_weight[c], 0.0), 1.0);
            take(p->halation_scatter_core_um[c] * ss * inv, 1.0, kLinearLightGain);
            take_exp(p->halation_scatter_tail_um[c] * ss * inv, std::max(tw, 1e-3),
                     kLinearLightGain);
        }
    }
    take(p->lens_blur_um * inv, 1.0, kLinearLightGain);
    if (p->dir_couplers_active) {
        const double tw = std::min(std::max<double>(p->dir_diffusion_tail_weight, 0.0), 1.0);
        take(p->dir_diffusion_size_um * inv, 1.0, 1.0);
        take_exp(p->dir_diffusion_tail_um * inv, std::max(tw, 1e-3), 1.0);
    }
    if (p->grain_active) {
        take(p->grain_blur, 1.0, 1.0);
        take(p->grain_blur_dye_clouds_um * inv, 1.0, 1.0);
        take(p->grain_micro_structure[0] * inv, 1.0, 1.0);
    }
    take(p->glare_blur, 1.0, kLinearLightGain);
    take(p->print_glare_blur, 1.0, kLinearLightGain);
    take(p->scanner_lens_blur, 1.0, kLinearLightGain);
    take(p->scanner_unsharp[0], 1.0, kLinearLightGain);
    return static_cast<int>(std::ceil(reach)) + 8;
}

// The part of band_margin_rows that acts after the film stage (scan glare,
// print glare, scanner lens blur and unsharp), plus the same 8-row pad.
int band_print_margin_rows(const spk_params* p) {
    double reach = 0.0;
    auto take = [&](double sigma_px) {
        if (!std::isfinite(sigma_px) || !(sigma_px > 0.0)) return;
        reach = std::max(reach, band_margin_sigmas(sigma_px, kLinearLightGain) * sigma_px);
    };
    take(p->glare_blur);
    take(p->print_glare_blur);
    take(p->scanner_lens_blur);
    take(p->scanner_unsharp[0]);
    return static_cast<int>(std::ceil(reach)) + 8;
}

// True when the film halates through the fitted back-reflection PSF (its own
// antihalation tag is "no", halation on): its halo reaches far wider than the
// Gaussian presets, so the band margin has to cover it.
bool film_back_reflects(spk_engine* eng, const spk_params* p) {
    if (p->halation_active == 0 || !(p->halation_halation_amount > 0.0f) || !p->film_profile)
        return false;
    try {
        const auto lease = load_engine_profile(eng, p->film_profile);
        const spk::Profile& film = *lease;
        spk::FilmingParams probe = spk::digest_filming_params(film.is_negative(), true);
        digest_user_halation_preset(probe, film, p);
        return probe.halation.active && probe.halation.back_reflection;
    } catch (const std::bad_alloc&) {
        throw;
    } catch (const std::exception&) {
        return false;  // the band render reports the profile error
    }
}

BandPlan plan_band_render(spk_engine* eng, const spk_image* in, const spk_params* p) {
    BandPlan plan;
    // Invalid geometry (a NaN or out-of-range crop, a bad upscale) never bands:
    // the whole-frame route rejects it with SPK_ERR_BAD_ARGS, and crop_box must
    // not see unchecked values.
    if (!valid_preprocess_geometry(in, p)) return plan;
    if (!one_shot_render(p)) return plan;
    // Engine upscale resamples the whole frame; crop alone is a pixel box.
    if (!(p->upscale_factor == 1.0f || p->upscale_factor == 0.0f)) return plan;
    // Highlight boost and the contrast mask band too: run_banded measures the
    // frame maximum and the mask's frame grid in pre-passes first.
    // The diffusion filters band only where the whole-frame filter cannot run at
    // all (above the device's whole-frame limit): their banded form is the
    // near/far split of diffusion.h, close to the exact filter but not bit-exact.
    // Below the limit the frame renders whole and exactly. The enlarger filter is
    // on the print route only (scan_film never runs a print).
    const int64_t whole_limit = g_whole_frame_pixel_limit.load(std::memory_order_relaxed);
    const bool camera_diffusion = p->camera_diffusion_active != 0;
    const bool enlarger_diffusion = p->enlarger_diffusion_active != 0 && !p->scan_film;
    int row0 = 0, col0 = 0, w = in->width, h = in->height;
    if (p->crop != 0) {
        const spk::CropResizeParams cr = build_crop_resize(p);
        spk::crop_box(in->height, in->width, cr.crop_center, cr.crop_size, &row0, &col0,
                      &h, &w);
        if (w <= 0 || h <= 0) return plan;
    }
    // Pixel pitch without a physical gate is independent of the edit crop.
    const double fmm = p->film_format_mm > 0.0f ? p->film_format_mm : 35.0;
    const int longest = std::max(in->width, in->height);
    double pixel_size_um = fmm * 1000.0 / static_cast<double>(longest);
    plan.input_width = w;
    plan.input_height = h;
    if (p->overscan_active || spk::date_imprint_wanted(*p)) {
        if (!p->film_profile || (!p->scan_film && !p->print_profile)) return plan;
        try {
            plan.edge_film = load_engine_profile(eng, p->film_profile);
            const auto scanned_lease = p->scan_film ? plan.edge_film : load_engine_profile(eng, p->print_profile);
            const spk::Profile& scanned = *scanned_lease;
            std::string error;
            if (!spk::prepare_overscan(*p, *plan.edge_film, scanned,
                                       film_reference(*plan.edge_film), w, h, pixel_size_um, plan.edge, error)) return plan;
        } catch (const std::bad_alloc&) {
            throw;
        } catch (const std::exception&) {
            return plan;  // The normal render diagnoses the profile error.
        }
        w = int(plan.edge.layout.canvas_w);
        h = int(plan.edge.layout.canvas_h);
        pixel_size_um = plan.edge.layout.px * 1000.0;
    }
    const int64_t npix = static_cast<int64_t>(w) * h;
    const bool above_limit = whole_limit > 0 &&
        (npix > whole_limit || int64_t(in->width) * in->height > whole_limit);
    const double print_lens = p->scan_film ? 0.0 :
        spk::print_lens_sigma_px(p->enlarger_lens_blur, pixel_size_um);
    // Active projected-light blur needs a float64 triplet plane plus one channel
    // scratch plane and FIR temporary plane. A nominal 4M-pixel band target
    // limits that added work (~160 MiB before overlap and other stages).
    // Disabled/identity settings retain historical planning exactly.
    const int64_t lens_budget = 4LL * 1024 * 1024;
    const int64_t min_pixels = print_lens > 0.0
        ? std::min(lens_budget, g_band_min_pixels.load(std::memory_order_relaxed))
        : g_band_min_pixels.load(std::memory_order_relaxed);
    if (npix <= min_pixels && !above_limit) return plan;
    if (camera_diffusion && (!above_limit || !valid_diffusion_family(p->camera_diffusion_family))) return plan;
    if (enlarger_diffusion && (!above_limit || !valid_diffusion_family(p->enlarger_diffusion_family))) return plan;
    int margin = band_margin_rows(p, pixel_size_um, film_back_reflects(eng, p));
    int print_margin = band_print_margin_rows(p);
    if (print_lens > 0.0) {
        // This Gaussian is sequential with negative effects and scan, not
        // another independent mixture: add its reach to both existing margins.
        const int reach = static_cast<int>(std::ceil(
            band_margin_sigmas(print_lens, kLinearLightGain) * print_lens)) + 2;
        margin += reach;
        print_margin += reach;
    }
    if (camera_diffusion) {
        // The near kernel is exact out to its half-width, and the effects after
        // it (lens blur, halation, couplers, ...) read its output that far again.
        spk::DiffusionFilterParams d;
        apply_user_diffusion_filter(d, p, /*is_camera=*/true);
        plan.camera_far_factor = spk::diffusion_far_factor(w, h);
        margin += spk::diffusion_band_near_radius(d, pixel_size_um, w, h,
                                                  plan.camera_far_factor);
    }
    if (enlarger_diffusion) {
        // Sequential with the camera filter and the film's own spatial effects,
        // so its reach adds to theirs.
        spk::DiffusionFilterParams d;
        apply_user_diffusion_filter(d, p, /*is_camera=*/false);
        plan.enlarger_far_factor = spk::diffusion_far_factor(w, h);
        const int near = spk::diffusion_band_near_radius(d, pixel_size_um, w, h,
                                                         plan.enlarger_far_factor);
        margin += near;
        print_margin += near;
    }
    plan.print_margin_rows = std::min(print_margin, margin);
    const int64_t pixel_budget = g_band_pixels.load(std::memory_order_relaxed);
    // A physical gate builds a second float64 irradiance buffer while its
    // source window is still live. Budget for both when sizing the bands.
    const int64_t lens_pixels = print_lens > 0.0
        ? std::min(pixel_budget, lens_budget) : pixel_budget;
    const int64_t band_pixels = plan.edge.layout.valid
        ? std::min(lens_pixels, kBandPixelsDefault / 2) : lens_pixels;
    int band_rows = static_cast<int>(std::min<int64_t>(band_pixels / w, h));
    int core = band_rows - 2 * margin;
    // A band must keep at least as many rows as it throws away, or the extra
    // passes cost more than banding saves.
    if (core < margin) core = margin;
    if (core < 16) core = 16;
    if (core + 2 * margin >= h) return plan;  // one band would be the frame
    if (plan.edge.params) spk::prepare_overscan_masks(plan.edge);
    plan.active = true;
    plan.core_rows = core;
    plan.margin_rows = margin;
    plan.bands = (h + core - 1) / core;
    plan.pixel_size_um = pixel_size_um;
    plan.row0 = row0;
    plan.col0 = col0;
    plan.width = w;
    plan.height = h;
    return plan;
}

// Whole-frame auto-exposure gain, metered exactly as preprocess_geometry's
// direct form meters it.
double band_auto_exposure_gain(const spk_image* in, const spk_params* p) {
    if (p->auto_exposure == 0) return 1.0;
    if (meter_is_locked(p)) {
        spk::note_applied_film_meter(p->auto_exposure_lock_ev);
        return std::pow(2.0,double(p->auto_exposure_lock_ev));
    }
    spk::AeMethod method = spk::AeMethod::kCenterWeighted;
    bool known = true;
    if (p->auto_exposure_method != nullptr) {
        known = spk::ae_method_from_string(p->auto_exposure_method, &method);
    }
    const double ev = spk::measure_auto_exposure_ev_f32(
        in->data, in->width, in->height, spk::AeColorSpace::kProPhotoRGB,
        /*apply_cctf_decoding=*/p->input_cctf_decoding != 0, method, known);
    spk::note_applied_film_meter(ev);
    return std::pow(2.0, ev);
}

// The rows [y0, y1) of the band region (the crop box, or the whole input) as an
// image of its own. Without a crop, or with one spanning the full width, the
// rows are already contiguous in the input and are used in place; otherwise
// they are copied into `scratch` (one band's worth, never the frame).
spk_image band_rows(const spk_image* in, int col0, int row0, int width, int y0, int y1,
                    std::vector<float>* scratch) {
    const size_t in_row = static_cast<size_t>(in->width) * 3;
    const size_t row = static_cast<size_t>(width) * 3;
    const float* first = in->data + static_cast<size_t>(row0 + y0) * in_row +
                         static_cast<size_t>(col0) * 3;
    if (width == in->width) {
        return spk_image{const_cast<float*>(first), width, y1 - y0, in->color_space};
    }
    scratch->resize(row * static_cast<size_t>(y1 - y0));
    for (int y = 0; y < y1 - y0; ++y) {
        std::memcpy(scratch->data() + static_cast<size_t>(y) * row,
                    first + static_cast<size_t>(y) * in_row, row * sizeof(float));
    }
    return spk_image{scratch->data(), width, y1 - y0, in->color_space};
}

// Render `in` band by band into a freshly malloc'd frame (see BandPlan).
spk_status run_banded(spk_engine* eng, const spk_image* in, const spk_params* p,
                      const BandPlan& plan, spk::FastGrainFrame& grain_frame, spk_image* out,
                      spk_cancel_check cancel, void* cancel_user_data) try {
    const int w = plan.width, h = plan.height;
    const size_t row_floats = static_cast<size_t>(w) * 3;
    // Owned until it is handed to `out`, so every exit -- including a
    // bad_alloc out of the metering or a band -- releases it.
    std::unique_ptr<float, void (*)(void*)> frame(
        static_cast<float*>(
            std::malloc(row_floats * static_cast<size_t>(h) * sizeof(float))),
        std::free);
    if (!frame) return SPK_ERR_OOM;
    // The bands render as one-shot, no-op-geometry frames: the crop is applied
    // here by choosing their rows, and the frame-derived numbers ride BandFrame.
    spk_params bp = *p;
    bp.crop = 0;
    bp.upscale_factor = 1.0f;
    BandFrame band;
    band.grain_frame = &grain_frame;
    band.frame_width = w;
    band.frame_height = h;
    band.pixel_size_um = plan.pixel_size_um;
    band.gain = band_auto_exposure_gain(in, p);  // metered on the uncropped input
    std::vector<float> scratch;
    // C05 export progress: the share of a full render the current pass runs
    // (stage_timer.h); each band render is one unit sized by its rows.
    const double full_band_rows =
        std::max(1, std::min(plan.height, plan.core_rows + 2 * plan.margin_rows));
    double unit_fraction = 1.0;
    auto render_rows = [&](int y0, int y1, FrameOutput* rgb, int* ow, int* oh) {
        band.edge = {};
        int sx = plan.col0, sy = plan.row0, sw = plan.input_width;
        int source_y0 = y0, source_y1 = y1;
        const bool shared_input = plan.edge.layout.valid &&
                                  (band.shared_log_out || band.shared_log_in);
        if (shared_input) {
            // The exposure pass meters the whole, uncropped source. Once
            // cached, no source rows are read again or copied to scratch.
            band.edge = {&plan.edge, y0, y1 - y0, 0};
        } else if (plan.edge.params && !band.boost_max_out) {
            const auto& l = plan.edge.layout;
            sx += (plan.input_width - int(l.frame_w)) / 2;
            sy += (plan.input_height - int(l.frame_h)) / 2;
            sw = int(l.frame_w);
            spk::overscan_source_rows(plan.edge, y0, y1, source_y0, source_y1);
            band.edge = {&plan.edge, y0, y1 - y0, source_y0};
        }
        // With a private exposure we read the selected columns exactly
        // once in the pre-pass, then borrow contiguous log rows. Do not
        // pack the whole cropped RGB image into the band scratch buffer.
        band.source_slice = {};
        if (!plan.edge.params && !plan.edge.layout.valid && sw < in->width &&
            (band.shared_log_out || band.shared_log_in)) {
            band.source_slice = {sx, sy + source_y0, sw, source_y1 - source_y0};
        }
        const spk_image sub = (shared_input || band.source_slice.width) ? *in
            : band_rows(in, sx, sy, sw, source_y0, source_y1, &scratch);
        band.y0 = y0;
        *ow = w;
        *oh = y1 - y0;
        return bp.scan_film
                   ? run_scan_film(eng, &sub, &bp, rgb, nullptr, nullptr, ow, oh, cancel,
                                   cancel_user_data, &band)
                   : run_print(eng, &sub, &bp, rgb, nullptr, nullptr, nullptr, ow, oh,
                               cancel, cancel_user_data, &band);
    };
    auto render = [&](int y0, int y1, FrameOutput* rgb, int* ow, int* oh) {
        const double scale = static_cast<double>(y1 - y0) / full_band_rows;
        spk::progress_begin_unit(unit_fraction * scale, scale);
        const spk_status st = render_rows(y0, y1, rgb, ow, oh);
        spk::progress_end_unit();
        return st;
    };
    // CineStill highlight headroom (filming.cpp) scales by the frame's
    // post-boost maximum, so a banded frame needs it from the same pre-pass.
    // Engaged exactly as digest_halation_params + headroom_wanted decide:
    // halation on, a known preset whose antihalation tag is "no", headroom and
    // halation amount > 0.
    bool headroom_banded = false;
    bool signed_gate = false;
    bool compact_grain = false;
    if (p->halation_active != 0 &&
        (p->halation_headroom_ev > 0.0f || (p->fast_render && plan.edge.layout.valid)) &&
        p->halation_halation_amount > 0.0f && p->film_profile) {
        try {
            const auto lease = load_engine_profile(eng, p->film_profile);
            const spk::Profile& film = *lease;
            spk::FilmingParams probe = spk::digest_filming_params(film.is_negative(), true);
            digest_user_halation_preset(probe, film, p);
            apply_user_halation(probe.halation, p);
            const bool reflected = probe.halation.active && probe.halation.back_reflection;
            // The same actual exponent is used by full/fast/resident GPU
            // and banded filming. No redundant pre-pass for disabled radius.
            headroom_banded = reflected && probe.halation.headroom_ev > 0.0;
            signed_gate = reflected && plan.edge.layout.valid;
            if (reflected && p->fast_render && p->grain_active) {
                // Keep the old layout/lifetime on the nine-plane particle
                // sampler, mixed strengths and profiles without sublayers.
                spk::digest_grain_params(probe);
                apply_user_grain(probe.grain, p);
                compact_grain = probe.grain.amount == 1.0 && probe.grain.sublayers_active &&
                    film.density_curves_layers.size() == size_t(film.n_density_pts) * 9 &&
                    spk::fast::grain_fast_supported(probe.grain, plan.pixel_size_um);
            }
        } catch (const std::bad_alloc&) {
            throw;
        } catch (const std::exception&) {
            signed_gate = headroom_banded = false;  // the band render reports the profile error
        }
    }
    // The signed CineStill PSF can throw away two rows for every one
    // retained. Share only the exposure, never the grain or glare seeds.
    // Limit extra live storage relative to the actual old band footprint,
    // cap even on hosts without a limit and respect smaller device caps.
    // The gate source dies before the packed PSF scratch becomes live.
    const int64_t frame_pixels = int64_t(w) * h;
    const int64_t input_pixels = int64_t(in->width) * in->height;
    const int64_t strip_pixels = int64_t(w) * (plan.core_rows + 2 * plan.margin_rows);
    const int64_t ceiling = g_whole_frame_pixel_limit.load(std::memory_order_relaxed);
    const int64_t shared_cap = 2 * (ceiling > 0 ? std::min<int64_t>(ceiling, 32LL << 20)
                                               : 32LL << 20);
    const bool wide_fast_print = p->fast_render && !p->scan_film &&
        !p->digital_intermediate && !p->digital_intermediate_route &&
        !p->camera_diffusion_active && !p->enlarger_diffusion_active &&
        spk::print_lens_sigma_px(p->enlarger_lens_blur, plan.pixel_size_um) == 0.0 &&
        !p->contrast_mask_active && !wide_margin_reuse_enabled() &&
        !(p->lens_blur_um > 0) && (!p->grain_active || compact_grain) &&
        plan.bands >= 4 && 2LL * plan.margin_rows >= plan.core_rows;
    // For a signed film with wide margins, a single 8912 x 2520 band
    // can require two 514 MiB double DIR planes plus GPU staging. Reuse
    // the existing windowed Fast implementation even with Vulkan present.
    // The same sampler must win for *all* bands, including a narrow retry
    // after a failed shared allocation. Keep Exact, CPU Noise, unsupported
    // grain and multi-pass film/print effects on their original routes.
    band.compact_film = wide_fast_print && compact_grain && (signed_gate || headroom_banded) &&
        (p->gpu_export == SPK_GPU_EXPORT_FAST_NOISE ||
         (p->gpu_export == SPK_GPU_EXPORT_OFF && !p->allow_gpu_scan)) && band_window_enabled();
    // With grain enabled, both the normal print and physical gate can
    // share boost, headroom and the signed halo. Preserve the original
    // band indices for the grain and glare seeds. A grain-free print
    // without a Vulkan compute backend need not redo exposure or halo
    // in every overlap. Never supersede an available device route.
    // The clean route can share only if its full-resolution source
    // also fits the single-frame ceiling. Keep the older gate/particle
    // budgets unchanged; do not speculate above a smaller device cap.
    const bool clean_cpu = wide_fast_print && headroom_banded && !p->grain_active &&
        !p->overscan_active && !plan.edge.params && !signed_gate &&
        frame_pixels <= shared_cap / 2 && band_window_enabled() &&
        ((p->gpu_export == SPK_GPU_EXPORT_OFF && !p->allow_gpu_scan) ||
         (p->gpu_export == SPK_GPU_EXPORT_FAST_NOISE && (!p->allow_gpu_scan || !spk::gpu::available())));
    // The plain crop can start at any input column. Meter on the
    // original photo; only retained pixels contribute to the two frame
    // maxima. Existing full-input and result area caps still apply.
    const bool plain_cut = w == plan.input_width && h == plan.input_height &&
        plan.col0 >= 0 && plan.col0 <= in->width - w &&
        plan.row0 >= 0 && plan.row0 <= in->height - h;
    const bool plain = (band.compact_film || clean_cpu) && headroom_banded &&
        !p->overscan_active && !plan.edge.params && !plan.edge.layout.valid &&
        !spk::date_imprint_wanted(*p) && plain_cut;
    bool shared_exposure = sizeof(size_t) >= 8 && wide_fast_print && (signed_gate || plain) &&
        (!p->crop || plain) && !p->date_stamp_active &&
        (p->halation_boost_ev == 0 || band.compact_film || (clean_cpu && plain)) &&
        std::max(frame_pixels, input_pixels) <= std::min(shared_cap, 3 * strip_pixels);
    constexpr double kExposureShare = 0.38;
    // Only compact the ordinary Fast print pass. Keep the original core
    // size for the highlight maximum pre-pass, the old margins everywhere,
    // and the existing partition for Exact, film reuse and complex geometry.
    spk::EdgePartition edges;
    bool prefix = false;
    if (p->fast_render && !p->scan_film && !p->crop && !p->overscan_active &&
        p->output_color_space == SPK_CS_SRGB && p->output_cctf_encoding &&
        !p->digital_intermediate && !p->digital_intermediate_route &&
        !p->use_enlarger_lut && !p->use_scanner_lut &&
        !plan.edge.params && !plan.edge.layout.valid && !spk::date_imprint_wanted(*p) &&
        !p->camera_diffusion_active && !p->enlarger_diffusion_active &&
        spk::print_lens_sigma_px(p->enlarger_lens_blur, plan.pixel_size_um) == 0.0 &&
        !p->contrast_mask_active && !wide_margin_reuse_enabled() &&
        (band.compact_film || !p->allow_gpu_scan || !spk::gpu::available())) {
        if (!p->grain_active)
            edges = spk::edge_partition(h, plan.core_rows, plan.margin_rows);
        else if (!shared_exposure && compact_grain && p->halation_boost_ev >= 0 && w == in->width &&
                 h == in->height && plan.row0 == 0 && plan.col0 == 0 &&
                 plan.core_rows == plan.margin_rows && 4LL * plan.core_rows <= h)
            prefix = true;
    }
    {
        // Estimated total work, in full band renders, for the export progress.
        // It mirrors the pass decisions below; a miss only bends the bar's pace.
        constexpr double kFilm = spk::kProgressFilmSide;
        const bool est_mask = !p->scan_film && p->contrast_mask_active != 0;
        const bool est_enlarger =
            !p->scan_film && p->enlarger_diffusion_active != 0 && plan.enlarger_far_factor > 0;
        const bool est_reuse =
            film_reuse_enabled() &&
            (est_mask || est_enlarger ||
             (wide_margin_reuse_enabled() && !p->scan_film && plan.margin_rows > 2 * plan.print_margin_rows + 32));
        const double core_share = std::min(1.0, plan.core_rows / full_band_rows);
        double total = 0.0;
        if (shared_exposure) {
            total += kExposureShare * h / full_band_rows;
        } else if (p->halation_boost_ev > 0.0f || headroom_banded) {
            total += 0.05 * core_share *
                     ((plan.input_height + plan.core_rows - 1) / std::max(1, plan.core_rows));
        }
        if (p->camera_diffusion_active != 0 && plan.camera_far_factor > 0)
            total += 0.12 * core_share * plan.bands;
        if (est_reuse || est_mask) total += (est_mask ? kFilm + 0.2 : kFilm) * plan.bands;
        int fin_core = plan.core_rows, fin_bands = plan.bands;
        double fin_rows = full_band_rows;
        if (est_reuse) {
            const int margin = plan.print_margin_rows;
            int core = static_cast<int>(full_band_rows) - 2 * margin;
            if (core < margin) core = margin;
            if (core < 16) core = 16;
            fin_core = core;
            fin_bands = (h + core - 1) / core;
            fin_rows = core + 2.0 * margin;
        }
        (void)fin_core;
        const double fin_scale = fin_rows / full_band_rows;
        if (est_enlarger) total += (est_reuse ? 0.2 : kFilm + 0.2) * fin_scale * fin_bands;
        if (edges.count && !est_reuse)
            total += static_cast<double>(edges.rendered_rows()) / full_band_rows;
        else
            total += (est_reuse ? 1.0 - kFilm : shared_exposure ? 1.0 - kExposureShare : 1.0)
                     * fin_scale * fin_bands;
        spk::progress_set_total(total);
    }
    if (shared_exposure) {
        // Reuse the destination before any core is committed. On allocation
        // refusal, no row has escaped: retry with the original narrow passes.
        unit_fraction = kExposureShare;
        band.shared_log_out = frame.get();
        FrameOutput unused;
        int ow = 0, oh = 0;
        const auto st = render(0, h, &unused, &ow, &oh);
        band.shared_log_out = nullptr;
        if (st == SPK_ERR_OOM) shared_exposure = false;
        else if (st != SPK_OK || ow != w || oh != h)
            return st != SPK_OK ? st : SPK_ERR_INTERNAL;
    }
    if (!shared_exposure && (p->halation_boost_ev > 0.0f || headroom_banded)) {
        unit_fraction = 0.05;
        // Highlight boost scales by the brightest pre-boost irradiance in the
        // frame, and everything before it is per pixel. So measure it on the
        // band cores first -- they partition the frame -- through the very
        // expose the bands run, then hand it to every band: byte-identical to
        // the maximum a whole-frame render takes.
        double frame_max = 0.0;
        for (int i = 0, core0 = 0; core0 < plan.input_height; ++i, core0 += plan.core_rows) {
            if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
            const int core1 = std::min(plan.input_height, core0 + plan.core_rows);
            double band_max = 0.0;
            band.index = i;
            band.boost_max_out = &band_max;
            FrameOutput unused;
            int ow = 0, oh = 0;
            const spk_status st = render(core0, core1, &unused, &ow, &oh);
            band.boost_max_out = nullptr;
            if (st != SPK_OK) return st;
            if (i == 0 || band_max > frame_max) frame_max = band_max;
        }
        g_boost_prepasses.fetch_add(1, std::memory_order_relaxed);
        // 0 would read as "derive per band"; a frame whose maximum is 0 renders
        // to zeros either way (apply_highlight_boost's max_raw == 0 branch).
        if (p->halation_boost_ev > 0.0f) band.boost_frame_max = frame_max;
        if (headroom_banded) {
            // The post-boost maximum is the boost curve at the pre-boost maximum
            // (the curve is monotonic). Evaluate it with the very function the
            // bands run, on a one-pixel image pinned to the frame maximum.
            double post[3] = {frame_max, frame_max, frame_max};
            if (p->halation_boost_ev > 0.0f) {
                spk::HalationParams hb;
                hb.boost_ev = p->halation_boost_ev;
                hb.boost_range = p->halation_boost_range;
                hb.protect_ev = p->halation_protect_ev;
                hb.boost_frame_max = frame_max;
                spk::apply_highlight_boost(post, 1, 1, hb, /*allow_gpu=*/false);
            }
            band.headroom_frame_max = std::max(post[0], std::max(post[1], post[2]));
        }
    }
    // Camera diffusion filter: the far part of its kernel needs the whole frame,
    // so pass 0 feeds every band's core rows -- after the highlight boost, with
    // the frame maximum above -- into a coarse copy of the frame, which is then
    // convolved once. The bands then filter with it (diffusion.h).
    spk::DiffusionFarField camera_far;
    if (p->camera_diffusion_active != 0 && plan.camera_far_factor > 0) {
        spk::DiffusionFilterParams d;
        apply_user_diffusion_filter(d, p, /*is_camera=*/true);
        if (spk::diffusion_far_init(d, plan.pixel_size_um, w, h, &camera_far,
                                    plan.camera_far_factor)) {
            band.camera_far = &camera_far;
            band.camera_far_accumulate = true;
            unit_fraction = 0.12;
            for (int i = 0; i < plan.bands; ++i) {
                if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
                const int core0 = i * plan.core_rows;
                const int core1 = std::min(h, core0 + plan.core_rows);
                band.index = i;
                FrameOutput unused;
                int ow = 0, oh = 0;
                const spk_status st = render(core0, core1, &unused, &ow, &oh);
                if (st != SPK_OK) return st;
            }
            band.camera_far_accumulate = false;
            spk::diffusion_far_finish(&camera_far, p->allow_gpu_scan != 0);
            g_diffusion_prepasses.fetch_add(1, std::memory_order_relaxed);
        }
    }
    // The contrast mask's grid averages the print exposure over the WHOLE frame.
    // Pass 1 renders every band (margins included, so its spatial effects are
    // what pass 2 will see) up to the print exposure and adds its core rows to
    // the frame's cell sums; the cores partition the frame and every cell's sums
    // grow in raster order, so the grid is the one a whole-frame render builds
    // from the same exposure. Print route only: scan_film has no print stage.
    spk::ContrastMaskAccum mask_accum;
    spk::ContrastMaskGrid mask_grid;
    spk::ContrastMaskParams mask_params;
    mask_params.active = p->contrast_mask_active != 0;
    mask_params.highlights = static_cast<double>(p->contrast_mask_highlights);
    mask_params.shadows = static_cast<double>(p->contrast_mask_shadows);
    mask_params.core = static_cast<double>(p->contrast_mask_core);
    mask_params.scale = static_cast<double>(p->contrast_mask_scale);
    const bool mask_pass = !p->scan_film && mask_params.engaged();
    const bool enlarger_pass =
        !p->scan_film && p->enlarger_diffusion_active != 0 && plan.enlarger_far_factor > 0;
    // Film-density reuse: with a mask or enlarger pre-pass the film side would
    // otherwise run two or three times per band. The first of those passes
    // stores each band's core film density in `frame` (frame-sized, and unused
    // until the final pass writes its output there); the later passes read it.
    // C05: the film side's spatial effects (halation, DIR couplers, grain) need a
    // margin many times the print side's (glare, scanner blur). Without reuse every
    // band reruns print_expose and scan -- over half the render -- on those wide
    // margins too (an 8192x6144 export rendered ~2.7x its rows). So whenever the
    // film margin dwarfs the print margin, store the film density once and run the
    // print side over the stored rows with only its own margin: the film rows are
    // the very ones the plain pass computes, and the print side's band edges stay
    // inside the same kBandOutputError contract the plain plan meets.
    const bool wide_film_margin = wide_margin_reuse_enabled() &&
        !p->scan_film && plan.margin_rows > 2 * plan.print_margin_rows + 32;
    const bool reuse_film =
        film_reuse_enabled() && (mask_pass || enlarger_pass || wide_film_margin);
    // Shared exposure defers output here. Film reuse saves input here.
    std::vector<float> carry;
    // Print-raw reuse: the storing pass also runs the GPU print integral on its
    // core rows and keeps that output in `frame` instead of the film density, so
    // the later passes skip the integral. It needs every band's integral on the
    // GPU; if any band's ran elsewhere, the pass is redone storing film density.
    bool print_raw_failed = false;
    // Kept to the mask/enlarger pre-passes it was built for: a plain wide-margin
    // reuse has no second print exposure to save, and a GPU miss would redo the
    // whole film side.
    const bool try_print_raw = reuse_film && (mask_pass || enlarger_pass) &&
                               p->allow_gpu_scan != 0 && print_raw_reuse_enabled();
    // The pass that renders every band with margins through the film side: the
    // film-only store pass, or the mask pass (film side + print exposure).
    auto film_side_pass = [&](bool store_print_raw) -> spk_status {
        unit_fraction = mask_pass ? spk::kProgressFilmSide + 0.2 : spk::kProgressFilmSide;
        band.print_raw_store = store_print_raw ? frame.get() : nullptr;
        band.print_raw_failed = store_print_raw ? &print_raw_failed : nullptr;
        if (mask_pass) {
            spk::contrast_mask_accum_init(&mask_accum, w, h, mask_params);
            band.mask_accum = &mask_accum;
        }
        for (int i = 0; i < plan.bands; ++i) {
            if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
            const int core0 = i * plan.core_rows;
            const int core1 = std::min(h, core0 + plan.core_rows);
            const int y0 = std::max(0, core0 - plan.margin_rows);
            const int y1 = std::min(h, core1 + plan.margin_rows);
            band.index = i;
            band.core_begin = core0 - y0;
            band.core_end = core1 - y0;
            FrameOutput unused;
            int ow = 0, oh = 0;
            const spk_status st = render(y0, y1, &unused, &ow, &oh);
            if (st != SPK_OK) return st;
        }
        band.mask_accum = nullptr;
        band.print_raw_store = nullptr;
        band.print_raw_failed = nullptr;
        return SPK_OK;
    };
    auto run_film_side_pass = [&]() -> spk_status {
        if (reuse_film) band.film_store = frame.get();
        band.film_only = reuse_film && !mask_pass;
        spk_status st = film_side_pass(try_print_raw);
        if (st == SPK_OK && try_print_raw && print_raw_failed) {
            g_print_raw_fallbacks.fetch_add(1, std::memory_order_relaxed);
            st = film_side_pass(false);
        }
        band.film_store = nullptr;
        band.film_only = false;
        if (st != SPK_OK) return st;
        band.print_raw_in = try_print_raw && !print_raw_failed;
        if (band.print_raw_in) g_print_raw_passes.fetch_add(1, std::memory_order_relaxed);
        if (reuse_film) g_film_reuse_passes.fetch_add(1, std::memory_order_relaxed);
        return SPK_OK;
    };
    if (reuse_film && !mask_pass) {
        const spk_status st = run_film_side_pass();
        if (st != SPK_OK) return st;
    }
    auto read_stored_film = [&](int y0) {
        band.film_in_top = nullptr;
        band.film_in_top_rows = 0;
        band.film_in_rest = frame.get() + static_cast<size_t>(y0) * row_floats;
    };
    if (mask_pass) {
        const spk_status st = run_film_side_pass();
        if (st != SPK_OK) return st;
        spk::contrast_mask_finish(mask_accum, mask_params, &mask_grid);
        std::vector<double>().swap(mask_accum.sum);
        std::vector<double>().swap(mask_accum.sum2);
        band.mask_grid = &mask_grid;
        g_mask_prepasses.fetch_add(1, std::memory_order_relaxed);
    }
    // Enlarger diffusion filter (print route): its far part needs the whole
    // frame's print irradiance, which depends on the film's spatial effects and
    // the contrast mask. So a pass renders every band with margins up to the
    // print exposure -- after the mask grid above -- and feeds its core rows into
    // the coarse frame; the bands then filter with it.
    // With film-density reuse the passes below read stored film rows, so their
    // bands need only the print-side margin: same band size, much bigger core,
    // fewer bands. Without reuse they rerun the film side and keep the full plan.
    int pass_core = plan.core_rows, pass_margin = plan.margin_rows, pass_bands = plan.bands;
    if (reuse_film) {
        const int band_rows = plan.core_rows + 2 * plan.margin_rows;
        pass_margin = plan.print_margin_rows;
        int core = band_rows - 2 * pass_margin;
        if (core < pass_margin) core = pass_margin;
        if (core < 16) core = 16;
        pass_core = core;
        pass_bands = (h + core - 1) / core;
        edges = {};  // A runtime switch may have enabled reuse since planning.
        prefix = false;
    } else if (edges.count) {
        pass_bands = edges.count;
    }
#ifdef __ANDROID__
    if (export_dump_enabled()) {
        dump_export_params(in, p);
        __android_log_print(ANDROID_LOG_INFO, "Spektra",
                            "bplan w=%d h=%d region=%d,%d core=%d margin=%d print_margin=%d bands=%d "
                            "px=%.3f mask=%d enlarger=%d reuse=%d pass_core=%d pass_margin=%d pass_bands=%d "
                            "edge_count=%d edge_alignment=%d prefix=%d",
                            w, h, plan.col0, plan.row0, plan.core_rows, plan.margin_rows,
                            plan.print_margin_rows, plan.bands, plan.pixel_size_um, mask_pass ? 1 : 0,
                            enlarger_pass ? 1 : 0, reuse_film ? 1 : 0, pass_core, pass_margin, pass_bands,
                            edges.count, edges.alignment, prefix ? 1 : 0);
    }
#endif
    spk::DiffusionFarField enlarger_far;
    if (enlarger_pass) {
        spk::DiffusionFilterParams d;
        apply_user_diffusion_filter(d, p, /*is_camera=*/false);
        if (spk::diffusion_far_init(d, plan.pixel_size_um, w, h, &enlarger_far,
                                    plan.enlarger_far_factor)) {
            band.enlarger_far = &enlarger_far;
            band.enlarger_far_accumulate = true;
            unit_fraction = reuse_film ? 0.2 : spk::kProgressFilmSide + 0.2;
            for (int i = 0; i < pass_bands; ++i) {
                if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
                const int core0 = i * pass_core;
                const int core1 = std::min(h, core0 + pass_core);
                const int y0 = std::max(0, core0 - pass_margin);
                const int y1 = std::min(h, core1 + pass_margin);
                band.index = i;
                band.core_begin = core0 - y0;
                band.core_end = core1 - y0;
                if (reuse_film) read_stored_film(y0);
                FrameOutput unused;
                int ow = 0, oh = 0;
                const spk_status st = render(y0, y1, &unused, &ow, &oh);
                if (st != SPK_OK) return st;
            }
            band.film_in_rest = nullptr;
            band.enlarger_far_accumulate = false;
            spk::diffusion_far_finish(&enlarger_far, p->allow_gpu_scan != 0);
            g_diffusion_prepasses.fetch_add(1, std::memory_order_relaxed);
        }
    }
    unit_fraction = reuse_film ? 1.0 - spk::kProgressFilmSide
                              : shared_exposure ? 1.0 - kExposureShare : 1.0;
    spk::FloatBuffer prefix_log;
    for (int i = 0; i < pass_bands; ++i) {
        if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
        const int core0 = edges.count ? edges.boundary(i) : i * pass_core;
        const int core1 = edges.count ? edges.boundary(i + 1) : std::min(h, core0 + pass_core);
        const int y0 = std::max(0, core0 - pass_margin);
        const int y1 = std::min(h, core1 + pass_margin);
        band.index = i;
        band.core_begin = core0 - y0;
        band.core_end = core1 - y0;
        // At the margin floor C=M the first two source windows are
        // [0,2C) and [0,3C). Bring the second band's log_raw forward by
        // one band. The first develop borrows a const prefix; the second
        // releases it at the normal last use. Never alias input or output.
        band.prefix_log = prefix && i < 2 ? &prefix_log : nullptr;
        band.prefix_rows = band.prefix_log ? 3 * pass_core : 0;
        if (shared_exposure) {
            // The preceding core has kept [y0, core0) in log exposure.
            // Develop can borrow the whole band without a second RGB copy.
            band.shared_log_in = frame.get() + size_t(y0) * row_floats;
        } else if (reuse_film) {
            // Rows above core0 were overwritten by the previous band's output;
            // they come from `carry`, saved before that write.
            const int top = core0 - y0;
            if (top > 0 && carry.size() != static_cast<size_t>(top) * row_floats) {
                return SPK_ERR_INTERNAL;
            }
            band.film_in_top = top > 0 ? carry.data() : nullptr;
            band.film_in_top_rows = top;
            band.film_in_rest = frame.get() + static_cast<size_t>(core0) * row_floats;
        }
        FrameOutput rgb;
        int ow = w, oh = y1 - y0;
        const spk_status st = render(y0, y1, &rgb, &ow, &oh);
        if (st != SPK_OK || ow != w || oh != y1 - y0 ||
            rgb.size() != row_floats * static_cast<size_t>(oh)) {
            return st != SPK_OK ? st : SPK_ERR_INTERNAL;
        }
        g_bands_rendered.fetch_add(1, std::memory_order_relaxed);
        if (shared_exposure) {
            if (!spk::commit_shared_core(frame.get(), carry, rgb.data(), row_floats, y0,
                                         core0, core1, pass_margin, i + 1 == pass_bands))
                return SPK_ERR_INTERNAL;
            continue;
        }
        if (reuse_film && i + 1 < pass_bands) {
            // Preserve the next top margin of film density.
            const int next_core0 = core1;
            const int next_y0 = std::max(0, next_core0 - pass_margin);
            if (next_y0 < core0) return SPK_ERR_INTERNAL;  // margin wider than a core
            carry.assign(frame.get() + static_cast<size_t>(next_y0) * row_floats,
                         frame.get() + static_cast<size_t>(next_core0) * row_floats);
        }
        std::memcpy(frame.get() + static_cast<size_t>(core0) * row_floats,
                    rgb.data() + static_cast<size_t>(core0 - y0) * row_floats,
                    row_floats * static_cast<size_t>(core1 - core0) * sizeof(float));
    }
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
    out->data = frame.release();
    out->width = w;
    out->height = h;
    out->color_space = static_cast<int>(p->output_color_space);
    return SPK_OK;
} catch (const std::bad_alloc&) {
    return SPK_ERR_OOM;
}

}  // namespace

extern "C" {

int spk_gpu_scan_state(void) { return spk::gpu_scan_preview_state(); }

uint64_t spk_gpu_scan_frames(void) { return spk::gpu_scan_frames_rendered(); }

int spk_gpu_print_state(void) { return spk::gpu_print_expose_state(); }

uint64_t spk_gpu_print_frames(void) { return spk::gpu_print_frames_rendered(); }
uint64_t spk_gpu_halation_frames(void) { return spk::gpu_halation_frames_rendered(); }

uint64_t spk_diffusion_fft_fallbacks(void) {
    return spk::diffusion_fft_fallbacks();
}
void spk_diffusion_reset_fft_fallbacks(void) { spk::diffusion_reset_fft_fallbacks(); }

void spk_set_big_cores(int mode) { spk::parallel_set_big_cores(mode); }

void spk_set_parallel_pool(int mode) { spk::parallel_set_pool(mode); }

int spk_parallel_pool_workers(void) { return spk::parallel_pool_workers(); }

void spk_set_parallel_chunks_per_worker(int n) { spk::parallel_set_chunks_per_worker(n); }

int spk_big_core_count(void) { return spk::parallel_big_core_count(); }

int spk_gpu_release_resources(void) { return spk::gpu::release_resources() ? 1 : 0; }
int spk_gpu_trim_idle_buffers(void) { return spk::gpu::trim_idle_buffers() ? 1 : 0; }

int spk_cpu_topology(long long* out, int n) {
    if (!out || n <= 0) return 0;
    const spk::CpuTopology t = spk::parallel_cpu_topology();
    const long long v[6] = {
        static_cast<long long>(t.cores), static_cast<long long>(t.big_cores),
        static_cast<long long>(t.max_khz), static_cast<long long>(t.sum_max_khz),
        static_cast<long long>(t.allowed_cores),static_cast<long long>(t.capacity_method)};
    const int m=std::min(n,6);
    for (int i = 0; i < m; ++i) out[i] = v[i];
    return m;
}

int spk_stage_timings(char* buf, int cap) {
    return spk::stage_timings_format(buf, cap);
}

uint64_t spk_stage_timing_render_id(void) {
    return spk::stage_timing_render_id();
}

int spk_stage_timings_json(char* buf, int cap) {
    return spk::stage_timings_json_format(buf, cap);
}

void spk_default_params(spk_params* p) {
    if (!p) return;
    const char* film = p->film_profile;
    const char* print = p->print_profile;
    std::memset(p, 0, sizeof(*p));
    p->film_profile = film;
    p->print_profile = print;
    p->enlarger_illuminant = "TH-KG3";

    // camera
    p->exposure_compensation_ev = 0.0f;
    p->auto_exposure = 1;
    // Schema default metering = "center_weighted"; NULL selects it. (The JNI
    // marshaller may later read CameraParams.auto_exposure_method; leaving it
    // NULL keeps the schema default until then.)
    p->auto_exposure_method = nullptr;
    p->lens_blur_um = 0.0f;
    p->film_format_mm = 35.0f;
    p->camera_filter_uv[0] = 0.0f; p->camera_filter_uv[1] = 410.0f; p->camera_filter_uv[2] = 8.0f;
    p->camera_filter_ir[0] = 0.0f; p->camera_filter_ir[1] = 675.0f; p->camera_filter_ir[2] = 15.0f;
    p->camera_diffusion_active = 0;
    p->camera_diffusion_family = SPK_DIFFUSION_BLACK_PRO_MIST;
    p->camera_diffusion_strength = 0.5f;
    p->camera_diffusion_spatial_scale = 1.0f;
    p->camera_diffusion_halo_warmth = 0.0f;
    p->camera_diffusion_core_intensity = 1.0f;
    p->camera_diffusion_core_size = 1.0f;
    p->camera_diffusion_halo_intensity = 1.0f;
    p->camera_diffusion_halo_size = 1.0f;
    p->camera_diffusion_bloom_intensity = 1.0f;
    p->camera_diffusion_bloom_size = 1.0f;

    // enlarger
    p->y_filter_shift = 0.0f;
    p->m_filter_shift = 0.0f;
    p->preflash_exposure = 0.0f;
    p->normalize_print_exposure = 1;
    p->print_exposure = 1.0f;
    p->print_exposure_compensation = 1;
    p->y_filter_neutral = 55.0f;
    p->m_filter_neutral = 65.0f;
    p->c_filter_neutral = 0.0f;
    p->enlarger_lens_blur = 0.0f;
    p->preflash_y_filter_shift = 0.0f;
    p->preflash_m_filter_shift = 0.0f;
    p->enlarger_diffusion_active = 0;
    p->enlarger_diffusion_family = SPK_DIFFUSION_BLACK_PRO_MIST;

    // scene latitude (opt-in; off => byte-identical)
    p->scene_latitude_active = 0;
    p->scene_latitude_highlight_knee = 1.0f;
    p->scene_latitude_highlight_room = 2.5f;
    p->scene_latitude_shadow_knee = -2.0f;
    p->scene_latitude_shadow_room = 0.0f;
    p->scene_latitude_rolloff = 2.0f;
    p->scene_latitude_max_lift = 4.0f;
    p->reserved_tail_pad0 = 0;
    p->overscan_format = "135";
    p->overscan_mode = "strip";
    p->overscan_gate = "auto";
    p->overscan_holes = "white";
    p->overscan_carrier = "none";
    p->overscan_camera_seed = 1;
    p->overscan_frame_seed = 1;
    p->overscan_fog = 1.0f;
    p->date_imprint_placement = "frame";
    p->date_imprint_style = "lcd";
    p->date_imprint_corner = "br";
    p->date_imprint_ev = 3.5f;
    p->date_imprint_size = 1.0f;
    p->date_imprint_inset_x = 3.0f;
    p->date_imprint_inset_y = 2.4f;
    p->date_stamp_text = nullptr;
    p->date_stamp_active = 0;
    p->date_stamp_corner = 0;
    p->date_stamp_height = 0.045f;
    p->date_stamp_margin = 0.05f;
    p->date_stamp_exposure_ev = 2.5f;
    p->date_stamp_color[0] = 1.0f;
    p->date_stamp_color[1] = 0.18f;
    p->date_stamp_color[2] = 0.0f;
    p->contrast_mask_active = 0;
    p->contrast_mask_highlights = 1.0f;
    p->contrast_mask_shadows = 0.5f;
    p->contrast_mask_core = 0.25f;
    p->contrast_mask_scale = 0.03f;
    p->reserved_tail_pad1 = 0;
    // Silverphase stages: no filter, tone 0 (off), grain amount 1 (the model as
    // is), CineStill headroom 0 EV (off by default so the default render stays
    // byte-identical to the pre-port engine; Silverphase ships 4, the UI raises
    // it; only a film with no anti-halation layer is affected).
    p->camera_filter = nullptr;
    p->camera_tone_highlights = 0.0f;
    p->camera_tone_shadows = 0.0f;
    p->camera_tone_whites = 0.0f;
    p->camera_tone_blacks = 0.0f;
    p->grain_amount = 1.0f;
    p->halation_headroom_ev = 0.0f;
    // Silverphase wave 2: follow the film's anti-halation tag, no Digital
    // Intermediate, no Highlight Expansion -- all strict no-ops.
    p->antihalation_mode = nullptr;
    p->digital_intermediate = 0;
    p->extended_dynamic_range = 0;
    p->digital_intermediate_route = 0;
    p->digital_intermediate_blue_compensation = 0;
    p->enlarger_diffusion_strength = 0.5f;
    p->enlarger_diffusion_spatial_scale = 1.0f;
    p->enlarger_diffusion_halo_warmth = 0.0f;
    p->enlarger_diffusion_core_intensity = 1.0f;
    p->enlarger_diffusion_core_size = 1.0f;
    p->enlarger_diffusion_halo_intensity = 1.0f;
    p->enlarger_diffusion_halo_size = 1.0f;
    p->enlarger_diffusion_bloom_intensity = 1.0f;
    p->enlarger_diffusion_bloom_size = 1.0f;

    // scanner
    p->scanner_lens_blur = 0.0f;
    p->scanner_unsharp[0] = 0.7f; p->scanner_unsharp[1] = 0.7f;
    p->scanner_white_correction = 0;
    p->scanner_black_correction = 0;
    p->scanner_white_level = 0.98f;
    p->scanner_black_level = 0.01f;

    // film rendering toggles
    p->density_curve_gamma = 1.0f;
    p->grain_active = 1;
    p->halation_active = 1;
    p->dir_couplers_active = 1;
    p->glare_active = 1;

    // grain
    p->grain_sublayers_active = 1;
    p->grain_particle_area_um2 = 0.2f;
    // Silverphase v1.2.5 core/params.hpp GrainParams (= upstream spektrafilm 8a6d8dd).
    p->grain_particle_scale[0] = 1.6f; p->grain_particle_scale[1] = 1.6f; p->grain_particle_scale[2] = 3.2f;
    p->grain_particle_scale_layers[0] = 2.0f; p->grain_particle_scale_layers[1] = 1.0f; p->grain_particle_scale_layers[2] = 0.5f;
    p->grain_density_min[0] = 0.03f; p->grain_density_min[1] = 0.03f; p->grain_density_min[2] = 0.03f;
    p->grain_uniformity[0] = 0.97f; p->grain_uniformity[1] = 0.99f; p->grain_uniformity[2] = 0.97f;
    p->grain_blur = 0.65f;
    p->grain_blur_dye_clouds_um = 1.0f;
    p->grain_micro_structure[0] = 0.2f; p->grain_micro_structure[1] = 30.0f;
    p->grain_n_sub_layers = 1;

    // halation
    p->halation_scatter_amount = 1.0f;
    p->halation_scatter_spatial_scale = 1.0f;
    p->halation_halation_amount = 1.0f;
    p->halation_halation_spatial_scale = 1.0f;
    p->halation_scatter_core_um[0] = 2.2f; p->halation_scatter_core_um[1] = 2.0f; p->halation_scatter_core_um[2] = 1.6f;
    p->halation_scatter_tail_um[0] = 9.3f; p->halation_scatter_tail_um[1] = 9.7f; p->halation_scatter_tail_um[2] = 9.1f;
    p->halation_scatter_tail_weight[0] = 0.78f; p->halation_scatter_tail_weight[1] = 0.65f; p->halation_scatter_tail_weight[2] = 0.67f;
    p->halation_boost_ev = 0.0f;
    p->halation_boost_range = 0.3f;
    p->halation_protect_ev = 4.0f;
    p->halation_strength[0] = 0.05f; p->halation_strength[1] = 0.015f; p->halation_strength[2] = 0.0f;
    p->halation_first_sigma_um[0] = 65.0f; p->halation_first_sigma_um[1] = 65.0f; p->halation_first_sigma_um[2] = 65.0f;
    p->halation_n_bounces = 3;
    p->halation_bounce_decay = 0.5f;
    p->halation_renormalize = 1;

    // DIR couplers
    p->dir_amount = 1.0f;
    p->dir_inhibition_samelayer = 1.0f;
    p->dir_inhibition_interlayer = 1.0f;
    p->dir_gamma_samelayer_rgb[0] = 0.341f; p->dir_gamma_samelayer_rgb[1] = 0.324f; p->dir_gamma_samelayer_rgb[2] = 0.273f;
    p->dir_gamma_interlayer_r_to_gb[0] = 0.355f; p->dir_gamma_interlayer_r_to_gb[1] = 0.305f;
    p->dir_gamma_interlayer_g_to_rb[0] = 0.154f; p->dir_gamma_interlayer_g_to_rb[1] = 0.358f;
    p->dir_gamma_interlayer_b_to_rg[0] = 0.171f; p->dir_gamma_interlayer_b_to_rg[1] = 0.225f;
    p->dir_diffusion_size_um = 20.0f;
    p->dir_diffusion_tail_um = 200.0f;
    p->dir_diffusion_tail_weight = 0.06f;

    // glare
    p->glare_percent = 0.03f;
    p->glare_roughness = 0.7f;
    p->glare_blur = 0.5f;
    p->print_glare_active = 1;
    p->print_glare_percent = 0.03f;
    p->print_glare_roughness = 0.7f;
    p->print_glare_blur = 0.5f;
    p->print_density_curve_gamma = 1.0f;
    // Legacy C ABI/default oracles retain their exact historical rendering.
    // New Android recipes opt into the corrected model in their explicit JSON.
    p->print_midgray_reference_model = 0;

    // s023 print density-curve morph: OFF + identity (a strict no-op default).
    p->print_morph_active = 0;
    p->print_morph_gamma_factor = 1.0f;
    p->print_morph_gamma_factor_fast = 1.0f;
    p->print_morph_gamma_factor_slow = 1.0f;
    p->print_morph_gamma_factor_red = 1.0f;
    p->print_morph_gamma_factor_green = 1.0f;
    p->print_morph_gamma_factor_blue = 1.0f;
    p->print_morph_developer_exhaustion = 0.0f;

    // io
    p->scan_film = 0;
    p->output_color_space = SPK_CS_SRGB;
    p->output_cctf_encoding = 1;
    p->input_cctf_decoding = 0;
    p->input_color_space = "ProPhoto RGB";
    p->crop = 0;
    p->crop_center[0] = 0.5f; p->crop_center[1] = 0.5f;
    p->crop_size[0] = 0.1f; p->crop_size[1] = 0.1f;
    p->upscale_factor = 1.0f;

    // settings
    p->rgb_to_raw_method = SPK_RGB2RAW_HANATOS2025;
    p->apply_hanatos_window = 1;
    p->apply_hanatos_surface = 0;
    p->spectral_gaussian_blur = 0.0f;
    p->use_enlarger_lut = 0;
    p->use_scanner_lut = 0;
    p->lut_resolution = 17;
    p->preview_max_size = 640;
    p->neutral_print_filters_from_database = 1;

    // gamut compression: both OFF by the byte-identical sentinel (output kLegacyClip=0,
    // input kOff=0) => the render/export path is bit-exact with every existing golden.
    p->output_gamut_compress = 0;
    p->input_gamut_compress = 0;

    // tone curve: OFF / identity by default (strict no-op => goldens stay bit-exact).
    p->tone_curve_active = 0;
    p->tone_curve_master_n = 0;
    p->tone_curve_rgb_n[0] = 0;
    p->tone_curve_rgb_n[1] = 0;
    p->tone_curve_rgb_n[2] = 0;

    // runtime render control: buffer memos active by default (previews and every
    // existing caller unchanged); one-shot renders opt out (see spektra.h).
    p->disable_buffer_memos = 0;
}

const char* spk_status_str(spk_status s) {
    switch (s) {
        case SPK_OK:                    return "ok";
        case SPK_ERR_BAD_ARGS:          return "bad arguments";
        case SPK_ERR_PROFILE_NOT_FOUND: return "profile not found";
        case SPK_ERR_ASSET_IO:          return "asset I/O error";
        case SPK_ERR_OOM:               return "out of memory";
        case SPK_ERR_INTERNAL:          return "internal error";
        case SPK_ERR_PROFILE_INVALID:   return "invalid profile";
        case SPK_ERR_CANCELLED:         return "cancelled";
        default:                        return "unknown";
    }
}

const char* spk_last_error_message(void) { return g_last_error_message; }

spk_status spk_engine_create(const char* asset_dir, spk_engine** out) {
    clear_last_error_message();
    if (!out) return SPK_ERR_BAD_ARGS;
    if (!asset_dir) return SPK_ERR_BAD_ARGS;  // filesystem mode requires a dir.
    auto eng = std::make_unique<spk_engine>();
    eng->asset_dir = asset_dir;
    eng->profiles_dir = join_path(eng->asset_dir, "profiles");
    *out = eng.release();
    return SPK_OK;
}

spk_status spk_engine_create_asset_manager(void* aasset_manager, spk_engine** out) {
    clear_last_error_message();
    if (!out) return SPK_ERR_BAD_ARGS;
#ifdef __ANDROID__
    if (!aasset_manager) return SPK_ERR_BAD_ARGS;
    auto eng = std::make_unique<spk_engine>();
    eng->asset_mgr = static_cast<AAssetManager*>(aasset_manager);
    // asset_base defaults to "spektra" (the bundled tree lives at assets/spektra/).
    // FS dirs (asset_dir/profiles_dir) stay empty: spk_read_asset uses the AAsset
    // path when asset_mgr is non-null.
    *out = eng.release();
    return SPK_OK;
#else
    (void)aasset_manager;
    return SPK_ERR_BAD_ARGS;  // no AAssetManager off Android (host tests use FS mode).
#endif
}

void spk_engine_destroy(spk_engine* eng) { delete eng; }

spk_status spk_engine_list_profiles(spk_engine* eng, char* buf, size_t buf_len,
                                    size_t* needed) {
    clear_last_error_message();
    if (!eng) return SPK_ERR_BAD_ARGS;
    std::string list;
#ifdef __ANDROID__
    if (eng->use_asset_mgr()) {
        std::string dir = eng->asset_base.empty()
                              ? std::string("profiles")
                              : eng->asset_base + "/profiles";
        AAssetDir* ad = AAssetManager_openDir(eng->asset_mgr, dir.c_str());
        if (!ad) return SPK_ERR_ASSET_IO;
        const char* fname;
        while ((fname = AAssetDir_getNextFileName(ad)) != nullptr) {
            std::string name = fname;
            if (ends_with(name, ".json")) {
                if (!list.empty()) list += '\n';
                list += name.substr(0, name.size() - 5);  // strip ".json"
            }
        }
        AAssetDir_close(ad);
    } else
#endif
    {
        DIR* d = opendir(eng->profiles_dir.c_str());
        if (!d) return SPK_ERR_ASSET_IO;
        struct dirent* ent;
        while ((ent = readdir(d)) != nullptr) {
            std::string name = ent->d_name;
            if (ends_with(name, ".json")) {
                if (!list.empty()) list += '\n';
                list += name.substr(0, name.size() - 5);  // strip ".json"
            }
        }
        closedir(d);
    }

    size_t req = list.size() + 1;  // include NUL
    if (needed) *needed = req;
    if (!buf) return needed ? SPK_OK : SPK_ERR_BAD_ARGS;
    if (buf_len < req) return SPK_ERR_BAD_ARGS;
    std::memcpy(buf, list.c_str(), req);
    return SPK_OK;
}

int spk_engine_tc_lut_cache_stats_json(spk_engine* eng, char* buf, int cap) {
    constexpr int kRequiredCapacity = 2048;
    if (!eng || !buf || cap < kRequiredCapacity) {
        if (buf && cap > 0) buf[0] = '\0';
        return 0;
    }
    const spk::TcLutCacheStats s = eng->tc_lut_cache.stats();
    const int written = std::snprintf(
        buf, static_cast<size_t>(cap),
        "{\"schema\":\"spk.tc_lut_cache.v1\","
        "\"memory_boundary\":\"post-build-cache-residency\","
        "\"hits\":%llu,\"misses\":%llu,\"race_hits\":%llu,"
        "\"evictions\":%llu,\"oversize_bypasses\":%llu,"
        "\"entry_limit_bypasses\":%llu,\"budget_bypasses\":%llu,"
        "\"global_budget_denials\":%llu,\"build_failures\":%llu,"
        "\"accounting_overflows\":%llu,\"classification_conflicts\":%llu,"
        "\"cache_held_bytes\":%zu,\"pinned_bytes\":%zu,"
        "\"dynamic_bytes\":%zu,\"pinned_entries\":%zu,"
        "\"dynamic_entries\":%zu,\"pinned_byte_budget\":%zu,"
        "\"dynamic_byte_budget\":%zu,\"max_pinned_entries\":%zu,"
        "\"max_dynamic_entries\":%zu}",
        static_cast<unsigned long long>(s.hits),
        static_cast<unsigned long long>(s.misses),
        static_cast<unsigned long long>(s.race_hits),
        static_cast<unsigned long long>(s.evictions),
        static_cast<unsigned long long>(s.oversize_bypasses),
        static_cast<unsigned long long>(s.entry_limit_bypasses),
        static_cast<unsigned long long>(s.budget_bypasses),
        static_cast<unsigned long long>(s.global_budget_denials),
        static_cast<unsigned long long>(s.build_failures),
        static_cast<unsigned long long>(s.accounting_overflows),
        static_cast<unsigned long long>(s.classification_conflicts),
        s.cache_held_bytes, s.pinned_bytes, s.dynamic_bytes,
        s.pinned_entries, s.dynamic_entries, s.pinned_byte_budget,
        s.dynamic_byte_budget, s.max_pinned_entries, s.max_dynamic_entries);
    if (written < 0 || written >= cap) {
        buf[0] = '\0';
        return 0;
    }
    return written;
}

void spk_set_band_render_limits(int64_t min_pixels, int64_t band_pixels) {
    g_band_min_pixels.store(min_pixels > 0 ? min_pixels : kBandMinPixelsDefault,
                            std::memory_order_relaxed);
    g_band_pixels.store(band_pixels > 0 ? band_pixels : kBandPixelsDefault,
                        std::memory_order_relaxed);
}

void spk_set_whole_frame_pixel_limit(int64_t max_pixels) {
    g_whole_frame_pixel_limit.store(max_pixels > 0 ? max_pixels : 0,
                                    std::memory_order_relaxed);
}

float spk_export_progress(uint64_t* serial) {
    if (serial) *serial = spk::export_progress_serial().load(std::memory_order_relaxed);
    return static_cast<float>(spk::export_progress_ppm().load(std::memory_order_relaxed)) * 1e-6f;
}

uint64_t spk_band_render_bands(void) {
    return g_bands_rendered.load(std::memory_order_relaxed);
}

uint64_t spk_band_boost_prepasses(void) {
    return g_boost_prepasses.load(std::memory_order_relaxed);
}

uint64_t spk_band_film_reuse_passes(void) {
    return g_film_reuse_passes.load(std::memory_order_relaxed);
}

void spk_set_band_film_reuse(int enabled) {
    g_film_reuse.store(enabled != 0 ? 1 : 0, std::memory_order_relaxed);
}

uint64_t spk_band_print_raw_passes(void) {
    return g_print_raw_passes.load(std::memory_order_relaxed);
}

uint64_t spk_band_print_raw_fallbacks(void) {
    return g_print_raw_fallbacks.load(std::memory_order_relaxed);
}

void spk_set_band_wide_margin_reuse(int enabled) {
    g_wide_margin_reuse.store(enabled != 0 ? 1 : 0, std::memory_order_relaxed);
}

void spk_set_band_print_raw_reuse(int enabled) {
    g_print_raw_reuse.store(enabled != 0 ? 1 : 0, std::memory_order_relaxed);
}

void spk_test_set_print_raw_fault_band(int band_plus_one) {
    g_print_raw_fault_band.store(band_plus_one, std::memory_order_relaxed);
}

uint64_t spk_band_mask_prepasses(void) {
    return g_mask_prepasses.load(std::memory_order_relaxed);
}

uint64_t spk_band_diffusion_prepasses(void) {
    return g_diffusion_prepasses.load(std::memory_order_relaxed);
}

spk_status spk_query_film_edge_canvas(spk_engine* eng, const spk_params* p,
                                      int32_t w, int32_t h, int32_t* ow, int32_t* oh) {
    clear_last_error_message();
    if (ow) *ow = 0;
    if (oh) *oh = 0;
    // The portable caller supplies the actual prepared scene, not a request
    // for general engine geometry or digital-intermediate route prediction.
    if (!eng || !p || !ow || !oh || w <= 0 || h <= 0 ||
        w > 20000 || h > 20000 || p->crop || p->digital_intermediate ||
        (p->upscale_factor != 0.f && p->upscale_factor != 1.f)) return SPK_ERR_BAD_ARGS;
    if (!p->overscan_active && !spk::date_imprint_wanted(*p)) {
        *ow = w; *oh = h; return SPK_OK;
    }
    if (!p->film_profile || (!p->scan_film && !p->print_profile)) return SPK_ERR_BAD_ARGS;
    try {
        const auto film = load_engine_profile(eng, p->film_profile);
        const auto scanned = p->scan_film ? film : load_engine_profile(eng, p->print_profile);
        const double fmm = p->film_format_mm > 0.f ? p->film_format_mm : 35.f;
        spk::OverscanPlan plan;
        std::string error;
        if (!spk::prepare_overscan(*p, *film, *scanned, film_reference(*film), w, h,
                fmm * 1000.0 / std::max(w,h), plan, error)) {
            set_last_error_message(error.c_str());
            return SPK_ERR_BAD_ARGS;
        }
        *ow = static_cast<int32_t>(plan.layout.canvas_w);
        *oh = static_cast<int32_t>(plan.layout.canvas_h);
        return SPK_OK;
    } catch (const std::bad_alloc&) {
        return SPK_ERR_OOM;
    } catch (const std::exception& e) {
        set_last_error_message(e.what());
        return SPK_ERR_PROFILE_INVALID;
    } catch (...) { return SPK_ERR_INTERNAL; }
}

spk_status spk_simulate(spk_engine* eng, const spk_image* in, const spk_params* p,
                        spk_image* out) {
    return spk_simulate_cancellable(eng, in, p, out, nullptr, nullptr);
}

spk_status spk_simulate_cancellable(spk_engine* eng, const spk_image* in,
                                    const spk_params* p, spk_image* out,
                                    spk_cancel_check cancel,
                                    void* cancel_user_data) {
    clear_last_error_message();
    // The C API itself cannot know whether an exact render is a user export,
    // magnifier, or another caller. JNI supplies that logical purpose through
    // an outer context; direct C callers get the neutral exact_render label.
    spk::ScopedRenderTiming timing(spk::RTK_EXACT_RENDER);
    // Validate every pointer before any deref, matching spk_simulate_preview /
    // spk_simulate_tap. `in` is read for width/height just below, so guard it
    // (and its data) here rather than relying on the run_* callees.
    if (out) *out = {};
    if (!eng || !p || !out || !valid_rgb_shape(in) || !valid_auto_meter_lock(p)) {
        return timing.finish(SPK_ERR_BAD_ARGS);
    }
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }
    // EXPERIMENTAL GPU export latch (#149 option B, #154). gpu_export routes the
    // scan stage through the GPU on export, gated by scan()'s self-check + CPU
    // fallback. Only SETS the internal latch (never clears), so a preview
    // funneling through here keeps its own allow_gpu_scan; a plain export
    // (gpu_export == 0) is byte-identical to the CPU path. tap/bake hard-zero
    // the latch, so this is the ONLY export path that can reach the GPU.
    spk_params gpu_export_params;
    if (p->gpu_export != 0 && p->allow_gpu_scan == 0) {
        gpu_export_params = *p;
        gpu_export_params.allow_gpu_scan = 1;
        p = &gpu_export_params;
    }
    // Silverphase Digital Intermediate: a route of its own (no-op unless asked).
    spk_params di_params;
    try {
        p = route_digital_intermediate(eng, p, &di_params);
    } catch (const std::bad_alloc&) {
        return timing.finish(SPK_ERR_OOM);
    }
    BandPlan band_plan;
    try {
        band_plan = plan_band_render(eng, in, p);
    } catch (const std::bad_alloc&) {
        return timing.finish(SPK_ERR_OOM);
    }
    if (band_plan.active) {
        spk::FastGrainFrame grain_frame;
        for (;;) {
            try {
                return timing.finish(run_banded(eng, in, p, band_plan, grain_frame, out,
                                                 cancel, cancel_user_data));
            } catch (const spk::RetryFastGrain&) {
                // No row has been published. A late device refusal gets
                // exactly one fresh CPU-grain render with the original plan.
                if (cancellation_requested(cancel, cancel_user_data))
                    return timing.finish(SPK_ERR_CANCELLED);
                if (grain_frame.force_cpu) return timing.finish(SPK_ERR_INTERNAL);
                grain_frame = {false, true};
                ++spk::edge_work().grain_restart;
            }
        }
    }
    const int64_t whole_limit =
        g_whole_frame_pixel_limit.load(std::memory_order_relaxed);
    const int64_t edge_pixels = int64_t(band_plan.edge.layout.canvas_w) *
                                band_plan.edge.layout.canvas_h;
    if (whole_limit > 0 &&
        std::max(int64_t(in->width) * in->height, edge_pixels) > whole_limit) {
        // Some combinations (such as engine rescale) need the whole frame, so
        // they keep a frame this size out of bands -- and a whole 50 MP render
        // was what drove a phone into lmkd. Refuse it here, typed, rather than
        // let the system kill the process partway through.
        set_last_error_message(
            "frame too large to render whole on this device with the active "
            "frame-wide effects (engine rescale)");
        return timing.finish(SPK_ERR_OOM);
    }
    FrameOutput rgb;
    spk_status st;
    int ow = in->width, oh = in->height;
    if (p->scan_film) {
        st = run_scan_film(eng, in, p, &rgb, nullptr, nullptr, &ow, &oh,
                           cancel, cancel_user_data);
    } else {
        // Print (enlarger) route: filming -> printing -> scan(print).
        st = run_print(eng, in, p, &rgb, nullptr, nullptr, nullptr, &ow, &oh,
                       cancel, cancel_user_data);
    }
    if (st != SPK_OK) return timing.finish(st);
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }
    return timing.finish(fill_out_image(out, rgb, ow, oh,
                                        static_cast<int>(p->output_color_space)));
}

spk_status spk_simulate_preview(spk_engine* eng, const spk_image* in,
                                const spk_params* p, spk_image* out) {
    return spk_simulate_preview_cancellable(eng, in, p, out, nullptr, nullptr);
}

spk_status spk_simulate_preview_cancellable(spk_engine* eng, const spk_image* in,
                                            const spk_params* p, spk_image* out,
                                            spk_cancel_check cancel,
                                            void* cancel_user_data) {
    clear_last_error_message();
    spk::ScopedRenderTiming timing(spk::RTK_PREVIEW);
    if (out) *out = {};
    if (!eng || !p || !out || !valid_rgb_shape(in) || !valid_auto_meter_lock(p)) {
        return timing.finish(SPK_ERR_BAD_ARGS);
    }
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }
    // Proxy-approximate / export-exact (docs/PERF_ROADMAP.md): the interactive preview
    // runs the approximate LUT fast-path (the scanner density->log_xyz spectral integral
    // is PCHIP-interpolated through a 3D LUT instead of evaluated per pixel; error is
    // profile/domain dependent — see runtime/stages/scanning.h). spk_simulate keeps the
    // caller's explicit setting; the app's exact-export route keeps it off. We copy the
    // caller's params and force the LUT on for the preview only.
    spk_params pp = *p;
    // Force BOTH spectral LUTs on for the interactive preview (proxy-approximate / export-exact):
    // the scanner density->log_xyz integral AND the enlarger print-expose integral are the two
    // per-pixel hotspots, so PCHIP-interpolating both through their 3D LUTs roughly halves
    // the preview render on the print route. Scanner error is profile/domain dependent;
    // the enlarger gate remains ~1e-4 vs direct. The app's exact export keeps both LUTs off,
    // and the bit-exact parity goldens do not call simulate_preview. The enlarger LUT is
    // inert on the scan_film route.
    if (pp.use_scanner_lut == 0) pp.use_scanner_lut = 1;
    if (pp.use_enlarger_lut == 0) pp.use_enlarger_lut = 1;
    if (pp.lut_resolution < 2) pp.lut_resolution = 17;
    // GPU preview fast-path latch (#146): ONLY this preview entry translates the
    // user's gpu_preview toggle into allow_gpu_scan. No in-tree caller sets the
    // INTERNAL field anywhere else, spk_simulate_tap and spk_bake_cube_lut
    // hard-zero it defensively, and the JNI marshaller starts from
    // spk_default_params' memset — spk_simulate itself cannot clamp it because
    // this preview entry funnels through it, so for direct C callers of
    // spk_simulate the field's keep-0 contract is documented, not enforced
    // (law revision #149: preview-only until option-B ships). When scan() engages the GPU it skips the scanner LUT forced on
    // above entirely (the fp32 direct integral is tighter than the LUT).
    if (pp.gpu_preview != 0) pp.allow_gpu_scan = 1;
    // The preview funnels through spk_simulate, whose gpu_export latch must NOT
    // fire here — preview GPU use is governed solely by gpu_preview above. Clear
    // gpu_export on the preview copy so the two toggles stay independent.
    pp.gpu_export = 0;
    if (pp.auto_exposure && !pp.auto_exposure_locked && pp.auto_exposure_method &&
        std::strcmp(pp.auto_exposure_method,"adaptive_matrix")==0) {
        double ev=0.0;
        const spk_status st=spk_meter_exposure_ev_cancellable(eng,in,&pp,&ev,cancel,cancel_user_data);
        if(st!=SPK_OK)return timing.finish(st);
        pp.auto_exposure_locked=1;
        pp.auto_exposure_lock_ev=static_cast<float>(ev);
    }
    p = &pp;
    int max_size = p->preview_max_size > 0 ? p->preview_max_size : 640;
    int longest = in->width > in->height ? in->width : in->height;
    if (p->crop != 0 && std::isfinite(p->crop_size[0]) && std::isfinite(p->crop_size[1])) {
        const double extent = std::max(
            std::min(double(p->crop_size[0]), double(in->width) / longest),
            std::min(double(p->crop_size[1]), double(in->height) / longest));
        if (extent > 0.0 && extent < 1.0 && max_size <= 4096) {
            // Resize the complete metering frame only enough to retain the
            // requested real crop samples; the simulation crops exactly once.
            max_size = int(std::min(4096.0, std::ceil(double(max_size) / extent)));
        }
    }
    if (longest <= max_size) {
        // Already small enough: run the full simulate on the original.
        return timing.finish(spk_simulate_cancellable(
            eng, in, p, out, cancel, cancel_user_data));
    }
    // Downscale (bilinear) to the preview target, preserving aspect ratio, then
    // simulate. Done in input (linear ProPhoto) space, before the pipeline.
    double scale = static_cast<double>(max_size) / longest;
    int dw = in->width  > 1 ? static_cast<int>(std::lround(in->width  * scale)) : 1;
    int dh = in->height > 1 ? static_cast<int>(std::lround(in->height * scale)) : 1;
    if (dw < 1) dw = 1;
    if (dh < 1) dh = 1;

    std::vector<float> small;
    downscale_bilinear(in->data, in->width, in->height, dw, dh, &small);
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }

    spk_image small_img{small.data(), dw, dh, in->color_space};
    return timing.finish(spk_simulate_cancellable(
        eng, &small_img, p, out, cancel, cancel_user_data));
}

spk_status spk_simulate_tap(spk_engine* eng, const spk_image* in,
                            const spk_params* p, const char* tap_name,
                            spk_image* out) {
    clear_last_error_message();
    spk::ScopedRenderTiming timing(spk::RTK_TAP);
    if (!out || !p || !tap_name || !in || !valid_auto_meter_lock(p)) {
        return timing.finish(SPK_ERR_BAD_ARGS);
    }

    // Debug taps feed the parity harness: hard-zero the INTERNAL GPU latch so a
    // raw C caller's allow_gpu_scan can never put GPU output into a tap
    // (#146/#149 — same defensive posture as spk_bake_cube_lut).
    spk_params tp = *p;
    tp.allow_gpu_scan = 0;
    p = &tp;
    spk_params di_params;
    try {
        p = route_digital_intermediate(eng, p, &di_params);
    } catch (const std::bad_alloc&) {
        return timing.finish(SPK_ERR_OOM);
    }

    std::string tap = tap_name;
    std::vector<float> log_raw, film_density_cmy, print_density_cmy;
    FrameOutput final_rgb;
    spk_status st;
    // Output geometry after the crop/resize preprocess (== input geometry under
    // default params); written by the run_* functions.
    int ow = in->width, oh = in->height;

    if (p->scan_film) {
        // scan_film route: only the negative taps + final RGB exist.
        if (tap == "film_log_raw") {
            st = run_scan_film(eng, in, p, nullptr, &log_raw, nullptr, &ow, &oh);
            if (st != SPK_OK) return timing.finish(st);
            return timing.finish(
                fill_out_image(out, log_raw, ow, oh, in->color_space));
        } else if (tap == "film_density_cmy") {
            st = run_scan_film(eng, in, p, nullptr, &log_raw, &film_density_cmy,
                               &ow, &oh);
            if (st != SPK_OK) return timing.finish(st);
            return timing.finish(
                fill_out_image(out, film_density_cmy, ow, oh, in->color_space));
        } else if (tap == "final_rgb") {
            st = run_scan_film(eng, in, p, &final_rgb, nullptr, nullptr, &ow, &oh);
            if (st != SPK_OK) return timing.finish(st);
            return timing.finish(fill_out_image(
                out, final_rgb, ow, oh,
                static_cast<int>(p->output_color_space)));
        }
        return timing.finish(
            SPK_ERR_BAD_ARGS);  // unknown / print-only tap on scan_film route
    }

    // Print route taps (filming -> printing -> scan).
    if (tap == "film_log_raw") {
        st = run_print(eng, in, p, nullptr, &log_raw, nullptr, nullptr, &ow, &oh);
        if (st != SPK_OK) return timing.finish(st);
        return timing.finish(fill_out_image(out, log_raw, ow, oh, in->color_space));
    } else if (tap == "film_density_cmy") {
        st = run_print(eng, in, p, nullptr, nullptr, &film_density_cmy, nullptr,
                       &ow, &oh);
        if (st != SPK_OK) return timing.finish(st);
        return timing.finish(
            fill_out_image(out, film_density_cmy, ow, oh, in->color_space));
    } else if (tap == "print_density_cmy") {
        st = run_print(eng, in, p, nullptr, nullptr, nullptr, &print_density_cmy,
                       &ow, &oh);
        if (st != SPK_OK) return timing.finish(st);
        return timing.finish(
            fill_out_image(out, print_density_cmy, ow, oh, in->color_space));
    } else if (tap == "final_rgb") {
        st = run_print(eng, in, p, &final_rgb, nullptr, nullptr, nullptr, &ow, &oh);
        if (st != SPK_OK) return timing.finish(st);
        return timing.finish(fill_out_image(
            out, final_rgb, ow, oh,
            static_cast<int>(p->output_color_space)));
    }
    return timing.finish(SPK_ERR_BAD_ARGS);  // unknown tap
}

spk_status spk_meter_exposure_ev(spk_engine* eng, const spk_image* in,
                                 const spk_params* p, double* out_ev) {
    return spk_meter_exposure_ev_cancellable(
        eng, in, p, out_ev, nullptr, nullptr);
}

spk_status spk_meter_exposure_ev_cancellable(spk_engine* eng,
                                             const spk_image* in,
                                             const spk_params* p,
                                             double* out_ev,
                                             spk_cancel_check cancel,
                                             void* cancel_user_data) try {
    clear_last_error_message();
    if (!eng || !p || !out_ev || !valid_rgb_shape(in) || !valid_auto_meter_lock(p)) return SPK_ERR_BAD_ARGS;
    if (!supported_input_color_space(p->input_color_space)) return SPK_ERR_BAD_ARGS;
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;

    // AE off => the render applies no gain, so the caller's gain is unity (0 EV).
    *out_ev = 0.0;
    if (p->auto_exposure == 0) return SPK_OK;
    if (meter_is_locked(p)) {
        *out_ev=p->auto_exposure_lock_ev;
        return SPK_OK;
    }

    // Direct editor/camera metering also owns a cancellation scope. Row
    // workers never call JNI; the owner polls and joins at the bounded
    // native dispatch boundary exactly as the render path does.
    spk::ParallelCancellationScope cancellation_scope(cancel, cancel_user_data);
    const int w = in->width, h = in->height;

    // Method resolution is character-for-character the same as preprocess_geometry's
    // (NULL => the schema default center_weighted; an unrecognised string is passed
    // through as known=false so the metering collapses to 0 EV, matching the render).
    spk::AeMethod method = spk::AeMethod::kCenterWeighted;
    const bool known = p->auto_exposure_method == nullptr
                           ? true
                           : spk::ae_method_from_string(p->auto_exposure_method,
                                                        &method);

    // Meter straight off the caller's float32 frame — byte-identical EV to
    // apply_auto_exposure on a float64 copy (float->double widening is exact;
    // see measure_auto_exposure_ev_f32), without the full-resolution float64
    // scratch this entry point used to allocate (~288 MB at 12 MP,
    // EXPORT_FASTPATH item 4). Still the same metering code the render path
    // runs, so the value cannot drift from what the render actually uses.
    const double ev = spk::measure_auto_exposure_ev_f32(
        in->data, w, h, spk::AeColorSpace::kProPhotoRGB,
        /*apply_cctf_decoding=*/p->input_cctf_decoding != 0, method, known);
    if (cancellation_requested(cancel, cancel_user_data)) return SPK_ERR_CANCELLED;
    *out_ev = ev;
    return SPK_OK;
} catch (const spk::ParallelCancelled&) {
    return SPK_ERR_CANCELLED;
} catch (const std::bad_alloc&) {
    return SPK_ERR_OOM;
} catch (...) {
    return SPK_ERR_INTERNAL;
}

spk_status spk_scene_latitude_observation(spk_engine* eng, const spk_image* in,
                                         const spk_params* p, double meter_ev, double* out_values,
                                         spk_cancel_check cancel, void* context) try {
    clear_last_error_message();
    if (!eng || !p || !out_values || !valid_rgb_shape(in) ||
        in->color_space != SPK_CS_PROPHOTO || !supported_input_color_space(p->input_color_space) || !std::isfinite(meter_ev))
        return SPK_ERR_BAD_ARGS;
    if (cancellation_requested(cancel, context)) return SPK_ERR_CANCELLED;
    const double gain = std::pow(2.0, meter_ev);
    if (!std::isfinite(gain) || !(gain > 0.0)) return SPK_ERR_BAD_ARGS;
    // Match the actual route, including DI bypass only where the negative's
    // process makes it applicable. No duplicated Kotlin policy.
    spk_params route;
    p = route_digital_intermediate(eng, p, &route);
    spk::SceneLatitudeParams sl;
    apply_user_scene_latitude(sl, p);
    spk::SceneLatitudeObservation summary;
    if (!spk::observe_scene_latitude(in->data, std::size_t(in->width) * in->height,
                                    gain, sl, &summary, cancel, context))
        return SPK_ERR_CANCELLED;
    static_assert(spk::kSceneLatitudeBins + 2 == SPK_SCENE_LATITUDE_OBSERVATION_VALUES);
    std::copy(summary.fractions.begin(), summary.fractions.end(), out_values);
    out_values[spk::kSceneLatitudeBins] = double(summary.samples);
    out_values[spk::kSceneLatitudeBins + 1] = summary.placed ? 1.0 : 0.0;
    return SPK_OK;
} catch (const std::bad_alloc&) {
    return SPK_ERR_OOM;
} catch (const std::exception& e) {
    set_last_error_message(e.what());
    return SPK_ERR_INTERNAL;
} catch (...) {
    return SPK_ERR_INTERNAL;
}

// sRGB EOTF: shaped lattice coordinate -> the linear value that coordinate stands for.
// The GPU side applies the inverse (linear -> encoded) before its lookup, so the two
// must stay exact inverses of each other.
static inline float shaper_to_linear(float e) {
    if (e <= 0.04045f) return e / 12.92f;
    return static_cast<float>(std::pow((e + 0.055f) / 1.055f, 2.4));
}

spk_status spk_bake_cube_lut(spk_engine* eng, const spk_params* p, int lut_size,
                             int32_t shaper,
                             char* out_text, size_t out_cap, size_t* needed) {
    return spk_bake_cube_lut_cancellable(
        eng, p, lut_size, shaper, out_text, out_cap, needed, nullptr, nullptr);
}

spk_status spk_bake_cube_lut_cancellable(
        spk_engine* eng, const spk_params* p, int lut_size, int32_t shaper,
        char* out_text, size_t out_cap, size_t* needed,
        spk_cancel_check cancel, void* cancel_user_data) {
    clear_last_error_message();
    spk::ScopedRenderTiming timing(spk::RTK_LUT_BAKE);
    if (needed) *needed = 0;
    if (!eng || !p) return timing.finish(SPK_ERR_BAD_ARGS);
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }

    // A replacement GPU-preview request can arrive before the previous native
    // call has observed cancellation. Serialize the work on this engine so
    // overlapping bakes cannot each allocate a lattice and warm the same LUTs.
    std::lock_guard<std::mutex> bake_lock(eng->cube_bake_mutex);
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }

    // Clamp the lattice size to a sane range. 33 is the default; below 2 a 3D LUT
    // is meaningless, and >256 explodes the bake cost (N^3 lattice points).
    int n = lut_size > 0 ? lut_size : 33;
    if (n < 2) n = 2;
    if (n > 256) n = 256;

    // --- Force spatial/stochastic effects OFF for the bake -------------------
    // A 3D LUT is a pure pointwise RGB->RGB map; any spatial or stochastic
    // effect (grain, halation + its in-emulsion scatter, camera/enlarger
    // diffusion glare, DIR-coupler spatial diffusion, scanner unsharp) cannot be
    // represented and would make the lattice irreproducible. We copy the params
    // and disable those, keeping the pointwise color science intact: spectral
    // upsampling, density curves, pointwise DIR couplers, printing, scanning,
    // and the output color-space transform. (Spatial effects are PER-EFFECT
    // gated — each runs off its own params, zero = inert — so every spatial
    // field must be zeroed here individually; halation_active alone no longer
    // masters them.)
    spk_params bp = *p;
    // GPU latch hard-zeroed (#146/#149): a baked LUT is export-grade data, so it
    // must never render through the GPU regardless of what a raw C caller put in
    // the INTERNAL allow_gpu_scan field.
    bp.allow_gpu_scan = 0;
    bp.grain_active = 0;
    bp.halation_active = 0;
    bp.glare_active = 0;
    bp.print_glare_active = 0;
    bp.camera_diffusion_active = 0;
    bp.enlarger_diffusion_active = 0;
    bp.enlarger_lens_blur = 0.0f; // spatial lens PSF cannot be baked into a colour LUT
    bp.lens_blur_um = 0.0f;
    bp.overscan_active = 0;
    bp.date_imprint_active = 0;
    bp.date_stamp_active = 0;  // positional: a LUT lattice has no frame corner
    bp.contrast_mask_active = 0;  // spatial: a lattice has no neighbourhood
    bp.dir_diffusion_size_um = 0.0f;  // DIR stays pointwise (size 0), like deactivate
    bp.scanner_lens_blur = 0.0f;
    bp.scanner_unsharp[0] = 0.0f;
    bp.scanner_unsharp[1] = 0.0f;
    // The .cube lattice is a synthetic count x 1 image; geometry transforms must
    // not touch it (a crop/rescale would corrupt the lattice -> wrong LUT).
    bp.crop = 0;
    bp.upscale_factor = 1.0f;
    // AUTO-EXPOSURE OFF — same reasoning as crop, and a correctness fix, not a
    // preference. auto_exposure defaults ON, and preprocess_geometry meters the
    // input to derive ONE global gain. Applied to the lattice it meters a
    // synthetic n^3 x 1 ramp of every RGB combination — not a photograph — and
    // bakes that meaningless gain into the LUT, which is then applied to real
    // images whose correct gain is unrelated. Because the film density curves are
    // non-linear, the resulting error is not a brightness offset: the scene lands
    // in the wrong region of the curve (the toe, where base fog lifts shadows and
    // contrast collapses), which is the underexposed/raised-blacks look reported
    // against the GPU LUT preview.
    //
    // A pointwise LUT fundamentally CANNOT carry auto-exposure: AE is a function
    // of the whole image, and the lattice is not an image. So the contract is that
    // the CALLER applies the exposure gain to its pixels BEFORE the LUT lookup;
    // this bake emits the pure pointwise transform at unity gain. See the
    // spk_bake_cube_lut docs in spektra.h.
    bp.auto_exposure = 0;

    // --- Build the identity lattice as an spk_image --------------------------
    // Lattice axes span [0,1] in the engine's linear working space (treated as
    // ProPhoto-linear by the filming expose). The image is laid out so that BLUE
    // varies fastest, then GREEN, then RED (blue-fastest / red-slowest), matching
    // the .cube data ordering emitted below. We pack the whole lattice into a
    // single image row (width = n^3, height = 1) and run it through the exact
    // same per-pixel pipeline spk_simulate uses.
    const size_t count = static_cast<size_t>(n) * n * n;
    std::vector<float> lattice(count * 3);
    const float denom = static_cast<float>(n - 1);
    // With a shaper the lattice is spaced evenly in the SHAPED domain, so the entries
    // are the linear values those shaped coordinates represent. That is what moves the
    // sampling resolution down into the shadows where the film curve actually bends.
    const bool shaped = shaper != 0;
    size_t idx = 0;
    for (int r = 0; r < n; ++r) {
        if (cancellation_requested(cancel, cancel_user_data)) {
            return timing.finish(SPK_ERR_CANCELLED);
        }
        float rv = static_cast<float>(r) / denom;
        if (shaped) rv = shaper_to_linear(rv);
        for (int g = 0; g < n; ++g) {
            float gv = static_cast<float>(g) / denom;
            if (shaped) gv = shaper_to_linear(gv);
            for (int b = 0; b < n; ++b) {
                float bv = static_cast<float>(b) / denom;
                if (shaped) bv = shaper_to_linear(bv);
                lattice[idx * 3 + 0] = rv;
                lattice[idx * 3 + 1] = gv;
                lattice[idx * 3 + 2] = bv;
                ++idx;
            }
        }
    }

    spk_image in_img{lattice.data(), static_cast<int32_t>(count), 1,
                     static_cast<int32_t>(SPK_CS_PROPHOTO)};

    // --- Run the pipeline (same route spk_simulate would take) ---------------
    FrameOutput rgb;
    spk_status st;
    // The Digital Intermediate is pointwise, so it bakes like any route.
    {
        spk_params routed;
        const spk_params* r = nullptr;
        try {
            r = route_digital_intermediate(eng, &bp, &routed);
        } catch (const std::bad_alloc&) {
            return timing.finish(SPK_ERR_OOM);
        }
        if (r != &bp) bp = *r;
    }
    if (bp.scan_film) {
        st = run_scan_film(eng, &in_img, &bp, &rgb, nullptr, nullptr,
                           nullptr, nullptr, cancel, cancel_user_data);
    } else {
        st = run_print(eng, &in_img, &bp, &rgb, nullptr, nullptr, nullptr,
                       nullptr, nullptr, cancel, cancel_user_data);
    }
    if (st != SPK_OK) return timing.finish(st);
    if (rgb.size() != count * 3) return timing.finish(SPK_ERR_INTERNAL);
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }

    // --- Emit the .cube text -------------------------------------------------
    const char* cs_name = "sRGB";
    switch (bp.output_color_space) {
        case SPK_CS_SRGB:        cs_name = "sRGB"; break;
        case SPK_CS_ADOBE_RGB:   cs_name = "Adobe RGB (1998)"; break;
        case SPK_CS_PROPHOTO:    cs_name = "ProPhoto RGB"; break;
        case SPK_CS_REC2020:     cs_name = "Rec.2020"; break;
        case SPK_CS_ACES2065_1:  cs_name = "ACES2065-1"; break;
        case SPK_CS_LINEAR_SRGB: cs_name = "linear sRGB"; break;
    }
    const char* route = bp.scan_film ? "scan negative" : "negative -> print -> scan";

    std::string out;
    out.reserve(count * 33 + 1024);
    char line[256];

    out += "# Argentroom for Android — baked film-look 3D LUT (.cube)\n";
    out += "# Film modeling powered by spektrafilm (GPLv3).\n";
    std::snprintf(line, sizeof(line), "# Film profile: %s\n",
                  p->film_profile ? p->film_profile : "(none)");
    out += line;
    if (!bp.scan_film) {
        std::snprintf(line, sizeof(line), "# Print profile: %s\n",
                      p->print_profile ? p->print_profile : "(none)");
        out += line;
    }
    std::snprintf(line, sizeof(line), "# Pipeline route: %s\n", route);
    out += line;
    out += "# INPUT domain:  linear ProPhoto RGB in [0,1] (engine working space,\n";
    out += "#                the lattice axis fed to the filming expose).\n";
    std::snprintf(line, sizeof(line),
                  "# OUTPUT domain: %s, CCTF encoding %s.\n", cs_name,
                  bp.output_cctf_encoding ? "ON" : "OFF");
    out += line;
    out += "# EXCLUDED (cannot be captured by a 3D LUT, forced OFF for bake):\n";
    out += "#   grain, halation (+ in-emulsion scatter), camera/enlarger diffusion\n";
    out += "#   glare, DIR-coupler spatial diffusion, scanner unsharp mask.\n";
    out += "# KEPT: spectral upsampling, density curves, pointwise DIR couplers,\n";
    out += "#   printing, scanning, output color-space transform.\n";
    out += "# Data order: BLUE fastest, then GREEN, then RED.\n";

    std::snprintf(line, sizeof(line), "TITLE \"Argentroom %s\"\n",
                  p->film_profile ? p->film_profile : "look");
    out += line;
    std::snprintf(line, sizeof(line), "LUT_3D_SIZE %d\n", n);
    out += line;
    out += "DOMAIN_MIN 0.0 0.0 0.0\n";
    out += "DOMAIN_MAX 1.0 1.0 1.0\n";

    for (size_t i = 0; i < count; ++i) {
        if ((i & 1023u) == 0u &&
            cancellation_requested(cancel, cancel_user_data)) {
            return timing.finish(SPK_ERR_CANCELLED);
        }
        std::snprintf(line, sizeof(line), "%.6f %.6f %.6f\n",
                      static_cast<double>(rgb[i * 3 + 0]),
                      static_cast<double>(rgb[i * 3 + 1]),
                      static_cast<double>(rgb[i * 3 + 2]));
        out += line;
    }

    const size_t req = out.size() + 1;  // include NUL terminator
    if (cancellation_requested(cancel, cancel_user_data)) {
        return timing.finish(SPK_ERR_CANCELLED);
    }
    if (needed) *needed = req;
    // A null output with `needed` is the successful sizing-query form. Keeping
    // it successful lets a JNI two-pass bake remain one successful logical
    // timing context instead of poisoning it with an expected BAD_ARGS child.
    if (!out_text) {
        return timing.finish(needed ? SPK_OK : SPK_ERR_BAD_ARGS);
    }
    if (out_cap < req) return timing.finish(SPK_ERR_BAD_ARGS);
    std::memcpy(out_text, out.c_str(), req);
    return timing.finish(SPK_OK);
}

void spk_image_free(spk_image* img) {
    if (img && img->data) {
        std::free(img->data);
        img->data = nullptr;
        img->width = 0;
        img->height = 0;
    }
}

}  // extern "C"

# Localising a bright top edge in a saved photo

This is a diagnostic, not a Qualcomm-specific fix. The input is a *public* night photograph already in this repository (`site/tungsten.webp`, an 800T illustrative print), decoded as RGB and submitted to the ordinary sRGB ingress and full native simulation. It is not a sensor-quality calibration image. No part of an owner's photo, location or EXIF is needed. No runtime settings, shaders, signing, APK or release are changed.

## Host paired export

From the pinned release's checkout, install a C++17 compiler, Vulkan headers/loader, a working Vulkan ICD (for example Mesa lavapipe), zlib headers, Python 3, NumPy and Pillow. Example on Linux:
```sh
ROOT=$PWD
D=$(mktemp -d)
C=$ROOT/engine/spektra-core/src/main/cpp
mkdir "$D/obj"
(cd "$C"; printf '%s\n' spektra.cpp gpu/*.cpp kernels/*.cpp io/*.cpp model/*.cpp profiles/*.cpp runtime/*.cpp runtime/stages/*.cpp | xargs -P4 -I{} sh -c 'g++ -std=c++17 -O3 -ffast-math -fno-finite-math-only -DNDEBUG -I. -pthread -DSPK_ENABLE_VULKAN=1 -c "$1" -o "$2/$(echo "$1" | tr / _).o"' _ {} "$D/obj")
P=lib/pngwriter/src/main/cpp; T=lib/tiffwriter/src/main/cpp
g++ -std=c++17 -O2 -I"$C" -I"$P" -I"$T" tools/quality/export_edge_probe.cpp "$P"/png_writer.cpp "$T"/tiff_writer.cpp "$D"/obj/*.o -lvulkan -lz -pthread -o "$D/edgeprobe"
SPK_NUM_THREADS=4 python3 tools/quality/export_edge_probe.py --exe "$D/edgeprobe" --out "$D/pairs"
```

The probe compares the first eight rows against a matched CPU reference and also independently decodes **the complete saved** 16-bit PNG (inflate/filters/CRC) and 16-bit TIFF (actual strip offsets). It checks full-frame native float-to-integer quantisation, RGBA opacity and deliberately padded rows with poison canaries. Near-white is RGB >=249 in all channels with all reference channels below 225; the threshold is for a conspicuous white artifact, not an exhaustive perceptual criterion. A two-pixel injection validates the counter; the per-channel maximum delta catches less visible differences. Strict all-sample finiteness is separately enforced. Processing and rotation here do not replace Android camera/EXIF testing. The tiny Android APK is not required.

On v2.0.1, GCC 14.2 / Linux x86_64 / Mesa 25.0.7 lavapipe (software Vulkan), four scene pairs were tested using Portra 400 with stochastic grain and glare disabled to permit matching:
| Output | Shape | Vulkan work counted: scan / print / halation | Max code delta, first 8 rows | Newly white pixels |
|---|---|---:|---:|---:|
| Fast, odd width | 641×479 | 0 / 0 / 1 | 1 | 0 |
| Cropped portrait, exact recipe | 512×584 | 1 / 1 / 1 | 0 | 0 |
| Fast, 135 strip | 537×495 | 0 / 0 / 1 | 1 | 0 |
| Exact recipe, 13 bands | 959×1437 | 13 / 13 / 13 | 0 | 0 |

“Exact recipe” means fast approximations were disabled; GPU permission still varies explicitly between paired legs. A nonzero backend counter is required across the suite. These are **not** results for Adreno silicon, Ultra HDR gain maps, active grain or every film/size. CPU and GPU may both share a fault; identical results are not proof of ideal imaging. Real film perforations are not errors.

## Actual Android SDR JPEG and PNG

`ExportLocationHandoffTest.finalEncodedTopRailStaysOpaqueOnOddWidthAndShortJpegBlocks` makes a known dim ramp at the top of a 513×259 image, crosses both MCU and row boundaries, runs production export grade/packing, writes via the real JPEG/PNG encoder and EXIF/publication path, then reopens the final file with Android BitmapFactory. It checks every channel of the top eight rows versus the pre-encode pixels (exact PNG / 5 codes JPEG). The resolver is a test provider; Robolectric native graphics is not a phone or proprietary vendor codec. Run via:
```sh
./gradlew :app:testDebugUnitTest --tests '*ExportLocationHandoffTest.finalEncodedTopRailStaysOpaqueOnOddWidthAndShortJpegBlocks'
```

For an affected physical device, the next discriminator is the **same** nonprivate chart/crop/recipe exported as SDR JPEG and PNG with cache bypassed and the same Fast settings, then as an 8-bit bitmap and PNG16 with the GPU permission disabled in a diagnostic build. See the [existing connected harness](../baseline/README.md) for the uncached normal export route. Inspect the decoded file itself at native size and compare the float render before packing, the pre-codec bitmap, and the final decoded top rows. If only HDR is affected, inspect its SDR base and gain map separately. Compare with and without the film edge, not by cropping away the defect. This distinguishes a renderer-specific fault from the encoder or an intentional border. A white row confined to one RAW/physical lens at ingress is a different hypothesis.

### Completed evidence and boundaries (2026-12-29)

The [native Android 15 graphics test](https://github.com/zy839971925-zyy/Argentroom/actions/runs/52512717830) at `c5398ce9e97e6ba0bf91eb15ed2585cea53b0ab3` passed. The downloaded JUnit suite contains 1 test, zero skips/failures/errors; archive SHA-256 `29267ca605278756a85979936540357e6838b10d365d7e0fdd9d0b279759058c`. Its production code tree is unchanged from the released tag. That test observes the decoded file at 513×259 for both ordinary JPEG and PNG; it does not run a Qualcomm ISP or an Adreno driver.

Run the same command with `--extended` to include the following checks: an odd 2467×1723 whole image (4,250,641 pixels; exceeds the 65,535 × 64 single-dispatch cap in scan_spectral) had zero newly-white pixels and zero maximum 8-bit code difference over its first 8 rows; GPU scan/print/halation all engaged. A separate 1025×769 neutral dark RGB(55,55,55) card was run with Velvia 100, scan-film, Fast Noise and grain enabled instead of the stock/seed-isolating configuration in the four paired cases above. As expected for stochastic processing, top-edge code values differed (maximum 8), but zero near-white pixels appeared opposite a nonwhite CPU reference. Both tests also verified native 16-bit PNG/TIFF redecoding. Khronos' synchronization validation was enabled and its layer was confirmed inserted for the four core Vulkan render pairs; no validation VUID or synchronization hazard was reported. This does **not** rule out a driver-specific issue.

Standards used for the audit: [AndroidBitmapInfo](https://developer.android.com/ndk/reference/struct/android-bitmap-info) distinguishes byte stride from pixel width. [Khronos compute readback synchronization](https://docs.vulkan.org/guide/latest/synchronization_examples.html) distinguishes ordering, visibility, and noncoherent memory invalidation. The test deliberately does not assume that all hardware allocates one tightly packed scanline.

### Without debugging tools on a Xiaomi 18 Pro / 小米 18 Pro

1. With one nonprivate photograph and unchanged recipe/size/border, save an ordinary SDR **JPEG** (not Ultra HDR) and **PNG**, then reopen both finished photos at matching zoom. If the grid is present in only one, note which one. If both show it, optionally repeat once with the film border off. Do not remove any pixels or use a screenshot as the original.
2. In 2.0.1: **设置 → 诊断与错误日志 → 设备与 GPU**. Only the **GPU (Vulkan)** line is needed for first-pass driver triage; there is no need to upload the entire log or any photograph. The line contains the Vulkan device name, vendor and product IDs, API and opaque driver version, maximum compute group invocation count and storage buffer range. That limit is not the actual group size used per pass. No assumption about the active driver's build should be made from the handset's name.
3. Xiaomi identifies the [18 Pro platform](https://www.mi.com/global/product/xiaomi-18-pro/specs/) as Snapdragon 8 Elite Gen 6 with Adreno. [Qualcomm's platform specifications](https://www.qualcomm.com/smartphones/products/8-series/snapdragon-8-elite-gen-6-mobile-platform) list Vulkan 1.4. Neither identifies a defect in that particular phone or Android driver. In the released app, choosing **精确** does *not* force CPU-only; both Fast and Exact allow GPU export. An actual backend comparison requires the separate developer probe/connected harness.


## Export breadcrumbs (next diagnostic candidate)

The camera's immediate print uses `runBatchExport`, not the editor's
single-photo native stage tracing. An idle-storage-retired message does not mean
a Vulkan stage executed. The camera/batch route now reads
`exportStageSummary(renderId)` on the exact native worker **before** dispatch
returns. The existing native record already checks both render ID and EXPORT
kind; an absent/truncated record is not an observed CPU-only route. Format,
encoder, render dimensions and requested settings are logged beside it.
Restored editor payloads are distinguished from fresh engine renders.

The export-only `export-edge` breadcrumbs record the top eight and next eight
rows at each available stage: decoded, rendered, graded, packed, resized and
sharpened photo, and final bitmap (after border). This is one scratch row and
no copies of a whole frame; reads are bounded to 16 rows and width 32768.
Each record reports sample count, near-white count, nonfinite and nonopaque
counts, and longest horizontal near-white run. These are **observations**, not
an artifact detector: intentional white film/paper borders, skies, or grain
can legitimately contribute. Float values are in engine space (decoded
scene-linear or displayed CCTF); Bitmap reads are sRGB ints by the Android
API contract. Compare same domain/recipe only. No thresholds block publishing
and no pixels, file names, URIs, digests, or coordinates are logged.

The actual JPEG/PNG writer additionally records verified staged header dimensions
and encoded byte length after successful publication, without re-decoding the
whole image or affecting signing/rendering. Those metadata are not pixel validation:
if a file shows a gap unseen in the last bitmap, compare the published JPEG/PNG
themselves using the same recipe and dimensions. There is no added decode path
or GPU blacklist.

References: [Android Bitmap](https://developer.android.com/reference/android/graphics/Bitmap#getPixels(int[],%20int,%20int,%20int,%20int,%20int,%20int)),
[Khronos CPU readback sync examples](https://docs.vulkan.org/guide/latest/synchronization_examples.html).


A process-local anonymous numeric `trace` ID links all breadcrumbs for one
export, even if the native render ID is zero (restored payload). The separate
`render` field correlates only with actual native render outcomes. Batch paths
also log monotonic per-photo setup, decode, simulate+tap, grade+frame, encode+
publish and total durations. Those timings include the diagnostic observations
that run within them; they are not phone benchmark claims.

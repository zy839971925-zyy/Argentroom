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

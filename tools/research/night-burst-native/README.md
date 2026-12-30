# Bounded native Night RAW research
This is a test-only development seam, not an enabled public camera mode. The
caller must hold a durable, exact, same-physical-sensor capture journal. The
strict ordinary-Bayer contract rejects unsupported calibration/opcodes and
non-full-active raw stores; original files survive. Do not use arbitrary files
as the native scratch contract or present a derivative as a camera original.

The fixture list contains links and SHA-256s for publicly licensed
[Google HDR+ data](https://www.hdrplusdata.org/dataset.html) (CC BY-SA), not
photo payloads. Test inputs and outputs remain outside the repository.

* Build the ordinary host-proof kernel with the project's C++17 compiler and
  strict floating-point contraction setting:
  `c++ -std=c++17 -O2 -ffp-contract=off -pthread -I lib/libraw/src/main/cpp tools/research/night-burst-native/fusion-proof.cpp lib/libraw/src/main/cpp/night_raw_fusion.cpp -o /tmp/argent-fusion-proof`.
  The same test supports ASan/UBSan.
* Build real-burst-driver with the actual pinned, patched LibRaw 0.22.2
  archive, raw_decoder.cpp and night_raw_fusion.cpp using existing host build
  options. Config contains width, height, source count, explicit reference
  index, four TIFF CFA colors, four fractional black levels, white level,
  NoiseProfile R/G/B slope and offset, followed by quoted pairs of each
  verified public DNG filename and an independent LibRaw-unpacked little
  endian native mosaic file. Verify fixtures against public-samples.json
  first. Capture order is used, including explicit reference 0-based index.
  The current proof selects the middle frame (2 and 1, respectively), not the
  dataset-provided HDR+ reference for the second scene. Run for 17 and 64 bands;
  exact Little Endian output must match.
* Compile NativeContractProof.kt with NightDngContract.kt and Kotlin/JVM 17.
  It expects the two public scene directories plus native/<scene>-64.raw
  and native/<scene>-64.log from the above runner, as well as the third
  original GainMap scene. Provide a new output directory. This verifies
  actual source metadata/digests, output-native digest/EOF, non-overwrite,
  cancellation, and unsupported GainMap refusal; reopen the resulting DNGs
  with the actual pinned LibRaw decoder and compare their raw sensor code
  arrays exactly. No hardware or proprietary OEM capability is implied.

The new code uses one common `WhiteLevel − max(BlackLevel)` normalization,
four phase offsets, actual color-dependent NoiseProfile, whole-cell motion
weights, and exact original values for any cell receiving no companion
weight. Saturation is tested per phase. Global even-CFA translation is
deliberately not optical flow. Fusion produces a clearly labeled v2 DNG
derivative and never replaces the original. Existing legacy v1 scratch
normalization is separate. Real Camera2 capture/HAL behavior, journal→worker
end-to-end Android instrumentation, and user-visible management of raw burst
groups must be verified before enabling this experimental route.

## Per-frame sensor black offsets (independent development candidate)

Android Camera2 documents [a per-frame dynamic CFA black level](https://developer.android.com/reference/android/hardware/camera2/CaptureResult#SENSOR_DYNAMIC_BLACK_LEVEL).
[AOSP's DngCreator](https://android.googlesource.com/platform/frameworks/base/+/ec0a1f2599e6b254580a0e940f47a5653f491e3c/core/jni/android_hardware_camera2_DngCreator.cpp)
writes that result into DNG fractional BlackLevel, falling back to static
characteristics only if absent. Consequently byte-identical BlackLevel is not
a valid requirement for all ordinary same-exposure bursts.

The 5 original 4032x3024 Nexus 6P DNGs in scene 0030 in the public manifest
have exposure 0.30450 ms, ISO60, constant white 1023, WB, CFA, NoiseProfile,
and all other admitted calibration. The largest per-phase BlackLevel change
from the reference is 0.0078125 native code. All five separately pass the old
validator, but the old group validator rejects them. The new native-v2
contract permits the same BlackLevel tag shape with at most one actual ADC
code of difference from the reference; it does **not** replace real offsets
with a shared rounded offset. Every actual four-phase offset is sent with
the source order. The frame's common normalization uses its own
WhiteLevel−max(BlackLevel); output uses the unchanged reference calibration.
The one-code bound is a conservative compatibility limit, not a claim about
the magnitude of all sensors' offset drift. Larger discrepancies, changed
exposure/white/WB/noise/CFA, unknown metadata and GainMap remain refused.
The archived v1 writer keeps its strict equality requirement. Ordinary
single-frame decoding and all raw originals are untouched.

Using the existing real-burst driver, use mode `frame-black` and append four
actual black levels per source (in capture order) to the otherwise unchanged
fixture config. Use 0030 reference index 0 (the official HDR+ reference).
Optional third argument `dynamic` to NativeContractProof includes that scene.
This selects a test route, not a camera capability override.

### Measured on host, fixed public files

| Source | Validated original input | 48 Bayer-cell flat-tile median spatial highpass RMS (DN): single / temporal / production | Edge-gradient ratio vs external Google result |
|---|---|---:|---:|
| Google Pixel, 0006 indoor, 4048×3036, ISO439, 16.6559 ms | both versions; five exposures | 9.828 / 4.420 / 3.818 | 1.0008 |
| Nexus 6P, 0030 flower, 4032×3024, ISO60, 0.30450 ms | candidate only; five exposures | 0.795 / 0.444 / 0.269 | 1.00122 |
| Huawei angler, 0543 sunset, 4032×3024, ISO290, 10.7241 ms | **neither version**: unknown RAW metadata | 1.971 / 0.916 / 0.515 (algorithm-only offline, common black approximation; not shipped) | 0.9942 |

The Google 2017 HDR+ merged DNGs (external reference, not ground truth) were
unpacked independently, cropped to their documented ActiveArea and
normalized by their own BlackLevel/WhiteLevel. Flat tiles were selected from
the external Gaussian-smoothed reference (8/32/32 tiles respectively, each
48×48 Bayer cells, <2 DN per-phase spatial standard deviation, <18% ADC
range and >1.5 DN per-phase mean). Spatial highpass subtracts a Gaussian
sigma1.35 and discards 3 cells at each patch edge; strongest 1% gradients
use sigma1.2. No photo content, user input or measured phone performance is
committed. Google data are CC BY-SA 4.0, Hasinoff et al., *Burst photography
for high dynamic range and low-light imaging on mobile cameras*, SIGGRAPH
Asia 2016; [dataset](https://www.hdrplusdata.org/dataset.html). The results
do not prove universal low-light quality, physical-device camera capture,
complete suppression of independently moving subjects or modern OEM support.

All 12,289,728 fixed-black codes exactly match the old implementation;
17/64 band results byte-equal for that scene and the 12,192,768 calibrated
flower codes. The candidate real flower derivative through the Kotlin JVM
file path is 24,387,288 bytes, SHA256
`9c962c3aa9585a29080d177ab18ff0d13bb1ab4747537c24eb67cfe9168bba94`;
actual LibRaw reopen code SHA256
`48bbe66b548acbf9c554309b01ed857c7a9c00e6e9458b9ff09eeffeb352e4c2`
matches every original fusion code. All 41 retained reference calibration
tag values and five exposure facts match; the original single-frame noise
profile is deliberately not written as the derivative's noise model.
All 15 input file SHA256 values remain unchanged. Actual Android device
capture and installation remain separate from host/JNI/build evidence.

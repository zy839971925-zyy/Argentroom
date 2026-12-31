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
  `c++ -std=c++17 -O2 -ffp-contract=off -pthread -I lib/libraw/src/main/cpp qa/android/proofs/android/night-burst-native/fusion-proof.cpp lib/libraw/src/main/cpp/night_raw_fusion.cpp -o /tmp/argent-fusion-proof`.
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

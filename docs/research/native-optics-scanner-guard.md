# Cumulative native shared scanner guard (CPU evidence, no release)

Parent product candidate: `f771123d3e02e056e0b4925774844f9593a3cbd7`.
This adds the exact shared engine P0 from Android research
`9eb857e8c11107a3fb4f33d270ecd0292d1b5e78`, not a different implementation:
`runtime/color_reference.cpp` blob `2c28e9e7bc2069df738a17fc84cec43f7824bfaf`,
header blob `8f7c86bbf66f26a0191f4cfb11e01c20a49b9f4b`.
The unchanged upstream CPU probe blob is `3f9c09fac385f83c7e35749130775bd8092f07a6`.

A valid affine scanner level adjustment may not contain 18.4% midgray.
Keep the user's legitimate high-key, low-key, equal or reversed scan map.
Only skip the impossible/nonfinite inverse exposure anchor; do not
alter the physical developed density, force endpoints apart, silently
recolor the input, or discard the valid scanner map. Valid attainable
historic exposure anchoring remains bit-identical. The print-midgray
revision and enlarger PSF from the parent remain independent.

The Swift and ArkTS products currently do not expose scanner black/white
correction controls. This update protects the shared engine, and does
not claim a new native UI feature. No RAW decoder, manifest schema,
native bridge option tail, Android JNI/Kotlin, product version or
signing is changed in this step. The original native Apple candidate
and its sole alternate capacity workflow remain frozen. This branch
does not trigger another Apple workflow. Existing f771 OpenHarmony HAP
and Apple testing status do not count as this new branch's rebuilt
native packages; build again when integrating into a release candidate.

## Local verified evidence

Executed the original upstream `probe.cpp` separately against the
actual previous native shared library and the actual incrementally
rebuilt native combined library, using identical stock assets and the
native `-O3 -ffast-math -fno-finite-math-only` core configuration.
The probe itself is compiled with `-O2 -fno-fast-math -ffp-contract=off`;
define `LEGACY_PROBE` only for the historical reference.

- 77 reachable historical frames, before/after byte-identical, SHA-256
  `eb95a27a587560bc533e5b28526f714f8e36a11bf5f6133c8ee47077db5f4572`.
- 21 impossible exposure-anchor tests on Portra 400, CineStill 800T
  and HP5+; physical print-density taps byte-identical while actual
  correct scanner level response remains.
- Six Fast/Exact cases max difference 0.000187009573; 13 real forced
  output bands max absolute difference 0.
- Actual reversal/negative direct scans, active invalid/nonfinite
  fallback, inactive nonfinite field independence, intentional inverted
  output endpoints, boundary reachability and preview-cache hits /
  extreme transitions / valid restoration all passed.
- No new GPU dispatch or physical phone performance measurement is
  claimed; the original Android scanner branch independently validated
  its CPU, Vulkan and Android behavior.

Reproduce by linking the upstream `tools/research/scanner_midgray_guard/probe.cpp`
against the two native `libargentroom_portable.a` builds (with RAW OFF for this
synthetic optical proof). Run before with `LEGACY_PROBE`, after without,
each with the identical canonical `engine/spektra-core/src/main/assets/spektra`
directory and an output float file. Compare files with `cmp`. Keep model
integration and actual SDK tests separate.

As a final orthogonality check, re-linked the existing native
`ar_native_optical_revisions_test` against this cumulative library:
the old Fast/Exact 1,474,560-byte baseline comparisons, new neutral model,
mapped direct core equality, explicit PSF (683,440 / 683,437 changed byte
codes), unequal-gamma reference (522,735 / 519,429), combined effect,
inactive route and cache restorations all retained the parent's exact
results. No unrelated UI/Android/Apple suite was repeated.

# Native optical revisions (engineering candidate, not a release)

This branch is deliberately based on the native studio candidate
`f4c1e8f0b5f9dbd2e99892db6a7e80c2e0478da1`. The shared optical
core has the physical PSF and print-midgray fixes from respectively
`0d7120c30c2efadd1982753b35c97ea9e2632511` and
`09f1095d709b0d65a74f09894c181b0a69d0c9ea`.
Both changes share the same optical source baseline. The new bridge applies
their real C++ calculations, not a parallel implementation or rendered preset.

**Do not publish an Android build from this research branch.** Its shared
core is updated for native clients, but Android's complete JNI/Kotlin model
migration from both independent research branches is not included here.
The two full Android changes are required when integrating the shared core
into Android product history. This is an ordinary native change with one
parent, not a merge commit pretending to include those Android changes.

## State and compatibility

- Old native saved recipe with no optics fields decodes to lens model 0,
  print-midgray model 0, neutral gamma. A genuinely fresh native recipe uses
  model 1 for both revisions, with zero radius and unity gamma.
- Android `enlarger.lensBlurModelVersion`, `enlarger.lensBlur`,
  `print.midgrayReferenceModelVersion`,
  `experimental.filmGammaFactor` and `experimental.printGammaFactor`
  map to the identical portable render parameters on Swift and ArkTS.
- The stored unversioned lens radius is retained intact and inactive.
  Enabling the physical model is explicit; only an active radius is bounded
  to 0–20 µm equivalent at the negative plane. Gamma 0.05–3; 1 neutral.
- Physical print controls are exposed only in the actual paper-print route.
  The film density gamma is also a true film-stage control on scan and DI.
  Direct scan and DI retain dormant print values without applying them.
- Incompatible/fractional/unknown revision values are a partial native
  preview, never a claimed matching derivation. The original manifest and
  source identity remain intact; original package copy is still available.
- The C ABI grows additive tails. Recompile all native consumers with the
  same headers and engine. Old persisted documents, not arbitrary already
  compiled binary clients, are the backwards-compatibility contract.
- Reverse transfer keeps untouched JSON tokens, including inactive optical
  values, and only writes explicit changed controls. The original stays
  independent of any derivative. Old native clients with unrepresented
  active/new controls are rejected instead of back-writing assumed defaults.

## Reproducible proof

Linux chart/independent engine proof:
`platform/common/tests/native_optical_revisions_test.cpp`, CMake target
`ar_native_optical_revisions_test`. Its historical two-image oracle is
compiled with `AR_OPTICS_BASELINE` against the earlier actual native headers
and library; each image contains 960×384×4 output bytes. Run the new test
with the canonical asset directory, a directory containing the old
`legacy-fast.rgba` and `legacy-exact.rgba`, and the genuine historical
`android-standard-materials-manifest.json`.

The file/package layer is independently checked by
`verify_native_optical_projects.py` with the previously reconstructed,
hash-pinned standard Android CC0 iPhone XS package. It uses the actual
writer, verifies each entire envelope and original source against its
SHA-256, checks unchanged tokens, and refuses old/unknown model derivations.
No fixture is added to the production repository.

Apple: the single targeted `native-optical-revisions-apple.yml` performs an
unsigned based-on-commit simulator build and focused native recipe tests,
using the already tracked actual manifest JSON; no new external image
download or repeated unrelated UI suite. Its result is separate from the
earlier iPhone/iPad studio and Files/ShareSheet evidence.

Harmony: the public OpenHarmony compatibility probe is API 26 beta with
minimum API 12 and phone/tablet device types. It is NOT a signed official
Huawei HarmonyOS NEXT installable. No credentials or physical hardware
test are implied.

Verified independently on a Linux host using the retained exact package
(parent SHA-256 `b127ea35d3cf135cb046c83688b69d9627f9fe1b047963ac16de789f4abf08c6`):
the revised optical package SHA-256 is
`35f60bb0e22ba160a2d89bf48e476ba107db0bb8ac966d23cc0c2cbab413026e`,
the EV-only subsequent derivative is
`5ab5a815dd55e64140fb7945debb1d344eacfddc084aba5b6882d9a0daa60a38`.
Both retain all 10,290,665 original DNG bytes, SHA-256
`50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6`.
All four actual package checks passed (two derivatives, rejected
unrepresented old client and rejected unknown model).

The actual 960×384 linear-chart test also passed on the Linux host:
old neutral Fast SHA-256
`b3b4d789470ca5ee2fe51b9a8b33c3d41c2144737edf8ca17bef354a1fb452d0`,
old Exact
`c0d26cbc29c51265d713b2999194f5cd49c8f8cd6132591c4db2a45bd75e0a06`.
Both new historic routes match all 1,474,560 bytes; new neutral model 1
also matches. Active PSF changed 683,440 Fast / 683,437 Exact byte codes;
corrected unequal-gamma reference changed 522,735 Fast / 519,429 Exact.
The native bridge fully matched a separate direct core invocation,
including simultaneous PSF and midgray. Toggle restoration/cache identity,
direct/DI dormancy, and the shared film gamma all passed. These byte counts
are a deterministic mathematical witness, not a camera image quality or
mobile performance measurement.

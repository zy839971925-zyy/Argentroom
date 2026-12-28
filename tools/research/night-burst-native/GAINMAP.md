# Independent Night RAW v3 GainMap research

This branch does **not** enable GainMap for the product camera or the default
Bayer decoder. A gain-aware fusion mode is distinct from the older strict
v2, and Android JNI/product activation is intentionally not part of this
checkpoint. All older no-opcode arithmetic and derivative bytes remain
unchanged. Only a known, full-active, ordinary Bayer layout with four
non-overlapping DNG 1.3 GainMap opcodes, flags zero, one phase per opcode,
bounded grid and identical geometry across sources, is studied. Unknown
other opcodes, mixed metadata, grouped sensors and unsupported areas fail
closed. The original frozen group and original DNG bytes are always separate.

## Radiometry

The DNG specification 1.7.1, Chapter 7, GainMap opcode 9 specifies precise
area, plane, pitch, normalized map origin/spacing, edge replication and
bilinear interpolation. The independent code uses these public concepts,
not copied Adobe SDK implementation. For each native phase c:

    scale = WhiteLevel - max(BlackLevel)
    r = (referenceCode - BlackLevel[c]) / scale
    s = (sourceCode - BlackLevel[c]) / scale
    k = gain_source(q,c) / gain_reference(p,c)
    z = s * k
    varianceResidual = NoiseProfile(r,c) + k*k*NoiseProfile(s,c)

Alignment looks at corrected green scene samples. Each whole CFA cell
gets one motion/clip weight. Both original ADC clipping and Stage2
gain multiplication clipping are tested, with a conservative neighborhood
guard. The actual fused ADC code remains in the unbaked reference domain;
the output preserves the unchanged reference OpcodeList2. No original
NoiseProfile/digests/UID are invented for this new derivative. The C++
implementation is bounded by separable axis tables, not a full gain
image per input. Unknown files are not generalized from one scene.

## Recorded host evidence

The 13 public [Google HDR+](https://www.hdrplusdata.org/dataset.html) DNGs
in public-samples.json are CC BY-SA, hash pinned. No image payloads are in
this repository. Real five-frame gain-mapped ISO826 scene
0127_20161018_111029_303 has 4048 × 3036 native codes and the actual
shift cells (-1,1),(-1,1),(0,0),(0,1),(1,-1).

* Independent SciPy/NumPy reference formula: all 12,289,728 native codes
  exact, 3,029,964 / 3,072,432 cells fused; 9,218 clipped reference cells
  and every reference-only cell unchanged; zero newly Stage2-clipped codes.
* The new fusion translation unit also compiled with Android NDK r28c
  clang 19 for aarch64-linux-android26; ELF64 AArch64 object SHA256
  8d90b6f6cfb8e51491d16bb6ac762a9d6f6e340b63015cbee87dd08285bad94f.
  This is a target compilation, not a phone execution or linked APK.
* Actual native pinned LibRaw decode of five inputs + fusion: 6.15 s (64
  rows, ~35.1 MiB RSS) or 7.85 s (17 rows, ~35.2 MiB RSS) on this x86
  Linux host. Exact output SHA256 at both band sizes:
  e2acc4245d265df22b53f264433ca3f8b9031eeb9c62a4ce1e893c751fe76e09.
  Two older no-gain scenes and their v2 output DNGs are byte-identical.
* New v3 derivative 24,585,136 B, SHA256
  06b55b8ce8b2c471fbc05b68046245f2f0962cb5bf77bb66ca703c149cc7520b.
  Full native LibRaw and an independent Adobe DNG SDK both reopened its
  exact sensor bytes; the reference 3,908-byte OpcodeList2 SHA256 remains
  751f4648d02f71aef22187af937966d5d0e15c56317eecabd30873a87f2cdddf.
  Adobe actual Stage2 agreed with the independent single-application formula
  within two 16-bit codes, with zero beyond two.
* Real gain scene flat-patch estimate (not absolute SNR): raw -6.87 dB,
  independent corrected Stage2 -6.67 dB. Stage2 relative mean variation
  median 1.16% / p95 11.63%, especially near black. Known synthetic
  motion/phase/shift/highlight proof, 3,908 exact truncations and 3,000
  bounded mutations, actual ASan/UBSan passed (LeakSanitizer unavailable).
* Actual product default LibRaw decode returned **3020 × 4032** portrait,
  not raw-store dimensions. The no-fusion exact-reference serialization
  control was equal over 36,529,920 FP32 ProPhoto values (146,119,680 B).
  Correctly parameterized 1024 × 768 centre crop (998,1632), two real film
  stocks × grain on/off, all four control outputs exactly matched the
  original. Truly fused output can differ from original dark color due
  to real denoising and nonlinear demosaic/film development; no universal
  color-accuracy claim is made. In the real centre 196,462 static-like
  cells, the corrected-ensemble RMS was .006623 for one original,
  .000508 for gain-aware fusion, .000507 for the intentionally gainless
  research control. Actual ProPhoto difference between gain-aware and
  gainless fusion RMS .000155, versus original-to-fusion .00960.
  Neither synthetic nor public-scene proof is a physical phone test.

## Reproduce

Use the official source hash and patch chain as in
lib/libraw/src/test/host/README.md. A normal host build provides
libsfraw_host_libraw.a and the pinned libjpeg-turbo static archive.
Build unpack-direct.cpp against those (C++17, -DLIBRAW_NODLL,
-I <patched LibRaw source>, -lz -pthread), independently unpack each
hash-pinned DNG to the same name with .raw extension, then run
`python gainmap_fixture.py <fixture directory> <evidence directory> public-samples.json`.
The directory must contain each scene subdirectory and the exact public DNG
and independently unpacked .raw files. Python requires NumPy and SciPy.

Build gainmap-driver.cpp with raw_decoder.cpp, night_raw_fusion.cpp,
libsfraw_host_libraw.a and pinned libjpeg-turbo; C++17 -O2
-ffp-contract=off, -DLIBRAW_NODLL and the actual include paths.
Call it with prepared <scene>.txt, output <scene>-64.raw, 64, normal;
save stdout as <scene>-64.log. Compare 17-row output with 64-row output.
Run gainmap-native-oracle.py with fixture and evidence roots. Build
gainmap-proof.cpp with night_raw_fusion.cpp and also the ASan/UBSan flags.
For strict legacy proof, compile NativeContractProof.kt with
NightDngContract.kt/NightGainMap.kt. Compile GainNativeContractProof.kt
with both production metadata contract files to write the actual v3
derivative in a new, empty output destination. Kotlin/JVM 17 is sufficient.
GainReferenceControl.kt and gainmap-linear-decode.cpp are separate
explicit reference-container controls. gainmap-film-proof.cpp takes
actual decoded width and height and the compiled shared engine, never
guesses source aspect/dimensions. Test-only controls are not capture output.

Remaining gates: actual on-device sensor metadata/optics, explicit shutter
workflow and a group UI comparing single-frame and merged prints, normal
platform presentation, thermal/energy and broader scene coverage. Do not
market this as an automatically corrected/calibrated modern phone.

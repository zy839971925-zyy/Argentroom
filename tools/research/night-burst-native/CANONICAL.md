# Isolated DNG canonical calibration study

The ordinary camera and the strict experimental night capture keep the
existing product policy. These optional research parser/writer calls are not
used by the application, do not activate GainMap or any extra capture mode,
and do not assert on-device modern night fusion.

The public Android 15 [DngCreator](https://android.googlesource.com/platform/frameworks/base/+/android-15.0.0_r1/core/jni/android_hardware_camera2_DngCreator.cpp)
and [DngUtils](https://android.googlesource.com/platform/frameworks/av/+/android-15.0.0_r1/media/img_utils/src/DngUtils.cpp)
actually emit four separately pitched GainMap opcodes (optional flag 1),
and potentially bad-pixel and post-demosaic lens correction opcodes.
Source file SHA256s at that tag:
390089c3ad58512f1ce1f90e1be639950a7cb5592ba7868df0a2cc2b55e39a85
and ba28c74f1e07e3168d9afc31fe85c30f57b8d891527653cf3f959b24e80a9ef9.

- Accept the canonical reduced RGB preview + unique full native Bayer
  SubIFD only in the new research policy. Check both actual storage ranges,
  no recursion or ambiguous metadata, compare all shared calibration tags
  byte-for-byte. The derivative has a single native raw IFD, no preview,
  GPS, source identity digest or invented exposure.
- Scalar actual BlackLevel/NoiseProfile work by exact standard expansion for
  computation (1×1 black and one shared variance function). Preserve the
  original black representation; do not advertise the original noise
  profile on a fused derivative. Full ActiveArea only, not arbitrary margins.
- Preserve a known one-plane radial WarpRectilinear or one radial
  FixVignetteRadial in OpcodeList3 byte-for-byte. Full-domain Bernstein
  bounds with a numerical margin prove positive/bounded radial derivative
  or vignette gain, rather than use a few sample radii. The Bayer kernel
  itself does not apply stage-3 geometry.
- Four-phase GainMap accepts mandatory and specified optional flag, grids
  with one or more points along either axis; preserve reference-domain
  unbaked samples and exact original optical metadata. The flags and grid
  identity must agree across the burst. BadPixelList, multi-opcode unknown
  transforms, tangential or multi-plane warp, arbitrary ActiveArea,
  compression variants, other camera metadata and unknown flags still
  fail closed.
- Derivative algorithm 4 is independent research; the original algorithm
  2 and 3 output files remain byte-identical. The explicit single-original
  control below does not invent a burst or pretend to merge anything.

## Exact genuine public data

Two CC0 files from the [raw.pixls.us](https://raw.pixls.us/) dataset
(download only these hash-pinned originals, no image payload in the repo):

* [Google Pixel 6 Pro](https://raw.pixls.us/getfile.php/5961/nice/Google%20-%20Pixel%206%20Pro%20-%2016bit%20%284:3%29.dng),
  SHA256 3a859e917a91698a3e15ce3b3721a48a1fb1296873e0697d3bf7c2793297200d.
  Stored 4080×3072, actual default processed 4064×3056. 19,572 B four
  30×40 maps and 88 B single WarpRectilinear. Original DNG reference
  control SHA256 ed7f33976e92d948af959374ac37dbd8d4e87c0350d2614329c85e83530ab855.
* [Apple iPhone XS](https://raw.pixls.us/getfile.php/3372/nice/Apple%20-%20iPhone%20XS%20-%2016bit%20%284%3A3%29.dng),
  SHA256 50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6.
  Stored and default processed 4032×3024. Real scalar BlackLevel 528
  and shared noise model; 76-byte FixVignetteRadial. Reference control
  SHA256 1233c611014228d24e2735085c4009671e5b42680a0d93aadcf51037ba9b2b2b.

On Linux x86_64 both original and control decoded with the actual
production native mosaic entry and independent direct LibRaw, four
outputs matching all 98,906,112 raw-store bytes. The actual complete
product default scene-linear ProPhoto result is exact over 73,837,056
FP32 values. Per-image FP32 SHA256s:
1ff1b80d65160379e01f48ebdc300e2e57bf9384cf344144acf526528e2b3bb3
and 36ac8f1356ef06b2deb375c8d85f149006abd5dcd7619f4972935e48c40d816b.

An independently built Adobe DNG SDK rendering path (1.7.1,
external SDK and its license, not included here) decoded Stage
1, Stage 2 and Stage 3 with the actual optical opcodes. All six original
vs reference control comparisons byte-identical, 247,265,280 B.
Stage 3 SHA256s:
471460e5243839df756377b797ca7784eecbccb0ba9031f8f11bf2b42f086e6e
and 48bfcc977a607c9d2e6edc0500c2a2d02cffd6f627f414e7297d09b7647abe38.

Both public source hashes are unchanged. Kotlin refused 164 optical
payload truncations, unknown/folding/NaN/tangential/centre cases, 11
mutated actual source containers. C++ ASan/UBSan (LeakSanitizer unavailable)
passed the existing motion/highlight/static parity, 3,908 gain truncations,
3,000 bounded gain mutations, optional-flag full fusion equality,
1×1/1×7/5×1 grid cases, memory and missing-map rejection. Android NDK
r28c built ELF64 AArch64 translation-unit SHA256
ff7aac9156448ec7a4c92da92da1a0795feb309693b2718e36ae927ade9730f3.

These are actual reference controls, not newly captured Pixel/iPhone
bursts. They do not establish motion/low-light/color fidelity of a
modern-device fused photograph or prove a phone camera accepts the app's
session. The existing actual five-input public night study and its
limitations remain separate. No activation pending suitable real burst
evidence and device validation.

## Reproduce

Use the pinned project LibRaw and libjpeg-turbo as in GAINMAP.md. Compile
canonical-unpack-full.cpp against the actual static LibRaw (C++17
-DLIBRAW_NODLL, -lz, -pthread); output the complete raw-store uint16 bytes
for pixel6pro.dng and iphone_xs.dng as pixel6pro.raw and iphone_xs.raw in
a new evidence directory. Use the original untouched DNG paths.

Compile the three production Kotlin contract files NightDngContract.kt,
NightGainMap.kt, NightStage3Optics.kt and CanonicalReferenceProof.kt,
NativeContractProof.kt, GainNativeContractProof.kt, CanonicalParserProof.kt
with Kotlin/JVM17. Run CanonicalReferenceProofKt and CanonicalParserProofKt
with the fixture directory and the evidence directory. The former
creates separate no-fusion reference controls and refuses overwrite.
The latter creates and removes only controlled mutated test copies.

Compile canonical-native.cpp with raw_decoder.cpp and the real pinned
LibRaw/jpeg archives; arguments DNG, native code file, stored width,
height, CFA (1201 or 0112), report label, terminator (-). Confirm both
source and derivative match the same independently unpacked code file.
Use gainmap-linear-decode.cpp for actual default product full FP32
decode and byte compare. Run the existing v2/v3 proof on the supplied
public fixture manifests in fresh output directories.

Obtain the Adobe DNG SDK 1.7.1 according to its own license; build the
SDK library including lossless JPEG and standard opcodes, link the
independent canonical-adobe-stage.cpp adapter. Its arguments are actual
DNG path and fresh evidence prefix. Compare the three stage files
between original and reference control. The recorded host SDK used
XMP/VC5/JPEG support disabled, and the existing test-only SDK build
guarded two XMP-only blocks in unused JPEG XL code; Stage 1/2/3
decoding and optical opcode implementation were unchanged.
The SDK itself is not part of
the application, not copied into this repository and not required to
build Argentroom.

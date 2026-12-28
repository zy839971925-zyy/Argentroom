# Three additional real calibrated HDR+ burst regressions (research only)

Source: public Google HDR+ dataset, https://www.hdrplusdata.org/dataset.html,
CC BY-SA. The specific official GCS object URLs, original object size,
published MD5 and independently calculated SHA256 are in
additional-public-samples.json. No photographic payload is checked in.
These are three separate Google Pixel XL scenes, three actual consecutive
DNGs each, from the 20171106 curated subset: architecture/sky (ISO50),
sunset/building (ISO354), and vertically oriented cathedral (ISO50).
They are NOT newly captured modern-device samples.

## Identity is not calibration

All nine original sources verified, but the initial canonical validator
rejected each group: the only different retained tag was the optional
per-image 50781 RawDataUniqueID. Adobe DNG SDK 1.7.1 source
(dng_shared.cpp, tcRawDataUniqueID; dng_negative.cpp,
FindRawDataUniqueID/RecomputeRawDataUniqueID; dng_image_writer.cpp)
requires BYTE[16]; it identifies the raw data, not a camera calibration.
The recompute routine explicitly supports replacing an ID after modifying
the RAW/opcodes. See Adobe's Digital Negative specification/SDK:
https://www.adobe.com/support/downloads/dng/dng_sdk.html

The canonical research writer now validates the tag if present but does
not compare or inherit it. The new RAW has no optional misleading source
ID. Full original SHA256, reference index, all calibration/exposure and
optics equality checks, exact reference GainMap, source files and strict
default policy remain. A malformed length of 15 is deliberately rejected.
A real positive changed AsShotNeutral remains rejected as different
calibration. All nine original bytes unchanged.

## Actual numerical and rendering witness

Scene | Stored w x h | CFA cells supported | 64-band host wall/RSS | Calibrated flat-patch noise reduction | Protected clip cells
--- | --- | --- | --- | --- | ---
0043_20161103_114437_266 | 4048x3036 | 2,994,403 / 3,072,432 | 3.596s / 34,264 KiB | 4.333 dB | 1
0127_20161107_171749_524 | 4048x3044 | 3,029,913 / 3,080,528 | 3.489s / 36,048 KiB | 4.545 dB | 395
0155_20160923_180141_698 | 4048x3036 | 2,648,977 / 3,072,432 | 3.709s / 34,996 KiB | 4.651 dB | 15

Both 17 and 64 cell-row native outputs exactly identical in each group.
36,901,568 output Bayer codes match the independent NumPy/SciPy oracle
exactly. All nine native raw-store decodes match independent LibRaw raw
stores. Every protected clipped/reference-only code unchanged; no
additional Stage2 saturation. Relative flat-patch mean change median
0.114%, 0.497%, 0.070% (p95 0.422%, 2.307%, 0.226%). The estimates use
low-gradient patches selected from the reference and high frequency
residuals, not sensor ground truth, absolute color accuracy or phone
power/latency. The actual alignment is bounded global CFA-cell translation.
No claim of arbitrary rolling shutter, large movement, local optical flow
or hand-held real ghost-free results.

Band64 fused code SHA256:
- 797d544440e86340e9a6e0051b0fd85ce8a7946ec4720a5a0ae961aec988c54d
- 95852d595c173dab0c636aca4d4fd2d18949f27c5820d0d406a586ea1b8db6d1
- 1c99c96414049f931dc2c8d9040a25f6b3e16bee316b7e74299338e870965c09

Independent actual Adobe DNG SDK Stage1, Stage2, Stage3 all match the
source byte-for-byte for the no-fusion control (369,015,680 bytes total).
The *fused* derivative Stage1 also exactly equals native fused RAW.
The independent SDK fixed-point Stage2 model has maximum error 1 of
65535 for each group; the initial simplified one-round FP32 attempt
failed at maximum 3, due to SDK's separately rounded 24.8 fixed-point
black/pixel LUTs. The documented integer sequence is used in the final
oracle. The bound was not loosened.

Actual full product LibRaw no-fusion controls remain exact,
110,025,792 FP32 values across three sources; actual decoded geometry
4032x3020, 4032x3028 and 3036x4048. The portrait stays portrait. Twelve
physical Velvia 100 / Portra 400 centre-ROI renders, film grain on/off,
frozen same reference meter, are byte-exact between each original and
no-fusion control. Fused output itself *does* change with real data;
RMS differences 0.0095--0.0322 and scene/channel means retained in
the local logs. A visual centre-crop contact sheet shows visibly
lower sky/shadow colour noise. Real fusion is not declared pixel-identical
or universally better.

The two prior canonical controls were reserialized: iPhone XS remains
exactly the same complete file; Pixel6Pro optional image ID omission
changes the container to SHA256
6d497c1b8e673f01cf22f7b68c5f1c0fd77fc153ae8f07d4b85926667b07b465.
Originals are unchanged. This is a metadata-only reference witness,
not a newly captured Pixel6Pro burst.

## Reproduce the additional proof

Download only the nine pinned objects into public-bursts/<scene>/,
verify each size/MD5/SHA256, and compile canonical-unpack-full.cpp,
gainmap-driver.cpp and the Kotlin production contract/AdditionalBurstProof
as described in CANONICAL.md/GAINMAP.md. Independent raw output is
<source>.raw. Run AdditionalBurstProofKt with source directory, fresh
output directory and config, then call the actual gainmap-driver with
burst.txt, native-64.raw, 64, normal and native-17.raw, 17, normal;
save stdout as native-64.log and native-17.log. Compare outputs. Run
gainmap-native-oracle.py <source> <out> <out>/burst.txt. Use
AdditionalBurstProofKt <source> <out> identity for the two deliberate
metadata mutations and serialize <out>/native-64.raw for the derivatives.
This uses actual Kotlin metadata/serializer and true C++/LibRaw code.

For rendering proof, the previous host gainmap-film-proof adapter uses the
fixed filename payload_N002 for its reference buffer; for these new
3-frame groups that file is deliberately a decoded **payload_N001**,
reference index1, not source frame2. Decode reference, control, fused
via gainmap-linear-decode.cpp, use actual decoded dimensions, and compare
in an independent output directory. Decode the three DNG containers with
canonical-adobe-stage.cpp using prefixes adobe-reference/control/fused.
The additional-burst-stage-proof.py script verifies all stages and metadata
and produces an internal contact sheet from these public fixtures.

## Remaining activation gates

App capture still defaults to strict no-opcode; no changes to the JNI
fusion admission, settings, camera or normal photo workflow. Standard
known GainMap + limited stage3 canonical research is not general DNG
support. Unverified BadPixelList, arbitrary WarpRectilinear/tangential
distortion, unknown calibration/opcodes and incompatible source groups
continue to fail closed. No verified modern physical device burst,
no Android camera session/thermal measurement, no calibrated scene truth.
Keep experimental capture and calibrated fusion disabled by default;
do not claim modern handset night mode or device support from these
2016 public scenes.

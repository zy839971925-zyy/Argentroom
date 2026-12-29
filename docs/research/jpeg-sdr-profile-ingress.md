# Ordinary JPEG is not camera RAW: RGB ingress and reproducible A/B proof

Independent investigation of the Android colour path at baseline
`0135753b868dfb585cf86b6fb366fed140ef16ca`. Nothing here changes a film profile,
RAW demosaic, physical film curves, metering, source JPEG, export resolution,
or introduces a learned inverse-ISP approximation.

## Where the bytes actually go

1. Library/camera photo requests enter `decodeSourceRequest`, PHOTO branch,
   and `decodeToLinearProPhoto`. The requested edge/camera crop policy and integer
   EXIF orientation are handled before spectral rendering.
2. `BitmapFactory` may preserve, choose or convert the embedded image colour space.
   `BitmapInputProfile` must use the **actual decoded bitmap's** RGB colour space
   (never blindly apply the original file's ICC to already converted bytes).
3. For an ordinary RGB8 SDR photo, inverse transfer and an adapted matrix make
   linear ProPhoto RGB. This is still **display-referred**: white balance,
   local/global tone mapping, clipping, denoise, colour transforms and other
   camera JPEG processing are already baked in. Undoing the sRGB EOTF is not
   reverse-ISP, scene exposure recovery or a sensor-data reconstruction.
4. Known opaque normal-range SDR wide-RGB bitmaps use their own primaries and
   transfer; the preferred API30+ NDK reader remains first. Ordinary unknown or
   unqualified sources retain Android's established sRGB access. The prior
   wide-profile software fallback used millions of single-pixel getColor calls;
   below API30, the old route forfeited recognised wide-gamut data via getPixels.
   Android documents getPixels as sRGB and getColor as available since API29.
5. The API28+ bounded like-tagged software strip reader transports opaque encoded
   code values without re-tagging input, then uses the exact same float products
   and sum order. Each strip uses the existing bounded EncodedBitmapRows API.
   Gainmaps, transparent and unsupported formats do not use this shortcut.
   If a strip refuses, restart the old complete conversion at row zero. Cancel
   never publishes partial pixels. API24–27 keep the prior ingress policy;
   no legacy device-wide support is claimed. No new app runtime dependency.
6. Ultra HDR has independent MPF/gain-map validation, base/alternative gamut
   handling and per-map reconstruction. Camera JPEG-base mode may intentionally
   detach gain; it is then an ordinary display-referred base, not scene RAW.
   The previous experimental gain-map memo is not enabled by this patch.
7. Artistic temperature/tint and film-stock adaptation (when selected) apply
   separately; film exposure uses the selected real native meter and spectral
   stages. A successfully decoded LibRaw sensor image does not go through
   the Bitmap SDR ingress. Preview-only platform RAW fallback, by definition,
   remains a non-RAW display-referred raster, without pretending to be full RAW.

References (primary):
- [Android Bitmap](https://developer.android.com/reference/android/graphics/Bitmap#getPixels(int%5B%5D,int,int,int,int,int,int))
- [Android BitmapFactory.Options.inPreferredColorSpace](https://developer.android.com/reference/android/graphics/BitmapFactory.Options#inPreferredColorSpace)
- [Android ColorSpace](https://developer.android.com/reference/android/graphics/ColorSpace)
- [Android Ultra HDR](https://developer.android.com/media/platform/hdr-image-format)
- [Google HDR+ dataset](https://hdrplusdata.org/dataset.html) and
  [dataset README](https://storage.googleapis.com/hdrplusdata/README.html).
  Hasinoff et al., *Burst photography for high dynamic range and low-light
  imaging on mobile cameras*, ACM TOG 35(6), 2016.

## Evidence set and boundaries

The documentation and test tools are source code, not bundles of photographs.
Google HDR+ public dataset (CC BY-SA) files are downloaded directly and
checksum-verified for each experiment. Its **merged.dng is already a burst
intermediate**, not the untouched same physical single sensor exposure; its
final.jpg was processed by Google's reference pipeline on a desktop. This is
a paired practical input comparison, not a current-phone measurement,
film-scanning colour truth or a method to identify a particular OEM pipeline.

| Dataset id | JPEG SHA-256 | DNG SHA-256 |
| --- | --- | --- |
| `0127_20161018_111029_303` | `10d5c5e7b830546ef60c1166aa72870a265d5e7ef65baf96e92f246c530e273d` | `a44f77c8936653c19e85189391cbce1ba8dfdb43885b0ca8ec2ceb73dcc60465` |
| `0382_20150924_093447_259` | `5e2b40d54c103a8f6d8da0407b168505f07c6b6c201e5783a9b05decabe4f678` | `3a2166fec364ac40b671fab808282750dab848d241a24ddb7adc19256eea0956` |
| `0030_20151214_101221_477` | `32f2cc769b1b3d2f06bf235ab15597b7b649a32f98e5f04ee7abfdba915ad438` | `a4d69d8fe03fe1d7a6b241f004ccf378c7ea16acc0a96ba35e56f345f0369113` |

The first two photographs are separately captured views of the same
church interior (same stained-glass/warm-wall scene, different dataset IDs
and acquisition dates); the third is outdoor sunflowers. Treat this as two
scene families, not three independent lighting environments. No private user photos were read or used.
For the independent RGB control, the reference is LittleCMS relative
colorimetric (no black-point compensation), decoded RGB8 to linear ROMM
RGB32F. The original 12MP sRGB files, profile-coded P3/Adobe derivatives, a
same-coded-byte untagged JPEG and constructed out-of-sRGB chart distinguish
correct profile interpretation from a blanket recolour. Derivatives use
Pillow/LittleCMS conversion and are only generated locally in temporary
research/CI storage. Android test reads 25 patch means per case; unsupported
actual bitmap tags are explicitly negative results, never waived into a
positive claim. Named Adobe RGB space, custom ICC, and encoded file primaries
are not the same assertion.

Ultra HDR control images are the two Pixel 6 Pro P3/JPEG/R public CC BY
4.0 originals from [MishaalRahmanGH/Ultra_HDR_Samples pinned rev](https://github.com/MishaalRahmanGH/Ultra_HDR_Samples/tree/de109721ca479b2b0f31cc709e70b614531b413f);
their separate real checks remain in the CI workflow.

## Real same-scene DNG/JPEG rendering (separate from ICC oracle)

All three paired DNG intermediates decoded at full ~12 MP using Argentroom's
production `decodeFromFd` and pinned LibRaw 0.22.2 + 28 reviewed patches
and bundled LibjpegTurbo 3.1.4. The host build was x86_64, CPU-only, with
OpenMP/sanitizers disabled for this research measurement. Independent
LittleCMS linearizes the companion JPEG. Both linear arrays are reduced to
a 1024px-long-edge registration proxy and aligned by SIFT, RANSAC
similarity transform, then trimmed to the same valid rectangular region.
Reject the pair if fewer than 25 inliers, median residual >=2px, or log
luminance correlation <=0.65. All three actually passed those preregistered
geometric checks. This makes a fair equal-size rendering comparison, not
an assumption of pixel-for-pixel same optical scene before alignment.

| Case | RANSAC inliers | Median reprojection px | Log-luma correlation | JPEG median EV relative to DNG | Residual mean absolute EV after removing median shift |
| --- | ---: | ---: | ---: | ---: | ---: |
| 0127 indoor | 3337 | 0.172 | 0.900 | +1.868 | 0.511 |
| 0382 indoor | 3698 | 0.125 | 0.889 | +1.526 | 0.472 |
| 0030 sunflower | 3229 | 0.240 | 0.894 | +2.671 | 0.784 |

Relative exposure stats use valid samples with each RGB channel <0.999 and
linear luma >0.005; they are not exposure estimates for clipped highlights.
Median removal leaves substantial spatial differences because the camera
pipeline's tone shaping is not simply one global gain. Independent normalized
linear RGB chroma L2 medians are 0.146 / 0.133 / 0.090, again not explained
by a single exposure multiplier. These are raw-coordinate statistics,
not colour perceptual DeltaE or a colour-accuracy claim.

Using the same existing C++ `spk_simulate` at matched dimensions,
Velvia 100 direct scan and Portra 400 + Kodak Portra Endura paper,
automatic center-weighted metering ON and OFF, no grain/halation/glare
randomness, GPU explicitly OFF, no buffer memos, same output sRGB encoding,
three alternating RAW/JPEG repetitions:

| Case | Actual center-weighted meter DNG / JPEG | Mean abs output RGB difference (0–1), 4 recipes | CPU exact render p50 range DNG / JPEG, seconds |
| --- | --- | --- | --- |
| 0127 indoor | +3.239 / +1.396 EV | 0.106–0.145 | 3.83–5.67 / 3.82–5.11 |
| 0382 indoor | +2.229 / +0.783 EV | 0.101–0.165 | 3.31–7.83 / 3.32–7.29 |
| 0030 sunflower | +1.680 / +0.074 EV | 0.076–0.146 | 4.19–6.22 / 4.36–6.40 |

All 24 render sequences (3 repeats for each source across four cases per
image: 72 actual renders) completed finite; originals' SHA-256 unchanged.
The real output photographs were visually inspected. The JPEG side of the
two indoor photographs produces pronounced orange walls/red floor compared
with the matched DNG side, and the sunflower's green leaves and background
have visibly different rendering. Thus a picture can look over-saturated
even with a mathematically correct ICC ingress. These examples do not
establish which of the two results is the user's preferred/true film colour.
The limits of an already-rendered JPEG matter; a fixed global hue correction,
invented highlight recovery, or silent reverse-ISP would be a new distortion.

The CPU time ranges are noisy host measurements with other machine activity,
not handset speed or a 6K export benchmark. They do not support a claim
that ordinary JPEG must make the physical C++ spectral stage slower.
Independent JPEG LittleCMS RGB ingress measurements in this script are not
Android decoder performance (do not compare them to the LibRaw times).
Use per-export real codec/ingress/native-stage diagnostics on affected phones
to establish which path is actually slow. Candidate source colours in this
investigation use no new AE/WB behaviour, no film data swaps, and preserve
the current effects and physical engine.

To reproduce locally (CMake >=3.22, GCC, Linux host with liblcms2, zlib,
python3 with numpy, Pillow, OpenCV; temporary storage roughly 1GiB):
```sh
D="$(mktemp -d)"
mkdir -p "$D/fixtures"
base=https://storage.googleapis.com/hdrplusdata/20171106_subset/results_20171023
for id in 0127_20161018_111029_303 0382_20150924_093447_259 0030_20151214_101221_477; do
    curl -fSL "$base/$id/final.jpg" -o "$D/fixtures/$id.jpg"
    curl -fSL "$base/$id/merged.dng" -o "$D/fixtures/$id.dng"
done
cmake -S tools/research/jpeg_raw_pairs -B "$D/raw-build" -DCMAKE_BUILD_TYPE=Release
cmake --build "$D/raw-build" --target rawpair -j2
python tools/research/jpeg_raw_pairs/build_engine_cpu.py "$D/engine-host"
python tools/research/jpeg_raw_pairs/compare.py "$D"
```
The comparison script checks both original hashes before and after, emits
raw numeric results, stage logs and local-only source comparison renders
under `$D/pair-evidence`. Do not commit the data directory or its images.
Only small observed numeric evidence is saved in the research source tree.

## Android graphics + real JNI verification

[Initial run 52523721731](https://github.com/zy839971925-zyy/Argentroom/actions/runs/52523721731)
revealed the unexpected valid Adobe-compatible custom RGB rejection. It was
**not** all green (the old Adobe chart assertions failed). The corrected
[run 52525633146](https://github.com/zy839971925-zyy/Argentroom/actions/runs/52525633146)
of tree `16d03dc05d27d552005f3718c221fff5fcae8132` passed 16 tests,
zero skipped, failures or errors: the 13 original/derived SDR JPEG cases,
actual API28/29/35 native graphics, optical host JNI, orientation, and the
separate five real/rejected HDR checks. Test XML artifact SHA256:
`257113c72c073eb4897028954b302a7505325b49633c895b6524df03fb924b8e`.

One concrete source defect is separate from unavoidable rendered-JPEG
appearance: Android labels the embedded AdobeCompat-v4 matrix/TRC profile
as custom id -1 and does NOT set isWideGamut. The actual decoded Bitmap's
D50-adapted matrix and EOTF nevertheless match Adobe RGB. The new narrow
admission compares all nine D50 matrix terms (absolute tolerance 0.003)
and 17 EOTF samples (absolute tolerance 0.002), retains the normalized
range/monotonicity/white point gates, and evaluates the **observed** matrix
and transfer, not nominal reference colours. A named Adobe profile and a
custom profile with the same underlying colour are both tested. Known
advertised gain-map sources retain the prior custom profile admission.

| Independent numeric control | Old API28/29 clipped sRGB bridge | New API28 / API29 worst mean-patch channel error |
| --- | ---: | ---: |
| D65 Display P3 gamut chart | 0.117214 | 0.0000334 / 0.0000334 |
| D50 adapted AdobeCompat-v4 gamut chart | 0.211803 | 0.0000433 / 0.0002915 |
| Standard Adobe RGB matrix/gamma chart | 0.212002 | 0.0001239 / 0.0001239 |

For API35, max absolute channel error for any of the 13 tested mean patches
was 0.00029153; three actual full resolution sRGB source files were
0.00005714, 0.00011795, 0.00014419. A P3 JPEG with its ICC marker removed
while retaining all compressed samples was interpreted as ordinary untagged
sRGB (error 0.00004064). No encoded source file was modified.

Five alternating A/B runs for each 3.15MP indoor derivative in the same
native-graphics host, keeping exactly the same actual decoded bitmap and
same FP32 result including all source pixels:

| Fallback | Old per-pixel getColor, p50 | Bounded like-tagged strips, p50 |
| --- | ---: | ---: |
| P3 | 879.13 ms | 47.29 ms |
| Adobe custom equivalent | 895.52 ms | 44.84 ms |

This is the **software wide-gamut fallback** only, not the normal API30+
NDK path or full editor/export speed. The preceding independent P3 test
run measured 1208.19 to 49.95ms on its runner, illustrating host timing
variation. A real Snapdragon/Dimensity/XRING device must supply its own
per-source codec/ingress/stage logs and comparable inputs before any
phone-wide performance claim. No brand-specific heuristics or blanket GPU
disable is justified here.

The initial extended test of unqualified custom ICC did not justify
emulating unknown profiles or applying source ICC a second time. Arbitrary
ICC LUTs, encoded Adobe DCF without embedded ICC, platform decoder colour
conversion, and proprietary OEM ISP reconstruction remain separate future
research questions. The evidence supports a narrowly correct reader and
accurate diagnosis, not forcing any JPEG to resemble RAW.

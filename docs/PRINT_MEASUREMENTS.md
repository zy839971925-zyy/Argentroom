# 一张冲印样片，怎样和模型比？ · Reflective print protocol

没有实际测试片，就不填实测列。这里比较的是 **同一冲印批次的一张彩色相纸**，
不是照片 JPEG、屏幕截图、手机翻拍或仪器测出的未曝光片基。工具没有内置冲印实测数据，
不会给胶片升级可信度。演练只检查仪器接口和计算方向，不能用作色准声明。

See also [the paper-only Q‑60R2 family check](REFLECTION_SUPPORT.md). It is not a paired photograph.

## What to collect before making a comparison

1. Start with a chart whose patches you can identify individually. Use an independently
   characterised, scene-linear ProPhoto RGB (D50) input for the same targets. Record the
   illumination spectrum or reference lamp, white balance, metering, exposure, chart,
   orientation and any adaptation. Inputs must be normalized to [0,1]. Do not pass
   encoded RGB, a lookup from a differently lit chart or the processed print itself.
2. Expose a colour negative. Log stock and lot, storage, filters, process, lab, print
   paper and lot, processing chemistry, exposure and enlarger filters. The protocol
   is for one unedited, **optical** print. Reject auto corrections, scanned/digitally
   printed intermediates, uncertain processing, mismatched exposure, laser cinema
   release prints and unknown media. If the laboratory cannot reproduce the reference
   recipe, label the discrepancy in the local record; do not diagnose a dye solely from it.
3. On the same sheet acquire at least two independently repositioned readings of
   each patch. Keep the aperture, white backing, 45:0 or 0:45 geometry, calibration,
   orientation and M1 measurement condition fixed. Export CIELAB D50 with a 2° observer,
   **not normalized to paper white**. Log instrument, wavelength range and interval,
   calibration and operator date. Use identical repeat counts for all patches. Include
   at least two greens, two yellows, two neutral steps and two skin-like patches.
   A larger matched chart gives more informative distributions. Keep independent
   sheets, labs, processing runs and repeated instrument readings distinct.
4. Keep the operator's private record and the acquisition file outside this checkout.
   Include the record's SHA-256 in the latter. A digest is a reference, not proof of
   origin: the script does not open the record, verify the operator or validate the
   lab's process. Do not commit proprietary chart values, photos or personal metadata.

Method references: [ICC workshop on measurement conditions](https://archive.color.org/events/colorimetry/LANAT_Leeds_workshop_2013_0704.pdf)
and [CIEDE2000](https://www.cie.co.at/publications/colorimetry-part-6-ciede2000-colour-difference-formula).
This is a deliberately narrow in-project protocol, **not** a declaration of conformance
to an instrument standard.

## Fields of the private input JSON

Use these exact keys, an array of patch objects, no comments, UTF-8. Maximum 1 MiB.

| Field | Allowed value |
|---|---|
| `schema`, `evidence` | `argentroom.print-match/1`, `operator_reported_unverified` |
| `source`, `reading` | `linear_ProPhoto_D50`, `absolute_Lab` |
| `observer`, `illuminant`, `mode` | `CIE1931_2`, `D50`, `M1` |
| `geometry`, `backing` | `45:0` or `0:45`; `white` |
| `record_sha256` | 64 lowercase hex digits from the private acquisition record |
| `film` | [catalogue](../tools/lab/catalogue.csv) ID, colour negative only |
| `paper` | One of the [six supported photographic colour papers](../tools/quality/print_match.py) |
| `intent`, `headroom` | `classic`, `balanced`, `studio` or `observer`; JSON boolean for EDR |
| `patches` | 8–512 objects, each with the four keys below |
| `id` | Unique ASCII letter, digit, hyphen or underscore sequence, 1–48 characters |
| `group` | `green`, `yellow`, `grey` or `skin`; classify by the source, not the model output |
| `linear` | Array [R,G,B] in [0,1]; do not silently clip out-of-protocol patches |
| `lab` | Array of 2–10 [L*,a*,b*] readings; limits 0–110, −180…180, −180…180 |

## Reproduce locally

Follow the [probe setup](FILM_LAB_VALIDATION.md#repeat-the-comparisons).
Choose new output paths in a private folder; existing files are not overwritten.

```sh
umask 077
python3 tools/quality/print_match.py /private/exercise.json --exercise --probe /path/to/spectral_probe
python3 tools/quality/print_match.py /private/report.json --input /private/acquisition.json --probe /path/to/spectral_probe
python3 tools/qa/portable_suite.py --init --pattern test_print_match.py quality
```

- **Exercise:** eight invented inputs, an actual native Exact negative-to-print run,
  then two *fabricated* readings defined by Δb* = 0 and +0.4 relative to its prediction.
  This should yield eight repeat pairs and median model − reference Δb* = −0.2.
  No real paper is involved. This mode is always labelled `synthetic_self_check`.
- **Operator data:** pointwise native Exact, default negative exposure and paper
  filtration, no metering, grain, halation, glare, lens blur or unsharp masking.
  The `print_density_cmy` tap precedes output gamut mapping. Balanced and Studio
  therefore share a prediction; their display transforms must not affect the paper.
  Multiply the dye coefficients by the print densities, add base, integrate
  10^(−density) against native D50/1931 weights, then convert to Lab D50.
  There is **no sRGB clipping**, media-white normalization, gain matching,
  post-hoc white balance or fit to the supplied readings. [Absent bands](OPTICAL_SUPPORT.md)
  contribute zero; missing coverage and predictions over unity are reported.
- Each patch counts once, against its mean measured Lab. For all patches and each
  group: ΔE00 median / p95 / max and counts above 1, 2 and 5; signed median model
  minus reference L*, a*, b*; signed and absolute hue differences only when both
  chromas ≥5. A green moving toward yellow has a negative signed angle. Look at
  absolute values too: signed medians can cancel. Near grey, use a* and b*, not hue.
  Report pairwise repeat ΔE00 separately; repeatability is not measurement accuracy
  or a confidence interval. Identical readings are not evidence of independence.
- This tests the **whole route**, not an isolated film, the mobile preview, the
  scanner or the display. Camera metamerism, sample preparation, print fluorescence,
  exposure and process variance all confound attribution. An M1 reading can include
  fluorescence that a simple dye-density model cannot represent. Investigate those
  differences before modifying a stock. Repeat on another independent sheet and lot.

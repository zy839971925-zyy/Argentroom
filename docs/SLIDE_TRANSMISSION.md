# 透明片的上限 · Why a slide can pass a chart and still be implausible

打开 **Kodachrome 25 → 曲线**。这个模型在曝光表最右端有 38/55 个完整波段
的透过率超过 100%。它不表示一张照片有 38 个颜色错误，也不等于照片变亮了
10%。我们把这种外推单独标出来，不修改原配方，不据此旋转所有胶片的绿色。
另选 **Film Lab → Quartz 25** 试试：高光端不再越过这个上限，但最亮几档之间的层次也会减少。

Three different questions require three different tests. None supplies a
matched, exposed reference roll. **These reports are diagnostics, not a
ranking of films or an absolute colour calibration.**

| Question | Evidence | What the test cannot establish |
|---|---|---|
| Do the tabulated curves imply physically plausible passive transmission? | [All 31 positives](data/slide-limits.csv) | A particular camera exposure or finished RGB |
| How far does the published H&D chart constrain the model? | [Kodak E-55 shape check](data/slide-hd.csv) | Absolute speed or new measurements beyond the chart |
| Can a scan model even represent historical transparency target colours? | [72 family comparisons](data/slide-envelope.csv) | Which exposure produced a patch, or whether a named stock matches it |

## 1. A clear end is not a photograph

For each of 256 **tabulated** exposure positions, put all three layers at
that abscissa. Subtract the column minima as in `filming.cpp::develop`.
Reconstruct the developed base plus those three amounts times the dye
spectra. Require complete coefficients at a wavelength. Integrate
`10^(-density)` using the [production D50 observer and missing-data policy](OPTICAL_SUPPORT.md),
without grain, DIR, glare, display clipping, EDR or RGB reconstruction.
The profile inspector checks just the highest stored exposure and counts
densities below −0.0005 D (about 0.115% above unity). It **does not** clamp
values, hide missing bands, or treat a print or negative as a slide.

Only Kodachrome 25 crosses that threshold in this sweep. Its first such
sample is at model log H **1.12150**. This is a stored axis position,
not a request to move the camera slider 3.73 stops. At the last position
(log H 3.70189), 38 of 55 complete bands are above that limit. The minimum
effective density over the sweep is −0.09610 D and peak Y is 1.10255
on a unit-white scale. An effective fitted base can encode a normalization
choice. Do not interpret it literally as a passive physical transmission.

## 2. Where the published curve actually stops

Read Kodak [E-55, June 2009, pp. 3–5](https://filmcolors.org/wp-content/uploads/2025/12/Kodak_Kodachrome-25-64-and-300-Professional-Film_E-55.pdf#page=3)
for the 25, 64 and 200 Professional films. K-14 characteristic curves are
labelled daylight, Status A. The published chart does not cover the entire
model exposure table. Its author also distinguishes representative
production data from a guarantee for any particular roll.

The diagnostic [reads the paths](../tools/quality/status_a_focus.py) on a
local copy. It samples the complete cubic curves rather than connecting
their anchors. RGB order is read from the labels on the left. Treat the
overbar exposure labels as negative. Use 201 evenly spaced points on the
common plot interval per stock, **not** 201 independent observations.

Approximate the Status A response on a 10 nm grid with a user-supplied
historical [ISO 5/3:1984, table 3](https://cdn.standards.iteh.ai/samples/20101/642e3ed0adfe43be85e67b2c413cca56/ISO-5-3-1984.pdf#page=6)
spectral product. Integrate dye transmittances **before** taking −log₁₀;
renormalize each sensor over complete model wavelengths only. Fraction of the
instrument weight integrated: 98.6895–100%. This approximation, including
the omitted tails, is not a calibrated or standards-compliant instrument.

Align the two exposure origins by least squares in density using only
points where **all three** chart densities are within 0.35–2.60 D. The
primary fit shares one horizontal offset. A second, explicitly less
constrained diagnostic allows individual layer offsets. Fit neither a
vertical density shift nor the tails. The withheld ends are held out of
**this alignment**, not necessarily from the original profile construction.

| Stock | Largest channel RMS in withheld ends, shared offset | Model log H at last chart point | Largest absolute error there |
|---|---:|---:|---:|
| 25 | 0.07473 D | 0.80521 | 0.02693 D |
| 64 | 0.14919 D | 0.96692 | 0.00982 D |
| 200 | 0.02886 D | 0.89586 | 0.01625 D |

For 25, even permitting three separate offsets puts the last chart value
at or below model log H 0.851 in every layer. The first non-passive row is
**beyond** that range. The last published point is not a measurement of
the asymptote. In particular, forcing the base to this last published
density would move even the well-constrained midtones. The data justify
a warning about extrapolation, not a correction to the entire emulsion.

## 3. Historical Q-60 transmission targets

Source: [Kodak Q-60 IT8.7/1 archive, fixed revision](https://github.com/gingerbeardman/Kodak-Q60-IT8-Reference-Files/tree/640daa51e6f6bf0a119527b8daeae04c79cb138b).
This is a third-party mirror. The tables name Eastman Kodak as originator
and report batch-average targets, not measurements made by Argentroom.
See the [2007 E3 header](https://github.com/gingerbeardman/Kodak-Q60-IT8-Reference-Files/blob/640daa51e6f6bf0a119527b8daeae04c79cb138b/E3200704.Q60)
for the opal reference. K3 carries an IT8 conformity caveat. None of
the source targets, standards, worksheets or Kodak drawings are bundled.

Use the 17 **35 mm transmission** files only. Compare each A–L row's
reported Lab against its XYZ using the app's D50 white. Exclude the two
tables with a peak component discrepancy above one unit (1994-03: 4.432;
1995-11: 5.202). Count the identical numeric K3 records once. This leaves
13 Ektachrome batches and **one** Kodachrome batch. Use 240 colour cells
per batch and the labelled Dmin only as a separate reference; no neutral
strip or Dmax in the colour count. Green-region membership uses measured
Lab before any normalization: 108° ≤ hue < 173°, C* > 9, 15 ≤ L* ≤ 95.
That gives 444 E3 and 34 K3 cells out of 3,360 distinct colour cells.

Each family is tested against each corresponding model (13 E3, 3 original
K3 + Prism 64 and Quartz 25). Labels do **not** establish a specific matched emulsion.
For each model, let three layer amounts vary independently over the range
of its minimum-subtracted H&D tables. This box intentionally relaxes the
relationship between layers. It is not a simulation of a possible shutter
speed, a guarantee the app can produce every point, or an envelope for
all possible DIR, processing, grain or coloured-light settings.

- **Rounding:** the reference interval is XYZ ±0.005 in percentage units.
- **Stress:** XYZ ± (twice that component's reported standard deviation
  + 0.015), allowing for rounding of both fields. This is a sensitivity
  study, not a 95% confidence interval. Clamp negative limits to zero.
- **Relative:** divide each reference component by its corresponding
  Dmin component using interval division; divide predicted XYZ by the
  profile's zero-dye XYZ. This changes both the baseline and the interval
  width. It ignores cross-component and cross-patch covariance; it is
  **not** a white-balance correction. Clear-end diagnostics in the CSV
  always refer to the original absolute coordinates. The signed columns
  are component-wise medians of model minus target; ΔE00 is the median
  of the paired ΔE00 values, not the colour difference of the medians.

[The interval check](../tools/quality/transparency_envelope.py) subdivides
the CMY box up to five times (32 divisions per axis). Bound density per
wavelength with signed dye coefficients. Project into X, Y, Z and three
pairwise differences, retaining the tighter of a per-band exponential
bound and a correlated linear term plus exponential remainder. For
|u| ≤ r, 0 ≤ exp(u) − 1 − u ≤ exp(r) − 1 − r. A disjoint projection
excludes a whole cell. Use double precision with 1e−8 slack, not a formal
directed-rounding proof. Each patch/model pair has **one** disposition:

- **Outside:** every box was excluded at this resolution.
- **Witness:** a box centre or a bounded local search produced CMY that
  the direct forward integral evaluated inside the target interval.
- **Unresolved:** some interval overlaps, but no verified witness. Failure
  to converge never counts as exclusion. A witness need not be unique
  or physically plausible; it only establishes numerical feasibility.

| Patch/model pairs, stress margin | Outside | Witness | Unresolved |
|---|---:|---:|---:|
| E3 absolute (40,560) | 1,004 | 38,558 | 998 |
| E3 relative | 0 | 40,491 | 69 |
| K3 absolute (1,200) | 9 | 1,133 | 58 |
| K3 relative | 0 | 1,198 | 2 |
| Green subset of E3 absolute (5,772) | 38 | 5,562 | 172 |
| Green subset of E3 relative | 0 | 5,772 | 0 |
| Green subset of K3 absolute or relative (170) | 0 | 170 | 0 |

The 38 absolute green exclusions were on 160T (14) and 400X (24).
With only rounding tolerance, E3 green exclusions fall from 260 to 0
when normalized, with 13 unresolved in the latter case. This does not
tell us whether either film *should* match the target. It identifies
base, viewing normalization, and which patches to measure next.

A useful counterexample: Kodachrome 25 admits **all 240** K3 patches even
under the tighter absolute interval, despite the clear-end issue in §1.
A large reachable gamut is not proof of accuracy. Neither the reference
data nor a fit to them change any shipped exposure, hue or white point.

## 4. Quartz 25

**Compare, do not silently replace.** In Film Lab choose Quartz 25 on a
bright façade or a white sign. Try +1, +2 and +3 EV on the same direct
scan, then compare the original Kodachrome 25 model. Check for both less
tint and less separation between bright tones. The trade is deliberate.
The original stock, presets, colour methods and normal exposure controls
remain available. This is a Grade D experiment, not a Kodak measurement.

**What changes.** [The generator](../tools/lab/passive.py) uses the
[GPLv3 product profile credited in NOTICE](../NOTICE.md), not the Q-60
targets, proprietary chart coordinates or an RGB hue mask. It keeps the
existing spectral sensitivities, wavelength gaps, dye spectra and all 256
exposure coordinates. On each layer subtract the tabulated minimum. The
first sample beyond log H 0.86 is index 152 (log H 0.87444), beyond the
rightmost aligned E-55 K25 sample. Protect this point and everything
below it; call the three resulting amounts at that point **c**.

[Independently refit](../tools/quality/quartz.py) a residual amount **q**
by locally minimizing the sum of squared ratios (qᵢ/cᵢ)², subject to:

* 0 < qᵢ < cᵢ and, at every complete band, base + dye · q ≥ 0.005 D;
* both D50 X/Y and Z/Y at q within 1% of their corresponding values at c.

These are design choices. The saved solution is about (0.14610, 0.07328,
0.01806). The local solver is not a proof of a unique or globally optimal
fit. For amounts below cᵢ use u = old amount / cᵢ and s = qᵢ/cᵢ:

    new amount = qᵢ + (cᵢ − qᵢ) (1 − s) u / (1 − s u)

This continuation agrees in value and first derivative at the join
before tabulation. Interpolate the three original sublayers at the
equivalent concentration. Subtract the remaining minima and move their
contribution into the effective base, once, so the engine does not erase
the floor at load time. The optical sums on all 153 protected rows at
every complete band agree to 1e−10 D before float32 storage. The new
minimum is 0.005 D (maximum transmission 98.86%); peak Y is 0.88796.
Neither this property nor that equality is a bound on the final rendered
image: development interactions can shift the effective exposure, and
grain is spatial.

**What the native camera sees.** The [camera trials](data/quartz.csv)
use the 132 stimuli in the [colour audit](FILM_LAB_VALIDATION.md), 7 manual
exposures, direct positive scan, Balanced, no grain, spatial effects or
automatic exposure. The input log exposures matched for every sample.
Reintegrate the native post-development CMY on complete bands, before the
scanner or gamut knee. Count each stimulus at most once.

| Camera EV | K25 below −0.0005 D | Quartz below −0.0005 D | Exact K25 vs Quartz, p95 ΔE00 |
|---:|---:|---:|---:|
| −2, −1 or 0 | 0 | 0 | <0.00001 at each step |
| +1 | 0 | 0 | 0.410 |
| +2 | 21 | 0 | 4.239 |
| +3 | 58 | 0 | 7.265 |
| +4 | 88 | 0 | 8.662 |

A second fixture scales neutral linear 18% from −8 to +8 stops in 1/32
steps. In the +4 through +8 interval, peak C* fell from 11.61 to 4.91,
but there were **11 rather than 24** distinct rounded sRGB8 triples.
Lightness was still strictly increasing before rounding. Maximum
Fast/Exact ΔE00 on the combined clean fixtures was below 0.00114. This
does not predict grain or account for display, codec or sensor clipping.

**What survives texture.** A 960×640 centre crop of the same CC0
[Oia source](FILM_LAB_VALIDATION.md#repeat-the-comparisons) rendered in
the host CPU binary (one thread, two passes per mode; Balanced, centred
meter, direct scan, EDR requested, 4 EV headroom with boost) gave these
Fast/Exact ΔE00 values. The sample is the deterministic point grid. The
peak covers **all** 614,400 pixels. Texture also enables glare; these
paired modes need not put individual grains in the same place.

| Model | Texture | Sample p95 | 16×16 mean-colour p95 | Full peak | Pixels over 1 |
|---|---|---:|---:|---:|---:|
| Source K25 | Off | 0.0039 | 0.0033 | 0.236 | 0 |
| Quartz | Off | 0.0039 | 0.0032 | 0.236 | 0 |
| Source K25 | On | 1.974 | 0.220 | 8.561 | 155,860 |
| Quartz | On | 1.838 | 0.206 | 7.348 | 146,322 |

Each setting repeated identically within its mode. This is evidence
about one crop and renderer, not a ranking of the two films or a device
benchmark. Repeat using the settings below and the original file.

**An independent warning against overfitting.** Against the single K3
batch, unnormalized clear-end ΔE00 fell from 11.35 to 8.07. Yet at the
tighter *relative* interval, excluded patches rose from 2 to 10, with
13 unresolved in each case. A more plausible clear end is not a blanket
improvement in attainable gamut. No target entered the fit.

## Reproduce locally

Use the optical audit Python environment (NumPy, SciPy, Colour Science).
The optional E-55 comparison additionally used PyMuPDF 1.26.6 to read the
exact PDF, SHA-256 `89ef8788a2a830e84e342d9f6f200336f31b0327adbc4ae5396517b3cfc0d2aa`.
Only use lawfully available local input. For the historical check prepare
a local CSV with header `wavelength_nm,r,g,b`, 380–780 nm every 10 nm.
Convert the historical table's log products to linear weights relative to
the peak, continuing its stated slopes outside the listed anchors. Retain
at least 12 decimal places in scientific notation. The script verifies
the worksheet's normalized numerical fingerprint. The Q-60 reader verifies
the combined hash of named, newline-normalized tables. Choose fresh output
paths. No third-party files are downloaded by the tools.

```sh
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
python tools/quality/slide_limits.py /tmp/slide-limits.csv
# Use a spectral probe compiled from this checkout; no chart downloads needed for Quartz.
python tools/quality/quartz.py /tmp/quartz.csv --probe /path/to/spectral_probe
python tools/qa/portable_suite.py --init --pattern test_quartz.py quality
python tools/quality/status_a_focus.py E-55.pdf instrument.csv /tmp/slide-hd.csv
python tools/quality/transparency_envelope.py /path/to/local-Q60 /tmp/slide-envelope.csv
python tools/qa/portable_suite.py --init --pattern test_slide_limits.py quality
python tools/qa/portable_suite.py --init --pattern test_transparency_envelope.py quality
for texture in clean grain; do
  python tools/quality/photo_pair.py "/tmp/slides-$texture" --photo /path/to/oia.jpg \
    --film kodak_kodachrome_25 --film lab_quartz_25 --intent balanced --texture "$texture" \
    --halo 2 --threads 1 --passes 2 --crop 960 640 --box 1 --exhaustive --fast-first
done
```

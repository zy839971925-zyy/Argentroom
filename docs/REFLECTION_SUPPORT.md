# 为什么先看纸白，再看绿色？ · A paper-only check

**底片不变，印到不同的纸上，叶色也会变。** 这里先看四款原有模型和一款实验相纸各自的纸白，再问它们的染料
有没有能力呈现一组历史印样的颜色。印样只标注 Endura 家族，并不等于其中任何一个具体型号。
这不是对相机、底片、放大机、扫描仪整条链路的实测。

## The record and the boundary of this test

Fifteen Kodak IT8.7/2 **Q‑60R2** files from May 2003 through May 2005 identify
their material as the Endura product family. These are batch averages, not
15 scans made by this project. See the [2003 header](https://github.com/gingerbeardman/Kodak-Q60-IT8-Reference-Files/blob/640daa51e6f6bf0a119527b8daeae04c79cb138b/R2200305.Q60)
and Kodak [E‑4070, p. 4](https://www.manualslib.com/manual/523391/Kodak-Premier-Paper.html?page=4)
for the R2 / R1 distinction. Both are third-party mirrors of Kodak material.
No proprietary targets or drawings are shipped here. Never substitute R1
(Ektacolor) or transmission Q‑60E3 / K3 targets for R2.

The [reader](../tools/quality/paper_envelope.py) pins the exact documents
and checks the record format, distinct numeric contents, family, patch count,
and internal D50 XYZ / Lab agreement. The 240 colour fields per batch yield
3,600 observations; 493 have D50 h between 108° inclusive and 173° exclusive,
C* > 9 and 15 ≤ L* ≤ 95. These include repeated nominal colours, **not**
3,600 independent targets. The 24 neutral / endpoint fields stay out of
the colour totals.

We asked whether each reported colour is even possible in the
**paper-only** optical model. At each of 59 wavelengths with complete
base and dye data, compute

    R(λ) = 10^−[Dbase(λ) + c C(λ) + m M(λ) + y Y(λ)].

Use the engine's D50 weights, no display transform, and no glare or
post-processing. The box permits **any** combination of the three print
densities between their individual minima and maxima. This is intentionally
more permissive than the actual pipeline. Use the stored toe even when it
is slightly negative: [the default print stage](../engine/spektra-core/src/main/cpp/runtime/stages/printing.cpp)
does not subtract the minimum the way film development does. This excludes
experiments with a morphed curve.

The [same interval and forward-witness test as the slides](SLIDE_TRANSMISSION.md#3-historical-q-60-transmission-targets)
uses 5 subdivisions of each axis by bisection. Each row in the
[full results](data/paper-envelope.csv) distinguishes:

- **Outside:** no point in the permitted density domain overlaps the
  observation under these assumptions. Not a verdict on the physical paper.
- **Witness:** a directly evaluated triple reaches the box. This does
  **not** prove a particular camera / negative / print will get there.
- **Unresolved:** subdivision was insufficient and no witness was found.
  This is neither a match nor an exclusion.

## Paper white and the family controls

Here the margin is twice the reported component spread plus a rounding
allowance, **not** a 95% confidence interval. Absolute tests use a common
XYZ reference. Relative tests divide each XYZ component by its corresponding
Dmin component, propagating the observation limits through that ratio.
That division happens **only in the diagnostic**, not on a photograph.

| Paper | Model clear Y | Median clear ΔL* / Δb* vs family | Absolute outside / unresolved | Absolute greens outside / unresolved | Relative outside / unresolved | Relative greens outside / unresolved |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Endura Premier | .788 | −1.32 / −.29 | 144 / 177 | 0 / 0 | 0 / 50 | 0 / 0 |
| Portra Endura | .815 | −.12 / +3.20 | 133 / 121 | 0 / 1 | 0 / 26 | 0 / 11 |
| Supra Endura | .829 | +.48 / +2.76 | 63 / 76 | 0 / 0 | 0 / 2 | 0 / 0 |
| Ultra Endura | .624 | −9.34 / −1.61 | 1,047 / 134 | 102 / 48 | 205 / 197 | 0 / 0 |
| Lumen 40 · study | .791 | −1.21 / +.26 | 411 / 181 | 0 / 0 | 206 / 176 | 0 / 0 |

The Ultra profile's white level changes the interpretation dramatically:
the absolute test excludes **102 / 493** greens; the relative test finds
forward witnesses for **493 / 493**. Yet even after normalization it still
excludes 205 observations overall. Neither “everything is the base” nor
“green needs a hue rotation” follows. Notice also the higher b* of the
Portra and Supra model whites: a difference in a neutral alone does not
measure the hue of a leaf.

The archive identifies no particular grade, surface, emulsion lot of a
matching model, or common instrument setup with our simulator. Fluorescence,
illumination, optical brighteners and measurement geometry may all matter.
Use the [matched reflective-print protocol](PRINT_MEASUREMENTS.md) for
a specific negative and paper rather than treating these rows as calibration.

## Reproduce without network access

Use a local copy of the [fixed archive](https://github.com/gingerbeardman/Kodak-Q60-IT8-Reference-Files/tree/640daa51e6f6bf0a119527b8daeae04c79cb138b).
Only the 15 R2 files are read. With the [host dependencies](FILM_LAB_VALIDATION.md):

```sh
OPENBLAS_NUM_THREADS=1 python3 tools/quality/paper_envelope.py /path/to/Q60 /tmp/r2.csv
```

## Check the actual Ultra technical sheet separately

Kodak [E‑4020, September 2008, page 7](https://125px.com/docs/paper/kodak/e4020-2.pdf#page=7)
reports Status A characteristic curves for ½ second exposure and the
specified RA‑4 process. It describes a representative product, not this
user's paper or a guarantee for every batch. Use the three **top-left**
traces, not the normalized spectral-dye drawing below. The R2 family
records above are from **earlier** years. Neither is a matched image pair.

[The diagnostic](../tools/quality/paper_curve.py) samples 201 equally spaced
exposure coordinates over the common plotted interval. The
[historical Status A approximation](SLIDE_TRANSMISSION.md#2-where-the-published-curve-actually-stops)
uses 10 nm optical data before the density logarithm with at least 99.865%
of each channel's response. The original negative toe of each print H&D
curve is kept. A single horizontal offset accounts for relative profile
exposure vs the chart's log H scale. No per-channel white balance, vertical
shift of the predictions, hue rotation or modification of the print scan
is allowed.

**Hypothesis.** On the toe, the source exceeds the plotted red, green
and blue density by approximately .115, .112 and .068 D respectively.
Test one scalar applied to the entire base density spectrum: **0.5**.
That is a chosen sensitivity experiment, **not** a claim of an upstream
factor-of-two bug. It reduces toe residuals, but increases the peak error,
especially at the green shoulder. Next permit three bounded gains on the
negative-to-print density curves, **not** on RGB. A fit against alternating
0.1 log-exposure bands gives C/M/Y around 0.999 / 1.084 / 0.957.
Round them to 1.00 / 1.08 / 0.96 and realign the shared origin.

| Variant | 103 alignment samples RMS | Other 98 RMS | All RGB RMS | Peak |
| --- | ---: | ---: | ---: | ---: |
| Source | .09318 D | .09330 D | .09324 D | .17839 D |
| Half base only | .06362 D | .06460 D | .06410 D | .19077 D |
| Half base + fitted peaks | .04794 D | .04878 D | .04835 D | .14089 D |
| Half base + rounded peaks | .04801 D | .04884 D | .04842 D | .14003 D |
| Lumen 40 · monotone print | .04801 D | .04885 D | .04842 D | .14004 D |

[Computed summaries](data/paper-curve.csv) include the residual signs.
These are neighboring samples from the same drawing. The excluded bands
check sensitivity to alignment, **not** generalization to another
manufacturer, illuminant or lot. Densities alone do not determine a unique
spectrum. No raw chart samples or calibration worksheets are published.

```sh
# In addition to NumPy/SciPy, the vector reader needs PyMuPDF.
python3 tools/quality/paper_curve.py /path/to/e4020-2.pdf /path/to/instrument.csv /tmp/ultra.csv
```

## Can the bright end run backwards?

**把光线加倍，纸上的亮部反而变暗？** 在这组对照里，关掉显影层间作用或只约束底片曲线，
反转都没有消失。单独把相纸曲线约束为不下降，才变成平台。这没有找回已失去的高光层次，
也不是所有胶片偏色的共同原因。原配方保留原来的结果，只对新相纸使用这项约束。

We tested equal-channel linear ProPhoto inputs at 18% × 2^EV, with EV =
−12, −9, −6, −4, −3, −2, −1, 0, 1, 2, 3, 4, 5, 6 and 8. These are input
levels, **not** camera settings or changes to a display. In native Exact,
Balanced, four negatives × two papers × two interlayer (DIR) settings ×
two EDR settings make 32 routes. The diagnostic compares four interventions
in fresh processes using temporary asset copies, **not** automatic corrections:

1. Unconstrained Ultra, or the rounded Lumen trial before projection.
2. Project only the three printed density curves onto non-decreasing
   sequences by equal-weight least squares.
3. Project only the three negative curves.
4. Project both sets.

Within each group of four, the negative stock, spectral data, printer pack,
paper base and EDR table stay fixed. The first arm for Lumen uses the **final**
EDR mapping and therefore need not be identical to a preliminary prototype.
All 32 unprojected series have a decreasing step. So do all 32 with only the
negative projected. None did with the print projected (alone or together).
For X-TRA 400 / Ultra, DIR on, the +5 → +6 EV step is −0.100 L* without
EDR and −1.451 L* with EDR. Turning off DIR still gives −1.455 L* with
EDR. Holding DIR on and projecting the print alone keeps 18% at 47.913 L*
and changes 98.178 → 96.727 to 97.372 → 97.372. **A plateau is not
highlight recovery.** Only these samples and ordinary un-morphed curves
were tested. Small reversals may remain elsewhere.

The Lumen builder pools adjacent violators independently in C/M/Y, preserving
signed densities. The maximum correction from rounded is .001575, .001335
and .000814 D, respectively (rounded upwards). The held density residual
actually **increases** by .000007 D. We chose the constraint for its behaviour
at the toe, not because it improved the fit. The constituent layers and CDF
amplitudes carry the gain changes; only the tabulated total curves receive
the projection. No operation is added to the runtime pixel path.

[128 controlled observations](data/paper-reversal.csv) ·
[Independent check using SciPy](../tools/quality/paper_reversal.py)

```sh
# SciPy >= 1.12 for isotonic_regression; pinned stock tables and native probe.
python3 tools/quality/paper_reversal.py /tmp/reversals.csv --probe /path/to/spectral_probe
```

## Lumen 40 · an independent print material

**用照片选，不用排名选。** 对白墙和人脸，先试一张彩负。在「专业 → 印放」选择
Ultra 或 Film Lab 里的 Lumen 40，打开「对照 Ultra 与 Lumen 40」，拖动分界线。
两边采用各自的中性滤色片组合；试看片不改照片，明确应用才切换介质。留意高光是否
还能分开、面部是否失去层次，不要把纸白更亮当作更好的证明。原有 Ultra 配方不改。

This **grade D** research option uses the rounded trial plus the monotonicity constraint. It does not
extrapolate any missing band, write over Ultra, change a scan's RGB hue,
or inherit its parent's EDR table. The original response and dye spectra
are retained. Halve the optical base density (i.e. **square-root** the base
reflectance, not halve light). Apply 1.00, 1.08 and 0.96 to the C/M/Y layers,
their density sublayers and model amplitudes. Project the tabulated curves
as above. Recompute the log H = 0 trace.
The [builder](../tools/lab/lumen.py) derives an **SDR** expansion in log₂Y
from the two D50 envelope corners: leave the middle alone, subtract up to
1.25 stops from the darkest end and bring the lightest to Y = .965 using
monotone quadratic end sections. These are design choices, not reference
readings or an HDR display claim.

The historical R2 family comparison informed the question and the choice of
a lighter base. It is **not independent validation**. At the broad margin,
the absolute outside count falls from 1,047 to 411, but normalizing white
leaves 205 exclusions on Ultra and 206 on Lumen. With rounding alone, Lumen
still has **567** absolute exclusions and **16 unresolved greens**, despite
zero excluded greens. That is a useful limit to a paper-white explanation.
This is not evidence for an absolute scene-colour correction.

[Rebuild and check](FILM_LAB.md) with the pinned assets. To independently
verify the 74 colour-negative printer packs, use the same compiled native
spectral probe as in [validation](FILM_LAB_VALIDATION.md). The 18% input is
an alignment point with C held fixed. The observed maximum inter-channel
spread in encoded sRGB was 3.58 × 10⁻⁷. That says nothing about neutral
behaviour away from that point. The 27 supported inverted colour-slide
packs are inherited, not calibrated as negative prints.

```sh
python3 tools/lab/calibrate.py --lumen --probe /path/to/spectral_probe --check
```

The source, adaptation and printer-pack credits are in the
[notices](../NOTICE.md#film-lab-data-notices). No manufacturer target,
optical response table, or proprietary chart is packaged with the software.

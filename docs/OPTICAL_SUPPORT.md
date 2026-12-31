# 405–420 nm · What happens when a negative or slide has no data in violet?

[New: independent slide transmission and clear-end checks](SLIDE_TRANSMISSION.md)

选择 **Film Lab → Prism 64**，再和原版 Kodachrome 64 交替看同一张白墙与绿叶。
二者使用同一套感光曲线、显影、预设与片基。Prism 64 仅在 405、410、415、
420 nm 四处推算三层染料的光学密度。**这是 D 级实验，不是原片实测复原。**

## A missing number is not a measured colour

The optical model samples every 5 nm. **Sensitivity** determines which layers
respond to exposure; **density** determines what passes through a developed
slide or negative, or reflects from a print. A missing density is not an
insensitive emulsion. The curve inspector reports the common support of
the three dyes and the base separately from the sensitivity plots.

Of 138 profile files and eight timed development variants, 112 have some
missing optical wavelengths, all at the ends of their supported intervals.
[Lumen 40](REFLECTION_SUPPORT.md) and Ultra both contribute the same 59 complete
bands (405–695 nm). Their different paper whites do not come from inventing
bands beyond that range.

The [native scan](../engine/spektra-core/src/main/cpp/runtime/stages/scanning.cpp)
computes optical density at each wavelength:

    D = base + c · cyan + m · magenta + y · yellow
    light = illuminant × 10^(−D)

A missing coefficient makes that term undefined. The native integral
contributes zero light from that wavelength, **not** zero optical density
(which would transmit all the light). The [print exposure stage](../engine/spektra-core/src/main/cpp/runtime/stages/printing.cpp)
integrates through the negative with the enlarger light and paper sensitivity;
it does not use the scanner observer for this step.

[Coverage ledger](data/scan_support.csv) · The three rightmost columns
ask a limited question: what fraction of the perfect white diffuser's
X, Y and Z reference weights falls on absent bands under **this profile's
viewing illuminant**? The calculation uses the app's actual CMFs, SPD
and 380–780 nm grid. These percentages are **not** light loss in a photo,
actual paper exposure, a delta-E, a blue-channel gain, or a reason to
divide colours by white. In particular the 19.20% Z figure on Royal Gold
100 is not the change in its usual negative-to-paper route.

## Hold out values we really have

Start with the 99 original colour films, not the experimental derivatives.
Exclude a stock when another coefficient is missing between 405 nm and
the final anchor. Three tests each hide only one kind of data. All legs of
a holdout have the affected coefficients below 405 nm withheld, so neither
a continuation nor a control can read through to the other side. Use only
the 405 nm to boundary interval for the comparison:

| Known samples hidden | Models | Absent | Flat extension | Taper | Taper beats flat |
|:---|---:|---:|---:|---:|---:|
| Slide · all dyes · 405–420 nm | 22 | 2.869 | 0.291 | **0.190** | 22/22 |
| Negative · base · 405–435 nm | 65 | 4.389 | **0.589** | 0.622 | 19/65 |
| Negative · cyan · 405–425 nm | 65 | 2.950 | 0.501 | **0.326** | 61/65 |

Each value is the **median of the per-stock p95 ΔE00** vs the same model
with those samples present. Each of the 132 synthetic and reflectance
stimuli contributes equally within a stock. Compare native Exact, Balanced,
no EDR, no grain, no spatial effects, direct scan for slides and the
target print for negatives, with fixed filtration. D65, illuminant A,
LED-B3 and linear controls share the same predeclared stimulus set.
[Per-stock numbers, including neutrals, hue, hue coverage and clipping](data/scan_holdout.csv).

The flat extension holds the nearest known coefficient. The taper uses
only the first two anchors **10 nm apart**. For values a and b at the
boundary λ₀ and at λ₀ + 10 nm, let u = (λ₀ − λ) / 10 nm. Estimate

    d(λ) = a + (a − b) (1 − 2^(−u)) / ln 2

It meets a at the boundary. Its slope there is the visible secant, halving
over each 10 nm moving outwards, so the extension cannot diverge. Neither
estimator sees a withheld value. These are local hypotheses, not physical
bounds. The same controls informed the choice to offer a **slide-only**
experiment; they are not an independent certification of the chosen method.

For the 22 slides, the median of the median signed green hue errors was
−1.83° for absent bands and −0.11° for the taper. For the negative-base
test, *removing* data shifted greens in the opposite direction (+4.94°).
Independent of this test, an enlarger pack that was calibrated with a
particular negative should not be silently applied to a different model.

## Where the missing data really are missing

These are **changes vs the shipping support**, not errors vs ground truth.
The taper and the original use the same recipe. A negative shift in CIELCh
hue here means toward yellow for the green patches; positive Δb* means
yellower neutrals. Values are medians over 19 greens and seven greys.

| Stock · route | Median Δh° | Median grey Δb* | p95 ΔE00 |
|:---|---:|---:|---:|
| Kodachrome 64 · direct | +1.20 | −1.40 | 2.67 |
| Kodachrome 25 · direct | +1.28 | −1.34 | 2.42 |
| Ektachrome 400X · direct | +1.86 | −1.83 | 2.71 |
| Royal Gold 100 · Portra Endura | −4.33 | +3.66 | 5.36 |
| Vision2 50D · 2383 print stock | −6.17 | +3.33 | 4.74 |

Adding the same band of light can change a direct scan and a print in
**opposite directions**. This mechanism cannot justify a global hue fix.
The estimates are much less trustworthy for an individual material than
the holdout score alone may suggest. Processing, flare, real film lots
and original digitisation are unobserved. A real transmission spectrum is
needed before calling any of these predictions the original response.

Only **Prism 64** is installed as an additional, explicitly labelled stock.
Its data generator keeps the entire original Kodachrome 64 metadata, base,
exposure sensitivities, characteristic curves, film layers, diagnostic
midscale trace and all existing dye values. It adds exactly twelve inferred
dye coefficients at 405–420 nm. Values below 405 nm remain missing.
Compare stock against stock with the same recipe, not unlike presets or
different white balances. Original and modified profile data by Andrea
Volpato and Argentroom contributors respectively, [Spektrafilm](https://github.com/andreavolpato/spektrafilm),
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/);
[modifications and attribution](../app/src/main/assets/legal/spektrafilm/CHANGELOG.txt).

## Do not choose a correction by signed median alone

One more comparison uses the [intent probe](../tools/quality/colour_intents.py)
on the **installed** Prism 64 and original Kodachrome 64. In Balanced,
neither direct-scan output clips any of the 19 green positions. One source is
excluded, leaving 18 hue comparisons for each. Against the source:

| Direct slide | Median signed Δh° | Median absolute Δh° | Grey Δa* / Δb* |
|:--|--:|--:|--:|
| Original | −1.91 | 1.91 | +0.22 / +2.19 |
| Prism 64 | −0.37 | 3.63 | +0.90 / +1.05 |

The signed colour centre moves closer to zero, yet typical **absolute**
hue displacement grows. Grey is less yellow but more magenta. This is not
a winner, a failure of the holdout method, or a claim that source RGB is the
appearance of real film. The holdout above concerns **other** stocks with
known dye values; this table compares the projection of two models with
the *source*, not with each other or an exposed, processed target.
Medians of paired differences and differences of medians need not coincide.

## Reproduce locally

From the repository root, use the [quality environment and probe build](FILM_LAB_VALIDATION.md#repeat-the-comparisons).
The ablation uses transient copies of the app data. It does not write
modified spectra to the source tree. The public results contain derived
statistics, not the measured stimulus samples or substituted model data.

```sh
python3 tools/quality/scan_support.py /tmp/scan-support.csv
python3 tools/quality/scan_holdout.py /tmp/scan-holdout.csv --probe /path/to/spectral_probe
python3 tools/qa/portable_suite.py --init --pattern test_scan_support.py quality
```

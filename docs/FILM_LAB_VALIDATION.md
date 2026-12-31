# 叶子偏黄，在哪一步？ · Film Lab validation

[按底片查数值](data/colour-audit.csv) · [方法与资料授权](FILM_LAB.md) · [冲印实测规范](PRINT_MEASUREMENTS.md) · [实机复测](#device-protocol)

先挑同一张照片里的绿叶、灰墙和人脸。固定底片、印片、曝光和白平衡。若连灰墙也发黄，先查 RAW 白平衡、创意色温和额外的琥珀色滤镜。再用「经典」与「均衡」对照。如果中性灰没变而只有叶子变了，换一张相纸试试。**不要把所有绿色一起转回去**：同一条路径下，不同乳剂的绿色可以向相反方向偏移。

## Three different questions

| Question | Reference | What the result does **not** establish |
|---|---|---|
| Does Fast approximate Exact? | Same app, stimulus, display transform and render parameters | Whether that film is accurate |
| Does Exact reproduce a pinned upstream? | Matched materials, controls, stages and algorithm | Whether other versions or other profiles agree |
| Would a physical exposure look like this? | Needs the same illumination, roll, processing, print and calibrated scan | Neither of the above, nor the spectral integral here, substitutes for that measurement |

Tests below are CPU diagnostics. No camera-roll images are distributed. The public-domain test photographs are credited [here](images/darkroom/README.md) and under [paper comparison](#compare-the-paper-not-a-hue-slider). The first two lab-colour negatives are estimates, not additional factory measurements. The [catalogue](../tools/lab/catalogue.csv) records every material's sources, hash, process, confidence and terms.

Before Lumen, a separate [compatibility sweep](../tools/quality/film_matrix.py) reached
**1,333 valid paths** (2,666 Fast/Exact frames), including direct scans and
354 deliberate negative prints of slides. Three sampled positions gave maximum
absolute luma difference 0.000796 (rounded up); maximum inter-channel spread
on a silver print was 0.000130. This synthetic smoke test is not a full-frame
error bound. This pass includes both Prism 64 and Quartz 25, the headroom and Fast edge changes below.

The final Lumen check newly exercised **103 more paths** (206 frames), plus
a repeat of unaffected controls. A separate 1,436-route run with the earlier
Lumen fit reproduced all 2,666 non-Lumen rows, field by field, including
the three luma positions, slope and peak channel spread. Only the new
paper's profile changed in the native runtime inputs. Combining those
unaffected rows with the 206 new ones gives **1,436 valid paths**, including 383
deliberate inversions. The highest three-position Fast–Exact luma difference
on the new paper was .000171, rounded up (Velvia 100, middle sample). It
does not certify that the slide-to-paper look is physically calibrated.

### Same stimulus, not the same number of visible greens

The [current table](data/colour-audit.csv) covers 125 films (103 colour, 22 monochrome), 12 print media at capture (before the optional [Lumen 40](REFLECTION_SUPPORT.md) paper) and each film's default output for this test. A reversal is scanned directly. 132 stimuli per route: seven exact neutrals, eleven linear control colours, and 38 CIE 1995/BabelColor samples under D65, A and LED-B3 adapted once to a linear ProPhoto D50 input. The native output is SDR sRGB. Metering, grain and spatial effects are disabled here, including halation. Each exposure is processed by Exact, Fast and the same-size native preview path.

* 774 routes = 74 colour negatives × 4 intents × 2 EDR states + 29 colour reversals × 4 + 22 silver materials × 3. In this script `--headroom` adds **EDR**, not 800T's spatial highlight reconstruction. Fast/Exact maximum ΔE00: **0.04852**. Preview/Fast maximum: **0.09165**. These maxima include an additional amber-filter challenge for tungsten stocks, not an Android display or codec comparison.
* Columns ending in `_dH` are the signed median change of CIELCh hue angle in **degrees** (output − source, wrapped to [−180°,180°)), not ΔE or the ΔH term of CIEDE2000. Negative around green means toward yellow. Blank means not applicable or no usable colour; never replace it with 0. `_valid` excludes clips in either image and either C* < 5. `_clips` counts the output with **any** component ≤0 or ≥1. No hue is reported for silver emulsions.
* The table's source-relative columns use Exact with EDR off to give each stock one vote, not to assert an app default. There are 19 greens (4 linear + 5 per lamp), 14 yellow/yellow-green, 9 skin and 7 linear grey patches. `_grey_b` is the median b* shift of the exact neutral ramp. `_amber_` compares a separate legacy D50→2856 K simulation with the ordinary output, not with the source. The numerical legacy transform survives in old recipes.
* **Avoid survivorship bias.** Classic clips 546 of 1,957 green outputs. Balanced, Studio and Observer clip none on this fixture. This changes which patches have measurable hue. Simply comparing each path's displayed medians would therefore overstate some benefits.

On the intersection across all six paths (1,409 comparable greens; 103/103 colour stocks with at least three), each stock contributes its own signed median and its median absolute angular shift. Values below are the medians of those stock summaries. The two diagnostic intermediate paths isolate scanner compression and input compression.

| Path | Signed | Absolute | Stocks <−5° / >5° |
|---|---:|---:|---:|
| Classic | −1.68° | 7.39° | 33 / 19 |
| Change only the output knee to OKLCh | −1.40° | 7.36° | 33 / 19 |
| Also compress input xy | −1.40° | 7.35° | 33 / 19 |
| Balanced: CAT16 xy + OKLCh | −1.13° | 7.37° | 33 / 20 |
| Studio: CAT16 xy + CAM16-UCS | −1.51° | 7.30° | 33 / 18 |
| Observer: spectral fit + OKLCh | −1.75° | 7.57° | 39 / 8 |

**The knee protects colour detail. It does not remove film character.** On common greens, Classic's median across the 23 tungsten stocks is −8.85°, vs −0.25° for 80 D55 stocks. This is an association, not proof that the lamp is the sole cause: the stock and paper combinations also change. For yellow only 53/103 colour stocks have three common patches, so the yellow aggregate is particularly sensitive to clipping. In the skin set, 96 stocks have a median angle increase above 5° on Classic. The chart is a stress test, not a human preference model.

### 绿色对照色卡 · A contact strip from the engine

![Eight films and their default print or direct scan. On common samples 800T shifts toward yellow, Superia 1600 toward cyan.](images/stock-plate.svg)

[全 103 款 / all 103 colour configurations](data/stock-chips.csv).
左侧是胶片与默认输出。每组五格只取相同的 **18% 灰、松绿、叶绿、翠绿和黄绿**，不是这五格的平均色相。
下方角度来自 19 个绿色测试中，**四列及两个中间诊断路径都能比较**的部分。右侧数字则是该列在全部 19 个绿色测试中触及通道边界的数量。
例如 800T＋2383 消除触边后仍约偏黄 13°。Altitude D 只剩三个共同样本；均衡在三者上偏青约 7°，在自身可用的 18 个样本上却偏青约 31°。不能只拿前一个数字代表整组绿色。

The displayed chips are **illustrations from the engine**, not the hue sample.
They include a yellow-green control assessed in the yellow family, and an
achromatic grey. Only display chips are rounded to sRGB8 hex. Statistics use
the full precision returned by the probe before this rounding. Different films
can have different eligible sets. For example, the +7.2° paired result for
Altitude D uses 3/19, whereas the unpaired +30.7° in the main table uses 18/19.
No source reflectance tables are included in this strip.

#### 口袋色卡 · Reading this in the editor

在胶片感光曲线中展开「绿色对照」。点上面的五格之一，下面四行会并排显示同一个输入与各自输出，附 sRGB8 值。下方独立的色相统计**不会**跟着取样框变动。负片使用标题标注的固定印片；反转片直扫。它不会读取当前照片、切换模式，或把自定义滤色、相纸、徕卡仿色等编辑叠到样本上。黑白材料和相纸没有这张彩色色卡。

The inspector compares four paths on the **same** synthetic input. The first
half of each split tile is the input, the second half the model output. No
transition interpolates the sample values. Use the two printed sRGB8 codes
rather than sampling a screenshot, particularly on a wide-gamut screen.

**共同样本**适合比较同一款胶片的四种显色。**各自样本**只描述每种显色自己还原的绿色，不用来排名。例如 C200 均衡显色的共同样本是 13 个，中位数 −2.7°；只按均衡自己的有效样本统计有 18 个，中位数 +2.0°。色相从负变正，是因为多算了五个色样，并不是胶片改色。两个统计范围相同时不显示切换按钮。

The signed plots use **one fixed scale per film** in both views: centred
on zero, at least ±30°, extended to the next whole degree when needed.

* **Shared set** (default): the same greens must survive all four paths
  **and two diagnostic steps** (knee, XY + knee). Compare paths on these.
* **Per path**: keep every usable green on each path separately. The sets
  may differ; do not rank the paths by these numbers. For C200 Balanced,
  the median goes from −2.7° (13 greens) to +2.0° (18) without changing
  any output pixel. When every set is identical, no switch is shown.

Both views use signed CIELCh hue differences from the input. An eligible
patch has no sRGB channel at or beyond either limit on input or output,
and C* ≥ 5 on both. A row's limit count considers outputs on all 19 patches;
it need not equal 19 minus the number used. A median needs three or more.
This is not a roll measurement, a preview of your edits or a recommendation.

After reviewing both [paired](data/stock-chips.csv) and [per-path](data/colour-audit.csv)
native exports, check their EDR-off routes, sample counts and boundary counts
before changing either digest. On identical sets the packer checks that the
two tables agree within their rounding precision and keeps the five-decimal
value. Update the reviewed fixture digests in
`tools/quality/stock_pocket.py` **and** `GreenProofs.kt`. The tool also pins
the film/print hashes, print filters, upsampling table and fitted observer
inputs. Changed renderer code still needs a fresh native export; hashes of
data files cannot certify an implementation. With the reviewed inputs in
place, use `python3 tools/quality/stock_pocket.py --write` to pack the table,
or omit `--write` to verify it. Run `python3 tools/qa/portable_suite.py --init --pattern test_stock_pocket.py quality`
to compare every path and exercise stale data. With the scientific environment
below, use `python3 tools/quality/stock_pocket.py --verify-native` to regenerate
the matched and per-path statistics from **the same** probe outputs, including
the two diagnostics. This does not replace the full spectral and EDR audit.
If either profile in a pair
has changed, the inspector hides the strip instead of substituting a new
print or changing the user's recipe.

### Scene light, camera exposure and print brightness are separate

Changing the camera EV while the print link is on kept the 18% card within
1 L* at +1 stop on all 74 default negative routes with Balanced, yet the
median hue on 25 of them still moved by more than a degree. See the
[matched light brackets](LIGHT_BRACKETS.md), including uncompensated
controls, EDR pairs and the separate paper brightness sweep.

### Upstream comparison

The [Spektrafilm reference](https://github.com/andreavolpato/spektrafilm/tree/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc) comparison uses the 20 common colour-film routes, not 125 interchangeable films. It checks the native input, film density and print density before the final scan. Median across films of the per-film p95 ΔE00 against that checkout:

| Pairing | ΔE00 |
|---|---:|
| Unlike defaults | 4.887 |
| Legacy controls on both | 0.372 |
| Native xy + CAM16, desktop default | 0.362 |
| Native CAT16 xy + CAM16, desktop default | 0.203 |

The D55 adaptation difference is resolved before the radial xy compression, including the LUT-cell gain. The existing tungsten transform is already CAT16. These are matched-control comparisons; a default mismatch alone did not establish a defective emulsion.

### A physical check of the film base, not the picture

[Model-only densities](data/rebate.csv) cover the orange mask / base plus
fog of all 74 colour negatives at 665, 525 and 455 nm. This is the profile's
`base_density` term **before** image dye is added. There is a useful, much
narrower physical check than matching an entire photograph: compare these
three bands against the bare rebate of a developed roll. The nine examples
below use the measured narrowband column at **Trichroma Lab**, not the
white-light column, an image converter's rendering or a manufacturer aim.

[Portra 160](https://trichromalab.com/film/kodak-portra-160) ·
[Portra 400](https://trichromalab.com/film/kodak-portra-400) ·
[Portra 800](https://trichromalab.com/film/kodak-portra-800) ·
[Gold 200](https://trichromalab.com/film/kodak-gold-200) ·
[UltraMax 400](https://trichromalab.com/film/kodak-ultramax-400) ·
[Vision3 50D](https://trichromalab.com/film/kodak-vision3-50d) ·
[Vision3 250D](https://trichromalab.com/film/kodak-vision3-250d) ·
[Vision3 500T](https://trichromalab.com/film/kodak-vision3-500t) ·
[Pro 400H](https://trichromalab.com/film/fujifilm-pro-400h)

For each roll, form the three density differences (model − station).
The **offset** is their mean. The **span** is their maximum minus minimum:
the largest disagreement in an inter-channel density difference. A
neutral attenuation can change the first but not the second.

| Assumed bandwidth | N | Median offset | Median span | Largest span |
|---|---:|---:|---:|---:|
| Point at each wavelength | 9 | −0.111 D | 0.073 D | 0.217 D |
| 10 nm FWHM | 9 | −0.112 D | 0.072 D | 0.220 D |
| 20 nm FWHM | 9 | −0.112 D | 0.074 D | 0.229 D |

These bandwidths are sensitivity checks, **not measured station spectra**.
For finite bands, integrate transmittance `10^(−D)` with a Gaussian on the
5 nm grid (±3σ), normalise, then take the negative log. Missing wavelengths
give a blank, not extrapolation. The 20 nm band cannot be evaluated at 665 nm
for Ektar 100 or at 455 nm for Royal Gold 100. Neither was in the nine.

The readings are from one setup, not the same emulsion batches, processing
or spectral passbands. In particular a Vision3 500T rebate is **not** a
CineStill 800T measurement. This discrepancy should be investigated on
matched rolls, not silently added to a profile. No calibration values
were applied. No station data or photos are redistributed.

To repeat, make a local CSV with header `id,D665,D525,D455`, one row per
matched stock from the [catalogue](../tools/lab/catalogue.csv) and
**optical density** values, not percentages. Only the model table is
written. Omit `--readings` to reproduce it without any external files.

```sh
python3 tools/lab/rebate.py /tmp/model-rebate.csv --readings /path/to/local-readings.csv
```

### Independent reflectances

A separate holdout uses the [307 accepted Japanese natural reflectances](https://doi.org/10.5281/zenodo.5217752) from Morimoto, Zhang, Fukuda and Uchikawa. For this measurement only, the target is **integrating those spectra through the model's sensitivity**, followed by exactly the same film, development, print and OKLCh scanner. No measured film output is available. Across the original 99 colour negatives and positives, medians of per-stock means against this model changed from ΔE00 2.871 (xy) to 2.140 (spectral fit). Median green absolute hue error fell from 9.14° to 3.53°; 97/99 improved. The exceptions are `fujifilm_eterna_vivid_160` and `kodak_vision_500t_5263`. This is why Observer is an experiment, not an automatic edit. See [spectral methodology, data splits and attribution](FILM_LAB.md#training-data).

**Extended to all 103 colour profiles.** [Four separate comparisons](data/observer.csv)
use the same OKLCh scan and target. Reproduction is relative to the
integrated reference, not the JPEG or a physical print. Each stock first
gets a median over the **same greens** on all four input transforms,
excluding clipped or too-neutral results; then each stock gets one vote.
“Signed” is output minus integral, so near green a negative value tends
toward yellow. A stock wins here if its **median absolute** error is lower,
not if the median happens to cross zero.

| Reflectances | Common / candidate greens | Signed xy → fit | Absolute xy → fit | Lower / 103 |
|---|---:|---:|---:|---:|
| Japan, 307 accepted | 3,321 / 3,364 | −8.96° → −2.82° | 9.05° → 3.55° | 101 |
| Japan, 70 leaves only | 3,081 / 3,124 | −9.30° → −3.28° | 9.30° → 3.33° | 101 |
| CIE 2017, 99 | 1,338 / 1,350 | +11.72° → +9.71° | 11.72° → 9.71° | 90 |
| Tilden, 117 | 10,916 / 10,917 | −8.40° → −1.20° | 8.40° → 1.58° | 102 |

The 103 rows include related stocks, including the inferred Prism 64 and Quartz 25 variants. They are not 103 independent emulsions. The leaf rows overlap the first row. CIE 2017 and Tilden informed model
development; they are not independent holdouts. The two Japanese exceptions
are the same with or without the additional Lab profiles. On CIE
controls **all** profiles had lower whole-chart mean ΔE00 versus xy,
yet **13 did not improve** on green hue. The direction is opposite to the
leaves. This is why neither a global hue turn nor a pooled ΔE00 average
answers the question.

Each observed spectrum is lit by the profile's D55 or tungsten source.
The identical radiance is reduced to XYZ with the engine's colour matching
functions, then encoded by inverting the engine's conventional reference
matrix before all four methods. This favours a matching adaptation on the
round trip. Do not use it to rank chromatic adaptation methods. The CSV
labels these inputs `legacy`, `xy`, `cat16` and `fit`; they differ from
the product presets that can switch output knees as well. `green_rms_ev`
centres the three layer exposure errors per patch in stops. The source
mask is 108° < h < 173° and C* > 9, using the illuminating white; clipping
is tallied separately for each output and for the integral.

### Can the original colour be recovered from RGB?

**Not always, even without noise or a speed approximation.** The
[metamer audit](data/metamer.csv) keeps all green pairs with input
0 < ΔE00 ≤ 1 under each stock’s reference lamp: one pair per lamp from
Japan and 28 D55 / 24 tungsten pairs from Tilden. On Portra 400 a Tilden
pair within that input tolerance separates by **4.42 ΔE00** after
spectral integration and processing. These are measured reflectances
but the outputs come from the model, not film measurements.

Next the audit **synthesises** a second pair from each measured pair.
Keep its midpoint spectrum. Project half the difference away from
the illuminant-weighted CIE 1931 matching functions by QR, then use
one common scale so both spectra stay in [0,1] without clipping. The
pair’s XYZ values match to within 10⁻¹². Feeding the same RGB to
Observer gives identical digital output in all 2,837 pair/stock tests.
Integrating the individual spectra can still give different answers.

For example, starting with accepted Tilden rows 73 and 86 (zero-based)
under D55, the E100VS direct-positive model puts the resulting equal-XYZ
targets **5.31 ΔE\*ab apart**. A single deterministic RGB answer must miss
at least one target by ≥2.65 ΔE\*ab. This lower bound uses the Euclidean
Lab triangle inequality, **not** ΔE00. It is a worst case, not a typical
miss: on Tilden D55 the median of per-stock median equal-input separations
is 0.306 ΔE00. These results do not identify the cause of a particular
photo’s cast. They explain why we offer a reversible comparison instead
of labelling any one reconstruction the ground truth.

### Change one part of development, then change two

The [DIR contact proof](DEVELOPMENT_PROOF.md) holds the paper constant on
a phone. The complementary lab test crosses the input, inhibition and
paper interventions for all 74 printed colour negatives. It measures
their interactions and the grey and luminance costs of moving a green.
The real foliage JPEG is a different test, not a physical reference.

### Compare the paper, not a hue slider

In **Balanced** start with CineStill 800T and 2383. Open **Foliage comparison**,
then switch between the original medium and the offered print. Inspect green
leaves, skin, neutral walls and the darkest detail. This changes **only the
paper selection**, through the normal print path; the film and remaining
recipe are not rewritten. It is not a “correct” button. A film recorder and
a photographic paper do not aim for identical reproductions.

In the phone editor tap **Compare on this photo** to preview both prints
on one small local sample from the current frame. Drag directly across
the photograph or use the slider. The left / right order stays fixed
even if the alternative is the active print. Opening, dragging or
closing this comparison does not apply changes or touch undo history.
The two sample renders share the source and serial preview lane. Pausing
the editor closes this view; reopening is explicit. Small proofs are not
a substitute for a full-resolution export, particularly for grain and
bright edges.

[The per-stock proof report](data/foliage.csv) keeps poorer results too.
The picker only offers alternatives when the selected original or alternate
paper matches the registered film/intent pair. It withdraws for bypass,
digital intermediate, custom colour pairs, print filter shifts or incompatible
spectral settings. A creative edit, illumination or unusual exposure can
change the result. There is no new automatic paper selection.

The frozen [book](../app/src/main/assets/silverphase/foliage_proofs.json)
was selected from 5,328 Exact chart renders: 74 colour negatives × 9 colour
print media × 4 colour paths × EDR requested off/on. EDR needs a supported
medium; an enabled flag does not guarantee a different transformation.
Do not add the two counts and call them independent films. Paper candidates
share a common mask across all nine media within each test. The experimental
print participates in the mask but cannot be promoted automatically.

For a displayed comparison the stock median green shift is at most −5°;
the alternate must reduce the median **absolute** shift by at least 3°.
The [selector](../tools/quality/proof_strip.py) also limits overshoot and
changes to skin, yellows, greys, clipping, chroma and lightness. It abstains
where fewer than 10 green, 6 skin, 7 yellow or 5 neutral probes are common.
141 intent/EDR/film cases qualified, on 31 distinct stocks. None qualified
in Classic. Selection is chart-based and makes no use of the user's files.

* **800T / 2383, Balanced + EDR:** signed chart green median −13.01° → −3.55°
  with Crystal Archive Type II. Absolute skin hue shift **increased** from
  13.68° to 13.94°. The lighter result and different material matter too.
* **Portra 400 / Portra Endura**, same settings: signed green median
  −5.09° → −0.64°. The median neutral a*b* distance rose from 1.13 to 1.93.

The frozen pairs were evaluated separately on a D65 Japan-leaf set and
CIE 2017 controls. The reference is the input colour, **not a measured
print**. For the [Japanese data](https://doi.org/10.5281/zenodo.5217752),
69 of the 70 leaf spectra land strictly within sRGB; per pair, only
jointly unclipped points with sufficient chroma are counted. In Balanced,
all 20 eligible films reduced their median absolute shift (median across
the 20 films: 10.39° → 7.01°). Studio did so on 19 of 20. Observer without
EDR did so on 26 of 31. These checks neither certify every green nor
mean that yellow-leaning film responses are always defects.

For the 16 in-gamut CIE 2017 green controls, the corresponding Balanced
medians were 15.52° → 7.92°, again lower for 20 of 20 eligible films.

**Out-of-chart test.** The CC0 [Many green leaves.JPG](https://commons.wikimedia.org/wiki/File:Many_green_leaves.JPG)
(original 4,000 × 2,248, SHA-256
`aff932284173102832e104d02acc0b898935f657aad830a30512bb2e6a2869e3`)
was box-averaged in linear light to 500 × 281. Keep Balanced + EDR, 4 EV
headroom and spatial processing, no grain. Define the source using
108° ≤ h < 173°, C* > 9, 15 ≤ L* ≤ 95 and no sRGB clips (130,481 pixels).
Report hue only where the **same four outputs** (two media × two algorithms)
are jointly unclipped and chromatic. Count output clips on the entire source
mask, even if excluded from the hue metric.

| Exact, original → trial | Common | Signed median Δh | Median absolute Δh | Clipped |
|---|---:|---:|---:|---:|
| 800T | 107,656 | −21.39° → −11.95° | 21.39° → 17.85° | 5,086 → 3,801 |
| Portra 400 | 116,286 | −4.42° → +8.48° | 14.89° → 11.52° | 3,548 → 7,936 |

In the second case **the direction reverses and clipping more than doubles**.
The trial is a reason to look at the photo, not a recommended default. These
are two prints of one JPEG. Lower input-relative hue shift need not mean a
more faithful reproduction of the emulsion.

### Does a lighter paper cure a yellow cast?

**不能把纸白当成修复。** 先固定同一张照片、底片和曝光，只对照 Ultra 和
[Lumen 40](REFLECTION_SUPPORT.md)。第一眼看白墙，第二眼看绿叶，最后看肤色。
两边都不理想，关掉试看片即可；不会替你换纸或改配方。

We changed one material and its matched neutral filtration. Each gets its own
EDR curve when selected. In this independent trial we do **not** run the
alternative-paper ranking above. For each of 74 negatives, each of the four
colour paths and both EDR states, run both papers under Exact, Fast and
same-size native preview. Alongside the 132 stimuli above, add 15 achromatic
levels (−12 to +8 stops around a linear 18% reference) before the pointwise
pipeline. That is 3,552 passes, or **174,048 stimulus/output pairs per mode**.
No autofocus, phone colour management or changing spatial neighbours here.

Source-relative shifts use **the intersection** of eligible source and output
patches for both papers within each film/setting pair. Clip counts retain
excluded patches. A cell with no hue support stays empty, never zero. First
take the median within a film, then subtract Ultra from Lumen, then aggregate
the paired changes. The [raw summary](data/paper-lumen.csv) answers a
different question from the [paired table](data/paper-pairs.csv); subtracting
two column medians is not a paired effect.

| Balanced + EDR | Median paired change | Films lower / higher |
| --- | ---: | ---: |
| Green absolute hue displacement, 1,332 common patches | −1.45° | 74 / 0 |
| Green L* shift | +5.19 | 0 / 74 |
| Green chroma ratio | +.087 | 0 / 74 |
| Skin absolute hue displacement | **+1.53°** | 1 / 73 |
| Yellow absolute hue displacement | −.46° | 74 / 0 |
| Neutral displacement in a*b* | −1.16 | 72 / 2 |

Each paper has 592 independent **settings**, not 592 independent films.
At least one downward L* step exceeding .01 occurred on **452** of the
Ultra ramps (worst −1.451), against **none** on Lumen. That is a finite
exposure sweep, not a proof between samples. The [intervention](REFLECTION_SUPPORT.md)
isolates the paper shoulder. Fast and preview each peaked below .084 ΔE00
versus Exact across the panel. Neither exceeded 1 anywhere. Each mode
changed four clip flags relative to Exact (two per paper).

**Check against a photograph.** Reuse the same CC0 leaf JPEG, reduction
and spatial controls above. For each film, keep one common hue mask
across both papers and all three modes. The [photo table](data/paper-photo.csv)
does not mix these masks with those used for the earlier print comparison.

| Exact, Ultra → Lumen | Shared pixels | Signed green hue | Median absolute green hue | Green clips |
| --- | ---: | ---: | ---: | ---: |
| 800T | 83,894 | −40.19° → −39.86° | 40.19° → 39.86° | 12,359 → 6,120 |
| Portra 400 | 103,959 | −24.55° → −23.78° | **25.39° → 27.65°** | 5,383 → 5,443 |

On this photograph Portra's signed median gets closer to zero **while its
typical absolute error grows**. An apparent chart gain is not a general
scene fix. This is why the study remains opt-in. Across all four renders,
Fast and preview both stayed below .667 ΔE00 against Exact at every pixel
of this reduced fixture, not a guarantee at capture resolution.
The source JPEG is not a ground-truth negative or the manufacturer's print.

```sh
python3 tools/quality/paper_lumen.py /tmp/new-lumen-panel
python3 tools/quality/paper_photo.py /tmp/new-lumen-photo.csv --photo "/path/to/Many green leaves.JPG"
```

### Before the stock: wide-gamut phone photos

A saturated leaf may be damaged **before** the spectral inverse has any
input to work with. Android [Bitmap.getPixels](https://developer.android.com/reference/android/graphics/Bitmap#getPixels(int%5B%5D,%20int,%20int,%20int,%20int,%20int,%20int))
returns sRGB colour integers. For an opaque Display P3 green, conversion to
that representation can collapse a range of colours onto clipped sRGB green.

The new route is intentionally narrow. On Android 11+ we [ask the codec](https://developer.android.com/reference/android/graphics/BitmapFactory.Options#inPreferredColorSpace)
to retain a recognised wide SDR profile. We **re-read the decoded bitmap**;
the request is not evidence that the codec complied. For opaque RGB8 we
evaluate its EOTF, adapt the primaries to D50 via Bradford, then compose
its [RGB→XYZ columns](https://developer.android.com/reference/android/graphics/ColorSpace.Rgb#getTransform())
with the inverse ProPhoto matrix. A small per-decode table retains signed
contributions up to the channel sum. It does not cache a custom ICC profile
by Android's shared “unknown” ID. There is no extra per-image RGB bitmap.
The regular sRGB unpacker, RAW decoding and output encoding are unchanged.

[Host checks](https://github.com/zy839971925-zyy/Argentroom/blob/c46a07b32623fa7517e3bfe65918f20255049c1d/java/com/argentroom/app/BitmapInputProfileTest.kt)
compare six stimuli in Display P3, Adobe RGB, ProPhoto, DCI-P3 and BT.2020
against the platform's relative connector. They also decode a synthetic
Display P3 PNG and exercise fallback. This does **not** establish support
for arbitrary ICC LUTs, HEIF decoder behaviour, HDR gain maps, partial
transparency, a physical display or the device JNI implementation.

For a device check, generate the [matched and intentionally mismatched SDR charts](INGRESS_CHART.md)
and repeat at preview and export size. Keep white balance and
output colour intent fixed. The decode diagnostic reports **actual**
`bitmapProfile`, `ingress` and separate codec / conversion milliseconds,
not filenames or free-form profile names. `profile-rgb8` means the
profile-aware packed path ran. `srgb-rgb8` used native sRGB unpacking;
`platform-srgb` used the ordinary Android conversion. If the two files
were made by converting the same colours within both gamuts they should
agree to quantisation. A pair with **identical channel codes** but
different primaries should not. Compare in a colour-managed viewer;
an sRGB “before” bitmap is not evidence that the edit lost its input gamut.

### Spatial tests

**[With texture / 同位置颗粒与整体颗粒感](TEXTURE_TRANSFER.md)** — four more matched 800T / 2383 pairs: boosted highlights, with and without grain and both glares. Includes full-frame ΔE00 tails, 16-pixel border counts, opponent-channel texture statistics by scale, process CPU and wall time.

The [Hong Kong (301×283) and Oia (366×244)](images/darkroom/README.md) sweep combines 800T, Portra 400 and Altitude D, four intents, with and without texture. On 24 clean comparisons the worst per-frame p95 ΔE00 was 0.0287, but the worst single pixel was 2.449. On 24 textured comparisons those numbers were 1.165 and 21.20: Fast grain is a different realization. The worst p95 of complete 16×16 **linear-light block averages** was 0.134, not a guarantee of matching individual grains. Three legs per case (Fast, Exact, native preview), four passes, retained identical output within all 144 legs at fixed worker count and seed. Hardware Vulkan, HDR and Android display processing are not exercised.

A larger 800T + 2383 trial used [Joe deSousa’s full Oia frame](https://commons.wikimedia.org/wiki/File:Oia,_Santorini_%2835375544490%29.jpg), 5856×3909, 4 EV halation headroom, centre-weighted metering, EDR, no grain. On the matched x86-64 CPU fallback, two workers, the following counts compare the same Exact reference to (a) the pre-DIR-change Fast implementation and (b) the decimated causal DIR kernel with shared clean exposure. These are not the same workload as an on-device textured export.

| Region | Pixels | Fast version | ΔE00 >1 / >2 / >5 | Peak |
|---|---:|---|---:|---:|
| Outer 16 px | 311,456 | Before | 1,842 / 580 / 55 | 8.177 |
| Outer 16 px | 311,456 | Candidate | 1,036 / 229 / 0 | 4.946 |
| Interior | 22,579,648 | Before | 267 / 2 / 0 | 2.227 |
| Interior | 22,579,648 | Candidate | 50 / 0 / 0 | 1.788 |

The outer band is exactly distance <16 pixels to the nearest image boundary; corners count once. It occupies just 1.36% of the frame. Whole-image p95 cannot stand in for it. The candidate's clean CPU time was about 22.0–22.4 process seconds in two trials versus 37.1–37.7 before; timings exclude decoding and file output and are from a shared host, **not** elapsed seconds on a phone. The control quantifies this specific no-grain route and no other.

**Is the reference itself stable?** The remaining large errors did not
justify another colour correction. The headroom mask uses a downsampled
feather. Fast pinned that grid to the photo; Exact restarted it inside each
memory band. In a controlled 72 × 3,631 case, 5.97 µm per pixel, changing
the memory boundary changed output by up to 0.03629 encoded RGB for print
and 0.00816 for direct scan. Sharing the image origin with overscan brought
the respective peaks below 0.0000002 and 0.00000006. The native
[regression](../engine/spektra-core/src/main/cpp/tests/test_edge_fast.cpp)
compares each of two band partitions against a whole-frame control.

With that correction on **both** render paths, the full photo and an
independent centre crop gave the following results. This is a new Exact
reference, **not** a third row against the old reference. All values here
are from a CPU build at `ad65b12`, not a phone or the subsequent vector
kernel. Oia ran Exact first; the crop ran Fast first. Each leg produced
the same float raster twice. No pixels exceeded ΔE00 1, 2 or 5 inside
**either** region, but clipping decisions can still differ near a boundary.

| Input | Edge pixels / peak ΔE00 | Interior pixels / peak ΔE00 | Clip disagreements | Bands Fast / Exact |
|---|---:|---:|---:|---:|
| 5,856 × 3,909 | 311,456 / 0.1814 | 22,579,648 / 0.2295 | 7,818 | 3 / 5 |
| 3,840 × 2,160 crop | 190,976 / 0.4381 | 8,103,424 / 0.4199 | 1,730 | Whole / whole |

| Input | Process s Fast | Process s Exact | Elapsed s Fast | Elapsed s Exact | Peak MiB Fast / Exact |
|---|---:|---:|---:|---:|---:|
| Full | 22.32 / 23.13 | 154.89 / 157.95 | 46.46 / 53.80 | 362.39 / 364.52 | 976 / 1,591 |
| Crop | 7.26 / 7.59 | 34.67 / 35.50 | 20.35 / 20.84 | 86.45 / 78.82 | 465 / 757 |

Each time cell shows first / second render in one process. Timed region:
native render only, on a contended x86-64 host, two workers. Peak is the
process high-water RSS, not incremental app allocation. A crop changes
field of view, metering and banding; it is not equivalent to a 4K resize
or a selected output edge. No Android export deadline has been verified.

### Android instructions and software Vulkan

A host CPU regression cannot check ARM vector lanes. The Android NDK
28.2.13676358 Clang 19.0.1 toolchain built static AArch64 API 24 numerical
tests with `-O3 -ffast-math -fno-finite-math-only`. QEMU user mode 10.0.13,
Cortex-A76 model, executed them. Peak absolute fixture errors:

| Check | Observations | Peak absolute error |
|---|---:|---:|
| Input xy | 2,439 points | 2.22 × 10⁻¹⁶ |
| Retabulation | 1,876 cells | 1.14 × 10⁻¹⁴ |
| OKLCh output | 1,152 pixels | 3.34 × 10⁻¹⁵ |
| CAM16-UCS output | 1,152 pixels | 2.96 × 10⁻¹⁴ |
| Signed back-reflection vs independent recursion | 1 and 2 requested workers | 1.71 × 10⁻⁸ |

These are implementation checks, not perceptual differences or timings.
The test runs neither the APK nor a device driver. Reproduce with an
installed NDK and `qemu-aarch64` on PATH; no app permissions are needed:

```sh
ANDROID_NDK_HOME=/path/to/ndk/28.2.13676358 bash tools/quality/arm_lab.sh /tmp/arm-lab-new
```

A separate [GPU gate](../engine/spektra-core/src/main/cpp/gpu/tests/test_colour_print_gpu.cpp)
checks the stages that actually ran, not just the requested backend. On
Linux llvmpipe (Mesa 25.0.7, Khronos validation and synchronization checks),
14 material/intent combinations each ran in Exact, Fast and native preview
under **both** host O2 and the O3 stress profile (fast math without finite-only
assumptions). These include 800T, Altitude D, Nocturne T, Portra 400
alternating between Ultra and Lumen with and without EDR in the same warm
engine, and the two direct-slide pairs, K64 / Prism and K25 / Quartz.
Under each build, all **42** software Vulkan outputs repeated bit-for-bit
when warm. The highest CPU–GPU difference was **.000245** in encoded sRGB,
rounded up (not ΔE and not a timing).

**Why extend the chart?** The first 71 × 53 image topped out at Y = .88.
Switching K25 to Quartz moved at most .0020103 per channel there, short of
the one-code **response** floor. Dropping that assertion could let a cached
parent slip through. Keep every original patch, then append two rows from
0 to +8 stops over .18, one neutral and one warm. The GPU peak response on
the added rows was .0950871. We also require the CPU sibling to change and
compare the directed difference (child − parent) against the CPU for every
channel. Its largest CPU–GPU mismatch was .000246, rounded up. Neither the
1/255 peak drift ceiling nor the .05/255 mean drift ceiling was relaxed.

For the printed cases here, Exact engaged both print and scan integrals
on Vulkan; Fast used Vulkan in the negative but a fused CPU print / scan
table. Direct slides bypass printing and still exercise the scanner.
GPU operation counts are not a percentage of frame time. The checks do not
measure Mali, Adreno or an Android display.

### Repeat the comparisons

From the repository root, after following [the environment notes](FILM_LAB.md#reproduce-the-stock-audit):

```sh
export SPK_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1
python3 tools/quality/colour_intents.py /tmp/intents.csv --lights /tmp/lamps.csv --headroom --shipping
python3 tools/quality/stock_report.py /tmp/intents.csv /tmp/lamps.csv /tmp/rows.csv
python3 tools/quality/paired_hue.py /tmp/paired-hue.csv
# Optional native swatches and the same matched-green masks. Or skip the
# native call and pass docs/data/stock-chips.csv directly to stock_plate.py.
python3 tools/quality/stock_chips.py /tmp/stock-chips.csv
python3 tools/quality/stock_plate.py /tmp/stock-chips.csv /tmp/strip.svg
python3 tools/quality/stock_plate.py /tmp/stock-chips.csv /tmp/pick.svg --film cinestill_800t --film lab_quartz_25
# Verify the existing comparison book; no holdouts enter selection.
python3 tools/quality/proof_strip.py /tmp/folio.csv --shipping --check
python3 tools/quality/proof_strip.py /tmp/leaves.csv --shipping --evaluate \
  --leaves /path/to/Reflectance_v1-2.csv
python3 tools/quality/proof_strip.py /tmp/tcs.csv --shipping --evaluate
python3 tools/quality/proof_report.py /tmp/folio.csv /tmp/leaves.csv /tmp/tcs.csv /tmp/check.csv
python3 tools/quality/foliage_photo.py /tmp/leaf-photo.csv --photo '/path/to/Many green leaves.JPG'
# Install the pinned desktop checkout first; use a separate upstream environment.
python3 tools/quality/upstream_spectral.py /tmp/desktop.csv --shipping
python3 tools/quality/observer_audit.py /tmp/physical-model.csv --shipping --original \
  --reflectances /path/to/Reflectance_v1-2.csv
# For the current 103-colour report, reuse the same --probe binary or build per call:
python3 tools/quality/observer_audit.py /tmp/japan.csv --shipping \
  --reflectances /path/to/Reflectance_v1-2.csv
python3 tools/quality/observer_audit.py /tmp/japan-leaves.csv --shipping --subset leaves \
  --reflectances /path/to/Reflectance_v1-2.csv
python3 tools/quality/observer_audit.py /tmp/cie.csv --shipping
python3 tools/quality/observer_audit.py /tmp/tilden.csv --shipping \
  --reflectances /path/to/Griffith-etal-2022-Tilden-ASD-spectra-corrected-means.csv
python3 tools/quality/observer_report.py /tmp/japan.csv /tmp/japan-leaves.csv /tmp/cie.csv /tmp/tilden.csv /tmp/observer.csv
python3 tools/quality/metamer_audit.py /tmp/metamer.csv \
  --japan /path/to/Reflectance_v1-2.csv \
  --tilden /path/to/Griffith-etal-2022-Tilden-ASD-spectra-corrected-means.csv
# Use the original CC0 file, not a re-export or a small JPEG from this repo.
python3 tools/quality/photo_pair.py /tmp/oia --photo /path/to/Oia.jpg \
  --film cinestill_800t --paper kodak_2383 --intent classic --texture clean \
  --passes 2 --threads 2 --box 1 --exhaustive
# Repeat with a different output directory and --crop 3840 2160 --fast-first.
```

### Device protocol

The phone target is **not verified here**. Do not use a previous unlimited-edge render as the baseline for a 4K or a 6K export. In particular a selected output size is not evidence that the renderer processed only that size.

1. On the same phone and OS record app build, display profile, thermal/power state and available memory. Keep the exact source hash, selected 800T + Vision 2383 recipe, 4 EV headroom, EDR, grain, Fast Noise and GPU request constant. Use the public Oia source at native 5,856×3,909 and as a selected 4K long-edge export. Never call the first file 6,144 pixels or upscale it to make a benchmark.
2. For each case record the **decoded**, **actually rendered**, and **written** dimensions, stock/paper, intent, backend actually engaged per stage (including fallbacks), band count, memory, and any thermal throttling. Time from the export action to closing the final file, not just a kernel. Alternate Fast/Exact order. Record cold and at least three warm trials separately; compare to the 15-second target only on device.
3. Compare a settled preview, full-resolution export and the re-opened tagged file under the same display transform. Include SDR sRGB, Display P3, a RAW with known neutral and a negative control for fallback, then repeat on another Android version. Compare bright outlines, dark leaves, skin, sky, top and bottom edges and band boundaries at 100%. Test cancel, re-open, Simple/Pro, old preset and session restore. Do not copy personal images or their metadata into reports.

**Reading an export on the phone.** In the session diagnostics, distinguish
the requested mode, selected long edge and GPU preference from the counters
on the same export. The app takes a numeric copy of the EXPORT stage record
after the native engine matches its render ID. CPU Fast counts exposure,
development and grain events; GPU film, halation and interlayer diffusion
report successful operations over attempts across bands. A GPU attempt
does not establish success. Zero successful operations, an absent measurement
and a reused output are different cases. Multiple backends may contribute.
This is a partial stage report, not proof that every stage used one backend.
The app does not save native strings in the card or parse an unrelated
global log to populate it.

**Two saves, same photo.** For successive fresh single-photo exports to
Gallery, the diagnostics card can display Fast and Exact tap-to-save times
together. The requested Fast flag must be the only difference in an
otherwise identical encoded-artifact contract. The source content, decode,
grade, format, resize, noise preference, GPU request and output dimensions
must agree. This comparison is only for formats with a reusable artifact
identity, but **both** exports must render; joins and cache hits, unknown
sizes, batches, unconfirmed outcomes, failure and cancellation break the
pair. One opaque comparison token stays in memory only. Clearing the card
or restarting retires it. The normal render/cache keys are never shared
across Fast and Exact. This is an observation of two requests, not an A/B
benchmark: actual backend, cache warmth and phone temperature can differ.

**Local-only observation.** The original checker still rejects a scaled
export by default. To explicitly check a 3,840-pixel selection after a
5,856 × 3,909 render, try a fresh editor export to sRGB PNG with the 800T
look (0.6 EV boost, anti-halation by profile, 35 mm), no crop or border:

```sh
python3 tools/baseline/check_editor_export.py /local/diagnostics.txt \
  --size 5856x3909 --selected-edge 3840 --look 800t --format PNG \
  --renderer fast --noise fast --routes
```

Use `--size` for the **render**, not for the file. Keep the same source and
recipe, change **only** the render setting, and use `--renderer exact` for
the other leg. Noise is a separate setting. Omit `--selected-edge` for
native size. The present checker matches a subset of the look, not its
full identity; separately verify the recipe, colour intent, input and
written size. The interval ends at Gallery commit. A command that reused
another job, pre-render or cache entry does not qualify.

With `--routes`, a matching native summary between the same command's look
and timeline is mandatory. `gpuFilmOK`, `gpuHaloOK` and `gpuDirOK` count
engaged calls when available; `fastExpose`, `fastDevelop` and `fastGrain`
count the corresponding Fast stages. Submissions and attempted calls do
not by themselves establish success. Missing counters stay unknown, not
zero. One local observation is neither an instrumented benchmark nor
a claim that the whole image ran on one backend. Keep the diagnostic
file private.

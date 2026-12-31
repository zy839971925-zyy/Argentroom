# 为什么调了曝光，画面却没亮？ · Two exposures, two different jobs

**想把成片调亮，先调「成片亮度」。想看同一卷胶片多吃一挡光是什么样，调「底片曝光」。**
这两个数不应该联动。底片变密时，冲印可以自动补回来，灰墙看着几乎没变，叶子和肤色却可能已经不同。

1. 选一张同时有绿叶、浅灰物体和亮部细节的照片。锁定胶片、相纸和色彩路径。
2. 用简洁模式的「成片亮度」调明暗。它改变印材受到的曝光量，不是给渲染结果乘一个增益。直扫和数字中间片绕过印片，不会出现这个控制。
3. 手机编辑器中展开「对照不同曝光」。左侧是当前配方，右侧试用另一档底片曝光。右侧数值是**试用后的补偿值**，不是相对变化。例如从 +1.00 到 +0.33，只是减了约 ⅔ 挡。移动分界线、[同点取样](PLATE_LENS.md)或收起都不会改配方，点应用才会改动底片曝光。曝光测光方式与光晕余量不随之重置。
4. 若要研究底片在固定放大机曝光下会怎样，去专业模式的印片工具，关闭「冲印自动补偿」。记得先记录原设定。不要把这一步当成校准或常开建议。

> 800T 配 2383、均衡、EDR 关闭。在相机 +1 EV 时，打开印片联动，灰卡仅变亮约 0.15 L*，绿色色相中位数朝青色移动 0.46°；关闭联动，同一步则变亮 17.12 L*，绿色朝黄色移动 3.85°。同样的操作在 Portra 400 上并不复现这个方向。不存在一种适合所有底片的全局绿相旋钮。

## What the camera control does

The camera EV control operates before the negative’s characteristic curves.
The enlarger can adjust its light in response to how a mid-gray exposure
would change that negative. With normalisation and compensation both on,
it uses the compensated reference. With normalisation on but compensation
off, it uses the original reference. This is a scalar print-light correction,
**not** per-channel white balance. It cannot cancel channel-dependent slopes,
crossover, inter-layer response, paper dye curves or display gamut mapping.

Compare the pinned [filming stage](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/stages/filming.py#L125-L135)
and [print stage](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/stages/printing.py#L104-L118)
with [Argentroom’s four cases](../engine/spektra-core/src/main/cpp/runtime/print_digest.cpp).
The probe below exercises the app’s CPU engine. It is not a comparison with
upstream output or a physical densitometer.

**Print brightness** uses `printExposure = 2^(-EV)`: less exposure of
negative-working paper makes the print lighter. A manual setting of 0 EV
means a factor of 1, not zero exposure. Simple and Pro use the same parameter;
switching desks does not change the metering algorithm or compensate twice.
The old *Matrix* meter and *Balanced* are distinct; neither is the
*Balanced* colour path. A dial can show a rounded value while the stored
recipe retains more precision.

## Three controls, one chart

The [compact results](data/light-brackets.csv) cover all 103 colour films on
their default routes: 74 prints × two EDR requests and 29 direct slides.
The chart is 132 synthetic stimuli: a gray ladder, linear controls and
reflectances under D65, illuminant A and LED-B3. They are converted to
linear ProPhoto under the same adaptation and passed to the actual CPU
Exact pipeline. Metering, noise and optical effects are disabled. We use
encoded sRGB output decoded to D65 Lab. `gray_dL` is the **change** of the
18% input card from the neutral step, not its absolute lightness or stops.
A display endpoint means a channel ≤0 or ≥1; it does not identify where
clipping arose. Hue is signed CIE LCh angular displacement from the same
stimulus at the zero setting, wrapped to ±180°. Negative usually means
toward yellow for a green. All medians are over **paired** samples.

| CSV stem | Change | Held fixed |
|---|---|---|
| scene | Double incoming linear light | Camera dial at zero, ordinary print settings |
| film | Camera +1 EV, print link off | Same source and manual print factor |
| linked | Camera +1 EV, print link on | Same source and manual print factor |
| paper | Print brightness +¼ stop | Original camera and source; no entries for slides |

* **Scene:** 6,372 results (177 routes × 4 colour paths × 9 levels).
  At every route a second, reversed copy of the zero row was invariant.
  No pre-clipping to nominal white. The common mask covers 0, ±⅓, ±⅔ and
  ±1; off-table ±2 extremes must additionally pass at their own step.
* **Camera:** 2,478 results (177 × 2 link settings × 7 levels). All routes
  agreed at zero with the link on or off. All direct slides agreed across
  all seven levels. Both link states use an identical paired mask over all
  fourteen renderings. Gray response is reported even if hue is suppressed.
* **Paper:** 740 results (74 × 2 EDR requests × 5 brightnesses).
  The 18% card grew strictly lighter in **every** sweep from −1 through
  −¼, 0, +¼ and +1 EV. This does not promise monotonic hue. Quarter stops
  are diagnostic settings, not the minimum increment of the ruler.

Each set fixes its own sample mask. Discard green samples reaching an output
endpoint or C* below 5 in any selected step. Empty entries are unavailable,
not zero. Do not subtract independently masked medians. The three experiments
share the chart but are not additive contributions to the final picture.

### What changed, Balanced, EDR off

* Doubling incident light: 43/103 films moved their median green hue more
  than 1° toward yellow, 37 more than 1° the other way and 23 by at most 1°.
  For 29 films the magnitude exceeded 3°. No green stimulus reached an
  output endpoint at that doubled level.
* With a print, all 74 films retained all 19 green stimuli in the common
  camera mask. Without the print link, median gray ΔL* at +1 EV was **+20.075**.
  With it, median **absolute** ΔL* was **0.145** (signed median +0.033),
  yet 11 median hues moved below −1° and 14 above +1°.
* One quarter stop of print brightness raised gray L* by 8.712–9.181,
  median +8.877. Those values are for this nonlinear print route, **not**
  a universal conversion between EV and L*.

| Film / medium | Film +1, link off: ΔL* / Δh | Film +1, link on: ΔL* / Δh | Print +¼: ΔL* / Δh |
|---|---:|---:|---:|
| 800T / 2383 | +17.12 / −3.85° | +0.15 / +0.46° | +8.73 / −1.70° |
| Superia 200 / Crystal Archive II | +25.52 / −3.35° | +0.17 / −2.09° | +9.11 / +0.45° |
| Portra 400 / Portra Endura | +18.90 / +2.25° | +0.03 / +0.94° | +8.88 / +0.19° |
| Prism 64 / direct | +16.55 / +1.93° | +16.55 / +1.93° | — |

## Reproduce

Use the [audit environment](FILM_LAB.md#reproduce-the-stock-audit). All three
sweeps can reuse one **new** spectral probe built from this revision via
`--probe /path/to/spectral_probe`; without that flag each builds its own.

```sh
export SPK_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1
python tools/quality/exposure_chroma.py /tmp/scene.csv
python tools/quality/exposure_compensation.py /tmp/camera.csv
python tools/quality/exposure_compensation.py /tmp/print.csv --paper-dial
python tools/quality/light_summary.py /tmp/scene.csv /tmp/camera.csv /tmp/print.csv /tmp/brackets.csv
python tools/qa/portable_suite.py --init --pattern test_exposure_*.py quality
```

For a smoke test, add `--film cinestill_800t` to the first three commands.
The summariser intentionally rejects missing routes, so use the full sweeps
for the last table. Compare with floating-point tolerance across compilers.

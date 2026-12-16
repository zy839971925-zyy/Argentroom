# 同一张底片，为什么放大后颗粒对不上？ · Fast vs Exact with texture

想看颜色，先把两边的胶片颗粒、扫描眩光和印片眩光一起关掉，**不要关光晕**。
再把三种纹理同时恢复，检查暗部、中间调和亮部的颗粒粗细、明暗及色彩起伏。
这次的 800T + 2383 测试里，干净版本的 2,289 万个像素没有一个 ΔE00 超过 1；
恢复纹理后有 2,088 万个超过 1。两版看起来可以有相似的颗粒感，**不代表每颗银盐落在同一个位置**。
若要一组静帧保持同一颗粒图样，别在中间更换模式、处理尺寸、分带或后端。

[Render pairs incl. border counts](data/texture_render.csv) · [Matched residuals](data/texture_transfer.csv) · [Device protocol](FILM_LAB_VALIDATION.md#device-protocol)

## One negative, one print, two sizes, four paths per size

Source: [Joe deSousa, Oia, Santorini, CC0](https://commons.wikimedia.org/wiki/File:Oia,_Santorini_%2835375544490%29.jpg)
(SHA-256 `00e369a023adfba29300d4ce9efb196f9365f6bf1bf0495bb0ecd46116109269`).
Use its embedded sRGB profile and full raster; the smaller case is a **centre crop** at
(1008, 874), not a resize. Within each size, the intent (Classic), centre-weighted AE,
EDR, halation (4 EV headroom, +0.6 EV highlight boost, 0.35 range, 3.5 EV protection),
stock, print and thread count are identical on all four legs. The framing, meter and
simulated pitch can change **between** sizes; do not infer a resolution trend from them.

Native CPU, x86-64 Linux, two requested workers on a shared machine, engine `1ab2a4a`.
The probe requested accelerated export with Fast Noise for **both** modes. Vulkan was
not linked, and diagnostics recorded zero GPU engagement in each trace. No substitution
of GPU timing, JPEG write, Android memory, phone latency or gallery throughput.
Four pairs, each leg rerendered twice in one process with full-frame memos disabled;
the two fingerprints matched within each leg. Different processes or settings need not
share seeds. The trace counted 1 (crop) / 5 (full) Fast grain passes vs 0 on Exact.
In [fast_grain.h](../engine/spektra-core/src/main/cpp/model/fast_grain.h) low expected
counts use a Poisson CDF and higher counts use matched moments with a different
random realization. Exact and Fast do not share the same sample-by-sample noise.

### ΔE00: keep the tails visible

| frame / texture | p95, 65,536 sites | p95, 16×16 means | peak, all | all > 1 / > 2 / > 5 | only one leg hits a code limit |
|---|---:|---:|---:|---:|---:|
| 3840×2160 off | 0.0336 | 0.0302 | 0.491 | 0 / 0 / 0 | 1,141 |
| 3840×2160 on | 10.509 | 1.165 | 32.301 | 7,370,611 / 6,174,167 / 2,748,349 | 178,000 |
| 5856×3909 off | 0.0339 | 0.0313 | 0.210 | 0 / 0 / 0 | 7,726 |
| 5856×3909 on | 16.011 | 1.823 | 43.717 | 20,882,241 / 19,436,255 / 13,453,101 | 2,168,527 |

Pixel p95 is a systematic stratified sample, **not** a full-image quantile. Maxima,
threshold counts and disagreements cover every pixel. Limit = any encoded channel at
0 or 1; disagreement is XOR, not a count of irreversible lost scene detail. Complete
16×16 tiles are averaged in linear light before conversion for ΔE00. Large single-site
deltas cannot establish a colour bias in the presence of uncorrelated texture. The
16×16 results are not zero either; noise and broad-field effects still contribute.

### Does Fast keep the scale of the fluctuations?

Within each leg subtract the texture-off output from the texture-on output; this captures
**all three effects and their nonlinear interactions**, not isolated grain. Measure in
encoded sRGB (0–1), not physical luminance, optical density or Lab. Project onto
Y′ = 0.2126R′ + 0.7152G′ + 0.0722B′, YB = (R′ + G′)/2 − B′, GM = G′ − (R′ + B′)/2.
Use common bins from clean Exact Y′: <0.25, [0.25, 0.75), ≥0.75. Spatial correlations
between Fast and Exact residuals are Pearson coefficients, computed over the whole
set of complete square cells. Population σ is measured across sites, not across seeds.

| size | residual axis | σ Exact | σ Fast | Fast / Exact | ρ, 1 px | ρ, 64×64 mean |
|---|---|---:|---:|---:|---:|---:|
| crop | Y′ | .01643 | .01641 | .9987 | .124 | .918 |
| crop | YB | .02976 | .02975 | .9996 | .020 | .740 |
| crop | GM | .01962 | .01962 | 1.0002 | .016 | .855 |
| full | Y′ | .02605 | .02605 | .9997 | .030 | .934 |
| full | YB | .04728 | .04735 | 1.0015 | .015 | .944 |
| full | GM | .03427 | .03426 | .9995 | .024 | .969 |

Across the three axes and three brightness ranges at pixel scale, Fast / Exact σ is
0.9981–1.0023 (bounds rounded outwards). First-neighbour horizontal and vertical
correlations differ by <0.0017 on each whole axis. Full-frame mean Fast − Exact
YB was +0.000087 without and +0.000149 with texture; GM −0.000076 and −0.000089.
The broad averages line up better than individual peaks. This is a useful regression
on one photo, not proof of a universal grain distribution, removal of green shifts,
real-film fidelity, perceptual identity or temporal stability.

### Render-only costs (first / repeat)

| frame / texture | Fast wall s | Exact wall s | Fast CPU s | Exact CPU s | peak RSS MiB Fast / Exact |
|---|---:|---:|---:|---:|---:|
| crop off | 13.16 / 10.66 | 46.56 / 44.24 | 7.47 / 6.93 | 31.66 / 32.56 | 465 / 757 |
| crop on | 17.40 / 16.74 | 80.60 / 85.34 | 8.14 / 7.42 | 37.58 / 37.12 | 476 / 789 |
| full off | 33.08 / 25.75 | 248.07 / 262.06 | 23.51 / 21.83 | 146.75 / 156.30 | 975 / 1,591 |
| full on | 61.46 / 54.75 | 407.71 / 419.34 | 25.14 / 22.59 | 171.51 / 174.98 | 1,012 / 1,592 |

Shared-host wall times vary with contention. Do not subtract separate wall-time runs
to estimate an individual effect. RSS is peak process memory, not a summed allocation
counter. The largest texture-on pair used 5 bands on each leg; without texture Fast
used 3, Exact 5. Neither test certifies the phone's 15-second target.

### Reproduce

Use the [host dependencies](FILM_LAB_VALIDATION.md#repeat-the-comparisons) and the
same probe binary for both texture settings. The checker rejects mismatched request
metadata, frame hashes, shapes and repeated-render instability. Choose a new output
directory per size and keep the per-leg folders until the last command completes.

```bash
# Bash; add --crop 3840 2160 to both render commands for the second case.
out=/tmp/oia-full
for texture in clean grain; do
  python3 tools/quality/photo_pair.py "$out/$texture" --photo /path/to/Oia.jpg \
    --film cinestill_800t --paper kodak_2383 --intent classic --texture "$texture" \
    --halo 2 --box 1 --threads 2 --passes 2 --fast-first --exhaustive \
    --probe /path/to/photo-probe --leg-cache "$out/cache-$texture"
done
python3 tools/quality/texture_transfer.py "$out/residual.csv" \
  --clean "$out"/cache-clean/* --textured "$out"/cache-grain/* --opponents
```

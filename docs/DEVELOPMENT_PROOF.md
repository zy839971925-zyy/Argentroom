# 同一张叶子，换纸还是改显影？ · One leaf, two different decisions

**先固定相纸，再试显影，不要一次改两样。** 800T 搭配 2383 时，把 DIR 从
100% 调到 75%，在一张实景照片里只让叶色朝原图挪了约 0.69°，却让叶片暗了
约 1.18 个 L*。换成另一种相纸，连这个趋势都不一定保留。对照不是自动纠色。

1. 手机「专业 → 显影 → 对照显影强度（DIR）」。选一张有绿叶、人脸和浅灰物体的照片。
2. 先从 100% 试到 75%。**75% 表示强度 0.75，不是减去 75%**。
   扫过分界线，对照叶脉、暗部、灰墙和肤色。看起来不偏黄，也可能只是颜色变淡了。
3. 关闭对照不会修改照片。应用时只改 DIR 的开关和强度；关闭 DIR 会记住原强度。
   要比较相纸，恢复原来强度，再去印材试印。黑白材料、反转片、直扫或跳过印放时不提供本对照。

## A developer proof is not a green filter

In the phone editor, open **Pro → Development → Compare DIR strength**
on a colour negative printed to a colour medium. The left side is the
current edit, the right side a trial. Choose **75%**, **50%**, **100%** or
**DIR off**, excluding the current setting. This is the same small local
render as the other photographic proofs. Changing the divider cannot add
an undo step. Applying checks that the original coupler settings still
match; choosing off leaves the stored amount intact. No new automatic
default, profile, film sensitivity or global hue rotation is involved.

In physical film, development-inhibitor-releasing chemistry can change
responses within and between layers. It does not provide one universal
hue dial. For background, see Shuto, Kuwashima, Bando and Takada,
[IS&T, 1997](https://www.imaging.org/common/uploaded%20files/pdfs/Papers/1997/IST-0-4/62.pdf#page=1)
and the [historical overview](https://doi.org/10.11454/photogrst.72.95).
Those sources do not measure these particular settings.

In the renderer, [material defaults](../engine/spektra-core/src/main/cpp/runtime/params.cpp)
select inhibition coefficients by stock family. The negative same-layer
values are 0.336 / 0.319 / 0.273, as in the
[pinned upstream builder](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/params_builder.py#L172-L175).
Do not infer the active coefficients from an old serialized template.
The [coupler matrix](../engine/spektra-core/src/main/cpp/model/couplers.cpp)
scales with the amount. A value of 0.75 is **not** 75% of a measured
chemical concentration, developer time, contrast or colour difference.

## Three interventions

We ran the default printed routes of all **74 colour negatives**, using
the same Balanced colour path, EDR off and each film's D55 or tungsten T
reference. The pointwise experiment turns off grain, metering, glare,
halation, blur, sharpening and coupler diffusion. It changes three factors:

| Bit | At zero | At one |
| ---: | --- | --- |
| 1 · input | Native exposure from RGB | 81-band sensitivity integral, normalised channel-by-channel to the native exposure of perfect white |
| 2 · DIR | Nominal inhibition | Inhibition off |
| 4 · print | Registered medium | 2383, except 2383 routes switch to Crystal Archive Type II, each with its own neutral filter pack |

The light multiplied by the reflectance produces the test radiance. The
ordinary render receives scene RGB from inverting the engine's reference
matrix, not from an unknown phone camera. For comparison to a display,
we integrate the radiance against the observer, adapt to sRGB with CAT16,
and express the result in CIELCh. This is not a comparison between ICC
profiles. The integral intervention replaces **film exposure only**, not
the subsequent chemistry. Feeding native exposure back through the same
hook reproduces both tested native branches exactly (max absolute error 0).

The source-green set uses 108° < h < 173° and C* > 9 relative to the lamp.
Discard a green from an entire contrast if any route puts a channel at or
outside 0 / 1, or if either hue has C* < 5. For each film, `base_h` and
other `*_h` are median signed output-minus-source angles. Negative near
green means toward yellow. `*_delta` is the median **paired** difference
on individual samples, not a subtraction of medians. `*_dL` uses the same
pairs. `*_grey_db` tracks a separate 18% neutral.

In [the factorial table](data/green-interactions.csv), the three two-way
interactions are wrapped mixed differences, e.g. `dir_print` is the median
of wrap(h₆ − h₂ − h₄ + h₀). The third difference compares that interaction
with and without the direct integral. A nonzero interaction means the
effect cannot be assigned to one adjustment regardless of the others.

### Why the test objects matter

The full grid has 74 × 2 × 8 routes. We used the 70 *leaf* objects among
the 307 retained samples of [Morimoto et al.](https://doi.org/10.5281/zenodo.5217752)
and, separately, the 99 CIE 2017 evaluation samples. The first set includes
real leaves; the second is **not** a leaf set. There are 55 D55 and 19 T
routes. A given specimen contributes to many films. A “green observation”
here means one accepted specimen on one route, not an independent plant,
a measured film, or a count of people.

| Source | Green observations | Common across eight paths | Median absolute interaction DIR × paper | Films above 2° | Median absolute three-way interaction |
| --- | ---: | ---: | ---: | ---: | ---: |
| Leaves | 2,237 | 2,058 | 6.41° | 74 | 1.07° |
| CIE | 960 | 865 | .88° | 4 | .29° |

The angles above are medians across negatives of the **magnitude of each
negative's signed median interaction**. They are not per-patch absolute
errors. The direction of the input contrast itself changes: substituting
the exposure integral pushes the signed result toward cyan on 73/74 leaf
routes, but toward yellow on all 74 CIE routes. A single chart or a single
correction derived from those medians can tell the wrong story.

### Change just the DIR amount

For each negative keep the input and original print fixed. Require all
four Exact renders to retain the same visible green before evaluating
hue. This leaves 2,082 leaf and 869 CIE observations. For each film and
percentage take **the absolute value of the median signed hue shift**
on those observations; then take the median over the films.

| Source | 100% | 75% | 50% | Off | At 75%: closer / farther than 100% |
| --- | ---: | ---: | ---: | ---: | ---: |
| Leaves | 8.37° | 7.71° | 6.11° | 6.24° | 50 / 24 |
| CIE | 11.37° | 8.93° | 7.58° | 5.42° | 70 / 4 |

“Closer” is to the signed **source-hue** control, not to a real negative.
This metric can hide opposite shifts in the same frame. Look at neutral b*,
brightness and chroma before applying a change. For each of the 592
settings, Fast and Preview were also compared with Exact on the entire
stimulus plate including any clips. No measured peak exceeded .055 ΔE00
on those small pointwise fixtures. That bound does not transfer to a
photo, an edge, a phone or a different colour intent.

### Check a real photograph

[Many green leaves.JPG](https://commons.wikimedia.org/wiki/File:Many_green_leaves.JPG)
is a public-domain, EXIF-tagged sRGB JPEG; its scene is not a calibrated
exposure. We averaged non-overlapping 8 × 8 boxes in linear light, from
4,000 × 2,248 to 500 × 281. Auto exposure is centre-weighted. Balanced
colour, EDR, 4 EV headroom and standard spatial effects are on; boost is
not added, grain and glare are off. Unlike the pointwise table, the
[photo test](data/development-photo.csv) retains a single mask per
film and sharpening setting across **12** outputs (four strengths × Exact,
Fast and Preview). Source green additionally requires 15 ≤ L* ≤ 95,
108° ≤ h < 173° and no display clip. In all, 130,481 pixels qualified
before checking the render.

| Film · original print | Shared green pixels | 100 → 75 → 50 → off: median h shift | 100 → 75: median L* shift | 100 → 75: median chroma ratio |
| --- | ---: | --- | --- | --- |
| 800T · 2383 | 108,906 | −22.92 → −22.23 → −21.67 → −20.58° | −15.35 → −16.53 | .578 → .529 |
| Portra 400 · Portra Endura | 107,859 | −8.62 → −7.56 → −6.11 → −3.05° | −17.80 → −19.52 | .609 → .548 |

Both renders get a little less yellow at 75% but **darker and less
saturated** too. The change is much smaller here than on some patches.
Neither model is being certified against a measured scene.

**A tail missed by a median.** On Portra at 100%, the largest
Fast/Exact and Preview/Exact differences were 2.356 and 2.418 ΔE00.
Each had just **one** pixel above 1 in the entire 140,500-pixel frame:
(x = 290, y = 70), zero based. The two saturated dark output channels
exclude it from the matched hue mask. At 50% there were two pixels
above 1 in each comparison. Repeating the same photograph with the
scanner unsharp gain alone disabled brought the 100% peaks down to .2701
and .2705 (rounded up). The visible hue support changed to 112,217 pixels,
so this second experiment is **not** a direct before/after hue comparison.
It implicates edge amplification, not development strength alone, and
does not warrant turning off ordinary sharpening by default.

### Reproduce the contrasts

Use the [host dependencies](FILM_LAB_VALIDATION.md), the referenced
Reflectance file and the unchanged JPEG. These commands create new files;
provide new paths. The probes compile in isolated temporary directories.
For repeated runs pass `--probe` with the matching tool (`spectral_probe`
for both spectra runs, `photo_pair` for both photo runs).

```sh
export SPK_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1
python3 tools/quality/green_interactions.py /tmp/green-leaves.csv \
  --reflectances /path/to/Reflectance_v1-2.csv --leaves
python3 tools/quality/green_interactions.py /tmp/green-cie.csv
python3 tools/quality/foliage_photo.py /tmp/green-photo.csv \
  --photo /path/to/green.jpg --development
python3 tools/quality/foliage_photo.py /tmp/green-soft.csv \
  --photo /path/to/green.jpg --development --without-sharpening
python3 tools/quality/green_report.py \
  --inputs /tmp/green-leaves.csv /tmp/green-cie.csv \
  --photos /tmp/green-photo.csv /tmp/green-soft.csv
# Or re-read the committed tables:
python3 tools/quality/green_report.py
```

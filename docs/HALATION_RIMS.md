# 光晕边上的黑线 · What cut into the red rim?

**800T + 2383**，白灯外面本该是从亮到暗的一圈红光。旧版有时先画出一条黑线，再冒出一圈红色。这次修的就是这条黑线。不是把所有红光抹柔，不是关闭锐化，也没有改底片、相纸或光晕扩散半径。

![One real output pixel per cell. Red values on the first three unlit pixels: 98,80,73 without sharpening; 0,77,73 before; 97,78,73 after.](images/800t-rim.svg)

每格都是同一条剖面上的一个实际输出像素；格子下面是红通道数值（按 sRGB 编码，0–255）。顶行关闭扫描锐化，中间旧版，下面新版。**0 px 是灯的最后一个像素，1 px 是灯外第一个像素**。这里的灯是可复现的合成测试图，不是实拍样片。绿、蓝也来自引擎，没有按红通道重新着色。

## What changed

A flat-field lamp makes the problem identifiable. We can change just scanner unsharp masking (USM) without moving the light, changing exposure or resampling the optical halo:

* 768 × 512, linear ProPhoto RGB, neutral disc at (246, 256), radius 31, level 1, background 0.003. Fast CPU, CineStill 800T → Kodak 2383, 0 EV headroom, full reflection, the night boost (0.6 EV, range 0.35, protect 3.5 EV), DIR and EDR on. AE, grain and glare off. Default scanner USM σ = 0.7 px, amount = 0.7.
* At the first pixel outside the disc, one instrumented linear scan had RGB ≈ (0.12307, 0.00979, −0.00139), Y ≈ +0.03307. After sharpening **red was still positive** (~0.07436), but negative green and blue drove Y to −0.02885. The EDR mapping printed black. The measured edge, not just the mean colour of the image, exposed the fault.
* The guard acts **after** USM and **before** EDR and output encoding. It requires active back reflection, pre-existing red, negative signed green/blue luminance and a large local undershoot. It looks for a highlight inside the existing 5 × 5 footprint. A dimmer source also needs red light continuing into the shadow. It takes the strongest continuous score across eight bearings; it does not paste a neighbouring pixel into the output. It eases the residual toward this pixel’s pre-USM value, with a separate taper for a signal that would otherwise be black under EDR.
* A red wall may already be present with the effect turned off. Protection fades in smoothly over the first quarter of the smaller of strength and spatial scale. At zero it is disabled. This is deliberately not a general-purpose treatment for all sharpened red surfaces. No sharpening, no reflection, and spaces with a negative luminance coefficient (notably AP0) keep their prior path. The scalar Ultra HDR gain-map approximation is a [separate output stage](OUTPUT_VERIFICATION.md).
* The streaming scan reuses its line window. The planar and full scans reuse staging or outgoing storage after input conversion joins. An optional scanner lens blur needs its own one-plane guide in the fused route, not a second full RGB image. Camera lens blur and scanner lens blur are not interchangeable.

For encoded **Adobe RGB** the power function is not defined on negative reals. A finite, negative component in a recovered pixel is taken to zero immediately **before** that transfer, not before luminance is calculated. The streaming route carries the decision directly. Only a separated pass that needs this distinction retains one bit per pixel (about 2.86 MiB at 6144 × 4096). Untouched pixels, non-finite inputs and linear output retain their prior contract. In the 480 × 320 stress disc, prior non-finite channel counts fell from 436 to 244 with no new ones in Fast or Exact. The remaining out-of-gamut samples were there before; this is not a general fix to the legacy Adobe transfer. The native regression also checks a marked and an unmarked pixel in the same frame with and without EDR.

## What was checked

[One-dimensional profiles](data/halo-edges.csv) measure radial cuts; **changed samples** means changed entries in a single recorded row, not the number of pixels changed in a photograph. Hold the headroom fixed at 0 EV to isolate strength from headroom. Strength zero does not disable the separate scatter control. Compare positive strength at fixed 0/1/4 EV separately. The large charts are fixed to 4096 × 2730 and 6144 × 4096.

| Case | Old rise | New rise | New first three reds |
|---|---:|---:|---|
| Fast · 0 EV | 77.034 | 0.000 | 97.130 / 77.636 / 73.187 |
| Exact · 0 EV | 77.045 | 0.000 | 97.145 / 77.647 / 73.201 |
| Native preview · 0 EV | 77.035 | 0.000 | 97.130 / 77.636 / 73.187 |
| Fast · 1 EV | 0.000 | 0.000 | 137.980 / 116.329 / 110.141 |
| Fast · 4 EV | 0.000 | 0.000 | 222.639 / 208.630 / 203.845 |
| Fast · 4 EV · level 0.20 | 100.204 | 0.000 | 126.499 / 115.056 / 106.824 |

Rise here means the maximum positive red increment over the first five flat exterior taps, in 0–255 units. This is the raw rise; the directional test below additionally subtracts a control. Of 115 fixed cuts none increased that measurement at the precision shown. A separate 20-step weak-reflection subset at each headroom had worst rises of 16.563 → 1.196 at 0 EV and 43.589 → 2.097 at 4 EV. The large bright-disc cuts were unchanged at both 0 and 4 EV. They are useful negative controls, **not** evidence that every large frame has been fixed.

The **eight-direction test** uses 24 analytic lights: discs, point sizes, soft edges under three illuminants and tilted tubes. Each route and headroom setting tests the *same* 4,604 outward segments. For each of the first four steps between five flat exterior samples, calculate

```text
excess = max(0, (R_next − R_here) − max(0, R_next_off − R_here_off))
```

Take the maximum of those four values per segment. “Off” means matching settings with **only USM off**, not switching off the light or the film. This discounts rises already present in the unsharpened result. A five-code threshold in encoded sRGB × 255 is an engineering trigger, not a perceptual score. We checked that each reference was byte-identical across builds.

| CPU route | Headroom (EV) | Old segments > 5 | New segments > 5 | Old peak | New peak |
|---|---:|---:|---:|---:|---:|
| Fast | 0 | 3,840 | 0 | 122.265 | 4.804 |
| Fast | 1 | 3,772 | 0 | 65.310 | 4.804 |
| Fast | 4 | 3,772 | 0 | 65.533 | 4.804 |
| Exact | 0 | 3,834 | 0 | 122.278 | 4.804 |
| Exact | 1 | 3,772 | 0 | 65.318 | 4.804 |
| Exact | 4 | 3,772 | 0 | 65.539 | 4.804 |
| Preview | 0 | 3,840 | 0 | 122.266 | 4.804 |
| Preview | 1 | 3,772 | 0 | 65.311 | 4.804 |
| Preview | 4 | 3,772 | 0 | 65.533 | 4.804 |

There are 41,436 segment/setting pairs, **not** 41,436 independent scenes. Across those pairs the count above five fell from 34,146 to zero. The old peak was on a level-2.0 disc, the remaining peak on a radius-3 point. Some individual segments worsened slightly (up to 0.061). A separate 67 × 67 native test transposes a light near the outer edge, where the support search once reflected one axis and clamped the other. It checks all channels, not just the centre line. These probes are synthetic and were used during development; they do not establish physical film accuracy.

### Where Vulkan actually ran

On Mesa llvmpipe (software Vulkan), the following three Fast profiles
requested GPU export. Each trace has **both halation and DIR diffusion**;
it is not a GPU-only pipeline or a benchmark of a phone. The scanner
correction runs after those stages. The validation layer was loaded and
no validation error was recorded. Display conversion uses the same
linear ProPhoto source and sRGB output as the CPU probes.

| Neutral disc level · EV | First three red values before | After | Submissions per pass |
|---|---:|---:|---:|
| 1 · 0 | 0.00, 77.05, 73.20 | 97.15, 77.65, 73.20 | 14 |
| 0.2 · 4 | 15.17, 115.07, 106.84 | 126.52, 115.07, 106.84 | 13 |
| 1 · 4 | 222.65, 208.64, 203.86 | 222.65, 208.64, 203.86 | 14 |

### One full night photograph

We also ran the **whole** [Hong Kong night street](FIRST_LIGHT.md) (Wilfredor, CC0): 2714 × 2549, Fast CPU, 800T → 2383, Classic, centre-weighted AE, grain/glare and EDR on, +4 EV halation headroom, **without** the synthetic target’s extra boost. These are differences from the prior engine, not errors against physical film.

* 1,740 of 6,917,986 sRGB float pixels changed; 141 differed after rounding to 8-bit. Before quantisation, 52 exceeded ΔE00 2, 23 exceeded 5 and 8 exceeded 10. The largest ΔE00 was 15.55. This is not a global restyling, but some individual changes are large.
* At (1087, 1994), zero-based from top left, 8-bit RGB changed from **0/0/0** to **41/13/3**; rendering the same recipe with only scanner USM switched off gives **43/15/5**. For all 141 changed 8-bit pixels, the red channel and linear luminance moved closer to this control in float. The largest per-pixel RGB deviation from the control improved for 105 and did not increase for the other 36. The control isolates sharpening, not which output is artistically correct.
* Eight of the 52 changes above ΔE00 2 did **not** have a pronounced red bias in the display image (R − max(G, B) ≤ 0.06 in both). None was neutral in both outputs (channel range < 0.025). The detector uses **linear scan data before EDR**, not a mask on the final sRGB reds. Check warm lettering beside dark walls as well as white bulbs.
* Follow [the guide fixture](FIRST_LIGHT.md#reproduce-outside-android) with the two engine builds. SHA-256 of the interleaved sRGB float output: old `2e69728cb6828274a2ab5d970573984b91b1114a556067d5669e4bfe7e760db1`, new `943d4471bae00ddf78cc9a7d974fd6fa437b9ed1d9f12361d5035b6b3db6a710`. The 542 × 509 in-app WebP after downsampling still matches byte for byte. Inspect full-size output for this defect.

### When a dark line is not a missing red halo

The first experiment varies scene size and edge orientation on one 768 × 512
chart. Two more keep **the same 24 lights and 4,604 outward segments at the same
pixel radii**, but centre that chart on a larger dark field. This changes the
film pitch and the reflection radius in pixels without enlarging the sharpening
kernel, resampling the lights, or spending a full 6K frame on a blank surround.
These are **not** timing runs or full-size photographs.

| Frame | EV | Segments > 5 before → after | Peak before → after |
|---|---:|---:|---:|
| 4096 × 512 | 0 | 145 → 145 | 11.022 → 11.022 |
| 4096 × 512 | 1 | 145 → 145 | 11.023 → 11.023 |
| 4096 × 512 | 4 | 145 → 145 | 11.032 → 11.032 |
| 768 × 6144 | 0 | 4 → 4 | 10.391 → 10.391 |
| 768 × 6144 | 1 | 4 → 4 | 10.401 → 10.401 |
| 768 × 6144 | 4 | 4 → 4 | 10.494 → 10.494 |

There is a second, distinct case. At 0 EV on the 4,096-wide field, 143 of the
145 remaining segments belong to the dim neutral disc (0.2). Their **first**
tap already went black with the reflection strength at **zero**, though
without sharpening its linearized display luminance was positive. This is a
scanner dark edge. The **next** tap is not independent of reflection: on one
worst ray it reads (1.41, 1.90, 0.00) at 0%, (1.29, 1.64, 0.00) at 1% and
(11.02, 3.51, 0.00) at 100%, on a 0–255 scale. That is a visible remaining
risk, not evidence that every hard rim has been removed. The other two
segments are at a cool soft edge, without an initial blackout. We retain
these negatives rather than blunt neutral edges, change the PSF, or introduce
a balance correction.

The companion control selects segments on the 100% frame only, revisits
**those coordinates** at 0%, 1% and 100%, and compares each to its own
unsharpened frame. Its first-black test requires all channels ≤ 1/255 of
one code step, stricter than rounded black. Trigger counts are correlated
between neighbouring samples and do not estimate incidence in photographs.

On the 6,144-tall field all four remaining segments touch this same disc;
the maximum excess there is already **6.15** with strength at zero.

### Inside the edge versus the outer falloff

Out of 115 paired profiles, 66 change somewhere. **None of the sampled
profiles changes beyond the third flat exterior tap**. To check whether we
merely narrowed the red surround, measure its outer flank separately. From
that point on, subtract the median of the last six signed R − max(G,B)
samples, then measure the first descending 90% → 10% crossings relative to
the peak with linear interpolation. This is a distance, not an optical
radius. Low peaks (≤ 20 code steps), too few taps or missing crossings
give a blank cell, not zero. All 62 measurable distances match.

| Neutral disc profile | 0 EV (pixels) | 4 EV (pixels) |
|---|---:|---:|
| 4096 × 2730 | 44.821 | 89.870 |
| 6144 × 4096 | 64.385 | 126.087 |

These four **full frames** already had clean inner edges. They test
preservation, not repair. Having the same falloff as the baseline is not
independent evidence that a real negative would have this falloff.

### Daylight and cost

On [Joe deSousa’s Oia frame](FILM_LAB_VALIDATION.md#spatial-tests), Fast CPU,
800T → 2383, Classic, 4 EV headroom, EDR and grain, 21 of 22,891,104 pixels
changed in floating point, none after 8-bit rounding. The processing size
was the full 5856 × 3909. No crop, compression or MediaStore write is included.

A two-thread Linux ABBA (old, new, new, old), each leg a fresh process with
one cold and one warm render, checked all four stored rasters against their
own revision's SHA-256 and the repeat hashes. On this shared host, median
process CPU went from 19.59 to 20.07 s cold and 20.34 to 20.50 s warm;
elapsed 28.85 → 29.77 s and 29.77 → 29.99 s. Warm process high-water RSS
was 879.2 → 878.6 MiB. These are two samples per cell, not a speedup or a
tight upper bound on cost. Android preview and export timing, device HDR and
the fleet of real mobile GPUs are **not** validated by these runs.

## Reproduce from the repository root

Use Linux, C++17, Python 3 and NumPy. The commands below use one scratch directory, two engine workers and the same new test harness against **both** binaries. Old tree: `product/film-lab-next` at `425828002619da1e8e65a3f59db406502a6da649`. Use freshly empty output folders. The full matrix is deliberately slow; for a quick check omit `--extended --sweep --large` on **both** row commands and on the row report, and omit `--all-routes` on the compass command.

```bash
set -eu
work="$(mktemp -d)"
git worktree add --detach "$work/old" 425828002619da1e8e65a3f59db406502a6da649
export OPENBLAS_NUM_THREADS=1 SPK_NUM_THREADS=2 PYTHONDONTWRITEBYTECODE=1
for label in old new; do
    src="$PWD"
    if [ "$label" = old ]; then src="$work/old"; fi
    mkdir "$work/$label-bin"
    PYTHONPATH="$src/tools/quality" python3 - "$work/$label-bin" <<'PY'
from pathlib import Path
import sys
from film_matrix import compile_probe
compile_probe(Path(sys.argv[1]), 2, True, "halo_profile")
PY
    python3 tools/quality/halo_edges.py "$work/$label-row" \
      --probe "$work/$label-bin/halo_profile" --extended --sweep --large
done
python3 tools/quality/halo_report.py --before "$work/old-row" --after "$work/new-row" \
  --extended --sweep --large --out "$work/paired.csv"
python3 tools/quality/halo_figure.py --before "$work/old-row" --after "$work/new-row" \
  --out "$work/800t-rim.svg"
python3 tools/quality/halo_compass.py "$work/directions" --all-routes \
  --before "$work/old-bin/halo_profile" --after "$work/new-bin/halo_profile"
# Optional long-side stress cases and matched 0/1/100 percent negative controls
for frame in 4096x512 768x6144; do
  python3 tools/quality/halo_compass.py "$work/$frame" --carrier "$frame" \
    --before "$work/old-bin/halo_profile" --after "$work/new-bin/halo_profile"
  python3 tools/quality/halo_control.py "$work/$frame-control.csv" \
    --carrier "$frame" --probe "$work/new-bin/halo_profile"
done
git worktree remove "$work/old"
```

Retain `cases.json`, `profiles.csv`, `summary.csv`, `directions/inputs.json` and `directions/results.csv` for the exact run. The paired report rejects missing cases, inconsistent settings, mismatched source hashes and mixed executable builds. Tiny floating-point differences across compilers are possible.

Optional Linux GPU check, without turning a fallback into a false pass.
Install Vulkan headers, the loader, the Khronos validation layer and a
compute ICD. Use the same ICD for both legs; see
[the GPU gates](../tools/gpu_gates/run_gpu_gates.sh) for the lavapipe
selection. With Bash from the repository root:

```bash
set -eu
gpu="$(mktemp -d)"
git worktree add --detach "$gpu/old" 425828002619da1e8e65a3f59db406502a6da649
export OPENBLAS_NUM_THREADS=1 SPK_NUM_THREADS=2 PYTHONDONTWRITEBYTECODE=1
for leg in before after; do
  root="$PWD"
  if [ "$leg" = before ]; then root="$gpu/old"; fi
  (
    cd "$root/engine/spektra-core/src/main/cpp"
    "${CXX:-c++}" -std=c++17 -pthread -O3 -ffast-math -fno-finite-math-only \
      -DSPK_ENABLE_VULKAN=1 -I. -I"$root/tools/parity" \
      "$root/tools/quality/halo_profile.cpp" spektra.cpp gpu/*.cpp kernels/*.cpp \
      io/*.cpp model/*.cpp profiles/*.cpp runtime/*.cpp runtime/stages/*.cpp \
      -lvulkan -o "$gpu/$leg"
  )
done
python3 tools/quality/halo_vulkan.py "$gpu/profiles" \
  --before "$gpu/before" --after "$gpu/after"
git worktree remove "$gpu/old"
```

Keep `profiles/report.json` and the six trace logs. Neither submission
counts nor elapsed times are required to be identical across devices.
